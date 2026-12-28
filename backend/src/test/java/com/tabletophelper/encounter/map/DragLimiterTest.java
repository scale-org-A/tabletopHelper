package com.tabletophelper.encounter.map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

class DragLimiterTest {

    private final AtomicLong now = new AtomicLong(1_000_000_000L);
    private final DragLimiter limiter = new DragLimiter(now::get);
    private final UUID user = UUID.randomUUID();
    private final UUID token = UUID.randomUUID();

    @Test
    @DisplayName("Lets one preview of a user's token through each fifteenth of a second, and each token apart")
    void fifteenASecond() {
        assertThat(limiter.allow(user, token)).isTrue();
        now.addAndGet(DragLimiter.MIN_GAP_NANOS - 1);
        assertThat(limiter.allow(user, token)).isFalse();
        assertThat(limiter.allow(user, UUID.randomUUID())).isTrue();
        assertThat(limiter.allow(UUID.randomUUID(), token)).isTrue();
        now.addAndGet(1);
        assertThat(limiter.allow(user, token)).isTrue();
    }

    @Test
    @DisplayName("A token's previews sent every 10 ms get through every 50 ms: 20 in a second")
    void fiftyMillisecondsApart() {
        int allowed = 0;
        for (int i = 0; i < 100; i++) {
            if (limiter.allow(user, token)) {
                allowed++;
            }
            now.addAndGet(10_000_000L);
        }

        assertThat(allowed).isEqualTo(20);
    }

    @Test
    @DisplayName("A user's previews get through at most 45 a second whatever tokens they name; other users aren't "
            + "held back, and the next second lets 45 more through")
    void mostPerUserPerSecond() {
        for (int i = 0; i < DragLimiter.MOST_PER_USER_PER_SECOND; i++) {
            assertThat(limiter.allow(user, UUID.randomUUID())).as("preview %d", i).isTrue();
        }

        assertThat(limiter.allow(user, UUID.randomUUID())).isFalse();
        assertThat(limiter.allow(UUID.randomUUID(), token)).isTrue();
        now.addAndGet(999_999_999L);
        assertThat(limiter.allow(user, UUID.randomUUID())).isFalse();
        now.addAndGet(1);
        for (int i = 0; i < DragLimiter.MOST_PER_USER_PER_SECOND; i++) {
            assertThat(limiter.allow(user, UUID.randomUUID())).as("preview %d of the next second", i).isTrue();
        }
        assertThat(limiter.allow(user, UUID.randomUUID())).isFalse();
    }

    @Test
    @DisplayName("A preview's position must be finite and near the map")
    void positionsNearTheMap() {
        assertThat(DragLimiter.onTheMap(3.5, -0.5)).isTrue();
        assertThat(DragLimiter.onTheMap(Double.NaN, 1)).isFalse();
        assertThat(DragLimiter.onTheMap(1, Double.POSITIVE_INFINITY)).isFalse();
        assertThat(DragLimiter.onTheMap(1, 1000)).isFalse();
    }
}
