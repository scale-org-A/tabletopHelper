package com.tabletophelper.image;

import com.tabletophelper.image.dto.ImageResponse;
import com.tabletophelper.image.internal.ImageUploads;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Stored images as other modules see them (D246): a map checks its background exists and shows its address, and a
 * character or a campaign's monster stores its token image.
 */
@Service
@RequiredArgsConstructor
public class ImageService {

    private final ImageUploads uploads;

    public Optional<ImageResponse> find(UUID imageId) {
        return uploads.find(imageId);
    }

    /**
     * Stores a token image, a WebP or PNG of at most 256 px square the browser has cropped and shrunk, as uploaded; a 400
     * if it isn't one, and a 409 if it would take the user over their quota. Call it inside the transaction that saves
     * the reference to it, so the unused-image cleanup can't take it in between.
     */
    public ImageResponse storeTokenImage(byte[] bytes, UUID uploadedBy) {
        return uploads.uploadToken(bytes, uploadedBy);
    }

    /** The addresses of the stored images among these IDs, by ID, in one read; an ID with no image is left out. */
    public Map<UUID, String> urls(Collection<UUID> imageIds) {
        Set<UUID> ids = imageIds.stream().filter(Objects::nonNull).collect(Collectors.toSet());
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<UUID, String> urls = new HashMap<>();
        uploads.findAll(ids).forEach(image -> urls.put(image.id(), image.url()));
        return urls;
    }
}
