package com.tabletophelper.image.internal;

import com.tabletophelper.image.dto.ImageResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Keeps images in Postgres as bytea, once per content (D246). */
@Component
@RequiredArgsConstructor
class PostgresImageStorage implements ImageStorage {

    private final ImageAssetRepository images;

    @Override
    @Transactional
    public ImageResponse store(EncodedImage image, UUID uploadedBy) {
        // Already stored: it costs nothing, and the cleanup's grace starts again
        if (images.refreshUpload(image.sha256()) == 0) {
            if (uploadedBy != null) {
                images.lockUploads(uploadedBy.getMostSignificantBits() ^ uploadedBy.getLeastSignificantBits());
                ImageQuota.require(images.bytesUploadedBy(uploadedBy), image.bytes().length);
            }
            images.insertUnlessStored(image.sha256(), image.contentType(), image.width(), image.height(),
                    image.bytes().length, image.bytes(), uploadedBy);
        }
        return images.findMetadataBySha256(image.sha256()).map(PostgresImageStorage::response)
                .orElseThrow(() -> new IllegalStateException("An image just stored is missing: " + image.sha256()));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ImageResponse> find(UUID id) {
        return images.findMetadataById(id).map(PostgresImageStorage::response);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ImageResponse> findAll(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return images.findMetadataByIdIn(ids).stream().map(PostgresImageStorage::response).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<EncodedImage> content(String sha256) {
        return images.findBySha256(sha256).map(asset -> new EncodedImage(asset.getBytes(), asset.getContentType(),
                asset.getWidth(), asset.getHeight(), asset.getSha256()));
    }

    @Override
    @Transactional
    public int deleteUnused(Duration grace) {
        return images.deleteUnused(grace.toSeconds());
    }

    private static ImageResponse response(ImageAssetRepository.Metadata image) {
        return new ImageResponse(image.id(), ImageResponse.urlOf(image.sha256()), image.contentType(),
                image.width(), image.height(), image.byteSize());
    }
}
