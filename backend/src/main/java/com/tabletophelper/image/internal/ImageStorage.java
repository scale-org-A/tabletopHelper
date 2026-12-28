package com.tabletophelper.image.internal;

import com.tabletophelper.image.dto.ImageResponse;

import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Where images are kept (D246). Postgres for now, until hosting is chosen (D154); an object store can take its place
 * without the rest of the app changing: images are served at their content's hash and found by ID or hash.
 */
interface ImageStorage {

    /**
     * Stores the image, or finds the one already stored with the same bytes and counts this as a new upload of it. A
     * new image that would take {@code uploadedBy} over their quota is refused ({@link ImageQuota}).
     */
    ImageResponse store(EncodedImage image, UUID uploadedBy);

    Optional<ImageResponse> find(UUID id);

    /** The stored images among these IDs, in one read; an ID with no image is left out. */
    List<ImageResponse> findAll(Collection<UUID> ids);

    /** The stored bytes and their type, for serving. */
    Optional<EncodedImage> content(String sha256);

    /** Deletes the images no map uses that were last uploaded longer ago than {@code grace}; returns how many. */
    int deleteUnused(Duration grace);
}
