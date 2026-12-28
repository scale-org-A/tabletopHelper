package com.tabletophelper.image.internal;

import com.tabletophelper.shared.ConflictException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

import static com.tabletophelper.image.internal.ImageQuota.MAX_BYTES_PER_USER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** Each user's image storage limit (D154, D246), and how storing an upload applies it. */
@ExtendWith(MockitoExtension.class)
class ImageQuotaTest {

    private static final long MB = 1024 * 1024;

    @Mock
    private ImageAssetRepository images;

    private final UUID dmId = UUID.randomUUID();
    private final EncodedImage image = new EncodedImage(new byte[1000], "image/png", 10, 10, "a".repeat(64));

    @Test
    @DisplayName("The limit is 200 MB")
    void limitIs200Mb() {
        assertThat(MAX_BYTES_PER_USER).isEqualTo(200 * MB);
    }

    @Test
    @DisplayName("An upload that fills the quota exactly is allowed; one byte more is not")
    void upToTheLimit() {
        assertThat(ImageQuota.allows(0, 200 * MB)).isTrue();
        assertThat(ImageQuota.allows(150 * MB, 50 * MB)).isTrue();
        assertThat(ImageQuota.allows(150 * MB, 50 * MB + 1)).isFalse();
        assertThat(ImageQuota.allows(200 * MB, 1)).isFalse();
    }

    @Test
    @DisplayName("Going over is a 409 that says the limit, worked out from the constant, and what to do")
    void overIsAConflict() {
        assertThatThrownBy(() -> ImageQuota.require(199 * MB, 2 * MB))
                .isInstanceOf(ConflictException.class)
                .hasMessage("You've used your 200 MB of uploaded images. Remove a map's background or a token image, "
                        + "or wait for unused images to be cleared, then try again.");
    }

    @Test
    @DisplayName("A user's new image is checked against their stored images, under their uploads' lock, before it is "
            + "stored")
    void newImageIsCheckedBeforeStoring() {
        when(images.refreshUpload(image.sha256())).thenReturn(0);
        when(images.bytesUploadedBy(dmId)).thenReturn(10 * MB);
        when(images.findMetadataBySha256(image.sha256())).thenReturn(Optional.of(metadata()));

        new PostgresImageStorage(images).store(image, dmId);

        InOrder order = inOrder(images);
        order.verify(images).lockUploads(dmId.getMostSignificantBits() ^ dmId.getLeastSignificantBits());
        order.verify(images).bytesUploadedBy(dmId);
        order.verify(images).insertUnlessStored(eq(image.sha256()), eq("image/png"), eq(10), eq(10), eq(1000),
                eq(image.bytes()), eq(dmId));
    }

    @Test
    @DisplayName("A new image that would take the user over is refused and not stored")
    void overQuotaIsNotStored() {
        when(images.refreshUpload(image.sha256())).thenReturn(0);
        when(images.bytesUploadedBy(dmId)).thenReturn(MAX_BYTES_PER_USER - 999);

        assertThatThrownBy(() -> new PostgresImageStorage(images).store(image, dmId))
                .isInstanceOf(ConflictException.class);
        verify(images, never()).insertUnlessStored(anyString(), anyString(), anyInt(), anyInt(), anyInt(), any(),
                any());
    }

    @Test
    @DisplayName("An image already stored costs nothing: it is found, its upload counted again, and the quota not "
            + "checked, so it is allowed over the quota")
    void storedImageCostsNothing() {
        when(images.refreshUpload(image.sha256())).thenReturn(1);
        when(images.findMetadataBySha256(image.sha256())).thenReturn(Optional.of(metadata()));

        var stored = new PostgresImageStorage(images).store(image, dmId);

        assertThat(stored.byteSize()).isEqualTo(1000);
        verify(images, never()).bytesUploadedBy(any());
        verify(images, never()).lockUploads(anyLong());
        verify(images, never()).insertUnlessStored(anyString(), anyString(), anyInt(), anyInt(), anyInt(), any(),
                any());
    }

    @Test
    @DisplayName("The cleanup deletes images unused for a day")
    void cleanupGraceIsADay() {
        when(images.deleteUnused(86_400)).thenReturn(3);

        assertThat(new UnusedImageCleanup(new PostgresImageStorage(images)).run()).isEqualTo(3);
        assertThat(UnusedImageCleanup.GRACE).isEqualTo(Duration.ofHours(24));
    }

    private ImageAssetRepository.Metadata metadata() {
        return new ImageAssetRepository.Metadata(UUID.randomUUID(), image.sha256(), "image/png", 10, 10, 1000);
    }
}
