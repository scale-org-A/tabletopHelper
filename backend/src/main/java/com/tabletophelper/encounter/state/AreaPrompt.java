package com.tabletophelper.encounter.state;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;
import java.util.UUID;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

/**
 * A DM-only prompt that a lasting area or a creature's aura has reached a creature on the Battle Map (D246 phase 5):
 * "Goblin started its turn in Spirit Guardians (Mira)". Nothing is applied until the DM answers: Apply runs the
 * existing rules (a Spell Effect's trigger, or the aura's save and damage), Dismiss drops it. Kept in
 * {@code encounters.area_prompts} (V46) with the encounter's turn, so a reload keeps it and undo puts it back.
 *
 * @param id          identifies the prompt, so an answer can name it
 * @param kind        what reached the creature: a Spell Effect's area, an aura, a death's burst or a touch's heat
 * @param moment      when: ENTER, START_OF_TURN or END_OF_TURN for an area or an aura acting on a creature's own turn,
 *                    SOURCE_TURN_START for an aura acting at the start of its creature's turn, DEATH, or HIT
 * @param creatureIds the creatures reached, one for every kind but DEATH, which lists each creature within range
 * @param sourceId    the caster whose Spell Effect it is, or the creature whose aura it is
 * @param effectId    the Spell Effect, for SPELL_AREA; null otherwise
 * @param name        the spell's or trait's name, as "Moonbeam" or "Stench"
 * @param uses        how many times at once, as Spike Growth's 2d4 for each 5 feet moved (PHB p.277); null for once
 * @param round       the round it was made in
 * @param text        what the trait says, for a prompt the DM applies by hand; null for a Spell Effect's
 * @param effect      what one click applies for an aura, death or touch; null when the trait can't be expressed, which
 *                    leaves a reminder
 */
public record AreaPrompt(
        @Schema(requiredMode = REQUIRED) UUID id,
        @Schema(requiredMode = REQUIRED) Kind kind,
        @Schema(requiredMode = REQUIRED) Moment moment,
        @Schema(requiredMode = REQUIRED) List<UUID> creatureIds,
        @Schema(requiredMode = REQUIRED) UUID sourceId,
        @JsonInclude(JsonInclude.Include.NON_NULL) UUID effectId,
        @Schema(requiredMode = REQUIRED) String name,
        @JsonInclude(JsonInclude.Include.NON_NULL) Integer uses,
        @Schema(requiredMode = REQUIRED) int round,
        @JsonInclude(JsonInclude.Include.NON_NULL) String text,
        @JsonInclude(JsonInclude.Include.NON_NULL) AuraEffect effect) {

    public AreaPrompt {
        creatureIds = creatureIds != null ? List.copyOf(creatureIds) : List.of();
    }

    /** What reached the creature. */
    public enum Kind {
        /** A lasting Spell Effect's area, applied through its trigger. */
        SPELL_AREA,
        /** A creature's aura, at the start of a turn. */
        AURA,
        /** A creature's burst as it dies, as a draconian's Death Throes. */
        DEATH,
        /** Heat that burns a creature touching or hitting it in melee, as an azer's Heated Body. */
        TOUCH
    }

    /** When it happened. */
    public enum Moment {
        ENTER, START_OF_TURN, END_OF_TURN, SOURCE_TURN_START, DEATH, HIT
    }

    /**
     * What an aura, a death's burst or a touch's heat does, which one click applies: a save, damage and conditions,
     * read from the creature's stat block (D246 phase 5).
     *
     * @param saveAbility        the save's ability (STR, DEX...), or null for none
     * @param saveDc             its DC, or null for none
     * @param halfOnSave         a success halves the damage
     * @param damageDice         the damage, as "3d6", or null for none
     * @param damageType         its type
     * @param conditions         the conditions a failure (or, with no save, the aura itself) gives
     * @param untilNextTurnStart the conditions last until the start of the creature's next turn, as a ghast's Stench's
     *                           poisoning (MM p.148); the same as {@code ends} START_OF_NEXT_TURN, kept for prompts
     *                           stored before {@code ends}
     * @param ends               the turn the conditions end with, as a mud mephit's restraint "until the end of the
     *                           creature's next turn" (MM p.216); null when another end below, or none, applies
     * @param durationRounds     how many rounds the conditions last, as a dust mephit's blinding "for 1 minute" (MM
     *                           p.215); null for no set time
     * @param repeatSave         the creature repeats the save at the end of each of its turns, a success ending the
     *                           conditions; null for no
     * @param endsOnDamage       the conditions end when the creature takes damage, as a chasme's Drone (MM p.57);
     *                           null for no
     * @param repeatSaveOnDamage the creature repeats the save each time it takes damage from the creature, as an autumn
     *                           eladrin's charm (MTF p.195); null for no
     *                           <p>
     *                           A condition is only ever given with one of these ends, or prone, which ends when the
     *                           creature stands; a trait whose conditions end otherwise is left a reminder (effect
     *                           null).
     */
    public record AuraEffect(String saveAbility, Integer saveDc, boolean halfOnSave, String damageDice,
                             String damageType, @Schema(requiredMode = REQUIRED) List<String> conditions,
                             boolean untilNextTurnStart,
                             @JsonInclude(JsonInclude.Include.NON_NULL) Ends ends,
                             @JsonInclude(JsonInclude.Include.NON_NULL) Integer durationRounds,
                             @JsonInclude(JsonInclude.Include.NON_NULL) Boolean repeatSave,
                             @JsonInclude(JsonInclude.Include.NON_NULL) Boolean endsOnDamage,
                             @JsonInclude(JsonInclude.Include.NON_NULL) Boolean repeatSaveOnDamage) {

        public AuraEffect {
            conditions = conditions != null ? List.copyOf(conditions) : List.of();
            // A prompt stored before ends was added still ends its conditions as it said
            if (ends == null && untilNextTurnStart) {
                ends = Ends.START_OF_NEXT_TURN;
            }
            untilNextTurnStart = ends == Ends.START_OF_NEXT_TURN;
        }

        /** An effect whose conditions end only as untilNextTurnStart says, or by hand. */
        public AuraEffect(String saveAbility, Integer saveDc, boolean halfOnSave, String damageDice, String damageType,
                          List<String> conditions, boolean untilNextTurnStart) {
            this(saveAbility, saveDc, halfOnSave, damageDice, damageType, conditions, untilNextTurnStart, null, null,
                    null, null, null);
        }

        /** Whether it does anything one click can apply. */
        public boolean applies() {
            return damageDice != null || !conditions.isEmpty();
        }

        /** The turn an aura's conditions end with. */
        public enum Ends {
            /** The start of the creature's next turn, as a ghast's Stench (MM p.148). */
            START_OF_NEXT_TURN,
            /** The end of the creature's next turn, as a mud mephit's Death Burst (MM p.216). */
            END_OF_NEXT_TURN,
            /** The end of the creature's current turn, as a corpse flower's Stench of Death (MTF p.127). */
            END_OF_THIS_TURN,
            /** The end of the aura's creature's next turn, as an Alyxian aboleth's Mucous Cloud (CRCotN). */
            END_OF_SOURCE_NEXT_TURN
        }
    }

    /**
     * A creature reached by a Spell Effect's area on a turn, so an area that acts "the first time on a turn" (Moonbeam,
     * PHB p.261) prompts once for it.
     *
     * @param effectId   the Spell Effect, or for an aura its creature
     * @param creatureId the creature reached
     * @param turn       the turn, as {@code EncounterTurns.stamp} names it
     */
    public record Mark(@Schema(requiredMode = REQUIRED) UUID effectId, @Schema(requiredMode = REQUIRED) UUID creatureId,
                       @Schema(requiredMode = REQUIRED) String turn) {
    }

    /**
     * The encounter's prompts waiting for the DM, oldest first, and the creatures already reached this turn.
     */
    public record State(@Schema(requiredMode = REQUIRED) List<AreaPrompt> prompts,
                        @Schema(requiredMode = REQUIRED) List<Mark> marks) {

        public static final State EMPTY = new State(List.of(), List.of());

        public State {
            prompts = prompts != null ? List.copyOf(prompts) : List.of();
            marks = marks != null ? List.copyOf(marks) : List.of();
        }

        /** The state of an encounter, none when it has none stored. */
        public static State of(State stored) {
            return stored != null ? stored : EMPTY;
        }

        /**
         * This state with a command's changes taken back (undo, D246 phase 5): the prompts and marks the command added
         * (in after, not in before) go, and those it removed (in before, not in after) come back. Whatever changed
         * outside the command since, a token move's prompt or a dismissal, stays as it is now.
         */
        public State undoing(State before, State after) {
            java.util.Set<UUID> beforeIds = new java.util.HashSet<>();
            before.prompts().forEach(prompt -> beforeIds.add(prompt.id()));
            java.util.Set<UUID> afterIds = new java.util.HashSet<>();
            after.prompts().forEach(prompt -> afterIds.add(prompt.id()));
            java.util.Set<UUID> nowIds = new java.util.HashSet<>();
            prompts.forEach(prompt -> nowIds.add(prompt.id()));
            List<AreaPrompt> restored = new java.util.ArrayList<>(before.prompts().stream()
                    .filter(prompt -> !afterIds.contains(prompt.id()) && !nowIds.contains(prompt.id())).toList());
            prompts.stream().filter(prompt -> beforeIds.contains(prompt.id()) || !afterIds.contains(prompt.id()))
                    .forEach(restored::add);
            List<Mark> restoredMarks = new java.util.ArrayList<>(marks.stream()
                    .filter(mark -> before.marks().contains(mark) || !after.marks().contains(mark)).toList());
            before.marks().stream().filter(mark -> !after.marks().contains(mark) && !restoredMarks.contains(mark))
                    .forEach(restoredMarks::add);
            return new State(restored, restoredMarks);
        }
    }
}
