package com.tabletophelper.image.internal;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Deletes the images nothing uses once a day (D154, D246): no Battle Map's or saved map's background, no character's
 * token image and no campaign's monster image. So a user's quota ({@link ImageQuota}) comes back as they change or
 * remove backgrounds and token images. An image is kept for {@link #GRACE} after its upload, or after the last upload
 * of the same content, so one just uploaded has time to be saved into a map. The deletion is one statement, and an image a
 * map is taking at the same moment is either skipped or makes that map's change a 409 to be tried again; it never
 * leaves a map without its image.
 *
 * <p>It runs at {@code app.images.cleanup-cron}, at 04:30 server time by default, when scheduling is on
 * ({@code config/SchedulingConfig}); tests turn scheduling off and call {@link #run()}.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class UnusedImageCleanup {

    /** How long an image no map uses is kept after its upload. */
    public static final Duration GRACE = Duration.ofHours(24);

    private final ImageStorage storage;

    @Scheduled(cron = "${app.images.cleanup-cron:0 30 4 * * *}")
    void scheduled() {
        try {
            run();
        } catch (DataAccessException e) {
            // Nothing was deleted, as the deletion is one statement; the next run tries again
            log.warn("Could not delete unused images; the next run will try again", e);
        }
    }

    /** Deletes the unused images past their grace now, and returns how many. */
    public int run() {
        int deleted = storage.deleteUnused(GRACE);
        if (deleted > 0) {
            log.info("Deleted {} unused image(s)", deleted);
        }
        return deleted;
    }
}
