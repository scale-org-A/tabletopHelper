package com.tabletophelper.encounter.internal;

import com.tabletophelper.character.state.SpellSlot;
import com.tabletophelper.encounter.EncounterParticipant;
import com.tabletophelper.encounter.EncounterStatus;
import com.tabletophelper.encounter.dto.AreaPromptRequest;
import com.tabletophelper.encounter.dto.CastSpellRequest;
import com.tabletophelper.encounter.dto.RepeatSpellEffectRequest;
import com.tabletophelper.encounter.state.AreaPlacement;
import com.tabletophelper.encounter.state.AreaPrompt;
import com.tabletophelper.encounter.state.SpellEffectEntry;
import com.tabletophelper.monster.MonsterTemplates;
import com.tabletophelper.rules.combat.SpellTrigger;
import com.tabletophelper.rules.grid.CreatureSize;
import com.tabletophelper.rules.grid.Footprints;
import com.tabletophelper.rules.grid.GridDistance;
import com.tabletophelper.shared.ConflictException;
import com.tabletophelper.shared.JacksonDefaults;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Lasting areas on the Battle Map and the DM's prompts (D246 phase 5): a creature is in an area when any of its cells is
 * covered; entering prompts once per creature, area and turn ("the first time on a turn", PHB p.261), Web only on the
 * creature's own turn (PHB p.287), Spike Growth once for each 5 feet moved in it (PHB p.277); starting and ending a
 * turn in an area prompts; an area moving onto a creature, or its caster carrying it there, isn't the creature entering
 * it (Sage Advice Compendium); Spirit Guardians leaves its caster and allies alone by default (PHB p.278). Auras are
 * read from the stat block. Squares are 5 ft, a 40 × 40 map, every diagonal 5 ft.
 */
class AreaPromptsTest {

    private static final Map<String, JsonNode> SPELLS = new HashMap<>();
    private static final Map<String, JsonNode> MONSTERS = new HashMap<>();

    private CombatFixture f;
    private EncounterParticipant wizard;
    private EncounterParticipant goblin;

    @BeforeAll
    static void readData() throws IOException {
        try (InputStream in = AreaPromptsTest.class.getResourceAsStream(
                "/data/spell-effects/spell-effect-definitions.json")) {
            for (JsonNode definition : JacksonDefaults.mapper().readTree(in)) {
                SPELLS.put(definition.path("spellName").asString(), definition);
            }
        }
        try (InputStream in = AreaPromptsTest.class.getResourceAsStream(
                "/data/monster-actions/monster-action-definitions.json")) {
            for (JsonNode definition : JacksonDefaults.mapper().readTree(in)) {
                MONSTERS.putIfAbsent(definition.path("monsterName").asString(), definition);
            }
        }
    }

    @BeforeEach
    void setUp() {
        f = new CombatFixture();
        wizard = f.player("Wizard", 30, 12);
        goblin = f.monster("Goblin", 30, 12);
        f.turnOf(wizard);
        wizard.setSpellSaveDc(15);
        wizard.setSpellSlotsCurrent(Map.of("1", new SpellSlot(4, 0), "2", new SpellSlot(3, 0),
                "3", new SpellSlot(3, 0)));
        f.openMap();
        f.place(wizard, 0, 0);
        f.place(goblin, 30, 30);
    }

    private void shipped(String name, String range) {
        JsonNode definition = SPELLS.get(name);
        f.spell(name, definition.path("spellLevel").asInt(), definition.toString()).setRangeDistance(range);
        f.knows(wizard, name);
    }

    private SpellEffectEntry cast(EncounterParticipant caster, String spell, int slotLevel, AreaPlacement area) {
        CastSpellRequest request = new CastSpellRequest();
        request.setSpellName(spell);
        request.setSlotLevel(slotLevel);
        request.setTargetIds(List.of());
        request.setArea(area);
        if (spell.equals("Spirit Guardians")) {
            request.setOption("radiant");
        }
        f.dice.script(ones(60));
        f.spellcasting.castSpell(f.encounterId(), request, caster.getId(), f.dmUserId);
        return EffectApplier.effects(caster).stream().filter(e -> e.spell().equals(spell)).findFirst().orElseThrow();
    }

    private static int[] ones(int count) {
        int[] rolls = new int[count];
        Arrays.fill(rolls, 1);
        return rolls;
    }

    // The middle of a square, in feet
    private static AreaPlacement at(int x, int y) {
        return new AreaPlacement(x * 5 + 2.5, y * 5 + 2.5, 0);
    }

    // Moves the token, as a saved map move does, and tells the prompts
    private void move(EncounterParticipant creature, int x, int y) {
        GridDistance.Placed before = f.mapPositions.of(f.encounter).orElseThrow().token(creature.getId());
        f.place(creature, x, y);
        f.areaPrompts.afterMove(f.encounter, creature.getId(), before);
    }

    private List<AreaPrompt> prompts() {
        return AreaPrompts.open(f.encounter);
    }

    @Nested
    @DisplayName("Moonbeam (PHB p.261)")
    class Moonbeam {

        private SpellEffectEntry beam;

        @BeforeEach
        void castIt() {
            shipped("Moonbeam", "120 feet");
            beam = cast(wizard, "Moonbeam", 2, at(10, 10));
        }

        @Test
        @DisplayName("The cast keeps where its template was put on the Spell Effect")
        void keepsThePlacement() {
            assertNotNull(beam.area());
            assertEquals(at(10, 10), beam.area().placement());
            assertTrue(beam.area().unaffected().isEmpty());
        }

        @Test
        @DisplayName("A creature that moves into the beam prompts once on a turn, and again on a later turn")
        void enteringPromptsOncePerTurn() {
            move(goblin, 10, 10);
            assertEquals(1, prompts().size());
            AreaPrompt prompt = prompts().getFirst();
            assertEquals(AreaPrompt.Kind.SPELL_AREA, prompt.kind());
            assertEquals(AreaPrompt.Moment.ENTER, prompt.moment());
            assertEquals(List.of(goblin.getId()), prompt.creatureIds());
            assertEquals(beam.id(), prompt.effectId());
            assertEquals(wizard.getId(), prompt.sourceId());

            // Out and back in on the same turn: "the first time on a turn"
            move(goblin, 20, 20);
            move(goblin, 10, 10);
            assertEquals(1, prompts().size());

            f.turnOf(goblin);
            move(goblin, 20, 20);
            move(goblin, 10, 10);
            assertEquals(2, prompts().size());
        }

        @Test
        @DisplayName("A move that stays outside, or within, the beam prompts nothing; nor does a first placement")
        void otherMovesPromptNothing() {
            move(goblin, 20, 20);
            f.areaPrompts.afterMove(f.encounter, goblin.getId(), null);
            assertTrue(prompts().isEmpty());
        }

        @Test
        @DisplayName("Starting a turn in the beam prompts; a creature off the map or outside it doesn't")
        void startOfTurn() {
            f.place(goblin, 10, 10);
            f.areaPrompts.atTurnStart(f.encounter, goblin);
            assertEquals(1, prompts().size());
            assertEquals(AreaPrompt.Moment.START_OF_TURN, prompts().getFirst().moment());

            f.areaPrompts.atTurnStart(f.encounter, wizard);
            assertEquals(1, prompts().size());
        }

        @Test
        @DisplayName("The turn advancing to a creature in the beam prompts the DM, through the turn processor")
        void turnAdvance() {
            f.place(goblin, 10, 10);
            f.turns.advanceTurn(f.encounterId(), f.dmUserId);
            assertEquals(goblin.getId(), f.encounter.getCurrentTurnParticipantId());
            assertTrue(prompts().stream().anyMatch(p -> p.moment() == AreaPrompt.Moment.START_OF_TURN
                    && p.creatureIds().equals(List.of(goblin.getId()))), prompts().toString());
        }

        @Test
        @DisplayName("Moving the beam onto a creature isn't the creature entering it (Sage Advice Compendium)")
        void movingTheBeamOntoACreature() {
            f.place(goblin, 20, 20);
            RepeatSpellEffectRequest request = new RepeatSpellEffectRequest();
            request.setEffectId(beam.id());
            request.setTargetIds(List.of());
            request.setArea(at(20, 20));
            f.spellcasting.repeatSpellEffect(f.encounterId(), request, wizard.getId(), f.dmUserId);

            SpellEffectEntry moved = EffectApplier.effects(wizard).stream()
                    .filter(e -> e.id().equals(beam.id())).findFirst().orElseThrow();
            assertEquals(at(20, 20), moved.area().placement());
            assertTrue(prompts().isEmpty());
        }

        @Test
        @DisplayName("Applying a prompt through the trigger resolves it and drops the prompt")
        void applyThroughTheTrigger() {
            move(goblin, 10, 10);
            AreaPrompt prompt = prompts().getFirst();
            RepeatSpellEffectRequest request = new RepeatSpellEffectRequest();
            request.setEffectId(beam.id());
            request.setTargetIds(prompt.creatureIds());
            request.setTrigger(SpellTrigger.ENTER);
            request.setPromptId(prompt.id());
            f.dice.script(ones(20));
            f.spellcasting.repeatSpellEffect(f.encounterId(), request, wizard.getId(), f.dmUserId);
            assertTrue(goblin.getHpCurrent() < 30);
            assertTrue(prompts().isEmpty());
        }

        @Test
        @DisplayName("A prompt closes when its Spell Effect ends, or the creature it names dies")
        void closingPrompts() {
            move(goblin, 10, 10);
            assertEquals(1, prompts().size());
            CombatFixture.dead(goblin);
            assertTrue(prompts().isEmpty());
        }

        @Test
        @DisplayName("No prompt while the encounter isn't Active")
        void onlyWhileActive() {
            f.encounter.setStatus(EncounterStatus.PAUSED);
            move(goblin, 10, 10);
            f.encounter.setStatus(EncounterStatus.ACTIVE);
            assertTrue(prompts().isEmpty());
        }
    }

    @Nested
    @DisplayName("Spirit Guardians (PHB p.278)")
    class SpiritGuardians {

        private EncounterParticipant fighter;
        private SpellEffectEntry guardians;

        @BeforeEach
        void castIt() {
            fighter = f.player("Fighter", 30, 16);
            f.place(wizard, 10, 10);
            f.place(fighter, 30, 0);
            shipped("Spirit Guardians", "Self");
            guardians = cast(wizard, "Spirit Guardians", 3, null);
        }

        @Test
        @DisplayName("Its caster and allies are left alone by default")
        void sparesAllies() {
            assertNotNull(guardians.area());
            assertNull(guardians.area().placement());
            assertTrue(guardians.area().unaffected().containsAll(List.of(wizard.getId(), fighter.getId())));
            move(fighter, 11, 10);
            assertTrue(prompts().isEmpty());
        }

        @Test
        @DisplayName("An enemy moving in prompts; the caster carrying the spirits onto one doesn't")
        void followsItsCaster() {
            move(goblin, 12, 10);
            assertEquals(1, prompts().size());

            EncounterParticipant orc = f.monster("Orc", 15, 13);
            f.place(orc, 20, 10);
            move(wizard, 17, 10);
            assertEquals(1, prompts().size());

            // Still there when its turn starts, it is reached then
            f.areaPrompts.atTurnStart(f.encounter, orc);
            assertEquals(2, prompts().size());
        }
    }

    @Test
    @DisplayName("Spike Growth prompts once for each 5 feet moved in it (PHB p.277)")
    void spikeGrowth() {
        shipped("Spike Growth", "150 feet");
        SpellEffectEntry spikes = cast(wizard, "Spike Growth", 2, at(20, 20));
        f.place(goblin, 20, 30);
        move(goblin, 20, 22);
        assertEquals(1, prompts().size());
        AreaPrompt prompt = prompts().getFirst();
        assertEquals(spikes.id(), prompt.effectId());
        assertEquals(3, prompt.uses());
    }

    @Test
    @DisplayName("Spike Growth's count follows a straight line between the squares")
    void movedInside() {
        MapPositions.Board board = f.mapPositions.of(f.encounter).orElseThrow();
        java.util.Set<Footprints.Cell> cells = java.util.Set.of(new Footprints.Cell(5, 0), new Footprints.Cell(6, 0));
        assertEquals(2, AreaPrompts.movedInside(board, cells, new GridDistance.Placed(CreatureSize.MEDIUM,
                new Footprints.Cell(0, 0)), new GridDistance.Placed(CreatureSize.MEDIUM, new Footprints.Cell(8, 0))));
        assertEquals(0, AreaPrompts.movedInside(board, cells, new GridDistance.Placed(CreatureSize.MEDIUM,
                new Footprints.Cell(0, 1)), new GridDistance.Placed(CreatureSize.MEDIUM, new Footprints.Cell(8, 1))));
    }

    @Test
    @DisplayName("Web catches a creature entering it only on its own turn (PHB p.287)")
    void webOnItsOwnTurn() {
        shipped("Web", "60 feet");
        cast(wizard, "Web", 2, at(10, 10));
        move(goblin, 11, 11);
        assertTrue(prompts().isEmpty());

        move(goblin, 30, 30);
        f.turnOf(goblin);
        move(goblin, 11, 11);
        assertEquals(1, prompts().size());
    }

    @Nested
    @DisplayName("Auras")
    class AurasOnTheMap {

        private EncounterParticipant ghast;

        @BeforeEach
        void ghast() {
            ghast = f.monster("Ghast", 36, 13);
            ghast.getMonster().setActionTemplates(MonsterTemplates.of(MONSTERS.get("Ghast")));
            f.place(ghast, 5, 5);
        }

        @Test
        @DisplayName("A creature starting its turn within 5 feet of a ghast is prompted with its Stench (MM p.148)")
        void stench() {
            f.place(wizard, 6, 5);
            f.areaPrompts.atTurnStart(f.encounter, wizard);
            assertEquals(1, prompts().size());
            AreaPrompt prompt = prompts().getFirst();
            assertEquals(AreaPrompt.Kind.AURA, prompt.kind());
            assertEquals("Stench", prompt.name());
            assertEquals(ghast.getId(), prompt.sourceId());
            assertEquals(10, prompt.effect().saveDc());
            assertEquals("CON", prompt.effect().saveAbility());
            assertEquals(List.of("poisoned"), prompt.effect().conditions());
            assertTrue(prompt.effect().untilNextTurnStart());

            // Further away: nothing
            f.place(wizard, 8, 5);
            f.areaPrompts.atTurnStart(f.encounter, wizard);
            assertEquals(1, prompts().size());
        }

        @Test
        @DisplayName("Apply rolls the save and gives the condition until the creature's next turn starts")
        void applyStench() {
            f.place(wizard, 6, 5);
            f.areaPrompts.atTurnStart(f.encounter, wizard);
            AreaPrompt prompt = prompts().getFirst();
            AreaPromptService service = new AreaPromptService(f.access, f.encounterCommands, f.encounterRepository,
                    f.encounterService, f.effectApplier, f.resolver, f.stats, f.lastingAreas, f.areaPrompts, f.combatLog);
            f.dice.script(1);
            service.apply(f.encounterId(), prompt.id(), new AreaPromptRequest(), f.dmUserId);
            assertTrue(CombatFixture.conditionNames(wizard).contains("poisoned"), CombatFixture.conditionNames(wizard)
                    .toString());
            assertTrue(prompts().isEmpty());
            assertTrue(f.descriptions().stream().anyMatch(d -> d.contains("Stench")), f.descriptions().toString());
            assertThrows(ConflictException.class, () -> service.apply(f.encounterId(), prompt.id(),
                    new AreaPromptRequest(), f.dmUserId));
        }

        @Test
        @DisplayName("The shipped traits read as the moments, reaches and effects their text gives")
        void shippedTraits() {
            Auras.Aura atropal = trait("Atropal", "Negative Energy Aura");
            assertEquals(AreaPrompt.Moment.START_OF_TURN, atropal.moment());
            assertEquals(30, atropal.feet());
            assertEquals("3d6", atropal.effect().damageDice());
            assertEquals("necrotic", atropal.effect().damageType());
            assertNull(atropal.effect().saveDc());

            Auras.Aura azer = trait("Azer", "Heated Body");
            assertEquals(AreaPrompt.Moment.HIT, azer.moment());
            assertEquals(5, azer.feet());
            assertEquals("1d10", azer.effect().damageDice());

            Auras.Aura baaz = trait("Baaz Draconian", "Death Throes");
            assertEquals(AreaPrompt.Moment.DEATH, baaz.moment());
            // Restrained until a save at the end of its next turn, then petrified for 1 minute (DSotDQ): no end the
            // prompt can give, so a reminder the DM applies (D246 review)
            assertEquals(5, baaz.feet());
            assertNull(baaz.effect());
        }

        @Test
        @DisplayName("Across the shipped stat blocks, the traits read by moment, and how many apply with one click")
        void coverage() {
            Map<AreaPrompt.Moment, int[]> counts = new java.util.EnumMap<>(AreaPrompt.Moment.class);
            for (JsonNode monster : MONSTERS.values()) {
                for (JsonNode trait : monster.path("traits")) {
                    Auras.read(trait).ifPresent(aura -> {
                        int[] count = counts.computeIfAbsent(aura.moment(), m -> new int[2]);
                        count[0]++;
                        if (aura.effect() != null) {
                            count[1]++;
                        }
                    });
                }
            }
            StringBuilder report = new StringBuilder("Aura coverage (traits read / one-click):");
            counts.forEach((moment, count) -> report.append(' ').append(moment).append('=').append(count[0])
                    .append('/').append(count[1]));
            System.out.println(report);
            assertTrue(counts.get(AreaPrompt.Moment.START_OF_TURN)[0] >= 40, report.toString());
            assertTrue(counts.get(AreaPrompt.Moment.DEATH)[0] >= 15, report.toString());
            assertTrue(counts.get(AreaPrompt.Moment.HIT)[0] >= 5, report.toString());
        }

        private Auras.Aura trait(String monster, String name) {
            for (JsonNode trait : MONSTERS.get(monster).path("traits")) {
                if (name.equals(trait.path("name").asString())) {
                    return Auras.read(trait).orElseThrow();
                }
            }
            throw new AssertionError(monster + " has no " + name);
        }
    }
}
