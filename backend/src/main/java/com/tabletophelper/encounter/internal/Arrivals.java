package com.tabletophelper.encounter.internal;

import com.tabletophelper.encounter.CombatActionType;
import com.tabletophelper.encounter.Encounter;
import com.tabletophelper.encounter.EncounterParticipant;
import com.tabletophelper.encounter.EncounterParticipantRepository;
import com.tabletophelper.rules.Rng;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;

/**
 * Creatures the DM adds once the fight is under way, from the bestiary or the Battle Map's side panel (D246). Each
 * rolls initiative as it arrives, a d20 and its initiative modifier, and takes its place in the order by it, as a
 * summoned creature does (D182); whose turn it is doesn't change. Each is saved at once, so the command recording the
 * addition lists it as created and undo takes it away again, and the log says it arrived.
 */
@Component
@RequiredArgsConstructor
public class Arrivals {

    private final EncounterParticipantRepository participantRepository;
    private final CombatLogWriter combatLog;
    private final Rng rng;

    /** Rolls the creatures' initiative, adds them to the encounter's order after those already in it, and logs it. */
    public void arrive(Encounter encounter, List<EncounterParticipant> creatures) {
        int sortOrder = encounter.getParticipants().stream()
                .filter(p -> !creatures.contains(p))
                .map(EncounterParticipant::getSortOrder).filter(Objects::nonNull)
                .mapToInt(Integer::intValue).max().orElse(-1) + 1;
        for (EncounterParticipant creature : creatures) {
            int modifier = creature.getInitiativeModifier() != null ? creature.getInitiativeModifier() : 0;
            int roll = rng.roll(20);
            creature.setInitiative(roll + modifier);
            creature.setSortOrder(sortOrder++);
            EncounterParticipant saved = participantRepository.save(creature);
            combatLog.write(encounter, CombatActionType.SUMMON, saved.getDisplayName() + " joins the fight (initiative "
                    + saved.getInitiative() + ": rolled " + roll + (modifier >= 0 ? " + " : " - ")
                    + Math.abs(modifier) + ")", saved, null);
        }
    }
}
