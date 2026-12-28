package com.tabletophelper.encounter.map;

import com.tabletophelper.encounter.EncounterChanged;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/** Remembering for a moment who may drag a token and whether players see it (D246). */
class DragPermitsTest {

    private final AtomicLong now = new AtomicLong(1_000_000_000L);
    private final DragPermits permits = new DragPermits(now::get);
    private final UUID encounter = UUID.randomUUID();
    private final UUID otherEncounter = UUID.randomUUID();
    private final UUID user = UUID.randomUUID();
    private final UUID token = UUID.randomUUID();
    private final AtomicInteger checks = new AtomicInteger();

    private Supplier<Optional<Boolean>> check(Optional<Boolean> answer) {
        return () -> {
            checks.incrementAndGet();
            return answer;
        };
    }

    private Optional<Boolean> ask(UUID encounterId) {
        return permits.shownToPlayers(encounterId, user, token, check(Optional.of(true)));
    }

    @Test
    @DisplayName("An answer is remembered for two seconds, a refusal too, and asked again once they have passed")
    void remembersForTwoSeconds() {
        assertThat(ask(encounter)).contains(true);
        now.addAndGet(DragPermits.LIFETIME_NANOS - 1);
        assertThat(permits.shownToPlayers(encounter, user, token, check(Optional.of(false)))).contains(true);
        assertThat(checks).hasValue(1);

        now.addAndGet(1);
        assertThat(permits.shownToPlayers(encounter, user, token, check(Optional.empty()))).isEmpty();
        assertThat(checks).hasValue(2);
        assertThat(ask(encounter)).isEmpty();
        assertThat(checks).hasValue(2);
    }

    @Test
    @DisplayName("Each user's drag of each token is asked about apart")
    void eachUserAndTokenApart() {
        ask(encounter);
        permits.shownToPlayers(encounter, UUID.randomUUID(), token, check(Optional.of(true)));
        permits.shownToPlayers(encounter, user, UUID.randomUUID(), check(Optional.of(true)));

        assertThat(checks).hasValue(3);
    }

    @Test
    @DisplayName("A change to the encounter forgets its answers at once, and only its own")
    void encounterChangeForgets() {
        ask(encounter);
        ask(otherEncounter);

        permits.onEncounterChanged(new EncounterChanged(encounter));
        ask(encounter);
        ask(otherEncounter);

        assertThat(checks).hasValue(3);
    }

    @Test
    @DisplayName("A change to the encounter's map forgets its answers at once, and only its own")
    void mapChangeForgets() {
        ask(encounter);
        ask(otherEncounter);

        permits.onMapChanged(new MapChanged(encounter, UUID.randomUUID(), null));
        ask(encounter);
        ask(otherEncounter);

        assertThat(checks).hasValue(3);
    }
}
