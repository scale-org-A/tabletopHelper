package com.tabletophelper.encounter.internal;

import com.tabletophelper.encounter.EncounterParticipant;
import com.tabletophelper.encounter.dto.AreaPromptRequest;
import com.tabletophelper.encounter.state.AreaPrompt;
import com.tabletophelper.encounter.state.ConditionEntry;
import com.tabletophelper.encounter.state.EndRule;
import com.tabletophelper.monster.MonsterTemplates;
import com.tabletophelper.rules.Ability;
import com.tabletophelper.rules.combat.Effect;
import com.tabletophelper.rules.grid.CreatureSize;
import com.tabletophelper.shared.JacksonDefaults;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Auras reads the traits of the shipped stat blocks that reach other creatures by distance (D246): when each acts, how
 * far it reaches, what one click applies and how long that lasts, and the creatures it leaves alone. The traits are the
 * seeded monster-action-definitions.json's own; each test names the stat block it checks.
 */
class AurasTest {

    private static final Map<String, JsonNode> MONSTERS = new HashMap<>();

    @BeforeAll
    static void readData() throws IOException {
        try (InputStream in = AurasTest.class.getResourceAsStream(
                "/data/monster-actions/monster-action-definitions.json")) {
            for (JsonNode definition : JacksonDefaults.mapper().readTree(in)) {
                MONSTERS.putIfAbsent(definition.path("monsterName").asString() + " ("
                        + definition.path("source").asString() + ")", definition);
            }
        }
    }

    // Every aura one trait gives, as "Dust Mephit (MM)", "Death Burst"
    private static List<Auras.Aura> auras(String monster, String trait) {
        JsonNode definition = MONSTERS.get(monster);
        assertNotNull(definition, monster);
        for (JsonNode entry : definition.path("traits")) {
            if (trait.equals(entry.path("name").asString())) {
                return Auras.readAll(entry);
            }
        }
        throw new AssertionError(monster + " has no trait " + trait);
    }

    private static Auras.Aura aura(String monster, String trait) {
        List<Auras.Aura> all = auras(monster, trait);
        assertEquals(1, all.size(), all.toString());
        return all.getFirst();
    }

    @Nested
    @DisplayName("How long what one click gives lasts (review M5)")
    class Ends {

        @Test
        @DisplayName("A dust mephit's blindness lasts 1 minute, with a save at the end of each turn (MM p.215)")
        void dustMephit() {
            Auras.Aura dust = aura("Dust Mephit (MM)", "Death Burst");
            assertEquals(AreaPrompt.Moment.DEATH, dust.moment());
            assertEquals(5, dust.feet());
            assertEquals(List.of("blinded"), dust.effect().conditions());
            assertEquals(10, dust.effect().durationRounds());
            assertEquals(Boolean.TRUE, dust.effect().repeatSave());
            assertNull(dust.effect().ends());
            assertFalse(dust.effect().untilNextTurnStart());
        }

        @Test
        @DisplayName("A mud mephit's restraint ends at the end of the creature's next turn, and reaches no creature "
                + "larger than Medium (MM p.216)")
        void mudMephit() {
            Auras.Aura mud = aura("Mud Mephit (MM)", "Death Burst");
            assertEquals(List.of("restrained"), mud.effect().conditions());
            assertEquals(AreaPrompt.AuraEffect.Ends.END_OF_NEXT_TURN, mud.effect().ends());
            assertFalse(mud.effect().untilNextTurnStart());
            assertEquals(CreatureSize.MEDIUM, mud.sparing().largest());
        }

        @Test
        @DisplayName("A chasme's Drone gives 1 hour's unconsciousness that damage ends, and leaves demons alone "
                + "(MM p.57)")
        void chasme() {
            Auras.Aura drone = aura("Chasme (MM)", "Drone");
            assertEquals(List.of("unconscious"), drone.effect().conditions());
            assertEquals(100, drone.effect().durationRounds());
            assertEquals(Boolean.TRUE, drone.effect().endsOnDamage());
            assertEquals(Set.of("demon"), drone.sparing().except());
        }

        @Test
        @DisplayName("A ghast's Stench lasts until the start of the creature's next turn (MM p.148), as it did")
        void ghast() {
            AreaPrompt.AuraEffect stench = aura("Ghast (MM)", "Stench").effect();
            assertEquals(AreaPrompt.AuraEffect.Ends.START_OF_NEXT_TURN, stench.ends());
            assertTrue(stench.untilNextTurnStart());
        }

        @Test
        @DisplayName("A corpse flower's incapacitation ends at the end of that turn (MTF p.127)")
        void corpseFlower() {
            Auras.Aura stench = aura("Corpse Flower (MTF)", "Stench of Death");
            assertEquals(List.of("incapacitated"), stench.effect().conditions());
            assertEquals(AreaPrompt.AuraEffect.Ends.END_OF_THIS_TURN, stench.effect().ends());
        }

        @Test
        @DisplayName("Half damage on a save is read from the words, whatever the data's flag (Magma Mephit, MM p.216)")
        void halfOnSave() {
            AreaPrompt.AuraEffect magma = aura("Magma Mephit (MM)", "Death Burst").effect();
            assertEquals("2d6", magma.damageDice());
            assertTrue(magma.halfOnSave());
            assertEquals(11, magma.saveDc());
        }

        @Test
        @DisplayName("Traits whose targets or damage the prompt can't give are reminders, applying nothing: the "
                + "closest creature, damage on later turns, a creature it chooses")
        void reminders() {
            // "the closest creature" and its 30-foot flash (DSotDQ)
            assertNull(aura("Aurak Draconian (DSotDQ)", "Death Throes").effect());
            // acid damage at the start of each of the creature's turns (DSotDQ)
            assertNull(aura("Kapak Draconian (DSotDQ)", "Death Throes").effect());
            assertNull(aura("Draconian Infiltrator (FTD)", "Death Throes").effect());
            assertNull(aura("Kobold Underling (EGW)", "Messy End").effect());
            // restrained, then petrified unless a later save succeeds (DSotDQ)
            assertNull(aura("Baaz Draconian (DSotDQ)", "Death Throes").effect());
        }

        @Test
        @DisplayName("Old stored effects read as before: untilNextTurnStart alone means the start of the next turn")
        void oldJson() {
            AreaPrompt.AuraEffect old = JacksonDefaults.mapper().readValue("""
                    {"saveAbility": "CON", "saveDc": 10, "halfOnSave": false, "damageDice": null,
                     "damageType": null, "conditions": ["poisoned"], "untilNextTurnStart": true}""",
                    AreaPrompt.AuraEffect.class);
            assertEquals(AreaPrompt.AuraEffect.Ends.START_OF_NEXT_TURN, old.ends());
            assertTrue(old.untilNextTurnStart());
            assertNull(old.durationRounds());
            assertNull(old.repeatSave());
        }

        @Test
        @DisplayName("The prompt's text names the save's DC: \"a DC 11 Dexterity saving throw\" (review browser L4)")
        void dcInText() {
            assertTrue(aura("Mud Mephit (MM)", "Death Burst").text().contains("a DC 11 Dexterity saving throw"));
            assertEquals("must make a DC 11 Dexterity saving throw",
                    Auras.withDc("must make a 11 Dexterity saving throw"));
            assertEquals("must make a DC 11 Dexterity saving throw",
                    Auras.withDc("must make a DC 11 Dexterity saving throw"));
        }
    }

    @Nested
    @DisplayName("The Effect one click applies (review M5)")
    class Applied {

        @Test
        @DisplayName("A duration and a repeated save become each condition's end")
        void durationAndSave() {
            Effect effect = AreaPromptService.effectOf("Death Burst",
                    aura("Dust Mephit (MM)", "Death Burst").effect());
            Effect.ConditionEnd end = effect.conditionEnds().get("blinded");
            assertEquals(10, end.durationRounds());
            assertEquals(Ability.CON, end.repeatSave().ability());
            assertEquals(10, end.repeatSave().dc());
        }

        @Test
        @DisplayName("Damage ending it, and the end of the aura's creature's next turn, become the condition's end")
        void damageAndSourceTurn() {
            Effect drone = AreaPromptService.effectOf("Drone", aura("Chasme (MM)", "Drone").effect());
            assertTrue(drone.conditionEnds().get("unconscious").endsOnDamage());
            AreaPrompt.AuraEffect sourceTurn = new AreaPrompt.AuraEffect("STR", 14, false, null, null,
                    List.of("restrained"), false, AreaPrompt.AuraEffect.Ends.END_OF_SOURCE_NEXT_TURN, null, null,
                    null, null);
            assertTrue(AreaPromptService.effectOf("Grip", sourceTurn).conditionEnds().get("restrained")
                    .endOfUsersTurn());
        }

        @Test
        @DisplayName("A condition to the start of the creature's next turn keeps no condition end: the turn sets it")
        void startOfNextTurn() {
            Effect stench = AreaPromptService.effectOf("Stench", aura("Ghast (MM)", "Stench").effect());
            assertTrue(stench.conditionEnds() == null || stench.conditionEnds().isEmpty());
        }

        @Test
        @DisplayName("Apply gives a mud mephit's restraint ending at the end of the creature's own turn")
        void mudMephitApplied() {
            CombatFixture f = new CombatFixture();
            EncounterParticipant wizard = f.player("Wizard", 30, 12);
            EncounterParticipant mephit = f.monster("Mud Mephit", 27, 11);
            mephit.getMonster().setActionTemplates(MonsterTemplates.of(MONSTERS.get("Mud Mephit (MM)")));
            f.turnOf(wizard);
            f.openMap();
            f.place(wizard, 0, 0);
            f.place(mephit, 1, 0);
            CombatFixture.dead(mephit);
            f.areaPrompts.died(f.encounter, mephit);
            AreaPrompt prompt = AreaPrompts.open(f.encounter).getFirst();
            assertEquals(AreaPrompt.Kind.DEATH, prompt.kind());
            AreaPromptService service = new AreaPromptService(f.access, f.encounterCommands, f.encounterRepository,
                    f.encounterService, f.effectApplier, f.resolver, f.stats, f.lastingAreas, f.areaPrompts, f.combatLog);
            f.dice.script(1);
            service.apply(f.encounterId(), prompt.id(), new AreaPromptRequest(), f.dmUserId);
            ConditionEntry restrained = wizard.getActiveConditions().stream()
                    .filter(c -> c.name().equals("restrained")).findFirst().orElseThrow();
            assertEquals(EndRule.endOfTurn(wizard.getId()), restrained.endRule());
            // Given on the wizard's own turn, it lasts to the end of the next one
            assertEquals(1, restrained.duration());
        }
    }

    @Nested
    @DisplayName("Traits acting at more than one moment (review M6)")
    class Moments {

        @Test
        @DisplayName("A drowned master's Cold Aura acts at the start of its turn and on a touch or melee hit (GoS)")
        void drownedMaster() {
            List<Auras.Aura> cold = auras("Drowned Master (GoS)", "Cold Aura");
            assertEquals(List.of(AreaPrompt.Moment.SOURCE_TURN_START, AreaPrompt.Moment.HIT),
                    cold.stream().map(Auras.Aura::moment).toList());
            cold.forEach(aura -> assertEquals("1d10", aura.effect().damageDice()));
        }

        @Test
        @DisplayName("A balor's Fire Aura acts at both moments, and its Death Throes when it dies (MM p.55)")
        void balor() {
            assertEquals(List.of(AreaPrompt.Moment.SOURCE_TURN_START, AreaPrompt.Moment.HIT),
                    auras("Balor (MM)", "Fire Aura").stream().map(Auras.Aura::moment).toList());
            Auras.Aura throes = aura("Balor (MM)", "Death Throes");
            assertEquals(AreaPrompt.Moment.DEATH, throes.moment());
            assertEquals(30, throes.feet());
            assertEquals("20d6", throes.effect().damageDice());
            assertTrue(throes.effect().halfOnSave());
        }

        @Test
        @DisplayName("The stat blocks whose aura traits were missing from the data now have them")
        void filled() {
            assertEquals(AreaPrompt.Moment.START_OF_TURN, aura("Pit Fiend (MM)", "Fear Aura").moment());
            assertEquals(AreaPrompt.Moment.HIT, aura("Remorhaz (MM)", "Heated Body").moment());
            assertEquals(AreaPrompt.Moment.START_OF_TURN, aura("Nightwalker (MTF)", "Annihilating Aura").moment());
            assertEquals(AreaPrompt.Moment.START_OF_TURN, aura("Dragonbone Golem (FTD)", "Fear Aura").moment());
            assertEquals(AreaPrompt.Moment.START_OF_TURN, aura("Yuan-ti Anathema (VGM)", "Ophidiophobia Aura")
                    .moment());
            assertEquals(AreaPrompt.Moment.START_OF_TURN, aura("Alkilith (MTF)", "Foment Madness").moment());
            assertEquals(AreaPrompt.Moment.START_OF_TURN, aura("Soul Monger (MTF)", "Weight of Ages").moment());
        }
    }

    @Nested
    @DisplayName("The creatures a trait leaves alone (review L4)")
    class Sparing {

        private final CombatFixture f = new CombatFixture();

        private EncounterParticipant creature(String name, String type, String tags, String size) {
            EncounterParticipant creature = f.monster(name, 10, 10);
            creature.getMonster().setType(type);
            creature.getMonster().setSubtype(tags);
            creature.getMonster().setSize(size);
            return creature;
        }

        @Test
        @DisplayName("A troglodyte's Stench spares troglodytes (MM p.290); a leucrotta's spares gnolls and "
                + "leucrottas (MPMM)")
        void stench() {
            Auras.Aura troglodyte = aura("Troglodyte (MM)", "Stench");
            assertTrue(troglodyte.spares(creature("Troglodyte", "humanoid", "troglodyte", "Medium")));
            assertFalse(troglodyte.spares(creature("Goblin", "humanoid", "goblinoid", "Small")));
            Auras.Aura leucrotta = aura("Leucrotta (MPMM)", "Stench");
            assertTrue(leucrotta.spares(creature("Gnoll", "fiend", "gnoll", "Medium")));
            assertFalse(leucrotta.spares(creature("Orc", "humanoid", "orc", "Medium")));
        }

        @Test
        @DisplayName("A corpse flower spares constructs and undead, and works while incapacitated (MTF p.127)")
        void corpseFlower() {
            Auras.Aura stench = aura("Corpse Flower (MTF)", "Stench of Death");
            assertFalse(stench.needsCapable());
            assertTrue(stench.spares(creature("Zombie", "undead", null, "Medium")));
            assertFalse(stench.spares(creature("Knight", "humanoid", "any race", "Medium")));
        }

        @Test
        @DisplayName("A meenlock's Fear Aura reaches beasts and humanoids alone (VGM p.170); a mud mephit's burst no "
                + "creature larger than Medium")
        void onlyAndSize() {
            Auras.Aura fear = aura("Meenlock (VGM)", "Fear Aura");
            assertFalse(fear.spares(creature("Wolf", "beast", null, "Medium")));
            assertTrue(fear.spares(creature("Skeleton", "undead", null, "Medium")));
            Auras.Aura mud = aura("Mud Mephit (MM)", "Death Burst");
            assertFalse(mud.spares(creature("Goblin", "humanoid", "goblinoid", "Small")));
            assertTrue(mud.spares(creature("Ogre", "giant", null, "Large")));
        }

        @Test
        @DisplayName("A nightwalker's Annihilating Aura spares undead (MTF, MPMM)")
        void nightwalker() {
            Auras.Aura aura = aura("Nightwalker (MTF)", "Annihilating Aura");
            assertTrue(aura.spares(creature("Ghoul", "undead", null, "Medium")));
            assertFalse(aura.spares(creature("Knight", "humanoid", "any race", "Medium")));
        }

        @Test
        @DisplayName("A soul monger's Weight of Ages reaches beasts and humanoids other than shadar-kai (MTF), "
                + "and in MPMM those other than elves")
        void soulMonger() {
            Auras.Aura mtf = aura("Soul Monger (MTF)", "Weight of Ages");
            assertTrue(mtf.spares(creature("Shadar-kai Gloom Weaver", "humanoid", "elf", "Medium")));
            assertTrue(mtf.spares(creature("Ghoul", "undead", null, "Medium")));
            assertFalse(mtf.spares(creature("Knight", "humanoid", "any race", "Medium")));
            Auras.Aura mpmm = aura("Shadar-kai Soul Monger (MPMM)", "Weight of Ages");
            assertTrue(mpmm.spares(creature("Drow", "humanoid", "elf", "Medium")));
            assertFalse(mpmm.spares(creature("Wolf", "beast", null, "Medium")));
        }

        @Test
        @DisplayName("\"Unless Bel is incapacitated\" makes the aura need its creature capable, not incapacitate "
                + "others (BGDIA)")
        void bel() {
            JsonNode definition = MONSTERS.get("Bel (BGDIA)");
            assertNotNull(definition);
            for (JsonNode trait : definition.path("traits")) {
                for (Auras.Aura aura : Auras.readAll(trait)) {
                    if (aura.effect() != null) {
                        assertFalse(aura.effect().conditions().contains("incapacitated"), aura.toString());
                    }
                }
            }
        }
    }

    @Nested
    @DisplayName("Traits that aren't auras or death bursts read nothing (review L5)")
    class NotAuras {

        @Test
        @DisplayName("A trait that names death or a distance without harming those near is not read")
        void falsePositives() {
            for (String[] trait : List.of(
                    new String[] {"Will-o'-Wisp (MM)", "Consume Life"},
                    new String[] {"Harrow Hound (BMT)", "Supernatural Tracker"},
                    new String[] {"Kelpie (TftYP)", "Seaweed Shape"},
                    new String[] {"Korred (VGM)", "Command Hair"},
                    new String[] {"Lesser Star Spawn Emissary (VRGR)", "Aberrant Rejuvenation"},
                    new String[] {"Ogre Howdah (MTF)", "Howdah"},
                    new String[] {"Tyrannosaurus Zombie (ToA)", "Disgorge Zombie"},
                    new String[] {"Corpse Flower (MTF)", "Corpses"})) {
                assertEquals(List.of(), auras(trait[0], trait[1]), trait[0] + " " + trait[1]);
            }
        }
    }
}
