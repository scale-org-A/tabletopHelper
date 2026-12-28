package com.tabletophelper.encounter.dto;

import java.util.List;

/**
 * What a combat log topic carries (D171, D246): the view's log entries from index {@code from} onward. A {@code from}
 * of 0 carries the whole log, which replaces the client's copy; any other appends to a copy that holds exactly
 * {@code from} entries, and a client holding a different number has missed a message and loads the log again. Sent
 * over the WebSocket only, so it is not in the OpenAPI spec and the frontend's type for it is written by hand.
 */
public record CombatLogUpdate(int from, List<CombatLogResponse> entries) {

    public static CombatLogUpdate whole(List<CombatLogResponse> log) {
        return new CombatLogUpdate(0, log);
    }
}
