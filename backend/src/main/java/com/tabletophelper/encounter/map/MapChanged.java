package com.tabletophelper.encounter.map;

import java.util.UUID;

/**
 * The encounter's Battle Map or one of its tokens changed (D246). {@link MapBroadcaster} sends each view of the map what
 * changed once the change commits.
 *
 * @param participantId whose token moved, was placed or was taken off, or null for a change to the map itself
 * @param moveId        the ID the client gave the move, echoed on its token's message so that client knows its own
 *                      move came back; null if none was given
 */
public record MapChanged(UUID encounterId, UUID participantId, UUID moveId) {
}
