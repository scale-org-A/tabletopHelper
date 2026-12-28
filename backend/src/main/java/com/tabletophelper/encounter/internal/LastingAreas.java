package com.tabletophelper.encounter.internal;

import com.tabletophelper.encounter.Encounter;
import com.tabletophelper.encounter.EncounterParticipant;
import com.tabletophelper.encounter.dto.Targeting;
import com.tabletophelper.encounter.state.AreaPlacement;
import com.tabletophelper.encounter.state.LastingArea;
import com.tabletophelper.encounter.state.SpellEffectEntry;
import com.tabletophelper.rules.combat.LifeState;
import com.tabletophelper.rules.combat.SpellTrigger;
import com.tabletophelper.rules.grid.Area;
import com.tabletophelper.rules.grid.AreaOrigin;
import com.tabletophelper.rules.grid.AreaShape;
import com.tabletophelper.rules.grid.Footprints;
import com.tabletophelper.rules.grid.GridDistance;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * The spells whose area stays on the Battle Map once cast and acts on creatures by itself (D246 phase 5): Moonbeam's
 * beam, Spirit Guardians' spirits, Cloud of Daggers, Web, Stinking Cloud, Hunger of Hadar, Spike Growth and the other
 * spells with an area and lasting triggers ({@code effectTriggers}). An area's shape and size come from the spell's own
 * Targeting each time; only where it sits is stored on its Spell Effect ({@link LastingArea}).
 * <p>
 * Two spells with no area of their own in the data are given one for their triggers: Flaming Sphere, whose sphere
 * burns a creature ending its turn within 5 feet of it (PHB p.242), as a 15-foot cube on the sphere's square and those
 * around it; and Investiture of Flame, whose flames burn a creature moving within 5 feet of its caster (XGE p.159), as a
 * 5-foot emanation. Wall of Fire and the other walls have no shape the map can draw yet, and Weird's trigger acts only
 * on its targets, so they stay with the DM's reminder.
 */
@Component
@RequiredArgsConstructor
public class LastingAreas {

    // Areas the data doesn't give, for spells whose trigger reaches round a point or the caster
    private static final Map<String, Area> GIVEN = Map.of(
            "flaming sphere", Area.of(AreaShape.CUBE, AreaOrigin.POINT, 15),
            "investiture of flame", Area.of(AreaShape.SPHERE, AreaOrigin.SELF, 5));

    // Spells whose trigger acts only on the creatures the cast chose, not on an area: Weird's (PHB p.288)
    private static final Set<String> NOT_AN_AREA = Set.of("weird");

    // The only spell whose area moving onto a creature counts as the creature entering it (XGE p.171): "or that the
    // whirlwind enters its space, including when the whirlwind first appears"
    private static final Set<String> ENTERS_WHEN_MOVED = Set.of("whirlwind");

    // Webs catch a creature that enters them "during its turn" (PHB p.287)
    private static final Set<String> ENTERS_ON_OWN_TURN = Set.of("web");

    // Stinking Cloud reaches a creature "completely within the cloud at the start of its turn" (PHB p.278)
    private static final Set<String> COMPLETELY_WITHIN = Set.of("stinking cloud");

    // The creatures the caster designates (Spirit Guardians, PHB p.278) or only hostile ones (Guardian of Faith, PHB
    // p.246): the caster and its allies are left out by default
    private static final Set<String> SPARES_ALLIES = Set.of("spirit guardians", "guardian of faith");

    // "A creature other than you" (Cordon of Arrows, PHB p.228)
    private static final Set<String> SPARES_CASTER = Set.of("cordon of arrows");

    // Spells whose caster chooses the creatures the area leaves alone: Spirit Guardians' "you can designate any number
    // of creatures you can see to be unaffected by it" (PHB p.278) and Cordon of Arrows' "you can designate any creatures
    // you choose, and the spell ignores them" (PHB p.228). Any other area's exceptions are fixed by its text, so only the
    // DM changes them
    private static final Set<String> DESIGNATES = Set.of("spirit guardians", "cordon of arrows");

    // Areas a creature's every entry acts on, with no "for the first time on a turn": Web's "enters them during its
    // turn" (PHB p.287) and Grease's "A creature that enters the area" (PHB p.246)
    private static final Set<String> EVERY_ENTRY = Set.of("web", "grease");

    // Areas drawn on the map that prompt no one: Fog Cloud only makes its area heavily obscured (PHB p.243), so its
    // blinded stays the DM's to apply with the spell's own use
    private static final Set<String> NO_PROMPTS = Set.of("fog cloud");

    private final SpellEffects spellEffects;

    /**
     * A spell's lasting area: its shape, the moments it acts and whether entering it acts for each 5 feet moved.
     *
     * @param spell            the spell's name
     * @param area             its shape, size and origin
     * @param triggers         the moments it acts on a creature
     * @param repeatableEnter  entering it acts once for each 5 feet moved in it, as Spike Growth's 2d4 (PHB p.277)
     * @param entersWhenMoved  its area moving onto a creature counts as the creature entering it (Whirlwind)
     * @param entersOnOwnTurn  only a creature's own turn counts for entering (Web)
     * @param completelyWithin a creature must be wholly inside (Stinking Cloud)
     * @param everyEntry       every entry acts, not only the first on a turn (Web, Grease)
     * @param prompts          it prompts the DM when it reaches a creature; false for one only drawn (Fog Cloud)
     */
    public record Lasting(String spell, Area area, Set<SpellTrigger> triggers, boolean repeatableEnter,
                          boolean entersWhenMoved, boolean entersOnOwnTurn, boolean completelyWithin,
                          boolean everyEntry, boolean prompts) {

        /** Whether the area follows its caster's token, as Spirit Guardians' does. */
        public boolean followsCaster() {
            return area.origin() == AreaOrigin.SELF;
        }

        /** Whether the area needs a placement to be drawn: anything but a Self sphere or cylinder. */
        public boolean needsPlacement() {
            return area.origin() == AreaOrigin.POINT
                    || area.shape() != AreaShape.SPHERE && area.shape() != AreaShape.CYLINDER;
        }
    }

    /** The spell's lasting area, or empty for a spell whose area doesn't stay or that has none. */
    public Optional<Lasting> of(String spellName) {
        if (spellName == null) {
            return Optional.empty();
        }
        // Read once per transaction, as the Battle Map's board is (MapPositions.cached): the spell data is the
        // database's, which a DM's edit or a data load may change while the server runs, so nothing is kept longer
        String key = spellName.toLowerCase(Locale.ROOT);
        return TransactionMemo.get(new Key(key), () -> read(spellName, key));
    }

    // The transaction memo's key for a spell's lasting area
    private record Key(String spell) {
    }

    /**
     * Whether the spell's area never acts on its own caster, which it always leaves alone (review 25 recheck L-N5):
     * Spirit Guardians' spirits that "flit around you" (PHB p.278), Guardian of Faith's "creature hostile to you" (PHB
     * p.246) and Cordon of Arrows' "creature other than you" (PHB p.228).
     */
    public static boolean sparesCaster(String spellName) {
        String key = spellName.toLowerCase(Locale.ROOT);
        return SPARES_ALLIES.contains(key) || SPARES_CASTER.contains(key);
    }

    /** Whether the spell's caster chooses the creatures its area leaves alone (Spirit Guardians, Cordon of Arrows). */
    public static boolean designates(String spellName) {
        return spellName != null && DESIGNATES.contains(spellName.toLowerCase(Locale.ROOT));
    }

    private Optional<Lasting> read(String spellName, String key) {
        if (NOT_AN_AREA.contains(key)) {
            return Optional.empty();
        }
        List<SpellTrigger> triggers;
        try {
            triggers = spellEffects.effectUse(spellName).triggers();
        } catch (RuntimeException unreadable) {
            return Optional.empty();
        }
        // A trigger on the creatures with the spell's condition acts on them, not on an area (D199)
        if (triggers == null || triggers.isEmpty() || triggers.stream()
                .anyMatch(when -> !spellEffects.conditionedTriggers(spellName, when).isEmpty())) {
            return Optional.empty();
        }
        Area area = GIVEN.get(key);
        if (area == null) {
            Targeting targeting = spellEffects.targeting(spellName);
            if (targeting == null || targeting.area() == null || Boolean.FALSE.equals(targeting.areaOnCast())) {
                return Optional.empty();
            }
            area = targeting.area();
        }
        boolean repeatable = triggers.contains(SpellTrigger.ENTER)
                && spellEffects.triggerRules(spellName, SpellTrigger.ENTER).repeatable();
        return Optional.of(new Lasting(spellName, area, Set.copyOf(triggers), repeatable,
                ENTERS_WHEN_MOVED.contains(key), ENTERS_ON_OWN_TURN.contains(key), COMPLETELY_WITHIN.contains(key),
                EVERY_ENTRY.contains(key), !NO_PROMPTS.contains(key)));
    }

    /**
     * The area a new Spell Effect starts with (D246 phase 5): the cast's placement, and for Spirit Guardians and
     * Guardian of Faith the caster and its allies left out, for Cordon of Arrows the caster.
     */
    public LastingArea start(Encounter encounter, EncounterParticipant caster, String spellName,
                             AreaPlacement placement) {
        String key = spellName.toLowerCase(Locale.ROOT);
        List<UUID> unaffected = new ArrayList<>();
        if (sparesCaster(spellName)) {
            unaffected.add(caster.getId());
        }
        if (SPARES_ALLIES.contains(key)) {
            String side = CreatureStats.allegiance(caster);
            encounter.getParticipants().stream()
                    .filter(p -> !p.getId().equals(caster.getId()) && side.equals(CreatureStats.allegiance(p)))
                    .forEach(p -> unaffected.add(p.getId()));
        }
        return new LastingArea(placement, unaffected);
    }

    /**
     * The cells the effect's area covers on the board, or empty when it can't be worked out: a Self area whose
     * caster isn't on the map, or one that needs a placement and has none.
     */
    public Optional<Set<Footprints.Cell>> covered(MapPositions.Board board, EncounterParticipant caster,
                                                  SpellEffectEntry effect) {
        Optional<Lasting> lasting = of(effect.spell());
        if (lasting.isEmpty() || effect.area() == null) {
            return Optional.empty();
        }
        return AreaChecks.coveredCells(board, board.token(caster.getId()), lasting.get().area(),
                effect.area().placement());
    }

    /**
     * Whether the creature is in the cells: any of its cells covered, or every one when it must be wholly inside.
     * A creature not on the map is never in an area.
     */
    public static boolean inside(MapPositions.Board board, Set<Footprints.Cell> cells, GridDistance.Placed placed,
                                 boolean completely) {
        if (placed == null || cells.isEmpty()) {
            return false;
        }
        List<Footprints.Cell> footprint = Footprints.cells(board.grid(), placed.size(), placed.cell().x(),
                placed.cell().y());
        return completely ? cells.containsAll(footprint) : footprint.stream().anyMatch(cells::contains);
    }

    // The transaction memo's key for a spell's creature-type limits
    private record TypesKey(String spell) {
    }

    /**
     * Whether the effect's area can act on the creature at all (D246 phase 5): it is in the fight and not dead, isn't
     * one the area leaves alone, and is of a type the spell affects, as Healing Spirit's undead and constructs aren't
     * (XGE p.157). Who gets to act on it beyond that is the DM's, at the prompt.
     */
    public boolean affects(SpellEffectEntry effect, EncounterParticipant creature) {
        if (creature.getLifeState() == LifeState.DEAD || EncounterTurns.dismissed(creature)
                || CombatAccess.banished(creature)) {
            return false;
        }
        if (effect.area() != null && effect.area().unaffected().contains(creature.getId())) {
            return false;
        }
        Optional<SpellEffects.TypeRules> read = TransactionMemo.get(new TypesKey(effect.spell()), () -> {
            try {
                return Optional.of(spellEffects.typeRules(effect.spell()));
            } catch (RuntimeException unreadable) {
                return Optional.empty();
            }
        });
        if (read.isEmpty()) {
            return true;
        }
        SpellEffects.TypeRules types = read.get();
        String type = CreatureStats.typeForSpells(creature);
        if (type == null) {
            return true;
        }
        if (types.noEffectOn().stream().anyMatch(type::equalsIgnoreCase)) {
            return false;
        }
        return types.affectsOnly().isEmpty() || types.affectsOnly().stream().anyMatch(type::equalsIgnoreCase);
    }
}
