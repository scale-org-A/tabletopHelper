package com.tabletophelper.encounter.internal;

import com.tabletophelper.encounter.CombatActionType;
import com.tabletophelper.encounter.Encounter;
import com.tabletophelper.encounter.EncounterCommands;
import com.tabletophelper.encounter.EncounterParticipant;
import com.tabletophelper.encounter.EncounterRepository;
import com.tabletophelper.encounter.EncounterService;
import com.tabletophelper.encounter.dto.AreaPromptRequest;
import com.tabletophelper.encounter.dto.EncounterResponse;
import com.tabletophelper.encounter.dto.SpellEffectAreaRequest;
import com.tabletophelper.encounter.state.AreaPrompt;
import com.tabletophelper.encounter.state.LastingArea;
import com.tabletophelper.encounter.state.SpellEffectEntry;
import com.tabletophelper.rules.Ability;
import com.tabletophelper.rules.Dice;
import com.tabletophelper.rules.combat.Effect;
import com.tabletophelper.rules.combat.LifeState;
import com.tabletophelper.rules.combat.Resolver;
import com.tabletophelper.shared.ConflictException;
import com.tabletophelper.shared.ForbiddenException;
import com.tabletophelper.shared.NotFoundException;
import com.tabletophelper.shared.ValidationException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * The DM's answers to the Battle Map's prompts, and changes to a lasting area (D246 phase 5).
 * <ul>
 *     <li>A Spell Effect's prompt is applied through its trigger ({@code POST /combat/repeat-spell-effect} with the
 *     prompt's ID), so the spell's save, damage, conditions, log and undo are those of the trigger path.</li>
 *     <li>An aura's, a death's or a touch's prompt is applied here, when its trait could be read as a save, damage and
 *     conditions: an undoable command, resolved and applied as any other (Resolver, then EffectApplier).</li>
 *     <li>Dismissing a prompt only drops it, as dismissing a reaction offer does (D216): it is no command.</li>
 *     <li>The DM may put a lasting area anywhere; the DM or the caster's player may name the creatures it leaves alone.
 *     Both are undoable commands.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class AreaPromptService {

    static final String GONE = "That prompt has already gone";

    private final CombatAccess access;
    private final EncounterCommands encounterCommands;
    private final EncounterRepository encounterRepository;
    private final EncounterService encounterService;
    private final EffectApplier effectApplier;
    private final Resolver resolver;
    private final CreatureStats stats;
    private final LastingAreas lastingAreas;
    private final AreaPrompts areaPrompts;
    private final CombatLogWriter combatLog;

    /** Applies an aura's, a death's or a touch's prompt with one click; DM only. */
    @Transactional
    public EncounterResponse apply(UUID encounterId, UUID promptId, AreaPromptRequest request, UUID userId) {
        Encounter encounter = access.beginAsDm(encounterId, userId);
        AreaPrompt prompt = AreaPrompts.find(encounter, promptId).orElseThrow(() -> new ConflictException(GONE));
        if (prompt.kind() == AreaPrompt.Kind.SPELL_AREA) {
            throw new ValidationException("Apply " + prompt.name() + " with its Spell Effect's trigger");
        }
        AreaPrompt.AuraEffect what = prompt.effect();
        if (what == null || !what.applies()) {
            throw new ConflictException(prompt.name() + " is applied by hand");
        }
        EncounterParticipant source = CombatAccess.participant(encounter, prompt.sourceId());
        Set<UUID> chosen = new LinkedHashSet<>(request != null && request.getTargetIds() != null
                ? request.getTargetIds() : prompt.creatureIds());
        if (!prompt.creatureIds().containsAll(chosen)) {
            throw new ValidationException("Choose among the creatures " + prompt.name() + " reached");
        }
        List<EncounterParticipant> targets = encounter.getParticipants().stream()
                .filter(p -> chosen.contains(p.getId()) && p.getLifeState() != LifeState.DEAD
                        && !EncounterTurns.dismissed(p) && !CombatAccess.banished(p))
                .toList();
        if (targets.isEmpty()) {
            throw new ConflictException("No creature " + prompt.name() + " reached is still in the fight");
        }
        Effect effect = effectOf(prompt.name(), what);
        EffectApplier.Use use = new EffectApplier.Use(source, source.getDisplayName(), CombatActionType.MONSTER_ACTION,
                "uses " + prompt.name(), "on", prompt.name(), null);
        effectApplier.summary(encounter, use, source.getDisplayName() + "'s " + prompt.name() + " reaches "
                + names(targets) + " (" + momentWords(prompt.moment()) + ").");
        List<EffectApplier.Applied> applied = effectApplier.apply(encounter, use, effect,
                resolver.resolve(effect, CreatureStats.side(source), stats.targets(targets, effect, source)));
        // The conditions end with the creature's own turn when the trait says so (D246 phase 5); a duration, a repeated
        // save, an end on damage or the aura's creature's turn are in the Effect's condition ends
        if (what.ends() == AreaPrompt.AuraEffect.Ends.START_OF_NEXT_TURN) {
            applied.forEach(result -> effectApplier.untilTurnStart(result.target(), result.conditionsAdded()));
        } else if (what.ends() == AreaPrompt.AuraEffect.Ends.END_OF_NEXT_TURN
                || what.ends() == AreaPrompt.AuraEffect.Ends.END_OF_THIS_TURN) {
            applied.forEach(result -> untilTurnEnd(encounter, result.target(), result.conditionsAdded(),
                    what.ends() == AreaPrompt.AuraEffect.Ends.END_OF_NEXT_TURN));
        }
        AreaPrompts.remove(encounter, promptId);
        return encounterService.toResponse(encounterRepository.save(encounter));
    }

    /** Drops a prompt, or every prompt when none is named; DM only, and no command. */
    @Transactional
    public EncounterResponse dismiss(UUID encounterId, AreaPromptRequest request, UUID userId) {
        Encounter encounter = encounterCommands.beginAsDm(encounterId, userId);
        UUID promptId = request != null ? request.getPromptId() : null;
        if (promptId != null && AreaPrompts.find(encounter, promptId).isEmpty()) {
            throw new ConflictException(GONE);
        }
        AreaPrompts.remove(encounter, promptId);
        return encounterService.toResponse(encounterRepository.save(encounter));
    }

    /**
     * Changes a lasting area: where it sits (the DM's) and the creatures it leaves alone (the DM's, or the caster's
     * player's). An undoable command.
     */
    @Transactional
    public EncounterResponse setArea(UUID encounterId, SpellEffectAreaRequest request, UUID userId) {
        Encounter encounter = access.beginFor(encounterId, request.getParticipantId(), userId);
        EncounterParticipant caster = CombatAccess.participant(encounter, request.getParticipantId());
        SpellEffectEntry effect = EffectApplier.effects(caster).stream()
                .filter(candidate -> candidate.id().equals(request.getEffectId()))
                .findFirst()
                .orElseThrow(() -> new NotFoundException("Spell Effect not found"));
        if (lastingAreas.of(effect.spell()).isEmpty()) {
            throw new ValidationException(effect.spell() + " has no area on the Battle Map");
        }
        boolean dm = CombatAccess.isDm(encounter, userId);
        if (request.getPlacement() != null && !dm) {
            throw new ForbiddenException("Move " + effect.spell() + " with the spell's own use");
        }
        LastingArea area = effect.area() != null ? effect.area()
                : lastingAreas.start(encounter, caster, effect.spell(), null);
        if (request.getPlacement() != null) {
            request.getPlacement().requireValid();
            area = area.withPlacement(request.getPlacement());
        }
        List<String> spareNotes = List.of();
        if (request.getUnaffectedIds() != null) {
            // Only a spell whose caster designates the creatures it leaves alone lets the caster's player choose them:
            // Spirit Guardians and Cordon of Arrows (PHB p.278, p.228); any other area's are the DM's (D246 phase 5)
            if (!dm && !LastingAreas.designates(effect.spell())) {
                throw new ForbiddenException(effect.spell() + " doesn't let its caster choose the creatures it leaves "
                        + "alone; ask the DM");
            }
            List<UUID> unaffected = new ArrayList<>(new LinkedHashSet<>(request.getUnaffectedIds()));
            // A creature hidden from the player is answered as an unknown one (D245)
            CombatAccess.targets(encounter, unaffected, userId);
            // The caster is never one its own Spirit Guardians, Guardian of Faith or Cordon of Arrows acts on, so it
            // stays left alone whoever sends the list (PHB p.278, p.246, p.228; review 25 recheck L-N5)
            if (LastingAreas.sparesCaster(effect.spell()) && !unaffected.contains(caster.getId())) {
                unaffected.add(0, caster.getId());
            }
            List<UUID> before = area.unaffected();
            if (!dm) {
                // The player sees no hidden creature, so the list they send has none: those the area already leaves
                // alone stay so (D245)
                before.stream().filter(id -> hiddenFromPlayers(encounter, id) && !unaffected.contains(id))
                        .forEach(unaffected::add);
            }
            spareNotes = spareChanges(encounter, before, unaffected);
            area = area.withUnaffected(unaffected);
        }
        LastingArea changed = area;
        List<String> notes = spareNotes;
        effectApplier.placeArea(caster, effect.id(), changed).ifPresent(moved -> {
            // What the caster's player changed, the DM sees in the log (D162)
            if (!notes.isEmpty()) {
                combatLog.write(encounter, CombatActionType.SPELL_EFFECT_REPEAT, (dm ? "The DM" : caster.getDisplayName())
                        + " changes whom " + caster.getDisplayName() + "'s " + effect.spell() + " leaves alone: "
                        + String.join("; ", notes) + ".", caster, null);
            }
            CommandRecorder.current().ifPresent(recording -> recording.describe("SPELL_EFFECT_AREA",
                    (dm ? "The DM" : caster.getDisplayName()) + " changes " + caster.getDisplayName() + "'s "
                            + effect.spell() + " on the map"));
            areaPrompts.afterAreaMoved(encounter, caster, effect, moved);
        });
        return encounterService.toResponse(encounterRepository.save(encounter));
    }

    // What one click applies: the trait's save, damage and conditions, each condition ending as the trait says: after a
    // duration, on a save repeated at the end of each of its turns or when it takes damage from the trait's creature,
    // when it takes damage, or at the end of the trait's creature's next turn (the creature's own turns are set after)
    static Effect effectOf(String name, AreaPrompt.AuraEffect what) {
        Ability ability = what.saveAbility() != null && what.saveDc() != null
                ? Ability.parse(what.saveAbility()).orElseThrow(
                        () -> new ConflictException(name + "'s save can't be read")) : null;
        Effect.Delivery delivery = ability != null
                ? new Effect.Save(ability, what.saveDc(), what.halfOnSave(), false)
                : new Effect.Automatic();
        List<Effect.DamagePart> damage = what.damageDice() != null
                ? List.of(new Effect.DamagePart(Dice.parse(what.damageDice()), what.damageType()))
                : List.of();
        Effect.RepeatSave repeat = ability != null && Boolean.TRUE.equals(what.repeatSave())
                ? new Effect.RepeatSave(ability, what.saveDc()) : null;
        Effect.DamageSave onDamage = ability != null && Boolean.TRUE.equals(what.repeatSaveOnDamage())
                ? new Effect.DamageSave(ability, what.saveDc(), false) : null;
        boolean sourceTurn = what.ends() == AreaPrompt.AuraEffect.Ends.END_OF_SOURCE_NEXT_TURN;
        boolean endsOnDamage = Boolean.TRUE.equals(what.endsOnDamage());
        java.util.Map<String, Effect.ConditionEnd> ends = new java.util.HashMap<>();
        if (repeat != null || onDamage != null || sourceTurn || endsOnDamage || what.durationRounds() != null) {
            for (String condition : what.conditions()) {
                ends.put(condition, new Effect.ConditionEnd(what.durationRounds(), repeat, null, sourceTurn,
                        endsOnDamage, false, onDamage));
            }
        }
        return new Effect(name, delivery, damage, null, what.conditions(), false, null, ends);
    }

    /*
     * The conditions a trait gave end at the end of the creature's turn: its next turn's, as a mud mephit's restraint
     * (MM p.216), which is a round away when given on its own turn; or the turn it is taking, as a corpse flower's
     * Stench of Death (MTF p.127).
     */
    private static void untilTurnEnd(Encounter encounter, EncounterParticipant target,
                                     List<com.tabletophelper.encounter.state.ConditionEntry> given, boolean next) {
        if (given.isEmpty() || target.getActiveConditions() == null) {
            return;
        }
        Integer rounds = next && EncounterTurns.isCurrentTurn(encounter, target.getId()) ? 1 : null;
        Set<UUID> ids = new java.util.HashSet<>();
        given.forEach(condition -> ids.add(condition.id()));
        List<com.tabletophelper.encounter.state.ConditionEntry> conditions = new ArrayList<>(
                target.getActiveConditions());
        conditions.replaceAll(condition -> condition != null && ids.contains(condition.id())
                ? new com.tabletophelper.encounter.state.ConditionEntry(condition.id(), condition.name(), rounds,
                        condition.appliedRound(), condition.sourceSpellName(), condition.sourceParticipantId(), null,
                        null, com.tabletophelper.encounter.state.EndRule.endOfTurn(target.getId()), null)
                : condition);
        target.setActiveConditions(conditions);
    }

    private static String momentWords(AreaPrompt.Moment moment) {
        return switch (moment) {
            case ENTER -> "entering it";
            case START_OF_TURN -> "starting a turn within reach";
            case END_OF_TURN -> "ending a turn within reach";
            case SOURCE_TURN_START -> "at the start of its turn";
            case DEATH -> "as it dies";
            case HIT -> "hitting it in melee";
        };
    }

    private static boolean hiddenFromPlayers(Encounter encounter, UUID id) {
        return encounter.getParticipants().stream()
                .anyMatch(p -> p.getId().equals(id) && Boolean.FALSE.equals(p.getIsVisibleToPlayers()));
    }

    // The creatures now left alone and those no longer, each named as the players see them: a hidden one isn't named,
    // so the log tells no one it is there (D245)
    private static List<String> spareChanges(Encounter encounter, List<UUID> before, List<UUID> after) {
        java.util.function.Function<List<UUID>, List<EncounterParticipant>> shown = ids -> encounter.getParticipants()
                .stream().filter(p -> ids.contains(p.getId()) && !Boolean.FALSE.equals(p.getIsVisibleToPlayers()))
                .toList();
        List<EncounterParticipant> added = shown.apply(after.stream().filter(id -> !before.contains(id)).toList());
        List<EncounterParticipant> removed = shown.apply(before.stream().filter(id -> !after.contains(id)).toList());
        List<String> notes = new ArrayList<>();
        if (!added.isEmpty()) {
            notes.add("now " + names(added));
        }
        if (!removed.isEmpty()) {
            notes.add("no longer " + names(removed));
        }
        return notes;
    }

    private static String names(List<EncounterParticipant> creatures) {
        List<String> names = creatures.stream().map(EncounterParticipant::getDisplayName).toList();
        if (names.size() <= 1) {
            return String.join("", names);
        }
        return String.join(", ", names.subList(0, names.size() - 1)) + " and " + names.getLast();
    }
}
