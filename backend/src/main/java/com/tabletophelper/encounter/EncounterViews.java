package com.tabletophelper.encounter;

import com.tabletophelper.encounter.dto.CastSpellResponse;
import com.tabletophelper.encounter.dto.CombatLogResponse;
import com.tabletophelper.encounter.dto.EncounterResponse;
import com.tabletophelper.encounter.dto.EncounterResponse.ParticipantResponse;
import com.tabletophelper.encounter.dto.EncounterResponse.TurnResponse;
import com.tabletophelper.encounter.dto.MonsterActionResponse;
import com.tabletophelper.encounter.state.ConditionEntry;
import com.tabletophelper.encounter.state.EndRule;
import com.tabletophelper.encounter.state.ReactionOffer;
import com.tabletophelper.encounter.state.TurnEconomy;
import com.tabletophelper.encounter.state.WeaponHit;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The two views of a live encounter (D157). The DM View is the full state; the Player View is what
 * every player receives. These are pure functions: each returns a copy and never changes its input.
 */
public final class EncounterViews {

    // The entries that say what a creature has left of a resource: "(2/3 remaining)", "(1 remaining)", "(4/4)",
    // "(unlimited)", "; 2/3 left" or "; unlimited"
    private static final Set<String> RESOURCE_ENTRIES = Set.of(CombatActionType.POOL_USE.name(),
            CombatActionType.SPELL_SLOT_USE.name(), CombatActionType.SPELL_SLOT_RESTORE.name(),
            CombatActionType.LEGENDARY_RESISTANCE_USED.name());
    private static final Pattern RESOURCE_TALLY = Pattern.compile(
            " \\((?:\\d+/\\d+(?: remaining)?|\\d+ remaining|unlimited)\\)|; (?:\\d+/\\d+ left|unlimited)$");

    /*
     * The numbers the log's text gives of an entry's target, which players don't see for a creature whose numbers the
     * Player View hides (D235), each with what is left of the text: an attack roll's "= 17 vs AC 15" (EffectApplier), a
     * Mirror Image duplicate's "(AC 12)" (DefensiveSpells), a spell form's "(CR 2, 15/15 HP, AC 11)" (FormSpells) and a
     * revert's ", with 30/30 HP and AC 12" (EffectApplier). Any other "AC <n>" left in such an entry loses its number,
     * so a new phrasing can't show it.
     */
    private static final List<Map.Entry<Pattern, String>> TARGET_NUMBERS = List.of(
            Map.entry(Pattern.compile(" vs AC \\d+"), ""),
            Map.entry(Pattern.compile(" \\(AC \\d+\\)"), ""),
            Map.entry(Pattern.compile("(\\(CR [^,()]*), -?\\d+/\\d+ HP, AC \\d+\\)"), "$1)"),
            Map.entry(Pattern.compile(", with -?\\d+/\\d+ HP and AC \\d+"), ""),
            Map.entry(Pattern.compile("\\bAC \\d+"), "AC"));
    // And of its actor: Shield cast as a reaction, "Shield raises Goblin's AC to 20 against ..." (ReactionAnswers)
    private static final List<Map.Entry<Pattern, String>> ACTOR_NUMBERS = List.of(
            Map.entry(Pattern.compile("('s AC) to \\d+"), "$1"));

    /** What players read for the DM's undo of a command about a participant hidden from them (D157, M14). */
    public static final String UNDID_HIDDEN = "The DM undid an action.";

    private EncounterViews() {}

    /**
     * The DM View for the campaign's DM, the Player View for everyone else, with only the reaction offers for the
     * creatures that player controls (D216).
     * <p>
     * The players' WebSocket topic is one for every player, so the Player View it carries keeps the offers for every
     * creature on the players' side, and each player's page shows only its own. That shows a player nothing new: an
     * offer's options are the spells, slot levels and pools of a player character, which the Player View already
     * shows for each, and its trigger is in the players' log.
     */
    public static EncounterResponse forUser(EncounterResponse dmView, UUID userId) {
        if (userId.equals(dmView.getDmUserId())) {
            return dmView;
        }
        EncounterResponse view = playerView(dmView);
        Set<UUID> controlled = view.getParticipants().stream()
                .filter(p -> userId.equals(p.getControlledByUserId()))
                .map(ParticipantResponse::getId)
                .collect(Collectors.toSet());
        return view.toBuilder()
                .reactionOffers(Optional.ofNullable(view.getReactionOffers()).orElse(List.of()).stream()
                        .filter(offer -> controlled.contains(offer.reactorId()))
                        .toList())
                .build();
    }

    /**
     * As {@link #forUser(EncounterResponse, UUID)}, for the encounter state inside a spell result. A player's summary
     * gives no AC (D235): it joins every target's text, a monster's among them, and a player sees the ACs of the
     * creatures on their side on their rows anyway.
     */
    public static CastSpellResponse forUser(CastSpellResponse response, UUID userId) {
        EncounterResponse dmView = response.getEncounterState();
        if (userId.equals(dmView.getDmUserId())) {
            return response;
        }
        // A player can't name a hidden creature as a target (D157), but a result that reaches one anyway leaves it out
        // and its name out of the texts (D245)
        Set<UUID> hidden = hiddenIds(dmView);
        HiddenNames names = HiddenNames.of(dmView);
        return response.toBuilder()
                .encounterState(forUser(dmView, userId))
                .resultSummary(names.redact(withoutArmourClasses(response.getResultSummary())))
                .manualResolutionReason(names.redact(response.getManualResolutionReason()))
                .targets(response.getTargets() == null ? null : response.getTargets().stream()
                        .filter(target -> !isHiddenId(target.getTargetId(), hidden))
                        .toList())
                .build();
    }

    /**
     * As {@link #forUser(EncounterResponse, UUID)}, for the encounter state inside a monster action result, such as a
     * familiar's attack; a player's description gives no AC, as a spell's summary (D235). A player's result leaves out
     * the targets hidden from them, with what they took from the totals, and their names from the texts (D245).
     */
    public static MonsterActionResponse forUser(MonsterActionResponse response, UUID userId) {
        EncounterResponse dmView = response.encounterState();
        MonsterActionResponse shown = response.withEncounterState(forUser(dmView, userId));
        if (userId.equals(dmView.getDmUserId())) {
            return shown;
        }
        Set<UUID> hidden = hiddenIds(dmView);
        HiddenNames names = HiddenNames.of(dmView);
        List<MonsterActionResponse.TargetResult> all = Optional.ofNullable(response.targetResults()).orElse(List.of());
        List<MonsterActionResponse.TargetResult> kept = all.stream()
                .filter(result -> !isHiddenId(result.targetId(), hidden))
                .toList();
        boolean dropped = kept.size() < all.size();
        return new MonsterActionResponse(shown.resolved(),
                names.redact(withoutArmourClasses(response.description())),
                dropped ? kept.stream().mapToInt(MonsterActionResponse.TargetResult::damage).sum() : shown.totalDamage(),
                dropped ? kept.stream().mapToInt(MonsterActionResponse.TargetResult::healing).sum()
                        : shown.totalHealing(),
                response.targetResults() == null ? null : kept,
                shown.requiresManualResolution(),
                names.redact(shown.manualResolutionReason()),
                dropped ? kept.stream().flatMap(result -> result.conditionsApplied().stream()).distinct().toList()
                        : shown.conditionsInflicted(),
                dropped ? kept.stream().anyMatch(MonsterActionResponse.TargetResult::legendaryResistanceAvailable)
                        : shown.legendaryResistanceAvailable(),
                dropped ? kept.stream().mapToInt(MonsterActionResponse.TargetResult::legendaryResistanceRemaining)
                        .max().orElse(0) : shown.legendaryResistanceRemaining(),
                shown.encounterState());
    }

    /** The text without the ACs the log's phrasings give, as players read a result that may name a monster's (D235). */
    static String withoutArmourClasses(String text) {
        return redact(redact(text, TARGET_NUMBERS), ACTOR_NUMBERS);
    }

    private static String redact(String text, List<Map.Entry<Pattern, String>> phrasings) {
        if (text == null) {
            return null;
        }
        String redacted = text;
        for (Map.Entry<Pattern, String> phrasing : phrasings) {
            redacted = phrasing.getKey().matcher(redacted).replaceAll(phrasing.getValue());
        }
        return redacted;
    }

    /**
     * Leaves out participants hidden from players (a null flag counts as visible). Monsters lose
     * their notes, known spells, spell slots, spellcasting numbers, resource pools, turn economy and attacks per
     * Attack action (D174), their AC, initiative modifier and speed (D235), the slot levels of their Spell Effects (M15) and the ID of their bestiary entry, which would lead to the full stat block. Unless the campaign shows exact monster
     * HP, their HP, temporary HP included, is replaced by a Health Status.
     * <p>
     * The turn order leaves out the hidden participants' turns, and the Lair's unless players can see a
     * monster in its lair. The turns left are numbered again, so sortOrder and currentTurnIndex count
     * only what players see, and there is no current turn while a turn they can't see is taken (D157).
     * <p>
     * A hidden participant leaves no trace (D245): no ID of it stays in the participants' conditions, Spell Effects,
     * chips, fears, summoners or turn economies, nor in the reaction offers, and no name of it in their texts.
     */
    public static EncounterResponse playerView(EncounterResponse dmView) {
        Set<UUID> visible = dmView.getParticipants().stream()
                .filter(p -> !Boolean.FALSE.equals(p.getIsVisibleToPlayers()))
                .map(ParticipantResponse::getId)
                .collect(Collectors.toSet());
        List<UUID> visibleInLair = Optional.ofNullable(dmView.getMonstersInLair()).orElse(List.of()).stream()
                .filter(visible::contains)
                .toList();

        List<TurnResponse> turns = Optional.ofNullable(dmView.getTurnOrder()).orElse(List.of()).stream()
                .filter(turn -> turn.isLair() ? !visibleInLair.isEmpty() : visible.contains(turn.getParticipantId()))
                .map(turn -> turn.toBuilder().tieGroup(null).build())
                .toList();
        Map<UUID, Integer> places = new HashMap<>();
        Integer current = null;
        for (int i = 0; i < turns.size(); i++) {
            if (turns.get(i).getParticipantId() != null) {
                places.put(turns.get(i).getParticipantId(), i);
            }
            if (turns.get(i).isCurrent()) {
                current = i;
            }
        }

        Set<UUID> hidden = hiddenIds(dmView);
        HiddenNames names = HiddenNames.of(dmView);
        List<ParticipantResponse> participants = dmView.getParticipants().stream()
                .filter(p -> visible.contains(p.getId()))
                .map(p -> numbersHidden(p)
                        ? monsterForPlayers(p, dmView.isShowExactMonsterHp())
                        : p.toBuilder().turnEconomy(turnEconomyForPlayers(p.getTurnEconomy(), hidden)).build())
                .map(p -> p.toBuilder().sortOrder(places.get(p.getId())).creatureType(typeOnly(p.getCreatureType()))
                        .build())
                .map(p -> withoutHidden(p, hidden, names))
                .toList();
        return dmView.toBuilder()
                .turnStamp(maskTurn(dmView.getTurnStamp(), hidden))
                .participants(participants)
                .turnOrder(turns)
                .currentTurnIndex(current)
                .monstersInLair(visibleInLair)
                .undo(null)
                .reactionOffers(offersForPlayers(dmView, visible, hidden, names))
                // The Battle Map's prompts are the DM's (D246 phase 5)
                .areaPrompts(List.of())
                .build();
    }

    // The IDs of the participants hidden from players (a null flag counts as visible)
    private static Set<UUID> hiddenIds(EncounterResponse dmView) {
        return dmView.getParticipants().stream()
                .filter(p -> Boolean.FALSE.equals(p.getIsVisibleToPlayers()))
                .map(ParticipantResponse::getId)
                .collect(Collectors.toSet());
    }

    private static boolean isHiddenId(UUID id, Set<UUID> hidden) {
        return id != null && hidden.contains(id);
    }

    /*
     * The reaction offers players see (D216): those of the creatures on their side they can see, as monsters' reactions
     * are the DM's. A creature hidden from them that triggered one is named "A hidden creature", and an option aimed at
     * any hidden creature goes, since a player can't target it (D157, D245). An option's note names no hidden creature.
     */
    private static List<ReactionOffer> offersForPlayers(EncounterResponse dmView, Set<UUID> visible, Set<UUID> hidden,
                                                        HiddenNames names) {
        Map<UUID, ParticipantResponse> byId = new HashMap<>();
        dmView.getParticipants().forEach(p -> byId.put(p.getId(), p));
        return Optional.ofNullable(dmView.getReactionOffers()).orElse(List.of()).stream()
                .filter(offer -> visible.contains(offer.reactorId()))
                .filter(offer -> byId.containsKey(offer.reactorId()) && !numbersHidden(byId.get(offer.reactorId())))
                .map(offer -> offer.forPlayers(offer.triggerActorId() != null
                        && !visible.contains(offer.triggerActorId())))
                .map(offer -> new ReactionOffer(offer.id(), offer.commandId(), offer.reactorId(), offer.reactorName(),
                        offer.trigger(), offer.triggerActorId(), offer.triggerActorName(), offer.attackTotal(),
                        offer.armourClass(), offer.critical(), offer.damageTaken(), offer.damageTypes(),
                        offer.spellName(), offer.spellLevel(), offer.options() == null ? null : offer.options().stream()
                                .filter(option -> option.targetIds() == null
                                        || option.targetIds().stream().noneMatch(id -> isHiddenId(id, hidden)))
                                .map(option -> new ReactionOffer.ReactionOption(option.kind(), option.name(),
                                        option.spellName(), option.spellSource(), option.slotLevels(),
                                        option.castOption(), option.targetIds(), option.poolId(), option.amount(),
                                        option.actionName(), option.resolves(), names.redact(option.note())))
                                .toList()))
                .toList();
    }

    /**
     * The combat log as players read it: entries whose actor, target or Legendary Resistance target
     * is hidden are left out, and no entry keeps the Legendary Resistance fields. An entry logged
     * during a hidden participant's turn keeps its place without that participant's name. The DM's edit of a
     * monster's turn economy keeps its place as "The DM adjusts Goblin's turn.", without the changes, since players
     * don't see monsters' budgets (D157, D174). A monster's use of a pool, a spell slot or Legendary Resistance keeps
     * its text without what the monster has left, as players don't see its pools or slots either. An entry about a
     * monster gives no AC of it, as an attack on it reads "= 17 — hit" rather than "= 17 vs AC 15 — hit" (D235). The
     * entries of
     * commands the DM undid are left out, and the UNDO entry for a command about a hidden participant reads only
     * {@link #UNDID_HIDDEN} (M14). No entry keeps the command IDs. A kept entry that names a hidden participant in its
     * text, as "Aria gains condition: frightened of Bugbear" does, reads "a hidden creature" in its place (D245).
     *
     * @param hiddenParticipants each hidden participant's ID, mapped to its display name
     * @param monsters           each monster's ID
     */
    public static List<CombatLogResponse> playerLog(List<CombatLogResponse> log, Map<UUID, String> hiddenParticipants,
                                                    Set<UUID> monsters) {
        Set<UUID> hiddenCommands = log.stream()
                .filter(entry -> entry.getCommandId() != null && aboutHidden(entry, hiddenParticipants))
                .map(CombatLogResponse::getCommandId)
                .collect(Collectors.toSet());
        // The names players see, which a hidden creature's name inside them doesn't change, such as "Goblin 2" beside a
        // hidden "Goblin"
        Set<String> visibleNames = new HashSet<>();
        log.forEach(entry -> {
            if (entry.getActorId() != null && !isHidden(entry.getActorId(), hiddenParticipants)) {
                visibleNames.add(entry.getActorName());
            }
            if (entry.getTargetId() != null && !isHidden(entry.getTargetId(), hiddenParticipants)) {
                visibleNames.add(entry.getTargetName());
            }
        });
        HiddenNames names = HiddenNames.of(hiddenParticipants.values(), visibleNames);
        Set<UUID> onlyAtHidden = commandsOnlyAtHidden(log, hiddenParticipants);
        return log.stream()
                .filter(entry -> !entry.isUndone() && !aboutHidden(entry, hiddenParticipants))
                .filter(entry -> entry.getTargetId() != null || !onlyAtHidden.contains(entry.getCommandId()))
                .map(entry -> entry.toBuilder()
                        .description(undoesHidden(entry, hiddenCommands, hiddenParticipants)
                                ? UNDID_HIDDEN : names.redact(playerDescription(entry, monsters)))
                        .commandId(null)
                        .undoesCommandId(null)
                        .turnParticipantName(namesHiddenParticipant(entry.getTurnParticipantName(), hiddenParticipants)
                                ? null : entry.getTurnParticipantName())
                        .legendaryResistanceEligible(null)
                        .lrTargetId(null)
                        .lrDamageDealt(null)
                        .lrConditionsApplied(null)
                        .lrResolved(null)
                        .lrSuccessDamage(null)
                        .lrConditionIds(null)
                        .build())
                .toList();
    }


    /**
     * Whether players see the participant as a monster, without its numbers (D157): a monster, or a companion the DM
     * controls, such as Summon Lesser Demons' demons (XGE p.167, D182). A companion a player controls is seen as a
     * player character is.
     */
    public static boolean numbersHidden(ParticipantResponse participant) {
        return numbersHidden(participant.getParticipantType(), participant.getControlledByUserId());
    }

    /** As {@link #numbersHidden(ParticipantResponse)}, for a participant row. */
    public static boolean numbersHidden(EncounterParticipant participant) {
        return numbersHidden(participant.getParticipantType().name(), participant.getControlledByUserId());
    }

    private static boolean numbersHidden(String type, UUID controller) {
        return ParticipantType.MONSTER.name().equals(type)
                || ParticipantType.COMPANION.name().equals(type) && controller == null;
    }

    /**
     * The combat log as players read it ({@link #playerLog(List, Map, Set)}), filtered by every participant the encounter
     * has had: its rows, dismissed ones included, though the DM View no longer lists them, and the participants the DM
     * removed, whose rows are gone. A hidden creature's entries stay hidden after it leaves. The log endpoint and the
     * broadcast both read it this way.
     */
    public static List<CombatLogResponse> playerLog(List<CombatLogResponse> log, Encounter encounter) {
        Map<UUID, String> hidden = new HashMap<>();
        Set<UUID> monsters = new HashSet<>();
        encounter.getRemovedParticipants().forEach((id, removed) -> {
            if (removed.hidden()) {
                hidden.put(id, removed.displayName());
            }
            if (removed.numbersHidden()) {
                monsters.add(id);
            }
        });
        for (EncounterParticipant participant : encounter.getParticipants()) {
            if (Boolean.FALSE.equals(participant.getIsVisibleToPlayers())) {
                hidden.put(participant.getId(), participant.getDisplayName());
            }
            if (numbersHidden(participant)) {
                monsters.add(participant.getId());
            }
        }
        return playerLog(log, hidden, monsters);
    }


    // The entry's text as players read it, without a monster's turn economy, what it has left of its resources or its
    // AC (D235)
    private static String playerDescription(CombatLogResponse entry, Set<UUID> monsters) {
        if (monsterEconomyEdit(entry, monsters)) {
            return "The DM adjusts " + entry.getTargetName() + "'s turn.";
        }
        String description = entry.getDescription();
        if (monsterResourceUse(entry, monsters) && description != null) {
            description = RESOURCE_TALLY.matcher(description).replaceAll("");
        }
        if (entry.getTargetId() != null && monsters.contains(entry.getTargetId())) {
            description = redact(description, TARGET_NUMBERS);
        }
        if (entry.getActorId() != null && monsters.contains(entry.getActorId())) {
            description = redact(description, ACTOR_NUMBERS);
        }
        return description;
    }

    // A monster's use of a pool, a spell slot, an innate spell or Legendary Resistance, whose entry ends with what it
    // has left, which the Player View hides with the monster's pools and slots. A slot's entry names its caster as
    // the target, a pool's as the actor
    private static boolean monsterResourceUse(CombatLogResponse entry, Set<UUID> monsters) {
        return RESOURCE_ENTRIES.contains(entry.getActionType())
                && (entry.getActorId() != null && monsters.contains(entry.getActorId())
                || entry.getTargetId() != null && monsters.contains(entry.getTargetId()));
    }

    // The DM's edit of a monster's turn economy, whose changes would show players the budget the Player View hides
    private static boolean monsterEconomyEdit(CombatLogResponse entry, Set<UUID> monsters) {
        return CombatActionType.TURN_ECONOMY_SET.name().equals(entry.getActionType())
                && entry.getTargetId() != null && monsters.contains(entry.getTargetId());
    }

    /*
     * The commands whose every entry with a target is about a hidden participant, as a visible goblin's javelin thrown
     * at a hidden one: their entries without a target, as "Goblin uses Javelin.", would tell players something unseen
     * was aimed at, so they are left out too (D245). A command that also reaches a visible target keeps them.
     */
    private static Set<UUID> commandsOnlyAtHidden(List<CombatLogResponse> log, Map<UUID, String> hiddenParticipants) {
        Set<UUID> atHidden = new HashSet<>();
        Set<UUID> atVisible = new HashSet<>();
        for (CombatLogResponse entry : log) {
            if (entry.getCommandId() == null || entry.getTargetId() == null) {
                continue;
            }
            (isHidden(entry.getTargetId(), hiddenParticipants) ? atHidden : atVisible).add(entry.getCommandId());
        }
        atHidden.removeAll(atVisible);
        return atHidden;
    }

    private static boolean aboutHidden(CombatLogResponse entry, Map<UUID, String> hiddenParticipants) {
        return isHidden(entry.getActorId(), hiddenParticipants) || isHidden(entry.getTargetId(), hiddenParticipants)
                || isHidden(entry.getLrTargetId(), hiddenParticipants);
    }

    // An UNDO entry for a command about a participant hidden from players, whose summary could name it (D157)
    private static boolean undoesHidden(CombatLogResponse entry, Set<UUID> hiddenCommands,
                                        Map<UUID, String> hiddenParticipants) {
        if (!CombatActionType.UNDO.name().equals(entry.getActionType())) {
            return false;
        }
        return entry.getUndoesCommandId() != null && hiddenCommands.contains(entry.getUndoesCommandId())
                || entry.getDescription() != null && hiddenParticipants.values().stream()
                        .anyMatch(name -> name != null && !name.isBlank() && entry.getDescription().contains(name));
    }

    private static boolean isHidden(UUID participantId, Map<UUID, String> hiddenParticipants) {
        return participantId != null && hiddenParticipants.containsKey(participantId);
    }

    // The log stores the turn's participant by name only
    private static boolean namesHiddenParticipant(String name, Map<UUID, String> hiddenParticipants) {
        return name != null && hiddenParticipants.containsValue(name);
    }

    /**
     * A player character's turn economy as players see it (M17): its records of a turn name a hidden participant's turn
     * only as "<round>:hidden", and a melee hit on a hidden participant is left out (D157).
     */
    static TurnEconomy turnEconomyForPlayers(TurnEconomy economy, Set<UUID> hidden) {
        if (economy == null || hidden.isEmpty()) {
            return economy;
        }
        WeaponHit hit = economy.lastMeleeHit();
        WeaponHit shown = hit == null || hidden.contains(hit.targetId()) ? null
                : hit.withTurn(maskTurn(hit.turn(), hidden));
        return economy.withSneakAttackTurn(maskTurn(economy.sneakAttackTurn(), hidden)).withLastMeleeHit(shown);
    }

    // A turn's stamp, "<round>:<participant id>", with a hidden participant's ID replaced
    private static String maskTurn(String turn, Set<UUID> hidden) {
        if (turn == null) {
            return null;
        }
        int colon = turn.indexOf(':');
        String whose = colon >= 0 ? turn.substring(colon + 1) : "";
        return hidden.stream().anyMatch(id -> id.toString().equals(whose)) ? turn.substring(0, colon + 1) + "hidden"
                : turn;
    }

    /*
     * The Ongoing Modifiers' parts of a participant without the hidden participants (D157, D184): a chip names no hidden
     * caster, and a Spell Effect lists no hidden creature among those it affects. A fear names no hidden source (D201).
     */
    private static ParticipantResponse withoutHidden(ParticipantResponse participant, Set<UUID> hidden,
                                                     HiddenNames names) {
        if (hidden.isEmpty()) {
            return participant;
        }
        return participant.toBuilder()
                .fears(participant.getFears() == null ? null : participant.getFears().stream()
                        .map(fear -> isHiddenId(fear.getSourceId(), hidden)
                                ? fear.toBuilder().sourceId(null).sourceName(null).build() : fear)
                        .toList())
                // A chip names no hidden caster, nor a hidden monster by its effect's name, as "Wight's Life Drain"
                // (D203, D245)
                .spellModifiers(participant.getSpellModifiers() == null ? null : participant.getSpellModifiers()
                        .stream()
                        .map(chip -> isHiddenId(chip.getCasterId(), hidden) ? chip.toBuilder().casterId(null)
                                .spell(names.redact(chip.getSpell())).label(names.redact(chip.getLabel())).build()
                                : chip)
                        .toList())
                // A condition a hidden creature is the source of stays, without its source: a grapple, an engulfing, a
                // swallowing or a concentration spell's condition (D245)
                .activeConditions(participant.getActiveConditions() == null ? null : participant.getActiveConditions()
                        .stream()
                        .map(entry -> entry == null ? null : conditionForPlayers(entry, hidden, names))
                        .toList())
                // A summoned creature's caster, when hidden (D182, D245)
                .summonedByParticipantId(isHiddenId(participant.getSummonedByParticipantId(), hidden) ? null
                        : participant.getSummonedByParticipantId())
                .activeEffects(participant.getActiveEffects() == null ? null : participant.getActiveEffects().stream()
                        .map(effect -> effect.toBuilder()
                                .affectedIds(withoutHiddenIds(effect.getAffectedIds(), hidden))
                                // Damage still to come names its creature, so a hidden one's is left out (D157, D185)
                                .delayed(effect.getDelayed() == null ? null : effect.getDelayed().stream()
                                        .filter(delayed -> !isHiddenId(delayed.target(), hidden)).toList())
                                // Each list of creatures, and each creature's count of saves, leaves out the hidden
                                // (D182, D187, D189, D199, D245)
                                .summonedParticipantIds(withoutHiddenIds(effect.getSummonedParticipantIds(), hidden))
                                .controlledIds(withoutHiddenIds(effect.getControlledIds(), hidden))
                                .risingIds(withoutHiddenIds(effect.getRisingIds(), hidden))
                                .usableByIds(withoutHiddenIds(effect.getUsableByIds(), hidden))
                                // A lasting area names no hidden creature it leaves alone (D246 phase 5)
                                .area(effect.getArea() == null ? null : effect.getArea().toBuilder()
                                        .unaffectedIds(withoutHiddenIds(effect.getArea().getUnaffectedIds(), hidden))
                                        .build())
                                .tallies(effect.getTallies() == null ? null : effect.getTallies().stream()
                                        .filter(tally -> !isHiddenId(tally.creature(), hidden)).toList())
                                .build())
                        .toList())
                .build();
    }

    private static List<UUID> withoutHiddenIds(List<UUID> ids, Set<UUID> hidden) {
        return ids == null ? null : ids.stream().filter(id -> !isHiddenId(id, hidden)).toList();
    }

    /*
     * A condition as players see it (D245): a hidden source leaves its ID blank, and the turn its end rule counts on, if
     * a hidden creature's; a source name that names a hidden creature, as a monster's action records its own name,
     * goes. A spell's name stays.
     */
    private static ConditionEntry conditionForPlayers(ConditionEntry entry, Set<UUID> hidden, HiddenNames names) {
        boolean sourceHidden = isHiddenId(entry.sourceParticipantId(), hidden);
        boolean ruleHidden = entry.endRule() != null && isHiddenId(entry.endRule().participantId(), hidden);
        boolean nameHidden = names.names(entry.sourceSpellName());
        if (!sourceHidden && !ruleHidden && !nameHidden) {
            return entry;
        }
        return entry.withSource(nameHidden ? null : entry.sourceSpellName(),
                sourceHidden ? null : entry.sourceParticipantId(),
                ruleHidden ? new EndRule(entry.endRule().type(), null) : entry.endRule());
    }

    /*
     * Finds the names of the creatures hidden from players in a text and puts "a hidden creature" in their place (D157,
     * D245), as a safety net for any phrasing that names one. A name players also see for a creature they can see is
     * left alone, and so is a name players see that holds a hidden one, such as "Bugbear Chief" beside a hidden
     * "Bugbear", or "Goblin 2" beside a hidden "Goblin".
     */
    private record HiddenNames(Pattern pattern, Set<String> hidden) {

        private static final HiddenNames NONE = new HiddenNames(null, Set.of());

        static HiddenNames of(EncounterResponse dmView) {
            List<String> hiddenNames = new ArrayList<>();
            List<String> visibleNames = new ArrayList<>();
            dmView.getParticipants().forEach(p -> (Boolean.FALSE.equals(p.getIsVisibleToPlayers()) ? hiddenNames
                    : visibleNames).add(p.getDisplayName()));
            return of(hiddenNames, visibleNames);
        }

        static HiddenNames of(Collection<String> hiddenNames, Collection<String> visibleNames) {
            Set<String> visible = visibleNames.stream()
                    .filter(name -> name != null && !name.isBlank())
                    .collect(Collectors.toSet());
            Set<String> hidden = hiddenNames.stream()
                    .filter(name -> name != null && !name.isBlank() && !visible.contains(name))
                    .collect(Collectors.toSet());
            if (hidden.isEmpty()) {
                return NONE;
            }
            // Longest first, so a longer name players see wins over a hidden name inside it
            String alternatives = Stream.concat(hidden.stream(), visible.stream())
                    .sorted(Comparator.comparingInt(String::length).reversed().thenComparing(Comparator.naturalOrder()))
                    .map(Pattern::quote)
                    .collect(Collectors.joining("|"));
            return new HiddenNames(Pattern.compile(
                    "(?<![\\p{L}\\p{N}])(?:" + alternatives + ")(?![\\p{L}\\p{N}]|\\s\\d)"), hidden);
        }

        String redact(String text) {
            if (pattern == null || text == null) {
                return text;
            }
            return pattern.matcher(text).replaceAll(match -> Matcher.quoteReplacement(
                    !hidden.contains(match.group()) ? match.group()
                            : match.start() == 0 || text.startsWith(". ", match.start() - 2) ? "A hidden creature"
                            : "a hidden creature"));
        }

        boolean names(String text) {
            return text != null && !text.equals(redact(text));
        }
    }

    /*
     * A creature type without the stat block's tags in brackets, "fiend" for "fiend (demon, shapechanger)" (D246): the
     * type shows on the creature's token already, while a tag such as shapechanger may give away what the DM keeps back
     */
    static String typeOnly(String creatureType) {
        if (creatureType == null) {
            return null;
        }
        int bracket = creatureType.indexOf('(');
        return bracket < 0 ? creatureType : creatureType.substring(0, bracket).trim();
    }

    private static ParticipantResponse monsterForPlayers(ParticipantResponse monster, boolean showExactHp) {
        var view = monster.toBuilder()
                .monsterId(null)
                .hasLairActions(null)
                .notes(null)
                .spellsKnown(null)
                .spellSlotsCurrent(null)
                .spellAttackBonus(null)
                .spellSaveDc(null)
                .spellcastingAbility(null)
                .resourcePoolsCurrent(null)
                .turnEconomy(null)
                .attacksPerAction(null)
                // Its AC, initiative modifier and speed are the DM's; its rolled initiative stays, as the turn order
                // shows it (D235)
                .armourClass(null)
                .initiativeModifier(null)
                .speed(null)
                // Which spells a monster lets through its Limited Magic Immunity is the DM's, unless a player controls
                // it (D198)
                .spellConsentTrait(monster.getControlledByUserId() != null ? monster.getSpellConsentTrait() : null)
                .spellConsent(monster.getControlledByUserId() != null ? monster.getSpellConsent() : null)
                // A polymorphed monster's form shows by name only: its numbers and the monster's own hit points kept on
                // it are the DM's (D157, D192)
                .form(null)
                .activeConditions(monster.getActiveConditions() == null ? null : monster.getActiveConditions().stream()
                        .map(entry -> entry.wildShape() != null ? entry.withForm(null) : entry)
                        .toList())
                .activeEffects(monster.getActiveEffects() == null ? null : monster.getActiveEffects().stream()
                        .map(effect -> effect.toBuilder().slotLevel(null).build())
                        .toList())
                // The slot a monster's concentration spell was cast at is the DM's, as its effects' slot levels are
                .concentrationSlotLevel(null);
        if (!showExactHp) {
            HealthStatus status = HealthStatus.of(monster.getHpCurrent(), monster.getHpMax());
            view.healthStatus(status != null ? status.name() : null)
                    .hpCurrent(null)
                    .hpMax(null)
                    .hpMaxBase(null)
                    .hpTemp(null);
        }
        return view.build();
    }
}
