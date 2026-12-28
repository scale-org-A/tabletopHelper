package com.tabletophelper.encounter.internal;

import com.tabletophelper.character.state.Feature;
import com.tabletophelper.character.state.SpellSlot;
import com.tabletophelper.encounter.EncounterParticipant;
import com.tabletophelper.encounter.dto.AreaPromptRequest;
import com.tabletophelper.encounter.dto.AttackCost;
import com.tabletophelper.encounter.dto.AttackRollRequest;
import com.tabletophelper.encounter.dto.CastSpellRequest;
import com.tabletophelper.encounter.dto.CastSpellResponse;
import com.tabletophelper.encounter.dto.MonsterActionRequest;
import com.tabletophelper.encounter.dto.RepeatSpellEffectRequest;
import com.tabletophelper.encounter.dto.SpellEffectAreaRequest;
import com.tabletophelper.encounter.dto.SpellOption;
import com.tabletophelper.encounter.dto.Targeting;
import com.tabletophelper.encounter.state.AreaPlacement;
import com.tabletophelper.encounter.state.AreaPrompt;
import com.tabletophelper.encounter.state.ConditionEntry;
import com.tabletophelper.encounter.state.SpellEffectEntry;
import com.tabletophelper.monster.MonsterTemplates;
import com.tabletophelper.reference.Item;
import com.tabletophelper.rules.combat.SpellTrigger;
import com.tabletophelper.rules.grid.GridDistance;
import com.tabletophelper.rules.grid.RangeType;
import com.tabletophelper.shared.ConflictException;
import com.tabletophelper.shared.ForbiddenException;
import com.tabletophelper.shared.JacksonDefaults;
import com.tabletophelper.shared.ValidationException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.tabletophelper.encounter.internal.CombatFixture.weapon;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The Battle Map's review fixes (D246): range extenders on the server, melee as the attack's kind and "within 5 feet" as
 * the map measures it, opportunity attacks, the players' spared lists, stale and repeated area prompts, and undo's
 * merge of the prompts. Squares are 5 ft on a 40 × 40 map, every diagonal 5 ft.
 */
class MapReviewFixesTest {

    private static final Map<String, JsonNode> SPELLS = new HashMap<>();
    private static final Map<String, JsonNode> MONSTERS = new HashMap<>();
    private static final String FIRE_BOLT = """
            {"spellName": "Fire Bolt", "spellLevel": 0, "deliveryMethod": "SPELL_ATTACK", "spellAttackType": "RANGED",
             "effects": [{"effectType": "DAMAGE", "damageDice": "1d10", "damageType": "fire"}]}""";

    private CombatFixture f;
    private EncounterParticipant wizard;
    private UUID wizardPlayer;

    @BeforeAll
    static void readData() throws IOException {
        try (InputStream in = MapReviewFixesTest.class.getResourceAsStream(
                "/data/spell-effects/spell-effect-definitions.json")) {
            for (JsonNode definition : JacksonDefaults.mapper().readTree(in)) {
                SPELLS.put(definition.path("spellName").asString(), definition);
            }
        }
        try (InputStream in = MapReviewFixesTest.class.getResourceAsStream(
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
        wizardPlayer = f.playerControlling(wizard);
        f.turnOf(wizard);
        wizard.setSpellAttackBonus(5);
        wizard.setSpellSaveDc(15);
        wizard.setSpellcastingAbility("INT");
        wizard.setSpellSlotsCurrent(Map.of("1", new SpellSlot(4, 0), "2", new SpellSlot(3, 0),
                "3", new SpellSlot(3, 0)));
        f.openMap();
        f.place(wizard, 0, 0);
    }

    private void fireBolt(String name, String range) {
        f.spell(name, 0, FIRE_BOLT.replace("Fire Bolt", name)).setRangeDistance(range);
        f.knows(wizard, name);
    }

    private void shipped(String name, String range) {
        JsonNode definition = SPELLS.get(name);
        f.spell(name, definition.path("spellLevel").asInt(), definition.toString()).setRangeDistance(range);
        f.knows(wizard, name);
    }

    private static CastSpellRequest request(String spell, int slotLevel, EncounterParticipant... targets) {
        CastSpellRequest request = new CastSpellRequest();
        request.setSpellName(spell);
        request.setSlotLevel(slotLevel);
        request.setTargetIds(Arrays.stream(targets).map(EncounterParticipant::getId).toList());
        return request;
    }

    private CastSpellResponse cast(CastSpellRequest request, UUID userId, int... rolls) {
        f.dice.script(rolls);
        return f.spellcasting.castSpell(f.encounterId(), request, wizard.getId(), userId);
    }

    private static Feature feat(String name) {
        return new Feature(name, null, "Feat");
    }

    private static ConditionEntry condition(String name) {
        return ConditionEntry.manual(name, null, 1);
    }

    private String entryAbout(EncounterParticipant target) {
        return f.entriesAbout(target).getLast().getDescription();
    }

    @Nested
    @DisplayName("Range extenders (rules H1)")
    class RangeExtenders {

        @Test
        @DisplayName("Spell Sniper doubles a spell attack's range for the refusal and in the spell's option (PHB p.170)")
        void spellSniper() {
            fireBolt("Fire Bolt", "120 feet");
            EncounterParticipant goblin = f.monster("Goblin", 7, 15);
            f.place(goblin, 25, 0);
            assertThrows(ConflictException.class, () -> cast(request("Fire Bolt", 0, goblin), wizardPlayer));

            wizard.getCharacter().setFeatures(List.of(feat("Spell Sniper")));
            cast(request("Fire Bolt", 0, goblin), wizardPlayer, 1);

            assertTrue(entryAbout(goblin).contains("miss"), entryAbout(goblin));
            Targeting targeting = option("Fire Bolt").targeting();
            assertEquals(240, targeting.rangeFeet());
            assertEquals("RANGED", targeting.spellAttack());
        }

        @Test
        @DisplayName("Eldritch Spear makes Eldritch Blast's range 300 feet (PHB p.111)")
        void eldritchSpear() {
            fireBolt("Eldritch Blast", "120 feet");
            EncounterParticipant goblin = f.monster("Goblin", 7, 15);
            f.place(goblin, 30, 0);
            assertThrows(ConflictException.class, () -> cast(request("Eldritch Blast", 0, goblin), wizardPlayer));

            wizard.getCharacter().setFeatures(List.of(new Feature("Eldritch Spear", null, "Eldritch Invocation")));
            cast(request("Eldritch Blast", 0, goblin), wizardPlayer, 1);

            assertTrue(entryAbout(goblin).contains("miss"), entryAbout(goblin));
            assertEquals(300, option("Eldritch Blast").targeting().rangeFeet());
        }

        @Test
        @DisplayName("Distant Spell doubles a range of 5 feet or more and makes Touch 30 feet (PHB p.102)")
        void distantSpell() {
            Targeting touch = RangeChecks.extended(Targeting.of(RangeType.TOUCH, null, null, null), wizard,
                    "Cure Wounds", true);
            assertEquals(RangeType.DISTANCE, touch.rangeType());
            assertEquals(30, touch.rangeFeet());
            assertEquals(240, RangeChecks.extended(Targeting.of(RangeType.DISTANCE, 120, null, null), wizard,
                    "Fire Bolt", true).rangeFeet());
            assertEquals(120, RangeChecks.extended(Targeting.of(RangeType.DISTANCE, 120, null, null), wizard,
                    "Fire Bolt", false).rangeFeet());
        }

        @Test
        @DisplayName("A familiar within 100 ft of its caster delivers a touch spell to a creature beside it (PHB p.240)")
        void familiarDelivers() {
            EncounterParticipant fighter = f.player("Fighter", 30, 16);
            EncounterParticipant owl = f.monster("Owl", 1, 11);
            f.place(fighter, 10, 0);
            f.place(owl, 9, 0);
            MapPositions.Board board = f.mapPositions.of(f.encounter).orElseThrow();
            Targeting touch = Targeting.of(RangeType.TOUCH, null, null, null);

            RangeChecks.requireSpellRange(board, wizard, "Cure Wounds", touch, List.of(fighter), List.of(), null,
                    false, false, List.of(owl));

            assertThrows(ConflictException.class, () -> RangeChecks.requireSpellRange(board, wizard, "Cure Wounds",
                    touch, List.of(fighter), List.of(), null, false, false, List.of()));
            f.place(owl, 30, 0);
            MapPositions.Board moved = f.mapPositions.of(f.encounter).orElseThrow();
            assertThrows(ConflictException.class, () -> RangeChecks.requireSpellRange(moved, wizard, "Cure Wounds",
                    touch, List.of(fighter), List.of(), null, false, false, List.of(owl)));
        }

        private SpellOption option(String name) {
            return f.spellcasting.spellOptions(f.encounterId(), wizard.getId(), wizardPlayer).stream()
                    .filter(option -> option.name().equals(name)).findFirst().orElseThrow();
        }
    }

    @Nested
    @DisplayName("Weapon attacks on the map (rules H2, M7; opportunity attacks)")
    class WeaponAttacks {

        private EncounterParticipant rogue;
        private UUID rogueUser;

        @BeforeEach
        void setUp() {
            rogue = f.player("Rogue", 30, 14);
            rogueUser = f.playerControlling(rogue);
            f.turnOf(rogue);
            f.weapons(
                    weapon("Longsword", "Melee Weapon", "martial", "1d8", "slashing", "V"),
                    ranged(weapon("Longbow", "Ranged Weapon", "martial", "1d8", "piercing", "A", "H", "2H"),
                            "150/600"));
            CombatFixture.carries(rogue, List.of(), "Longsword", "Longbow");
            f.place(rogue, 0, 10);
        }

        private static Item ranged(Item weapon, String range) {
            weapon.setProperties(weapon.getProperties().replace("]}", "], \"range\": \"" + range + "\"}"));
            return weapon;
        }

        private void attack(EncounterParticipant target, String weapon, AttackCost cost, int... rolls) {
            AttackRollRequest request = new AttackRollRequest();
            request.setTargetId(target.getId());
            request.setWeapon(weapon);
            request.setCost(cost);
            f.dice.script(rolls);
            f.attacks.rollAttack(f.encounterId(), request, rogue.getId(), rogueUser);
        }

        @Test
        @DisplayName("Sharpshooter takes long range's disadvantage away (PHB p.170)")
        void sharpshooter() {
            EncounterParticipant ogre = f.monster("Ogre", 59, 11);
            f.place(ogre, 31, 10);
            rogue.getCharacter().setFeatures(List.of(feat("Sharpshooter")));

            attack(ogre, "Longbow", null, 15, 3);

            assertFalse(entryAbout(ogre).contains("long range"), entryAbout(ogre));
        }

        @Test
        @DisplayName("An opportunity attack is made as the creature leaves reach: never refused, and melee within 5 ft")
        void opportunityAttack() {
            EncounterParticipant goblin = f.monster("Goblin", 30, 15);
            goblin.setActiveConditions(new ArrayList<>(List.of(condition("prone"))));
            f.turnOf(goblin);
            f.place(goblin, 3, 10);

            attack(goblin, "Longsword", AttackCost.REACTION, 15, 2, 3);

            assertTrue(entryAbout(goblin).contains("target prone within 5 ft"), entryAbout(goblin));
            assertFalse(entryAbout(goblin).contains("disadvantage"), entryAbout(goblin));
        }

        @Test
        @DisplayName("A bugbear's Long-Limbed reach is 5 ft greater on its own turn (VGM p.119)")
        void longLimbed() {
            EncounterParticipant goblin = f.monster("Goblin", 30, 15);
            f.place(goblin, 2, 10);
            assertThrows(ConflictException.class, () -> attack(goblin, "Longsword", null));

            rogue.getCharacter().setFeatures(List.of(new Feature("Long-Limbed", null, "Race")));
            attack(goblin, "Longsword", null, 1);

            assertTrue(entryAbout(goblin).contains("miss"), entryAbout(goblin));
        }

        @Test
        @DisplayName("A bow shot from beside an azer isn't a melee hit: no Heated Body prompt; a sword's is (MM p.22)")
        void heatedBodyOnlyForMelee() {
            EncounterParticipant azer = f.monster("Azer", 39, 5);
            azer.getMonster().setActionTemplates(MonsterTemplates.of(MONSTERS.get("Azer")));
            f.place(azer, 1, 10);

            attack(azer, "Longbow", null, 15, 15, 3);
            assertTrue(AreaPrompts.open(f.encounter).isEmpty());

            CombatFixture.newTurn(rogue);
            attack(azer, "Longsword", null, 15, 3);
            assertEquals(AreaPrompt.Kind.TOUCH, AreaPrompts.open(f.encounter).getFirst().kind());
        }
    }

    @Nested
    @DisplayName("Within 5 ft from the map for spell and monster attacks (rules M2, M3)")
    class WithinFive {

        @Test
        @DisplayName("A ranged spell attack beside a paralyzed creature is a critical hit (PHB p.291)")
        void adjacentSpellAttackCrits() {
            fireBolt("Fire Bolt", "120 feet");
            EncounterParticipant goblin = f.monster("Goblin", 30, 15);
            goblin.setActiveConditions(new ArrayList<>(List.of(condition("paralyzed"))));
            f.place(goblin, 1, 0);

            // Advantage against the paralyzed goblin: 15 and 15; the critical's 2d10: 3 and 3
            cast(request("Fire Bolt", 0, goblin), wizardPlayer, 15, 15, 3, 3);

            assertEquals(0, f.dice.remaining());
            assertEquals(24, goblin.getHpCurrent());
        }

        @Test
        @DisplayName("A ranged spell attack beside a hostile creature has disadvantage (PHB p.195)")
        void closeCombatSpellAttack() {
            fireBolt("Fire Bolt", "120 feet");
            EncounterParticipant goblin = f.monster("Goblin", 30, 15);
            EncounterParticipant orc = f.monster("Orc", 15, 13);
            f.place(goblin, 4, 0);
            f.place(orc, 1, 1);

            cast(request("Fire Bolt", 0, goblin), wizardPlayer, 15, 2);

            assertTrue(entryAbout(goblin).contains("disadvantage: hostile creature within 5 ft"), entryAbout(goblin));
            assertEquals(30, goblin.getHpCurrent());
        }

        @Test
        @DisplayName("A monster's reach-10 claw at a paralyzed creature 10 ft away is no critical; beside it, it is")
        void monsterReach() {
            EncounterParticipant wolf = f.monster("Wolf", 11, 13);
            wolf.getMonster().setActionTemplates(MonsterTemplates.parse("""
                    {"actions": [
                       {"name": "Claw", "deliveryMethod": "ATTACK_ROLL", "attackBonus": 4,
                        "attackType": "MELEE_WEAPON", "reach": 10,
                        "effects": [{"effectType": "DAMAGE", "damageDice": "1d4", "damageType": "slashing"}]}]}"""));
            EncounterParticipant goblin = f.monster("Goblin", 30, 10);
            goblin.setActiveConditions(new ArrayList<>(List.of(condition("paralyzed"))));
            f.turnOf(wolf);
            f.place(wolf, 0, 20);
            f.place(goblin, 2, 20);

            claw(wolf, goblin, 15, 15, 2);
            assertEquals(0, f.dice.remaining());
            assertEquals(28, goblin.getHpCurrent());

            CombatFixture.newTurn(wolf);
            f.place(goblin, 1, 20);
            claw(wolf, goblin, 15, 15, 2, 2);
            assertEquals(0, f.dice.remaining());
            assertEquals(24, goblin.getHpCurrent());
        }

        private void claw(EncounterParticipant wolf, EncounterParticipant target, int... rolls) {
            f.dice.script(rolls);
            f.monsterActions.monsterAction(f.encounterId(), new MonsterActionRequest(wolf.getId(), "Claw", "ACTION",
                    List.of(target.getId()), null, null, null, null), f.dmUserId);
        }
    }

    @Test
    @DisplayName("A cube centred on its point is measured to its middle, not its near face (XGE p.155, rules L1)")
    void centredCube() {
        shipped("Erupting Earth", "120 feet");
        CastSpellRequest right = request("Erupting Earth", 3);
        // Its near face 120 ft away, pointing away: its middle, on the line between two squares, is 125 ft away as
        // a point is measured
        right.setArea(new AreaPlacement(120, 2.5, 0));

        ConflictException refused = assertThrows(ConflictException.class, () -> cast(right, wizardPlayer));

        assertTrue(refused.getMessage().startsWith("Erupting Earth's centre is 125 ft from Wizard"),
                refused.getMessage());
        CastSpellRequest back = request("Erupting Earth", 3);
        back.setArea(new AreaPlacement(120, 2.5, 180));
        cast(back, wizardPlayer, 1, 1, 1, 1, 1, 1);
        assertTrue(f.spellEffects.targeting("Erupting Earth").area().centredOnPoint());
    }

    @Test
    @DisplayName("Which creatures an area's cast affects: Destructive Wave's chosen, Guardian of Faith's none (D246)")
    void areaTargets() {
        shipped("Destructive Wave", "Self (30-foot radius)");
        shipped("Guardian of Faith", "30 feet");
        shipped("Fireball", "150 feet");

        assertEquals("CHOSEN", f.spellEffects.targeting("Destructive Wave").areaTargets());
        assertEquals("NONE", f.spellEffects.targeting("Guardian of Faith").areaTargets());
        assertEquals(null, f.spellEffects.targeting("Fireball").areaTargets());
    }

    @Test
    @DisplayName("Ice Knife's burst is in the cast's results with its target's attack (browser M5, XGE p.157)")
    void iceKnifeResults() {
        shipped("Ice Knife", "60 feet");
        EncounterParticipant ogre = f.monster("Ogre", 60, 11);
        f.place(ogre, 10, 0);

        // 15 hits, 1d10 6; the burst's 2d6 3 and 3; the ogre's save 5 fails
        CastSpellResponse response = cast(request("Ice Knife", 1, ogre), wizardPlayer, 15, 6, 3, 3, 5);

        assertEquals(2, response.getTargets().size());
        assertEquals("hit", response.getTargets().get(0).getOutcome());
        assertEquals(6, response.getTargets().get(1).getDamage());
    }

    @Nested
    @DisplayName("Lasting areas (backend H/M, rules lows)")
    class LastingAreaPrompts {

        private EncounterParticipant goblin;

        @BeforeEach
        void setUp() {
            goblin = f.monster("Goblin", 30, 12);
            f.place(goblin, 30, 30);
        }

        private SpellEffectEntry castArea(String spell, int slotLevel, AreaPlacement area) {
            CastSpellRequest request = request(spell, slotLevel);
            request.setArea(area);
            if (spell.equals("Spirit Guardians")) {
                request.setOption("radiant");
            }
            f.dice.script(ones(60));
            f.spellcasting.castSpell(f.encounterId(), request, wizard.getId(), f.dmUserId);
            return EffectApplier.effects(wizard).stream().filter(e -> e.spell().equals(spell)).findFirst()
                    .orElseThrow();
        }

        private static int[] ones(int count) {
            int[] rolls = new int[count];
            Arrays.fill(rolls, 1);
            return rolls;
        }

        private static AreaPlacement at(int x, int y) {
            return new AreaPlacement(x * 5 + 2.5, y * 5 + 2.5, 0);
        }

        private void move(EncounterParticipant creature, int x, int y) {
            GridDistance.Placed before = f.mapPositions.of(f.encounter).orElseThrow().token(creature.getId());
            f.place(creature, x, y);
            f.areaPrompts.afterMove(f.encounter, creature.getId(), before);
        }

        private AreaPromptService service() {
            return new AreaPromptService(f.access, f.encounterCommands, f.encounterRepository, f.encounterService,
                    f.effectApplier, f.resolver, f.stats, f.lastingAreas, f.areaPrompts, f.combatLog);
        }

        private SpellEffectAreaRequest areaRequest(SpellEffectEntry effect, AreaPlacement placement,
                                                   List<UUID> unaffected) {
            SpellEffectAreaRequest request = new SpellEffectAreaRequest();
            request.setParticipantId(wizard.getId());
            request.setEffectId(effect.id());
            request.setPlacement(placement);
            request.setUnaffectedIds(unaffected);
            return request;
        }

        @Test
        @DisplayName("A player chooses whom only a designating spell leaves alone; hidden choices stay, and the log says")
        void playersSparedList() {
            shipped("Spike Growth", "150 feet");
            SpellEffectEntry spikes = castArea("Spike Growth", 2, at(20, 20));
            assertThrows(ForbiddenException.class, () -> service().setArea(f.encounterId(),
                    areaRequest(spikes, null, List.of(goblin.getId())), wizardPlayer));

            shipped("Spirit Guardians", "Self");
            EncounterParticipant lurker = f.monster("Lurker", 10, 12);
            lurker.setIsVisibleToPlayers(false);
            SpellEffectEntry guardians = castArea("Spirit Guardians", 3, null);
            service().setArea(f.encounterId(), areaRequest(guardians, null, List.of(wizard.getId(), lurker.getId())),
                    f.dmUserId);

            service().setArea(f.encounterId(), areaRequest(guardians, null, List.of(wizard.getId(), goblin.getId())),
                    wizardPlayer);

            List<UUID> spared = EffectApplier.effects(wizard).stream().filter(e -> e.id().equals(guardians.id()))
                    .findFirst().orElseThrow().area().unaffected();
            assertTrue(spared.containsAll(List.of(wizard.getId(), goblin.getId(), lurker.getId())), spared.toString());
            assertTrue(f.descriptions().stream().anyMatch(line -> line != null
                    && line.contains("Wizard changes whom Wizard's Spirit Guardians leaves alone: now Goblin")),
                    f.descriptions().toString());
            assertFalse(f.descriptions().stream().anyMatch(line -> line != null
                    && line.contains("leaves alone") && line.contains("Lurker")));
        }

        @Test
        @DisplayName("Spirit Guardians always leaves its caster alone, whoever sends the list (recheck L-N5, PHB p.278)")
        void casterAlwaysSpared() {
            shipped("Spirit Guardians", "Self");
            SpellEffectEntry guardians = castArea("Spirit Guardians", 3, null);

            service().setArea(f.encounterId(), areaRequest(guardians, null, List.of(goblin.getId())), wizardPlayer);
            List<UUID> afterPlayer = EffectApplier.effects(wizard).stream()
                    .filter(e -> e.id().equals(guardians.id())).findFirst().orElseThrow().area().unaffected();
            assertTrue(afterPlayer.containsAll(List.of(wizard.getId(), goblin.getId())), afterPlayer.toString());
            assertFalse(f.descriptions().stream().anyMatch(line -> line != null && line.contains("leaves alone")
                    && line.contains("no longer") && line.substring(line.indexOf("no longer")).contains("Wizard")),
                    f.descriptions().toString());

            service().setArea(f.encounterId(), areaRequest(guardians, null, List.of()), f.dmUserId);
            List<UUID> afterDm = EffectApplier.effects(wizard).stream()
                    .filter(e -> e.id().equals(guardians.id())).findFirst().orElseThrow().area().unaffected();
            assertEquals(List.of(wizard.getId()), afterDm);
        }

        @Test
        @DisplayName("Moving an area off a creature drops its unanswered prompt for it (browser L7)")
        void stalePromptsDropped() {
            shipped("Moonbeam", "120 feet");
            SpellEffectEntry beam = castArea("Moonbeam", 2, at(10, 10));
            move(goblin, 10, 10);
            assertEquals(1, AreaPrompts.open(f.encounter).size());

            service().setArea(f.encounterId(), areaRequest(beam, at(25, 25), null), f.dmUserId);

            assertTrue(AreaPrompts.open(f.encounter).isEmpty());
        }

        @Test
        @DisplayName("A trigger answering a prompt that has gone, or another effect's, is refused")
        void promptChecked() {
            shipped("Moonbeam", "120 feet");
            SpellEffectEntry beam = castArea("Moonbeam", 2, at(10, 10));
            RepeatSpellEffectRequest request = new RepeatSpellEffectRequest();
            request.setEffectId(beam.id());
            request.setTargetIds(List.of(goblin.getId()));
            request.setTrigger(SpellTrigger.ENTER);
            request.setPromptId(UUID.randomUUID());

            ConflictException gone = assertThrows(ConflictException.class,
                    () -> f.spellcasting.repeatSpellEffect(f.encounterId(), request, wizard.getId(), f.dmUserId));
            assertEquals(AreaPromptService.GONE, gone.getMessage());

            EncounterParticipant ghast = f.monster("Ghast", 36, 13);
            ghast.getMonster().setActionTemplates(MonsterTemplates.of(MONSTERS.get("Ghast")));
            f.place(ghast, 5, 5);
            f.place(goblin, 6, 5);
            f.areaPrompts.atTurnStart(f.encounter, goblin);
            AreaPrompt stench = AreaPrompts.open(f.encounter).stream()
                    .filter(prompt -> prompt.kind() == AreaPrompt.Kind.AURA).findFirst().orElseThrow();
            request.setPromptId(stench.id());
            assertThrows(ValidationException.class,
                    () -> f.spellcasting.repeatSpellEffect(f.encounterId(), request, wizard.getId(), f.dmUserId));
        }

        @Test
        @DisplayName("Grease prompts a creature entering it; Web each time one enters on its own turn (PHB p.246, p.287)")
        void greaseAndWeb() {
            shipped("Grease", "60 feet");
            castArea("Grease", 1, at(10, 10));
            f.turnOf(goblin);
            move(goblin, 10, 10);
            assertEquals(1, AreaPrompts.open(f.encounter).size());
            move(goblin, 30, 30);
            move(goblin, 10, 10);
            assertEquals(2, AreaPrompts.open(f.encounter).size());
        }

        @Test
        @DisplayName("Fog Cloud prompts nothing: it has no effect the prompt could apply")
        void fogCloud() {
            shipped("Fog Cloud", "120 feet");
            castArea("Fog Cloud", 1, at(10, 10));
            move(goblin, 10, 10);
            assertTrue(AreaPrompts.open(f.encounter).isEmpty());
        }

        @Test
        @DisplayName("No map, no Heated Body prompt: the DM's reminder stays")
        void noTouchPromptWithoutMap() {
            EncounterParticipant azer = f.monster("Azer", 39, 15);
            azer.getMonster().setActionTemplates(MonsterTemplates.of(MONSTERS.get("Azer")));
            f.tokens.removeIf(token -> token.getParticipantId().equals(azer.getId()));
            f.areaPrompts.meleeHit(f.encounter, goblin, azer);
            assertTrue(AreaPrompts.open(f.encounter).isEmpty());
        }
    }

    @Test
    @DisplayName("Undo takes back only the command's own prompts and marks; later ones stay (backend M1)")
    void undoMergesPrompts() {
        AreaPrompt kept = prompt();
        AreaPrompt added = prompt();
        AreaPrompt dismissed = prompt();
        AreaPrompt later = prompt();
        AreaPrompt.Mark mark = new AreaPrompt.Mark(UUID.randomUUID(), UUID.randomUUID(), "1:a");
        AreaPrompt.State before = new AreaPrompt.State(List.of(kept, dismissed), List.of());
        AreaPrompt.State after = new AreaPrompt.State(List.of(kept, added), List.of(mark));
        // Since the command: a token move's prompt, and the DM dismissed the kept one
        AreaPrompt.State now = new AreaPrompt.State(List.of(added, later), List.of(mark));

        AreaPrompt.State undone = now.undoing(before, after);

        assertEquals(List.of(dismissed, later), undone.prompts());
        assertTrue(undone.marks().isEmpty());
    }

    private static AreaPrompt prompt() {
        return new AreaPrompt(UUID.randomUUID(), AreaPrompt.Kind.SPELL_AREA, AreaPrompt.Moment.ENTER,
                List.of(UUID.randomUUID()), UUID.randomUUID(), UUID.randomUUID(), "Moonbeam", null, 1, null, null);
    }
}
