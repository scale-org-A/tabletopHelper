package com.tabletophelper.image.internal;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

interface ImageAssetRepository extends JpaRepository<ImageAsset, UUID> {

    /** An image's details without its bytes. */
    record Metadata(UUID id, String sha256, String contentType, int width, int height, int byteSize) {
    }

    @Query("""
            SELECT new com.tabletophelper.image.internal.ImageAssetRepository$Metadata(
                i.id, i.sha256, i.contentType, i.width, i.height, i.byteSize)
            FROM ImageAsset i WHERE i.id = :id""")
    Optional<Metadata> findMetadataById(@Param("id") UUID id);

    @Query("""
            SELECT new com.tabletophelper.image.internal.ImageAssetRepository$Metadata(
                i.id, i.sha256, i.contentType, i.width, i.height, i.byteSize)
            FROM ImageAsset i WHERE i.id IN :ids""")
    List<Metadata> findMetadataByIdIn(@Param("ids") Collection<UUID> ids);

    @Query("""
            SELECT new com.tabletophelper.image.internal.ImageAssetRepository$Metadata(
                i.id, i.sha256, i.contentType, i.width, i.height, i.byteSize)
            FROM ImageAsset i WHERE i.sha256 = :sha256""")
    Optional<Metadata> findMetadataBySha256(@Param("sha256") String sha256);

    Optional<ImageAsset> findBySha256(String sha256);

    /**
     * Stores the image unless one with the same content is already stored. Two uploads of the same image at once both
     * succeed: the second inserts nothing, where a plain save would fail on the unique hash.
     */
    @Modifying
    @Query(value = """
            INSERT INTO image_assets (sha256, content_type, width, height, byte_size, bytes, uploaded_by)
            VALUES (:sha256, :contentType, :width, :height, :byteSize, :bytes, :uploadedBy)
            ON CONFLICT (sha256) DO NOTHING""", nativeQuery = true)
    void insertUnlessStored(@Param("sha256") String sha256, @Param("contentType") String contentType,
                            @Param("width") int width, @Param("height") int height,
                            @Param("byteSize") int byteSize, @Param("bytes") byte[] bytes,
                            @Param("uploadedBy") UUID uploadedBy);

    /**
     * Counts an upload of an image already stored as a new upload of it, so the cleanup's day of grace starts again
     * ({@link UnusedImageCleanup}); 0 when no image has that content. The row's lock also makes a cleanup that is
     * deleting it finish first, after which this finds nothing and the image is stored again.
     */
    @Modifying
    @Query(value = "UPDATE image_assets SET created_at = now() WHERE sha256 = :sha256", nativeQuery = true)
    int refreshUpload(@Param("sha256") String sha256);

    /** The bytes the user's stored images take, which the quota counts ({@link ImageQuota}). */
    @Query("SELECT COALESCE(SUM(i.byteSize), 0) FROM ImageAsset i WHERE i.uploadedBy = :userId")
    long bytesUploadedBy(@Param("userId") UUID userId);

    /**
     * Holds a lock on the user's uploads until the transaction ends, so two of their uploads at once are checked
     * against the quota one after the other and can't both pass it. The key is the user's ID folded to 64 bits; two
     * users who share one only wait for each other.
     */
    @Query(value = "SELECT 1 FROM pg_advisory_xact_lock(:key)", nativeQuery = true)
    Integer lockUploads(@Param("key") long key);

    /**
     * Deletes the images no Battle Map or saved map has as its background, no character as its token image and no
     * campaign as a monster's image that were uploaded more than {@code graceSeconds} ago, and returns how many. An image
     * a change is taking at that moment is skipped, as that change holds its row (SKIP LOCKED), and a map's or saved
     * map's change that takes one this is deleting waits for it and then fails on the foreign key, which it answers with
     * a 409 (D246). A character's or monster's token image is stored in the same transaction that takes it, which counts
     * as a fresh upload, so this never deletes it first.
     */
    @Modifying
    @Query(value = """
            DELETE FROM image_assets WHERE id IN (
                SELECT i.id FROM image_assets i
                WHERE i.created_at < now() - make_interval(secs => CAST(:graceSeconds AS double precision))
                  AND NOT EXISTS (SELECT 1 FROM battle_maps m WHERE m.background_image_id = i.id)
                  AND NOT EXISTS (SELECT 1 FROM player_characters c WHERE c.token_image_id = i.id)
                  AND NOT EXISTS (SELECT 1 FROM monster_images mi WHERE mi.image_id = i.id)
                  AND NOT EXISTS (SELECT 1 FROM saved_maps s WHERE s.background_image_id = i.id)
                FOR UPDATE SKIP LOCKED)""", nativeQuery = true)
    int deleteUnused(@Param("graceSeconds") long graceSeconds);
}
