package com.tabletophelper.encounter.map;

import java.util.UUID;

/**
 * The DM set, replaced or removed a monster's picture in a campaign (D246). {@link MapBroadcaster} sends the tokens of
 * that monster again on the maps of the campaign's unfinished encounters once the change commits.
 */
public record MonsterImageChanged(UUID campaignId, UUID monsterId) {
}
