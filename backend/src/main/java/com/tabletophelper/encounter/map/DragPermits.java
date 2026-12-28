package com.tabletophelper.encounter.map;

import com.tabletophelper.encounter.EncounterChanged;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Remembers for a moment whether a user may drag a token and whether players see it (D246), so a drag's 15 previews a
 * second don't each load the encounter. What is remembered for an encounter is forgotten as soon as it or its map
 * changes, since hiding a creature must stop its previews reaching players at once (D245), and otherwise after
 * {@link #LIFETIME_NANOS}. The memory is bounded: past {@link #REMEMBERED} encounters it starts again.
 */
@Component
public class DragPermits {

    static final long LIFETIME_NANOS = 2_000_000_000L;
    static final int REMEMBERED = 1024;

    private record Permit(Optional<Boolean> shownToPlayers, long until) {
    }

    private final Map<UUID, Map<String, Permit>> byEncounter = new ConcurrentHashMap<>();
    private final LongSupplier clock;

    public DragPermits() {
        this(System::nanoTime);
    }

    DragPermits(LongSupplier clock) {
        this.clock = clock;
    }

    /** The remembered answer for this user's drag of the token, or {@code check}'s, remembered. */
    Optional<Boolean> shownToPlayers(UUID encounterId, UUID userId, UUID participantId,
                                     Supplier<Optional<Boolean>> check) {
        if (byEncounter.size() > REMEMBERED) {
            byEncounter.clear();
        }
        long now = clock.getAsLong();
        String key = userId + ":" + participantId;
        Map<String, Permit> permits = byEncounter.computeIfAbsent(encounterId, id -> new ConcurrentHashMap<>());
        Permit permit = permits.get(key);
        if (permit != null && now - permit.until() < 0) {
            return permit.shownToPlayers();
        }
        Optional<Boolean> answer = check.get();
        permits.put(key, new Permit(answer, now + LIFETIME_NANOS));
        return answer;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onEncounterChanged(EncounterChanged event) {
        byEncounter.remove(event.encounterId());
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onMapChanged(MapChanged event) {
        byEncounter.remove(event.encounterId());
    }
}
