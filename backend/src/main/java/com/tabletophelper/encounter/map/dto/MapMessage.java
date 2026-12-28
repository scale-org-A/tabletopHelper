package com.tabletophelper.encounter.map.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.UUID;

/**
 * A message on a Battle Map topic (D246). Its {@code type} says which fields it carries:
 * <ul>
 *   <li>MAP: {@code map}, the whole map, replacing the client's copy</li>
 *   <li>TOKEN: {@code token}, a placed or moved token, and {@code moveId} if the move gave one</li>
 *   <li>TOKEN_REMOVED: {@code participantId}, a token gone from this view, and on the DM's map {@code version}, the
 *       map's count when it went</li>
 *   <li>DRAG: {@code participantId}, {@code x} and {@code y}, where the centre of a token being dragged is now,
 *       measured in cell sizes from the grid's offset (not a column and row: a Medium token on square (3, 4) is at
 *       (3.5, 4.5)); never saved</li>
 * </ul>
 * A topic's messages arrive in the order the changes were made, since each encounter publishes through one stripe.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record MapMessage(String type, BattleMapResponse map, MapTokenResponse token, UUID participantId, Long version,
                         Double x, Double y, UUID moveId) {

    public static final String MAP = "MAP";
    public static final String TOKEN = "TOKEN";
    public static final String TOKEN_REMOVED = "TOKEN_REMOVED";
    public static final String DRAG = "DRAG";

    public static MapMessage map(BattleMapResponse map) {
        return new MapMessage(MAP, map, null, null, null, null, null, null);
    }

    public static MapMessage token(MapTokenResponse token, UUID moveId) {
        return new MapMessage(TOKEN, null, token, null, null, null, null, moveId);
    }

    public static MapMessage removed(UUID participantId, Long version) {
        return new MapMessage(TOKEN_REMOVED, null, null, participantId, version, null, null, null);
    }

    public static MapMessage drag(UUID participantId, double x, double y) {
        return new MapMessage(DRAG, null, null, participantId, null, x, y, null);
    }
}
