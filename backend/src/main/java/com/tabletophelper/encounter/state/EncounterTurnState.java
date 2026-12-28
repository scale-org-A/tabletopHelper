package com.tabletophelper.encounter.state;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.tabletophelper.encounter.Encounter;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * The encounter's turn as a command found it, which undo puts back (M14): the round, whose turn it was (D163) and
 * the monsters fighting in their lair.
 *
 * @param roundNumber              the round
 * @param currentTurnParticipantId whose turn it was; null on the Lair's turn
 * @param lairTurn                 it was the Lair's turn
 * @param monstersInLair           the monster participants fighting in their lair
 * @param areaPrompts              the DM's area and aura prompts and the creatures reached this turn (D246 phase 5,
 *                                 V46); null in a snapshot taken before, which leaves them as they are
 * @param areaPromptsAfter         the prompts as the command left them, so undo takes back only what the command did
 *                                 to them: a prompt a token move added later, or one the DM dismissed since, isn't
 *                                 the command's (D246 phase 5); null in an older snapshot, which puts areaPrompts back
 *                                 whole
 */
public record EncounterTurnState(Integer roundNumber, UUID currentTurnParticipantId, Boolean lairTurn,
                                 List<UUID> monstersInLair,
                                 @JsonInclude(JsonInclude.Include.NON_NULL) AreaPrompt.State areaPrompts,
                                 @JsonInclude(JsonInclude.Include.NON_NULL) AreaPrompt.State areaPromptsAfter) {

    /** A turn as snapshots recorded it before the prompts were merged on undo. */
    public EncounterTurnState(Integer roundNumber, UUID currentTurnParticipantId, Boolean lairTurn,
                              List<UUID> monstersInLair, AreaPrompt.State areaPrompts) {
        this(roundNumber, currentTurnParticipantId, lairTurn, monstersInLair, areaPrompts, null);
    }

    /** The same turn, with the prompts as the command left them. */
    public EncounterTurnState withAreaPromptsAfter(AreaPrompt.State after) {
        return new EncounterTurnState(roundNumber, currentTurnParticipantId, lairTurn, monstersInLair, areaPrompts,
                after);
    }

    /** A turn as snapshots recorded it before V46, without the area prompts. */
    public EncounterTurnState(Integer roundNumber, UUID currentTurnParticipantId, Boolean lairTurn,
                              List<UUID> monstersInLair) {
        this(roundNumber, currentTurnParticipantId, lairTurn, monstersInLair, null);
    }

    /** The encounter's turn now; no lair list reads as an empty one. */
    public static EncounterTurnState of(Encounter encounter) {
        return new EncounterTurnState(encounter.getRoundNumber(), encounter.getCurrentTurnParticipantId(),
                Boolean.TRUE.equals(encounter.getLairTurn()),
                encounter.getMonstersInLair() != null ? new ArrayList<>(encounter.getMonstersInLair()) : new ArrayList<>(),
                AreaPrompt.State.of(encounter.getAreaPrompts()));
    }

    /** Puts the turn back on the encounter. */
    public void restore(Encounter encounter) {
        encounter.setRoundNumber(roundNumber);
        encounter.setCurrentTurnParticipantId(currentTurnParticipantId);
        encounter.setLairTurn(Boolean.TRUE.equals(lairTurn));
        encounter.setMonstersInLair(monstersInLair != null ? new ArrayList<>(monstersInLair) : null);
        if (areaPrompts != null) {
            encounter.setAreaPrompts(areaPromptsAfter != null
                    ? AreaPrompt.State.of(encounter.getAreaPrompts()).undoing(areaPrompts, areaPromptsAfter)
                    : areaPrompts);
        }
    }
}
