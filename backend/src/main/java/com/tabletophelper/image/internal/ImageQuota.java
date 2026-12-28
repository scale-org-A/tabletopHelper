package com.tabletophelper.image.internal;

import com.tabletophelper.shared.ConflictException;

/**
 * How much image storage each user may take (D154, D246): the images they uploaded, map backgrounds and token images,
 * in use or not, may total at most {@link #MAX_BYTES_PER_USER} as stored (after shrinking). An upload that would take
 * them over is refused before it is stored, with a 409. An upload of an image already stored, by anyone, costs nothing, so it is always allowed. Images no
 * map or character uses are deleted a day after their upload ({@link UnusedImageCleanup}), which gives the room back.
 */
final class ImageQuota {

    /** 200 MB: about forty large painted battle maps after shrinking. */
    static final long MAX_BYTES_PER_USER = 200L * 1024 * 1024;

    static final String OVER_QUOTA = "You've used your " + MAX_BYTES_PER_USER / (1024 * 1024)
            + " MB of uploaded images. Remove a map's background or a token image, or wait for unused images to be"
            + " cleared, then try again.";

    private ImageQuota() {
    }

    /** Whether a user whose images take {@code usedBytes} may store {@code newBytes} more. */
    static boolean allows(long usedBytes, long newBytes) {
        return usedBytes + newBytes <= MAX_BYTES_PER_USER;
    }

    /** Refuses with a 409 an upload that would take the user over the quota. */
    static void require(long usedBytes, long newBytes) {
        if (!allows(usedBytes, newBytes)) {
            throw new ConflictException(OVER_QUOTA);
        }
    }
}
