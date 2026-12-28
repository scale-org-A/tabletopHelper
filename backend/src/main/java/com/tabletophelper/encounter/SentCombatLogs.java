package com.tabletophelper.encounter;

import com.tabletophelper.encounter.dto.CombatLogResponse;
import com.tabletophelper.encounter.dto.CombatLogUpdate;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * What each combat log destination was last sent, so a change sends only the entries added since (D246). A log whose
 * earlier entries changed is sent whole: an undo marks them undone, Legendary Resistance resolves one, revealing or
 * hiding a monster adds or removes its entries in the players' log, and a name players couldn't see is put back in
 * the text. So is a log this server hasn't sent since it started, or since a send to that destination failed.
 *
 * <p>An entry is remembered by its hash rather than kept, which costs four bytes an entry instead of the entry. That
 * relies on CombatLogResponse's hashCode covering every field, as Lombok's {@code @Data} makes it. A change to an
 * entry that keeps its hash would go unsent, which with 32-bit hashes of whole entries is too unlikely to guard
 * against. The memory is bounded: destinations least recently sent fall out, and their next change is sent whole.
 *
 * <p>Callers hold the encounter's publish stripe ({@link EncounterBroadcaster}), so one destination's updates are
 * worked out in the order they are sent. The map is synchronized as well because encounters on different stripes
 * share it.
 */
final class SentCombatLogs {

    /** Two destinations an encounter, so about 512 encounters' logs. */
    static final int REMEMBERED_DESTINATIONS = 1024;

    // In access order, so the destination dropped when full is the one least recently sent
    private final Map<String, int[]> sent = Collections.synchronizedMap(
            new LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, int[]> eldest) {
                    return size() > REMEMBERED_DESTINATIONS;
                }
            });

    /**
     * What the destination needs to catch up with {@code log}, remembered as sent: the entries after those last sent
     * when the log still begins with them, nothing when the log is unchanged, and the whole log otherwise.
     */
    Optional<CombatLogUpdate> updateFor(String destination, List<CombatLogResponse> log) {
        int[] now = hashes(log);
        int[] before = sent.put(destination, now);
        if (before == null || !startsWith(now, before)) {
            return Optional.of(CombatLogUpdate.whole(log));
        }
        if (before.length == now.length) {
            return Optional.empty();
        }
        return Optional.of(new CombatLogUpdate(before.length, log.subList(before.length, log.size())));
    }

    /** Forgets what the destination was sent, after a send that may not have arrived, so its next update is whole. */
    void forget(String destination) {
        sent.remove(destination);
    }

    private static boolean startsWith(int[] log, int[] prefix) {
        return prefix.length <= log.length && Arrays.equals(prefix, 0, prefix.length, log, 0, prefix.length);
    }

    private static int[] hashes(List<CombatLogResponse> log) {
        return log.stream().mapToInt(CombatLogResponse::hashCode).toArray();
    }
}
