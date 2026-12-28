package com.tabletophelper.encounter.map;

import com.tabletophelper.encounter.EncounterParticipant;
import com.tabletophelper.encounter.internal.EncounterTurns;
import com.tabletophelper.encounter.map.dto.BattleMapResponse;
import com.tabletophelper.encounter.map.dto.MapTokenResponse;
import com.tabletophelper.image.dto.ImageResponse;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/** What each view of a Battle Map shows (D246). */
final class MapViews {

    private MapViews() {
    }

    /**
     * Whether a participant's token shows: never a dismissed creature's, which has left the fight (D182), and to players
     * never a hidden one's (D245). A null flag counts as visible, as everywhere else.
     */
    static boolean shown(EncounterParticipant participant, boolean toPlayers) {
        if (EncounterTurns.dismissed(participant)) {
            return false;
        }
        return !toPlayers || !Boolean.FALSE.equals(participant.getIsVisibleToPlayers());
    }

    /**
     * The map with the tokens the view shows, in a stable order, each with its look; a token whose participant has gone
     * isn't shown. The players' view carries no version counts, whose gaps would show changes to hidden tokens (D245);
     * a hidden token, and so its look, never reaches it.
     */
    static BattleMapResponse view(BattleMap map, ImageResponse background, List<MapToken> placed,
                                  Map<UUID, EncounterParticipant> participants,
                                  Function<EncounterParticipant, MapTokenResponse.Look> looks, boolean forPlayers) {
        List<MapTokenResponse> shownTokens = placed.stream()
                .filter(token -> {
                    EncounterParticipant participant = participants.get(token.getParticipantId());
                    return participant != null && shown(participant, forPlayers);
                })
                .sorted(Comparator.comparing(MapToken::getParticipantId))
                .map(token -> MapTokenResponse.of(token, looks.apply(participants.get(token.getParticipantId()))))
                .map(token -> forPlayers ? token.withoutVersion() : token)
                .toList();
        return new BattleMapResponse(map.getEncounterId(), map.getGridType(), map.getWidthCells(),
                map.getHeightCells(), map.getDiagonalRule(), map.getCoverageRule(), background, map.getCellSizePx(),
                map.getOffsetXPx(), map.getOffsetYPx(), forPlayers ? null : map.getVersion(), shownTokens);
    }
}
