package com.tabletophelper.encounter.map;

import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Keeps a client from flooding the map's subscribers with drag previews (D246). Clients send at most 15 a second; the
 * server lets one token's previews through 50 ms apart, so network jitter doesn't drop the ones a client spaced 67 ms
 * apart, and a user's previews through at most {@link #MOST_PER_USER_PER_SECOND} a second whatever tokens they name.
 * The memory is bounded: past {@link #REMEMBERED} keys it starts again, letting at most one extra preview through for
 * each.
 */
@Component
public class DragLimiter {

    static final long MIN_GAP_NANOS = 50_000_000L;
    static final int MOST_PER_USER_PER_SECOND = 45;
    static final int REMEMBERED = 4096;
    /** A drag preview's position may run past the map's 200 cells a little as the token is dragged off its edge. */
    static final double FURTHEST = 250;
    private static final long SECOND_NANOS = 1_000_000_000L;

    // When each user's token last let a preview through
    private final Map<String, Long> lastAllowed = new ConcurrentHashMap<>();
    // Each user's current second: when it began and how many previews it let through
    private final Map<UUID, long[]> perUser = new ConcurrentHashMap<>();
    private final LongSupplier clock;

    public DragLimiter() {
        this(System::nanoTime);
    }

    DragLimiter(LongSupplier clock) {
        this.clock = clock;
    }

    /** Whether this preview of the user's drag of the token goes out. */
    public boolean allow(UUID userId, UUID participantId) {
        if (lastAllowed.size() > REMEMBERED) {
            lastAllowed.clear();
        }
        if (perUser.size() > REMEMBERED) {
            perUser.clear();
        }
        long now = clock.getAsLong();
        boolean[] allowed = {false};
        perUser.compute(userId, (user, window) -> {
            long[] current = window == null || now - window[0] >= SECOND_NANOS ? new long[] {now, 0} : window;
            if (current[1] < MOST_PER_USER_PER_SECOND) {
                lastAllowed.compute(userId + ":" + participantId, (key, last) -> {
                    if (last == null || now - last >= MIN_GAP_NANOS) {
                        allowed[0] = true;
                        return now;
                    }
                    return last;
                });
                if (allowed[0]) {
                    current[1]++;
                }
            }
            return current;
        });
        return allowed[0];
    }

    /** Whether a preview's position is a finite one near the map. */
    static boolean onTheMap(double x, double y) {
        return Double.isFinite(x) && Double.isFinite(y) && Math.abs(x) <= FURTHEST && Math.abs(y) <= FURTHEST;
    }
}
