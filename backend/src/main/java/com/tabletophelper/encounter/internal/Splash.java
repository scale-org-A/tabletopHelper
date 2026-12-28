package com.tabletophelper.encounter.internal;

import com.tabletophelper.encounter.Encounter;
import com.tabletophelper.encounter.EncounterParticipant;
import com.tabletophelper.rules.combat.LifeState;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * The creatures a spell's burst reaches round the creature it struck, read from the Battle Map (D246, phase 5), for the
 * spells whose words reach "each creature within" a distance of their target, with no choice: Ice Knife's 5 feet (XGE
 * p.157), Hail of Thorns' 5 (PHB p.249) and Lightning Arrow's 10 (PHB p.255). The words leave no one out, so the caster
 * and its allies are in it too when they stand that near. Distance is creature to creature, nearest cells, under the
 * map's Diagonal Rule. Without a board, or with the struck creature off it, the map says nothing and the creatures the
 * caster picked stand alone (D199, D200).
 */
final class Splash {

    private Splash() {
    }

    /**
     * Every creature in the encounter on the map within the distance of the origin, the origin itself left out, in the
     * encounter's order: alive, not dismissed and not banished. Empty without a board or with the origin off it.
     */
    static List<EncounterParticipant> around(MapPositions.Board board, Encounter encounter,
                                             EncounterParticipant origin, int feet) {
        if (board == null || origin == null || encounter == null || encounter.getParticipants() == null
                || !board.isPlaced(origin.getId())) {
            return List.of();
        }
        List<EncounterParticipant> near = new ArrayList<>();
        for (EncounterParticipant creature : encounter.getParticipants()) {
            if (creature != null && !creature.getId().equals(origin.getId())
                    && creature.getLifeState() != LifeState.DEAD && !EncounterTurns.dismissed(creature)
                    && !CombatAccess.banished(creature) && board.within(origin.getId(), creature.getId(), feet)) {
                near.add(creature);
            }
        }
        return near;
    }

    /**
     * The creatures a splash reaches: those the map puts within the distance of each origin, then the ones the caster
     * picked, as the map can't measure a creature off it and the DM's pick stands as an override (D246), each once, in
     * that order.
     */
    static List<EncounterParticipant> withPicked(MapPositions.Board board, Encounter encounter,
                                                 List<EncounterParticipant> origins, int feet,
                                                 List<EncounterParticipant> picked) {
        Map<UUID, EncounterParticipant> reached = new LinkedHashMap<>();
        for (EncounterParticipant origin : origins) {
            around(board, encounter, origin, feet).forEach(creature -> reached.putIfAbsent(creature.getId(), creature));
        }
        picked.stream().filter(Objects::nonNull).forEach(creature -> reached.putIfAbsent(creature.getId(), creature));
        return List.copyOf(reached.values());
    }
}
