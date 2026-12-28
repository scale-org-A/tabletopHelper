package com.tabletophelper.encounter.internal;

import com.tabletophelper.encounter.Encounter;
import com.tabletophelper.encounter.EncounterParticipant;
import com.tabletophelper.encounter.EncounterStatus;
import com.tabletophelper.encounter.state.AreaPrompt;
import com.tabletophelper.encounter.state.ConditionEntry;
import com.tabletophelper.encounter.state.SpellEffectEntry;
import com.tabletophelper.rules.combat.LifeState;
import com.tabletophelper.rules.combat.SpellTrigger;
import com.tabletophelper.rules.grid.Footprints;
import com.tabletophelper.rules.grid.GridDistance;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Notices, on the Battle Map, when a lasting area or a creature's aura reaches a creature, and leaves the DM a prompt
 * (D246 phase 5): the user's choice of 2026-12-12 is that nothing applies by itself. The moments:
 * <ul>
 *     <li>a creature starts or ends its turn in an area ({@link TurnProcessor} calls {@link #atTurnStart} and
 *     {@link #atTurnEnd}), or near a creature whose aura reaches it then;</li>
 *     <li>a creature's saved token move takes it into an area it wasn't in ({@link #afterMove}): once per creature,
 *     area and turn for "the first time on a turn" (PHB p.261), and only on its own turn for Web (PHB p.287); Spike
 *     Growth instead for each 5 feet it moves in it (PHB p.277);</li>
 *     <li>an area moving onto a creature, or appearing on one, is not the creature entering it (Sage Advice
 *     Compendium: "Creating the area of effect on the creature or moving it onto the creature doesn't count"), except
 *     Whirlwind's, which says so (XGE p.171; {@link #afterAreaMoved}). A creature still there when its turn starts is
 *     prompted then;</li>
 *     <li>a creature with a death's burst drops to 0 hit points ({@link #died}), or one with burning heat is hit in
 *     melee ({@link #meleeHit}).</li>
 * </ul>
 * A creature is in an area if any of its cells is covered under the map's Coverage Rule (Stinking Cloud: every cell).
 * Nothing happens without a map, while the encounter isn't Active, or for a token that isn't on it: the DM's
 * {@code TriggerReminder} stays for those.
 */
@Component
@RequiredArgsConstructor
public class AreaPrompts {

    /** The most prompts kept waiting; the oldest go first. */
    static final int MAX_PROMPTS = 40;

    private final MapPositions positions;
    private final LastingAreas lastingAreas;
    private final com.tabletophelper.encounter.EncounterRepository encounterRepository;
    private final jakarta.persistence.EntityManager entityManager;

    // ── The stored prompts ───────────────────────────────────────

    /** The encounter's prompts still worth answering, oldest first (DM View only). */
    public static List<AreaPrompt> open(Encounter encounter) {
        if (encounter.getStatus() != EncounterStatus.ACTIVE) {
            return List.of();
        }
        return AreaPrompt.State.of(encounter.getAreaPrompts()).prompts().stream()
                .filter(prompt -> stillOpen(encounter, prompt))
                .toList();
    }

    /** The open prompt with this ID, if there is one. */
    public static Optional<AreaPrompt> find(Encounter encounter, UUID promptId) {
        return open(encounter).stream().filter(prompt -> prompt.id().equals(promptId)).findFirst();
    }

    /** Drops the prompt with this ID, if it is there; every prompt when promptId is null. */
    public static void remove(Encounter encounter, UUID promptId) {
        AreaPrompt.State state = AreaPrompt.State.of(encounter.getAreaPrompts());
        List<AreaPrompt> left = promptId == null ? List.of() : state.prompts().stream()
                .filter(prompt -> !prompt.id().equals(promptId)).toList();
        if (left.size() != state.prompts().size()) {
            encounter.setAreaPrompts(new AreaPrompt.State(left, state.marks()));
        }
    }

    /*
     * A prompt still to answer: its source is still in the fight (for a Spell Effect, the effect still going), and at
     * least one creature it names is too.
     */
    private static boolean stillOpen(Encounter encounter, AreaPrompt prompt) {
        Map<UUID, EncounterParticipant> byId = new HashMap<>();
        encounter.getParticipants().forEach(p -> byId.put(p.getId(), p));
        EncounterParticipant source = byId.get(prompt.sourceId());
        if (source == null) {
            return false;
        }
        if (prompt.kind() == AreaPrompt.Kind.SPELL_AREA && EffectApplier.effects(source).stream()
                .noneMatch(effect -> effect.id().equals(prompt.effectId()))) {
            return false;
        }
        return prompt.creatureIds().stream().map(byId::get).anyMatch(AreaPrompts::reachable);
    }

    private static boolean reachable(EncounterParticipant creature) {
        return creature != null && creature.getLifeState() != LifeState.DEAD && !EncounterTurns.dismissed(creature)
                && !CombatAccess.banished(creature);
    }

    private static void add(Encounter encounter, AreaPrompt prompt) {
        AreaPrompt.State state = AreaPrompt.State.of(encounter.getAreaPrompts());
        List<AreaPrompt> prompts = new ArrayList<>(state.prompts().stream()
                .filter(kept -> stillOpen(encounter, kept)).toList());
        prompts.add(prompt);
        while (prompts.size() > MAX_PROMPTS) {
            prompts.removeFirst();
        }
        encounter.setAreaPrompts(new AreaPrompt.State(prompts, state.marks()));
    }

    /*
     * Marks the creature reached by the area or aura this turn, and answers whether it was the first time: an area that
     * acts "the first time on a turn" prompts once. Marks of earlier turns go.
     */
    private static boolean firstThisTurn(Encounter encounter, UUID sourceKey, UUID creatureId) {
        String turn = EncounterTurns.stamp(encounter);
        AreaPrompt.State state = AreaPrompt.State.of(encounter.getAreaPrompts());
        List<AreaPrompt.Mark> marks = new ArrayList<>(state.marks().stream()
                .filter(mark -> mark.turn().equals(turn)).toList());
        AreaPrompt.Mark mark = new AreaPrompt.Mark(sourceKey, creatureId, turn);
        boolean first = !marks.contains(mark);
        if (first) {
            marks.add(mark);
        }
        encounter.setAreaPrompts(new AreaPrompt.State(state.prompts(), marks));
        return first;
    }

    private static AreaPrompt spellPrompt(Encounter encounter, AreaPrompt.Moment moment, UUID creatureId,
                                          EncounterParticipant caster, SpellEffectEntry effect, Integer uses) {
        return new AreaPrompt(UUID.randomUUID(), AreaPrompt.Kind.SPELL_AREA, moment, List.of(creatureId),
                caster.getId(), effect.id(), effect.spell(), uses, encounter.getRoundNumber(), null, null);
    }

    private static AreaPrompt auraPrompt(Encounter encounter, AreaPrompt.Kind kind, Auras.Aura aura,
                                         EncounterParticipant bearer, List<UUID> creatureIds) {
        return new AreaPrompt(UUID.randomUUID(), kind, aura.moment(), creatureIds, bearer.getId(), null, aura.name(),
                null, encounter.getRoundNumber(), aura.text(), aura.effect());
    }

    // ── Turns ────────────────────────────────────────────────────

    /**
     * The creature's turn has started: the areas it starts its turn in, the auras of creatures it starts within reach
     * of, and its own auras that act on each creature near it at the start of its turns.
     */
    public void atTurnStart(Encounter encounter, EncounterParticipant creature) {
        Optional<MapPositions.Board> board = boardOf(encounter);
        if (board.isEmpty()) {
            return;
        }
        spellAreas(encounter, board.get(), creature, SpellTrigger.START_OF_TURN, AreaPrompt.Moment.START_OF_TURN);
        aurasOnCreature(encounter, board.get(), creature, AreaPrompt.Moment.START_OF_TURN);
        if (!reachable(creature)) {
            return;
        }
        for (Auras.Aura aura : Auras.of(creature)) {
            if (aura.moment() != AreaPrompt.Moment.SOURCE_TURN_START || aura.needsCapable() && incapacitated(creature)) {
                continue;
            }
            List<UUID> near = within(encounter, board.get(), creature, aura);
            if (!near.isEmpty()) {
                add(encounter, auraPrompt(encounter, AreaPrompt.Kind.AURA, aura, creature, near));
            }
        }
    }

    /** The creature's turn is ending: the areas it ends its turn in, and auras that reach it then. */
    public void atTurnEnd(Encounter encounter, EncounterParticipant creature) {
        Optional<MapPositions.Board> board = boardOf(encounter);
        if (board.isEmpty()) {
            return;
        }
        spellAreas(encounter, board.get(), creature, SpellTrigger.END_OF_TURN, AreaPrompt.Moment.END_OF_TURN);
        aurasOnCreature(encounter, board.get(), creature, AreaPrompt.Moment.END_OF_TURN);
    }

    // Each lasting area acting at the moment that the creature is in
    private void spellAreas(Encounter encounter, MapPositions.Board board, EncounterParticipant creature,
                            SpellTrigger when, AreaPrompt.Moment moment) {
        GridDistance.Placed placed = board.token(creature.getId());
        if (placed == null || !reachable(creature)) {
            return;
        }
        for (EncounterParticipant caster : List.copyOf(encounter.getParticipants())) {
            for (SpellEffectEntry effect : EffectApplier.effects(caster)) {
                if (effect.area() == null) {
                    continue;
                }
                Optional<LastingAreas.Lasting> lasting = lastingAreas.of(effect.spell());
                if (lasting.isEmpty() || !lasting.get().prompts() || !lasting.get().triggers().contains(when)
                        || !lastingAreas.affects(effect, creature)) {
                    continue;
                }
                Optional<Set<Footprints.Cell>> cells = covered(board, caster, effect, lasting.get());
                if (cells.isPresent() && LastingAreas.inside(board, cells.get(), placed,
                        lasting.get().completelyWithin())) {
                    add(encounter, spellPrompt(encounter, moment, creature.getId(), caster, effect, null));
                }
            }
        }
    }

    // Each other creature's aura that reaches this creature at this moment of its own turn
    private void aurasOnCreature(Encounter encounter, MapPositions.Board board, EncounterParticipant creature,
                                 AreaPrompt.Moment moment) {
        if (!board.isPlaced(creature.getId()) || !reachable(creature)) {
            return;
        }
        for (EncounterParticipant bearer : List.copyOf(encounter.getParticipants())) {
            if (bearer.getId().equals(creature.getId()) || !reachable(bearer) || !board.isPlaced(bearer.getId())) {
                continue;
            }
            for (Auras.Aura aura : Auras.of(bearer)) {
                if (aura.moment() != moment || aura.needsCapable() && incapacitated(bearer)
                        || aura.hostileOnly() && sameSide(bearer, creature) || aura.spares(creature)) {
                    continue;
                }
                int feet = board.rangeFeet(bearer.getId(), creature.getId()).orElse(Integer.MAX_VALUE);
                if (feet <= aura.feet()) {
                    add(encounter, auraPrompt(encounter, AreaPrompt.Kind.AURA, aura, bearer,
                            List.of(creature.getId())));
                }
            }
        }
    }

    // ── Moves ────────────────────────────────────────────────────

    /**
     * Whether a token move on the encounter could prompt the DM: it is Active and some Spell Effect has a lasting area
     * that acts on a creature entering it. Read before the move takes any lock, so it may be a moment old.
     */
    public boolean movesMayPrompt(Encounter encounter) {
        if (encounter.getStatus() != EncounterStatus.ACTIVE) {
            return false;
        }
        // Only an area that is on the map: placed, or following its caster (a Self area has no placement)
        return encounter.getParticipants().stream()
                .flatMap(participant -> EffectApplier.effects(participant).stream())
                .anyMatch(effect -> effect.area() != null && lastingAreas.of(effect.spell())
                        .filter(lasting -> lasting.prompts() && lasting.triggers().contains(SpellTrigger.ENTER)
                                && (effect.area().placement() != null || !lasting.needsPlacement()))
                        .isPresent());
    }

    /**
     * Takes the encounter's row lock for a token move that may prompt the DM, as a combat command takes it, and reads
     * its state again under it, so the prompts are added to the latest state: the copy read without the lock, and its
     * participants, are let go and the locked copy is returned for the move to use. A move takes it before the map's
     * lock, the order every command keeps. (Hibernate's refresh with a lock fails on the encounter's graph, so it is
     * read afresh instead.)
     */
    public Encounter lockForMove(Encounter encounter) {
        entityManager.detach(encounter);
        encounterRepository.limitLockWaits();
        return encounterRepository.lockById(encounter.getId())
                .orElseThrow(() -> new com.tabletophelper.shared.NotFoundException(
                        com.tabletophelper.encounter.EncounterVisibility.NOT_FOUND));
    }

    /**
     * A token's move was saved (D246 phase 5): the areas the creature entered, or for Spike Growth moved in, prompt
     * the DM. A first placement isn't a move, and an area that moves with its caster's token, as Spirit Guardians'
     * does, isn't entered by the creatures it reaches as its caster moves (Sage Advice Compendium).
     *
     * @param before where the token was; null when it was just placed
     */
    public void afterMove(Encounter encounter, UUID moverId, GridDistance.Placed before) {
        if (before == null) {
            return;
        }
        // Read afresh: the move has just changed the tokens in this transaction
        Optional<MapPositions.Board> found = encounter.getStatus() == EncounterStatus.ACTIVE ? positions.of(encounter)
                : Optional.empty();
        Optional<EncounterParticipant> moving = encounter.getParticipants().stream()
                .filter(p -> p.getId().equals(moverId)).findFirst();
        if (found.isEmpty() || moving.isEmpty() || !reachable(moving.get())) {
            return;
        }
        MapPositions.Board board = found.get();
        GridDistance.Placed after = board.token(moverId);
        if (after == null || after.equals(before)) {
            return;
        }
        Map<UUID, GridDistance.Placed> was = new HashMap<>(board.placed());
        was.put(moverId, before);
        MapPositions.Board boardBefore = new MapPositions.Board(board.grid(), board.diagonalRule(),
                board.coverageRule(), board.widthCells(), board.heightCells(), was);
        EncounterParticipant mover = moving.get();
        for (EncounterParticipant caster : List.copyOf(encounter.getParticipants())) {
            for (SpellEffectEntry effect : EffectApplier.effects(caster)) {
                if (effect.area() == null) {
                    continue;
                }
                Optional<LastingAreas.Lasting> lasting = lastingAreas.of(effect.spell());
                if (lasting.isEmpty() || !lasting.get().prompts() || !lasting.get().triggers().contains(SpellTrigger.ENTER)
                        || lasting.get().followsCaster() && caster.getId().equals(moverId)
                        || !lastingAreas.affects(effect, mover)
                        || lasting.get().entersOnOwnTurn() && !EncounterTurns.isCurrentTurn(encounter, moverId)) {
                    continue;
                }
                Optional<Set<Footprints.Cell>> cells = covered(board, caster, effect, lasting.get());
                if (cells.isEmpty()) {
                    continue;
                }
                if (lasting.get().repeatableEnter()) {
                    int uses = movedInside(board, cells.get(), before, after);
                    if (uses > 0) {
                        add(encounter, spellPrompt(encounter, AreaPrompt.Moment.ENTER, moverId, caster, effect,
                                uses));
                    }
                    continue;
                }
                Set<Footprints.Cell> cellsBefore = covered(boardBefore, caster, effect, lasting.get())
                        .orElse(Set.of());
                // Web's and Grease's every entry counts; the others' the first time on a turn (PHB p.287, p.246)
                if (!LastingAreas.inside(boardBefore, cellsBefore, before, false)
                        && LastingAreas.inside(board, cells.get(), after, false)
                        && (lasting.get().everyEntry() || firstThisTurn(encounter, effect.id(), moverId))) {
                    add(encounter, spellPrompt(encounter, AreaPrompt.Moment.ENTER, moverId, caster, effect, null));
                }
            }
        }
    }

    /*
     * How many times Spike Growth's 2d4 comes for a move (PHB p.277): once for each 5 feet the creature travels into
     * or within the area. The route isn't known, so it is taken as the straight line between the two cells, a square or
     * hex a step ({@link GridDistance#lineCells}), each step counted when the creature's space then touches the area,
     * the feet scaled to the map's Diagonal Rule. At most 10, as a trigger's uses are.
     */
    static int movedInside(MapPositions.Board board, Set<Footprints.Cell> cells, GridDistance.Placed from,
                           GridDistance.Placed to) {
        List<Footprints.Cell> line = GridDistance.lineCells(board.grid(), from.cell(), to.cell());
        int steps = line.size();
        if (steps == 0) {
            return 0;
        }
        int inside = 0;
        for (Footprints.Cell cell : line) {
            if (LastingAreas.inside(board, cells, new GridDistance.Placed(to.size(), cell), false)) {
                inside++;
            }
        }
        if (inside == 0) {
            return 0;
        }
        int feet = GridDistance.cellDistanceFeet(board.grid(), board.diagonalRule(), from.cell(), to.cell());
        int uses = Math.round((float) inside * feet / (steps * GridDistance.FEET_PER_CELL));
        return Math.clamp(uses, 1, 10);
    }

    /**
     * A Spell Effect's area moved, or appeared, by its caster's use (D246 phase 5). Only Whirlwind's counts as the
     * creatures it reaches entering it (XGE p.171); every other area waits for their turns.
     *
     * @param before the effect as it was; null when it was just cast
     */
    public void afterAreaMoved(Encounter encounter, EncounterParticipant caster, SpellEffectEntry before,
                               SpellEffectEntry after) {
        Optional<LastingAreas.Lasting> lasting = lastingAreas.of(after.spell());
        Optional<MapPositions.Board> found = boardOf(encounter);
        if (lasting.isEmpty() || found.isEmpty()) {
            return;
        }
        MapPositions.Board board = found.get();
        Set<Footprints.Cell> now = covered(board, caster, after, lasting.get()).orElse(Set.of());
        if (before != null) {
            dropLeft(encounter, board, after.id(), now, lasting.get());
        }
        if (!lasting.get().prompts() || !lasting.get().entersWhenMoved()
                || !lasting.get().triggers().contains(SpellTrigger.ENTER)) {
            return;
        }
        Set<Footprints.Cell> was = before != null ? covered(board, caster, before, lasting.get()).orElse(Set.of())
                : Set.of();
        for (EncounterParticipant creature : List.copyOf(encounter.getParticipants())) {
            GridDistance.Placed placed = board.token(creature.getId());
            if (placed == null || !lastingAreas.affects(after, creature)) {
                continue;
            }
            if (!LastingAreas.inside(board, was, placed, false) && LastingAreas.inside(board, now, placed, false)
                    && firstThisTurn(encounter, after.id(), creature.getId())) {
                add(encounter, spellPrompt(encounter, AreaPrompt.Moment.ENTER, creature.getId(), caster, after,
                        null));
            }
        }
    }

    // ── Deaths and touches ───────────────────────────────────────

    /**
     * A creature dropped to 0 hit points and died: its death's burst, as a draconian's Death Throes (DSotDQ p.196),
     * prompts the DM with each creature within reach.
     */
    public void died(Encounter encounter, EncounterParticipant creature) {
        Optional<MapPositions.Board> board = boardOf(encounter);
        if (board.isEmpty() || !board.get().isPlaced(creature.getId())) {
            return;
        }
        for (Auras.Aura aura : Auras.of(creature)) {
            if (aura.moment() != AreaPrompt.Moment.DEATH) {
                continue;
            }
            List<UUID> near = within(encounter, board.get(), creature, aura);
            if (!near.isEmpty()) {
                add(encounter, auraPrompt(encounter, AreaPrompt.Kind.DEATH, aura, creature, near));
            }
        }
    }

    /**
     * A creature hit another in melee: burning heat that hurts a creature touching or hitting it, as an azer's Heated
     * Body (MM p.22), prompts the DM. The caller passes only a melee attack made from within 5 feet ("hits it with a melee
     * attack while within 5 feet of it"), and both tokens must be on the map.
     */
    public void meleeHit(Encounter encounter, EncounterParticipant attacker, EncounterParticipant target) {
        if (attacker == null || !reachable(attacker)) {
            return;
        }
        // As every prompt, only on the map with both tokens on it; without, the DM's reminder stays (D246 phase 5)
        Optional<MapPositions.Board> board = boardOf(encounter);
        if (board.isEmpty() || !board.get().measurable(attacker.getId(), target.getId())) {
            return;
        }
        for (Auras.Aura aura : Auras.of(target)) {
            if (aura.moment() == AreaPrompt.Moment.HIT && !aura.spares(attacker)) {
                add(encounter, auraPrompt(encounter, AreaPrompt.Kind.TOUCH, aura, target, List.of(attacker.getId())));
            }
        }
    }

    // ── Helpers ──────────────────────────────────────────────────

    // The board as the command read it (MapPositions.cached): turns, deaths and hits move no token
    private Optional<MapPositions.Board> boardOf(Encounter encounter) {
        if (encounter.getStatus() != EncounterStatus.ACTIVE) {
            return Optional.empty();
        }
        return positions.cached(encounter);
    }

    // The cells the effect covers, its lasting area already read
    private static Optional<Set<Footprints.Cell>> covered(MapPositions.Board board, EncounterParticipant caster,
                                                          SpellEffectEntry effect, LastingAreas.Lasting lasting) {
        if (effect.area() == null) {
            return Optional.empty();
        }
        return AreaChecks.coveredCells(board, board.token(caster.getId()), lasting.area(), effect.area().placement());
    }

    /*
     * The area moved (D246 phase 5): its prompts for a creature it no longer reaches go, since what they ask about has
     * moved on, as a Moonbeam the DM moved off the creature that entered it. A prompt naming the creature is kept while
     * the area still reaches it.
     */
    private static void dropLeft(Encounter encounter, MapPositions.Board board, UUID effectId, Set<Footprints.Cell> now,
                                 LastingAreas.Lasting lasting) {
        AreaPrompt.State state = AreaPrompt.State.of(encounter.getAreaPrompts());
        List<AreaPrompt> kept = state.prompts().stream()
                .filter(prompt -> prompt.kind() != AreaPrompt.Kind.SPELL_AREA || !effectId.equals(prompt.effectId())
                        || prompt.creatureIds().stream().anyMatch(id -> LastingAreas.inside(board, now,
                        board.token(id), lasting.completelyWithin())))
                .toList();
        if (kept.size() != state.prompts().size()) {
            encounter.setAreaPrompts(new AreaPrompt.State(kept, state.marks()));
        }
    }

    // The creatures the aura reaches from its creature, nearest first: placed, in the fight, and hostile when it says so
    private static List<UUID> within(Encounter encounter, MapPositions.Board board, EncounterParticipant bearer,
                                     Auras.Aura aura) {
        return encounter.getParticipants().stream()
                .filter(other -> !other.getId().equals(bearer.getId()) && reachable(other)
                        && board.isPlaced(other.getId())
                        && !(aura.hostileOnly() && sameSide(bearer, other)) && !aura.spares(other))
                .filter(other -> board.rangeFeet(bearer.getId(), other.getId()).orElse(Integer.MAX_VALUE)
                        <= aura.feet())
                .sorted(java.util.Comparator.comparingInt(other -> board.rangeFeet(bearer.getId(), other.getId())
                        .orElse(Integer.MAX_VALUE)))
                .map(EncounterParticipant::getId)
                .toList();
    }

    private static boolean sameSide(EncounterParticipant one, EncounterParticipant other) {
        return Objects.equals(CreatureStats.allegiance(one), CreatureStats.allegiance(other));
    }

    // The conditions that include being incapacitated (PHB p.290-292)
    private static final Set<String> INCAPACITATING = Set.of("incapacitated", "paralyzed", "petrified", "stunned",
            "unconscious");

    private static boolean incapacitated(EncounterParticipant creature) {
        List<ConditionEntry> conditions = creature.getActiveConditions();
        return conditions != null && conditions.stream().filter(Objects::nonNull)
                .anyMatch(condition -> INCAPACITATING.contains(condition.name().toLowerCase(java.util.Locale.ROOT)));
    }
}
