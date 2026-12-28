package com.tabletophelper.encounter.map;

import com.tabletophelper.encounter.map.dto.BattleMapResponse;
import com.tabletophelper.encounter.map.dto.MapMessage;
import com.tabletophelper.encounter.map.dto.MapTokenResponse;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * What each Battle Map destination was last sent, so a change sends only the tokens it moved, placed or took away
 * (D246). The whole map goes when its grid or background changed, when many tokens changed at once, and to a
 * destination this server hasn't sent to since it started or since a send to it failed. A change of who players may
 * see, as hiding or revealing a creature, reaches the players' map as its token going or coming, and a change that
 * moves no token sends nothing.
 *
 * <p>Callers hold the encounter's publish stripe, so one destination's messages are worked out in the order they are
 * sent. The memory is bounded as {@code SentCombatLogs}' is: destinations least recently sent fall out.
 */
final class SentMaps {

    /** Each encounter's map has two destinations, the DM's and the players', so this covers 512 live encounters. */
    static final int REMEMBERED_DESTINATIONS = 1024;

    /** More token changes than this at once go as the whole map. */
    static final int MOST_TOKEN_MESSAGES = 16;

    private final Map<String, Sent> sent = Collections.synchronizedMap(
            new LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Sent> eldest) {
                    return size() > REMEMBERED_DESTINATIONS;
                }
            });

    /**
     * The messages that bring the destination up to {@code map}, remembered as sent; none when nothing it shows changed.
     * {@code moveId} goes on the message about {@code participantId}'s token.
     */
    List<MapMessage> messagesFor(String destination, BattleMapResponse map, UUID participantId, UUID moveId) {
        Sent now = Sent.of(map);
        Sent before = sent.put(destination, now);
        if (before == null || !before.settings().equals(now.settings())) {
            return List.of(MapMessage.map(map));
        }
        List<MapMessage> messages = new ArrayList<>();
        for (MapTokenResponse token : map.tokens()) {
            if (!token.equals(before.tokens().get(token.participantId()))) {
                messages.add(MapMessage.token(token, token.participantId().equals(participantId) ? moveId : null));
            }
        }
        before.tokens().keySet().stream()
                .filter(id -> !now.tokens().containsKey(id))
                .sorted()
                .forEach(id -> messages.add(MapMessage.removed(id, map.version())));
        return messages.size() > MOST_TOKEN_MESSAGES ? List.of(MapMessage.map(map)) : messages;
    }

    /** Forgets what the destination was sent, after a send that may not have arrived, so it next gets the whole map. */
    void forget(String destination) {
        sent.remove(destination);
    }

    // The map without its version and tokens, and each token as sent, by participant. A token is sent again when
    // anything the view shows of it changed: on the players' map, which has no versions, only its place or size
    private record Sent(BattleMapResponse settings, Map<UUID, MapTokenResponse> tokens) {

        static Sent of(BattleMapResponse map) {
            Map<UUID, MapTokenResponse> byParticipant = new HashMap<>();
            map.tokens().forEach(token -> byParticipant.put(token.participantId(), token));
            BattleMapResponse settings = new BattleMapResponse(map.encounterId(), map.gridType(), map.widthCells(),
                    map.heightCells(), map.diagonalRule(), map.coverageRule(), map.background(), map.cellSizePx(),
                    map.offsetXPx(), map.offsetYPx(), null, List.of());
            return new Sent(settings, byParticipant);
        }
    }
}
