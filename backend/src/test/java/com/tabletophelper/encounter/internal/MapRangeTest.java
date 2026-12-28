package com.tabletophelper.encounter.internal;

import com.tabletophelper.character.state.Feature;
import com.tabletophelper.character.state.SpellSlot;
import com.tabletophelper.encounter.EncounterParticipant;
import com.tabletophelper.encounter.dto.AttackRollRequest;
import com.tabletophelper.encounter.dto.CastSpellRequest;
import com.tabletophelper.encounter.dto.MonsterActionRequest;
import com.tabletophelper.encounter.state.ConditionEntry;
import com.tabletophelper.monster.MonsterTemplates;
import com.tabletophelper.reference.Item;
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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.tabletophelper.encounter.internal.CombatFixture.weapon;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The server's own range checks and distance rules on a Battle Map (D246): a player's attack, spell or creature's action
 * out of range is a 409 before anything is spent, the DM is never refused, a token off the map isn't measured, and a
 * ranged weapon attack at long range or next to a hostile creature has disadvantage (PHB p.147, p.195). Squares are 5 ft,
 * every diagonal 5 ft unless a test says otherwise.
 */
class MapRangeTest {

    private static final Map<String, JsonNode> SHIPPED = new HashMap<>();

    private CombatFixture f;
    private EncounterParticipant rogue;
    private UUID player;

    @BeforeAll
    static void readTemplates() throws IOException {
        try (InputStream in = MapRangeTest.class.getResourceAsStream(
                "/data/spell-effects/spell-effect-definitions.json")) {
            for (JsonNode definition : JacksonDefaults.mapper().readTree(in)) {
                SHIPPED.put(definition.path("spellName").asString(), definition);
            }
        }
    }

    @BeforeEach
    void setUp() {
        f = new CombatFixture();
        rogue = f.player("Rogue", 30, 14);
        player = f.playerControlling(rogue);
        f.weapons(
                weapon("Longsword", "Melee Weapon", "martial", "1d8", "slashing", "V"),
                ranged(weapon("Dagger", "Melee Weapon", "simple", "1d4", "piercing", "F", "L", "T"), "20/60"),
                ranged(weapon("Longbow", "Ranged Weapon", "martial", "1d8", "piercing", "A", "H", "2H"), "150/600"));
        CombatFixture.carries(rogue, List.of(), "Longsword", "Dagger", "Longbow");
        f.openMap();
    }

    private static Item ranged(Item weapon, String range) {
        weapon.setProperties(weapon.getProperties().replace("]}", "], \"range\": \"" + range + "\"}"));
        return weapon;
    }

    private static AttackRollRequest weaponRequest(EncounterParticipant target, String weapon) {
        AttackRollRequest request = new AttackRollRequest();
        request.setTargetId(target.getId());
        request.setWeapon(weapon);
        return request;
    }

    private void attack(AttackRollRequest request, UUID userId, int... rolls) {
        f.dice.script(rolls);
        f.attacks.rollAttack(f.encounterId(), request, rogue.getId(), userId);
    }

    private String entryAbout(EncounterParticipant target) {
        return f.entriesAbout(target).getFirst().getDescription();
    }

    @Nested
    @DisplayName("Weapon attacks")
    class Attacks {

        @Test
        @DisplayName("A player's melee attack beyond the weapon's reach is refused before anything is charged")
        void beyondReach() {
            EncounterParticipant goblin = f.monster("Goblin", 7, 15);
            f.place(rogue, 0, 0);
            f.place(goblin, 2, 0);

            ConflictException refused = assertThrows(ConflictException.class,
                    () -> attack(weaponRequest(goblin, "Longsword"), player));

            assertEquals("Goblin is 10 ft from Rogue, beyond the Longsword's reach of 5 ft", refused.getMessage());
            assertTrue(f.log.isEmpty());
            assertTrue(rogue.getTurnEconomy() == null || !rogue.getTurnEconomy().attackActionTaken());
        }

        @Test
        @DisplayName("The DM's attack is never refused for range")
        void dmNotRefused() {
            EncounterParticipant goblin = f.monster("Goblin", 7, 15);
            f.place(rogue, 0, 0);
            f.place(goblin, 2, 0);

            attack(weaponRequest(goblin, "Longsword"), f.dmUserId, 1);

            assertTrue(entryAbout(goblin).contains("miss"));
        }

        @Test
        @DisplayName("A token off the map, or no map at all, isn't measured")
        void unplacedNotMeasured() {
            EncounterParticipant goblin = f.monster("Goblin", 7, 15);
            f.place(rogue, 0, 0);

            attack(weaponRequest(goblin, "Longsword"), player, 1);

            assertTrue(entryAbout(goblin).contains("miss"));
        }

        @Test
        @DisplayName("Beyond normal range a ranged attack has disadvantage, and beyond long range a player's is refused "
                + "(PHB p.147)")
        void longRange() {
            EncounterParticipant ogre = f.monster("Ogre", 59, 11);
            f.place(rogue, 0, 0);
            f.place(ogre, 31, 0);

            attack(weaponRequest(ogre, "Longbow"), player, 15, 3);

            assertTrue(entryAbout(ogre).contains("disadvantage: long range"), entryAbout(ogre));
            f.place(ogre, 121, 0);
            CombatFixture.newTurn(rogue);
            ConflictException refused = assertThrows(ConflictException.class,
                    () -> attack(weaponRequest(ogre, "Longbow"), player));
            assertEquals("Ogre is 605 ft from Rogue, beyond the Longbow's long range of 600 ft", refused.getMessage());
        }

        @Test
        @DisplayName("A thrown dagger reaches its long range, with disadvantage past its normal 20 ft")
        void thrownDagger() {
            EncounterParticipant ogre = f.monster("Ogre", 59, 11);
            f.place(rogue, 0, 0);
            f.place(ogre, 6, 0);

            attack(weaponRequest(ogre, "Dagger"), player, 15, 3);

            assertTrue(entryAbout(ogre).contains("disadvantage: long range"), entryAbout(ogre));
            f.place(ogre, 13, 0);
            CombatFixture.newTurn(rogue);
            ConflictException refused = assertThrows(ConflictException.class,
                    () -> attack(weaponRequest(ogre, "Dagger"), player));
            assertEquals("Ogre is 65 ft from Rogue, beyond the Dagger's long range of 60 ft", refused.getMessage());
        }

        @Test
        @DisplayName("A ranged attack next to a hostile creature that isn't incapacitated has disadvantage (PHB p.195)")
        void closeCombat() {
            EncounterParticipant ogre = f.monster("Ogre", 59, 11);
            EncounterParticipant goblin = f.monster("Goblin", 7, 15);
            f.place(rogue, 0, 0);
            f.place(goblin, 1, 1);
            f.place(ogre, 10, 0);

            attack(weaponRequest(ogre, "Longbow"), player, 15, 3);

            assertTrue(entryAbout(ogre).contains("disadvantage: hostile creature within 5 ft"), entryAbout(ogre));
        }

        @Test
        @DisplayName("An incapacitated foe, an ally, a hidden creature or Crossbow Expert takes close combat's "
                + "disadvantage away")
        void noCloseCombat() {
            EncounterParticipant ogre = f.monster("Ogre", 59, 11);
            EncounterParticipant goblin = f.monster("Goblin", 7, 15);
            EncounterParticipant fighter = f.player("Fighter", 30, 16);
            EncounterParticipant lurker = f.monster("Lurker", 7, 15);
            lurker.setIsVisibleToPlayers(false);
            f.place(rogue, 0, 0);
            f.place(goblin, 1, 0);
            f.place(fighter, 0, 1);
            f.place(lurker, 1, 1);
            f.place(ogre, 10, 0);
            goblin.setActiveConditions(new ArrayList<>(List.of(stunned())));

            attack(weaponRequest(ogre, "Longbow"), player, 2);

            assertFalse(entryAbout(ogre).contains("disadvantage"), entryAbout(ogre));
            goblin.setActiveConditions(new ArrayList<>());
            rogue.getCharacter().setFeatures(List.of(new Feature("Crossbow Expert", null, "Feat")));
            CombatFixture.newTurn(rogue);
            attack(weaponRequest(ogre, "Longbow"), player, 2);
            assertFalse(f.entriesAbout(ogre).getLast().getDescription().contains("disadvantage"));
        }

        @Test
        @DisplayName("A player's attack is within 5 ft as the map says; the DM's as the request says")
        void withinFiveFeetFromTheMap() {
            EncounterParticipant goblin = f.monster("Goblin", 7, 15);
            goblin.setActiveConditions(new ArrayList<>(List.of(prone())));
            f.place(rogue, 0, 0);
            f.place(goblin, 2, 0);
            AttackRollRequest claimed = weaponRequest(goblin, "Longbow");
            claimed.setWithin5Ft(true);

            attack(claimed, player, 15, 3);

            assertTrue(entryAbout(goblin).contains("target prone beyond 5 ft"), entryAbout(goblin));
            CombatFixture.newTurn(rogue);
            attack(claimed, f.dmUserId, 3, 3);
            assertTrue(f.entriesAbout(goblin).getLast().getDescription().contains("target prone within 5 ft"));
        }
    }

    @Nested
    @DisplayName("Spells")
    class Spells {

        private EncounterParticipant wizard;
        private UUID wizardPlayer;

        @BeforeEach
        void setUp() {
            wizard = f.player("Wizard", 30, 12);
            wizardPlayer = f.playerControlling(wizard);
            f.turnOf(wizard);
            wizard.setSpellAttackBonus(5);
            wizard.setSpellSaveDc(15);
            wizard.setSpellSlotsCurrent(Map.of("1", new SpellSlot(4, 0), "2", new SpellSlot(3, 0)));
            f.place(wizard, 0, 0);
        }

        private void shipped(String name, String range) {
            JsonNode definition = SHIPPED.get(name);
            f.spell(name, definition.path("spellLevel").asInt(), definition.toString()).setRangeDistance(range);
            f.knows(wizard, name);
        }

        private CastSpellRequest request(String spell, int slotLevel, EncounterParticipant... targets) {
            CastSpellRequest request = new CastSpellRequest();
            request.setSpellName(spell);
            request.setSlotLevel(slotLevel);
            request.setTargetIds(java.util.Arrays.stream(targets).map(EncounterParticipant::getId).toList());
            return request;
        }

        private void cast(CastSpellRequest request, UUID userId, int... rolls) {
            f.dice.script(rolls);
            f.spellcasting.castSpell(f.encounterId(), request, wizard.getId(), userId);
        }

        @Test
        @DisplayName("A player's target beyond the spell's range is refused before anything is spent; the DM's isn't")
        void beyondRange() {
            f.spell("Fire Bolt", 0, """
                    {"spellName": "Fire Bolt", "spellLevel": 0, "deliveryMethod": "SPELL_ATTACK",
                     "spellAttackType": "RANGED",
                     "effects": [{"effectType": "DAMAGE", "damageDice": "1d10", "damageType": "fire"}]}""")
                    .setRangeDistance("120 feet");
            f.knows(wizard, "Fire Bolt");
            EncounterParticipant goblin = f.monster("Goblin", 7, 15);
            f.place(goblin, 25, 0);

            ConflictException refused = assertThrows(ConflictException.class,
                    () -> cast(request("Fire Bolt", 0, goblin), wizardPlayer));

            assertEquals("Goblin is 125 ft from Wizard, beyond Fire Bolt's range of 120 ft", refused.getMessage());
            assertTrue(f.log.isEmpty());
            assertTrue(wizard.getTurnEconomy() == null || wizard.getTurnEconomy().actionsUsed() == 0);
            cast(request("Fire Bolt", 0, goblin), f.dmUserId, 1);
            assertTrue(entryAbout(goblin).contains("miss"));
        }

        @Test
        @DisplayName("A touch reaches only next to the caster, and a slot is spent only once it does")
        void touch() {
            shipped("Cure Wounds", "Touch");
            EncounterParticipant fighter = f.player("Fighter", 30, 16);
            fighter.setHpCurrent(10);
            f.place(fighter, 2, 0);

            ConflictException refused = assertThrows(ConflictException.class,
                    () -> cast(request("Cure Wounds", 1, fighter), wizardPlayer));

            assertEquals("Fighter is 10 ft from Wizard, and Cure Wounds needs a touch, within 5 ft",
                    refused.getMessage());
            assertEquals(0, wizard.getSpellSlotsCurrent().get("1").used());
        }

        @Test
        @DisplayName("A Self spell affects only its caster")
        void self() {
            shipped("Blur", "Self");
            EncounterParticipant goblin = f.monster("Goblin", 7, 15);
            f.place(goblin, 1, 0);

            ConflictException refused = assertThrows(ConflictException.class,
                    () -> cast(request("Blur", 2, goblin), wizardPlayer));

            assertEquals("Blur's range is Self, so it affects only Wizard, not Goblin", refused.getMessage());
        }

        @Test
        @DisplayName("Ice Knife's picked creature is measured from its main target, not the caster (XGE p.157)")
        void pickedFromTheMainTarget() {
            shipped("Ice Knife", "60 feet");
            EncounterParticipant goblin = f.monster("Goblin", 7, 15);
            EncounterParticipant orc = f.monster("Orc", 15, 13);
            f.place(goblin, 10, 0);
            f.place(orc, 12, 0);

            ConflictException refused = assertThrows(ConflictException.class,
                    () -> cast(request("Ice Knife", 1, goblin, orc), wizardPlayer));

            assertEquals("Orc is 10 ft from Goblin, beyond the 5 ft Ice Knife reaches from it", refused.getMessage());
            // Its main target is still measured from the caster, though its area is centred on it
            f.place(goblin, 13, 0);
            f.place(orc, 14, 0);
            ConflictException far = assertThrows(ConflictException.class,
                    () -> cast(request("Ice Knife", 1, goblin, orc), wizardPlayer));
            assertEquals("Goblin is 65 ft from Wizard, beyond Ice Knife's range of 60 ft", far.getMessage());
        }

        @Test
        @DisplayName("Chaos Bolt's leaps are measured each from the creature before (XGE p.151)")
        void chaosBoltChain() {
            shipped("Chaos Bolt", "120 feet");
            EncounterParticipant first = f.monster("Goblin", 7, 15);
            EncounterParticipant second = f.monster("Orc", 15, 13);
            EncounterParticipant third = f.monster("Ogre", 59, 11);
            f.place(first, 10, 0);
            f.place(second, 15, 0);
            f.place(third, 22, 0);

            ConflictException refused = assertThrows(ConflictException.class,
                    () -> cast(request("Chaos Bolt", 1, first, second, third), wizardPlayer));

            assertEquals("Ogre is 35 ft from Orc, beyond the 30 ft Chaos Bolt reaches from it", refused.getMessage());
        }
    }

    @Nested
    @DisplayName("Monster actions")
    class MonsterActions {

        private EncounterParticipant wolf;
        private UUID druidPlayer;

        @BeforeEach
        void setUp() {
            wolf = f.monster("Wolf", 11, 13);
            wolf.getMonster().setActionTemplates(MonsterTemplates.parse("""
                    {"actions": [
                       {"name": "Bite", "deliveryMethod": "ATTACK_ROLL", "attackBonus": 4, "attackType": "MELEE_WEAPON",
                        "reach": 5, "effects": [{"effectType": "DAMAGE", "damageDice": "2d4+2",
                        "damageType": "piercing"}]},
                       {"name": "Claw", "deliveryMethod": "ATTACK_ROLL", "attackBonus": 4,
                        "attackType": "MELEE_WEAPON", "reach": 10,
                        "effects": [{"effectType": "DAMAGE", "damageDice": "3", "damageType": "slashing"}]},
                       {"name": "Multiattack", "isMultiattack": true, "multiattackComponents": ["Bite", "Claw"]}]}"""));
            druidPlayer = f.playerControlling(wolf);
            f.turnOf(wolf);
            f.place(wolf, 0, 0);
        }

        private void act(String action, UUID userId, List<List<EncounterParticipant>> components,
                         EncounterParticipant target, int... rolls) {
            f.dice.script(rolls);
            f.monsterActions.monsterAction(f.encounterId(), new MonsterActionRequest(wolf.getId(), action, "ACTION",
                    target != null ? List.of(target.getId()) : List.of(), null, null, null,
                    components == null ? null : components.stream()
                            .map(each -> each.stream().map(EncounterParticipant::getId).toList()).toList()), userId);
        }

        @Test
        @DisplayName("A player's creature can't bite beyond its reach; the DM's can")
        void beyondReach() {
            EncounterParticipant goblin = f.monster("Goblin", 7, 15);
            f.place(goblin, 2, 0);

            ConflictException refused = assertThrows(ConflictException.class,
                    () -> act("Bite", druidPlayer, null, goblin));

            assertEquals("Goblin is 10 ft from Wolf, beyond Bite's reach of 5 ft", refused.getMessage());
            act("Bite", f.dmUserId, null, goblin, 1);
        }

        @Test
        @DisplayName("Each attack of a multiattack is measured by its own reach at its own targets")
        void multiattack() {
            EncounterParticipant near = f.monster("Goblin", 7, 15);
            EncounterParticipant far = f.monster("Orc", 15, 13);
            f.place(near, 1, 0);
            f.place(far, 2, 0);

            // The claw reaches the orc 10 ft away; the bite doesn't
            ConflictException refused = assertThrows(ConflictException.class,
                    () -> act("Multiattack", druidPlayer, List.of(List.of(far), List.of(near)), null));

            assertEquals("Orc is 10 ft from Wolf, beyond Bite's reach of 5 ft", refused.getMessage());
            act("Multiattack", druidPlayer, List.of(List.of(near), List.of(far)), null, 1, 1);
        }
    }

    @Nested
    @DisplayName("The checks themselves")
    class Checks {

        @Test
        @DisplayName("Witch Bolt's later uses reach only its 30 ft from the caster; Spiritual Weapon's aren't measured")
        void directed() {
            EncounterParticipant goblin = f.monster("Goblin", 7, 15);
            f.place(rogue, 0, 0);
            f.place(goblin, 7, 0);
            MapPositions.Board board = f.mapPositions.of(f.encounter).orElseThrow();

            ConflictException refused = assertThrows(ConflictException.class,
                    () -> RangeChecks.requireDirectedRange(board, rogue, "Witch Bolt", List.of(goblin)));

            assertEquals("Goblin is 35 ft from Rogue, beyond Witch Bolt's range of 30 ft", refused.getMessage());
            RangeChecks.requireDirectedRange(board, rogue, "Spiritual Weapon", List.of(goblin));
        }

        @Test
        @DisplayName("Large creatures are measured from their nearest squares, and the DMG's diagonals count 5-10-5")
        void sizesAndDiagonals() {
            EncounterParticipant ogre = f.monster("Ogre", 59, 11);
            f.place(rogue, 0, 0);
            f.place(ogre, 1, 1, com.tabletophelper.rules.grid.CreatureSize.LARGE);
            assertEquals(5, f.mapPositions.of(f.encounter).orElseThrow().rangeFeet(rogue.getId(), ogre.getId())
                    .getAsInt());
            f.place(ogre, 4, 4, com.tabletophelper.rules.grid.CreatureSize.LARGE);
            f.openMap(com.tabletophelper.rules.grid.GridType.SQUARE,
                    com.tabletophelper.rules.grid.DiagonalRule.FIVE_TEN_FIVE);
            // Four diagonal squares to its nearest one: 5 + 10 + 5 + 10
            assertEquals(30, f.mapPositions.of(f.encounter).orElseThrow().rangeFeet(rogue.getId(), ogre.getId())
                    .getAsInt());
        }
    }

    private static ConditionEntry stunned() {
        return ConditionEntry.manual("stunned", null, 1);
    }

    private static ConditionEntry prone() {
        return ConditionEntry.manual("prone", null, 1);
    }
}
