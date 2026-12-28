package com.tabletophelper.encounter.internal;

import com.tabletophelper.character.state.SpellSlot;
import com.tabletophelper.encounter.EncounterParticipant;
import com.tabletophelper.encounter.dto.CastSpellRequest;
import com.tabletophelper.encounter.dto.CastSpellResponse;
import com.tabletophelper.encounter.dto.MonsterActionRequest;
import com.tabletophelper.encounter.state.AreaPlacement;
import com.tabletophelper.monster.MonsterTemplates;
import com.tabletophelper.rules.grid.CoverageRule;
import com.tabletophelper.rules.grid.DiagonalRule;
import com.tabletophelper.rules.grid.GridType;
import com.tabletophelper.shared.ConflictException;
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
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The server's own check of a player's Area Template on a Battle Map (D246): a target outside the area the player
 * placed, or a point of origin beyond the spell's range, is a 409 before anything is spent; the area's shape and size
 * are the spell's own, the map's Coverage Rule decides which cells it covers, the DM is never refused and a token off
 * the map isn't measured. Also the "affects only" rule (Calm Emotions' humanoids, PHB p.221), which leaves other
 * creatures unaffected without refusing them, and a monster's ranged attack's disadvantages on the map (PHB p.147,
 * p.195). Squares are 5 ft, a 40 × 40 map, every diagonal 5 ft unless a test says otherwise.
 */
class MapAreaTest {

    private static final Map<String, JsonNode> SHIPPED = new HashMap<>();

    private CombatFixture f;
    private EncounterParticipant wizard;
    private UUID wizardPlayer;

    @BeforeAll
    static void readTemplates() throws IOException {
        try (InputStream in = MapAreaTest.class.getResourceAsStream(
                "/data/spell-effects/spell-effect-definitions.json")) {
            for (JsonNode definition : JacksonDefaults.mapper().readTree(in)) {
                SHIPPED.put(definition.path("spellName").asString(), definition);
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
        wizard.setSpellSlotsCurrent(Map.of("1", new SpellSlot(4, 0), "2", new SpellSlot(3, 0),
                "3", new SpellSlot(3, 0)));
        f.openMap();
    }

    private void shipped(String name, String range) {
        JsonNode definition = SHIPPED.get(name);
        f.spell(name, definition.path("spellLevel").asInt(), definition.toString()).setRangeDistance(range);
        f.knows(wizard, name);
    }

    private static CastSpellRequest request(String spell, int slotLevel, AreaPlacement area,
                                            EncounterParticipant... targets) {
        CastSpellRequest request = new CastSpellRequest();
        request.setSpellName(spell);
        request.setSlotLevel(slotLevel);
        request.setTargetIds(Arrays.stream(targets).map(EncounterParticipant::getId).toList());
        request.setArea(area);
        return request;
    }

    private CastSpellResponse cast(CastSpellRequest request, UUID userId) {
        f.dice.script(ones(60));
        return f.spellcasting.castSpell(f.encounterId(), request, wizard.getId(), userId);
    }

    // Enough rolls of 1 for every die a test's cast or action rolls
    private static int[] ones(int count) {
        int[] rolls = new int[count];
        Arrays.fill(rolls, 1);
        return rolls;
    }

    // The middle of a square, in feet
    private static AreaPlacement at(int x, int y) {
        return new AreaPlacement(x * 5 + 2.5, y * 5 + 2.5, 0);
    }

    // A Self area pointing a way from the middle of that side of a Medium caster on square (10, 10), a point on the
    // caster's edge the area extends away from (D246)
    private static AreaPlacement pointing(double degrees) {
        double radians = Math.toRadians(degrees);
        return new AreaPlacement(52.5 + 2.5 * Math.cos(radians), 52.5 + 2.5 * Math.sin(radians), degrees);
    }

    private int slotsUsed(int level) {
        return wizard.getSpellSlotsCurrent().get(String.valueOf(level)).used();
    }

    private void assertNothingSpent(int level) {
        assertEquals(0, slotsUsed(level));
        assertTrue(f.log.isEmpty(), f.descriptions().toString());
        assertTrue(wizard.getTurnEconomy() == null || wizard.getTurnEconomy().actionsUsed() == 0);
    }

    @Nested
    @DisplayName("A sphere on a point (Fireball, PHB p.241)")
    class SphereOnAPoint {

        private EncounterParticipant goblin;
        private EncounterParticipant orc;

        @BeforeEach
        void setUp() {
            shipped("Fireball", "150 feet");
            f.place(wizard, 0, 0);
            goblin = f.monster("Goblin", 7, 15);
            orc = f.monster("Orc", 15, 13);
            f.place(goblin, 12, 10);
            f.place(orc, 16, 10);
        }

        @Test
        @DisplayName("A target outside the placed sphere is refused before anything is spent; inside it is cast")
        void outside() {
            ConflictException refused = assertThrows(ConflictException.class,
                    () -> cast(request("Fireball", 3, at(10, 10), goblin, orc), wizardPlayer));

            assertEquals("Orc is outside Fireball's area", refused.getMessage());
            assertNothingSpent(3);
            cast(request("Fireball", 3, at(10, 10), goblin), wizardPlayer);
            assertEquals(1, slotsUsed(3));
        }

        @Test
        @DisplayName("A point of origin beyond the spell's range is refused, measured to the nearest square holding it")
        void originOutOfRange() {
            f.place(goblin, 32, 0);

            ConflictException refused = assertThrows(ConflictException.class,
                    () -> cast(request("Fireball", 3, at(32, 0), goblin), wizardPlayer));

            assertEquals("Fireball's point of origin is 160 ft from Wizard, beyond its range of 150 ft",
                    refused.getMessage());
            assertNothingSpent(3);
            // On the edge between the 30th and 31st squares it is 150 ft away
            cast(request("Fireball", 3, new AreaPlacement(155, 2.5, 0), goblin), wizardPlayer);
        }

        @Test
        @DisplayName("Without a placement a player's cast at a creature on the map is refused")
        void missingPlacement() {
            ConflictException refused = assertThrows(ConflictException.class,
                    () -> cast(request("Fireball", 3, null, goblin), wizardPlayer));

            assertEquals("Place Fireball's area on the Battle Map first", refused.getMessage());
            assertNothingSpent(3);
        }

        @Test
        @DisplayName("A target whose token is off the map isn't measured, and needs no placement")
        void unplacedTarget() {
            EncounterParticipant ogre = f.monster("Ogre", 59, 11);

            cast(request("Fireball", 3, null, ogre), wizardPlayer);

            assertEquals(1, slotsUsed(3));
        }

        @Test
        @DisplayName("The DM is never refused, and the DM's placement is ignored")
        void dm() {
            cast(request("Fireball", 3, null, orc), f.dmUserId);
            CombatFixture.newTurn(wizard);
            cast(request("Fireball", 3, at(39, 39), goblin, orc), f.dmUserId);

            assertEquals(2, slotsUsed(3));
        }

        @Test
        @DisplayName("Another creature standing in the area is no reason to refuse")
        void othersInTheArea() {
            f.place(orc, 11, 10);

            cast(request("Fireball", 3, at(10, 10), goblin), wizardPlayer);

            assertEquals(1, slotsUsed(3));
        }

        @Test
        @DisplayName("A placement that isn't finite or lies far off is a 400")
        void invalidPlacement() {
            ValidationException far = assertThrows(ValidationException.class,
                    () -> cast(request("Fireball", 3, new AreaPlacement(200_000, 0, 0), goblin), wizardPlayer));
            ValidationException nan = assertThrows(ValidationException.class,
                    () -> cast(request("Fireball", 3, new AreaPlacement(Double.NaN, 0, 0), goblin), wizardPlayer));

            assertEquals("An area's point of origin must be within 100000 ft of the map's corner", far.getMessage());
            assertEquals("An area's placement needs finite numbers", nan.getMessage());
        }
    }

    @Nested
    @DisplayName("The map's Coverage Rule")
    class Coverage {

        private EncounterParticipant edge;
        private EncounterParticipant corner;

        @BeforeEach
        void setUp() {
            shipped("Fireball", "150 feet");
            f.place(wizard, 0, 0);
            // A 20 ft sphere on (10, 10)'s middle: (14, 10)'s middle is on its edge, with less than half the square
            // inside; (13, 13)'s middle is outside, a corner of it inside
            edge = f.monster("Goblin", 7, 15);
            corner = f.monster("Orc", 15, 13);
            f.place(edge, 14, 10);
            f.place(corner, 13, 13);
        }

        private boolean hits(EncounterParticipant target) {
            try {
                cast(request("Fireball", 3, at(10, 10), target), wizardPlayer);
                CombatFixture.newTurn(wizard);
                return true;
            } catch (ConflictException refused) {
                assertEquals(target.getDisplayName() + " is outside Fireball's area", refused.getMessage());
                return false;
            }
        }

        @Test
        @DisplayName("Centre: a square whose middle is inside, its edge included")
        void centre() {
            assertTrue(hits(edge));
            assertFalse(hits(corner));
        }

        @Test
        @DisplayName("Half: a square at least half inside (DMG p.251)")
        void half() {
            f.map.setCoverageRule(CoverageRule.HALF);

            assertFalse(hits(edge));
            assertFalse(hits(corner));
        }

        @Test
        @DisplayName("Any part: a square any part of which is inside (XGE p.86)")
        void anyPart() {
            f.map.setCoverageRule(CoverageRule.ANY_PART);

            assertTrue(hits(edge));
            assertTrue(hits(corner));
        }
    }

    @Nested
    @DisplayName("Self areas start at the caster")
    class SelfAreas {

        private EncounterParticipant goblin;

        @BeforeEach
        void setUp() {
            f.place(wizard, 10, 10);
            goblin = f.monster("Goblin", 7, 15);
        }

        @Test
        @DisplayName("A cone points the placement's way from the caster's edge (Burning Hands, PHB p.220)")
        void cone() {
            shipped("Burning Hands", "Self (15-foot cone)");
            f.place(goblin, 10, 12);

            ConflictException refused = assertThrows(ConflictException.class,
                    () -> cast(request("Burning Hands", 1, pointing(0), goblin), wizardPlayer));

            assertEquals("Goblin is outside Burning Hands's area", refused.getMessage());
            assertNothingSpent(1);
            // Its origin must be on the caster's edge, the cone extending away from it (DMG p.251, XGE p.86): off the
            // edge, or from the top left corner back across the caster, is refused
            ConflictException offEdge = assertThrows(ConflictException.class,
                    () -> cast(request("Burning Hands", 1, new AreaPlacement(999, 999, 90), goblin), wizardPlayer));
            assertEquals("Burning Hands's area must start at the edge of Wizard's space and extend away from it",
                    offEdge.getMessage());
            assertThrows(ConflictException.class,
                    () -> cast(request("Burning Hands", 1, new AreaPlacement(50, 50, 45), goblin), wizardPlayer));
            assertNothingSpent(1);
            // From the bottom left corner, pointing down the screen, 90°, it reaches the goblin
            cast(request("Burning Hands", 1, new AreaPlacement(50, 55, 90), goblin), wizardPlayer);
            assertEquals(1, slotsUsed(1));
        }

        @Test
        @DisplayName("A cone with no direction given is refused once a target is on the map")
        void coneNeedsADirection() {
            shipped("Burning Hands", "Self (15-foot cone)");
            f.place(goblin, 11, 10);

            ConflictException refused = assertThrows(ConflictException.class,
                    () -> cast(request("Burning Hands", 1, null, goblin), wizardPlayer));

            assertEquals("Place Burning Hands's area on the Battle Map first", refused.getMessage());
        }

        @Test
        @DisplayName("A line runs its length and width from the caster (Lightning Bolt, PHB p.255)")
        void line() {
            shipped("Lightning Bolt", "Self (100-foot line)");
            EncounterParticipant ogre = f.monster("Ogre", 59, 11);
            f.place(goblin, 30, 10);
            f.place(ogre, 25, 11);

            ConflictException refused = assertThrows(ConflictException.class,
                    () -> cast(request("Lightning Bolt", 3, pointing(0), goblin, ogre), wizardPlayer));

            assertEquals("Ogre is outside Lightning Bolt's area", refused.getMessage());
            cast(request("Lightning Bolt", 3, pointing(0), goblin), wizardPlayer);
        }

        @Test
        @DisplayName("A cube has its near face's middle on the caster's edge (Thunderwave, PHB p.282)")
        void cube() {
            shipped("Thunderwave", "Self (15-foot cube)");
            EncounterParticipant ogre = f.monster("Ogre", 59, 11);
            f.place(goblin, 13, 11);
            f.place(ogre, 14, 10);

            ConflictException refused = assertThrows(ConflictException.class,
                    () -> cast(request("Thunderwave", 1, pointing(0), goblin, ogre), wizardPlayer));

            assertEquals("Ogre is outside Thunderwave's area", refused.getMessage());
            cast(request("Thunderwave", 1, pointing(0), goblin), wizardPlayer);
        }

        @Test
        @DisplayName("A sphere surrounds the caster, counted as range is, and needs no placement (Arms of Hadar)")
        void emanation() {
            shipped("Arms of Hadar", "Self (10-foot radius)");
            EncounterParticipant ogre = f.monster("Ogre", 59, 11);
            f.place(goblin, 12, 12);
            f.place(ogre, 13, 10);

            ConflictException refused = assertThrows(ConflictException.class,
                    () -> cast(request("Arms of Hadar", 1, null, goblin, ogre), wizardPlayer));

            assertEquals("Ogre is outside Arms of Hadar's area", refused.getMessage());
            cast(request("Arms of Hadar", 1, null, goblin), wizardPlayer);
            // Under the DMG's diagonals the goblin's square is 15 ft away
            f.openMap(GridType.SQUARE, DiagonalRule.FIVE_TEN_FIVE);
            CombatFixture.newTurn(wizard);
            ConflictException diagonal = assertThrows(ConflictException.class,
                    () -> cast(request("Arms of Hadar", 1, null, goblin), wizardPlayer));
            assertEquals("Goblin is outside Arms of Hadar's area", diagonal.getMessage());
        }

        @Test
        @DisplayName("A Self area whose caster is off the map isn't checked")
        void casterOffTheMap() {
            shipped("Burning Hands", "Self (15-foot cone)");
            f.tokens.removeIf(token -> token.getParticipantId().equals(wizard.getId()));
            f.place(goblin, 30, 30);

            cast(request("Burning Hands", 1, null, goblin), wizardPlayer);

            assertEquals(1, slotsUsed(1));
        }
    }

    @Nested
    @DisplayName("Other shapes and spells")
    class Others {

        @BeforeEach
        void setUp() {
            f.place(wizard, 0, 0);
        }

        @Test
        @DisplayName("A cylinder is a circle seen from above (Moonbeam, PHB p.261)")
        void cylinder() {
            shipped("Moonbeam", "120 feet");
            EncounterParticipant goblin = f.monster("Goblin", 7, 15);
            f.place(goblin, 11, 10);

            // 5 ft round the corner of four squares covers those four only
            ConflictException refused = assertThrows(ConflictException.class,
                    () -> cast(request("Moonbeam", 2, new AreaPlacement(50, 50, 0), goblin), wizardPlayer));

            assertEquals("Goblin is outside Moonbeam's area", refused.getMessage());
            f.place(goblin, 10, 10);
            cast(request("Moonbeam", 2, new AreaPlacement(50, 50, 0), goblin), wizardPlayer);
        }

        @Test
        @DisplayName("A cube on a point is placed where the player puts it (Faerie Fire, PHB p.239)")
        void cubeOnAPoint() {
            shipped("Faerie Fire", "60 feet");
            EncounterParticipant goblin = f.monster("Goblin", 7, 15);
            f.place(goblin, 9, 2);

            // A 20 ft cube from x = 20 ft, pointing right: squares 4 to 7 across
            ConflictException refused = assertThrows(ConflictException.class,
                    () -> cast(request("Faerie Fire", 1, new AreaPlacement(20, 12.5, 0), goblin), wizardPlayer));

            assertEquals("Goblin is outside Faerie Fire's area", refused.getMessage());
            f.place(goblin, 7, 2);
            cast(request("Faerie Fire", 1, new AreaPlacement(20, 12.5, 0), goblin), wizardPlayer);
        }

        @Test
        @DisplayName("A placement sent with a spell that has no area is a 400 for a player, ignored for the DM")
        void noArea() {
            f.spell("Fire Bolt", 0, """
                    {"spellName": "Fire Bolt", "spellLevel": 0, "deliveryMethod": "SPELL_ATTACK",
                     "spellAttackType": "RANGED",
                     "effects": [{"effectType": "DAMAGE", "damageDice": "1d10", "damageType": "fire"}]}""")
                    .setRangeDistance("120 feet");
            f.knows(wizard, "Fire Bolt");
            EncounterParticipant goblin = f.monster("Goblin", 7, 15);
            f.place(goblin, 5, 0);

            ValidationException refused = assertThrows(ValidationException.class,
                    () -> cast(request("Fire Bolt", 0, at(5, 0), goblin), wizardPlayer));

            assertEquals("Fire Bolt has no area to place", refused.getMessage());
            assertTrue(f.log.isEmpty());
            cast(request("Fire Bolt", 0, at(5, 0), goblin), f.dmUserId);
        }

        @Test
        @DisplayName("Dragon's Breath's cone belongs to its later exhalations, so its cast isn't area-checked and takes "
                + "no placement (XGE p.154)")
        void areaNotOnCast() {
            shipped("Dragon's Breath", "Touch");
            EncounterParticipant fighter = f.player("Fighter", 30, 16);
            f.place(fighter, 1, 0);
            CastSpellRequest touch = request("Dragon's Breath", 2, null, fighter);
            touch.setOption("fire");
            CastSpellRequest placed = request("Dragon's Breath", 2, at(5, 5), fighter);
            placed.setOption("fire");

            ValidationException refused = assertThrows(ValidationException.class, () -> cast(placed, wizardPlayer));

            assertEquals("Dragon's Breath has no area to place", refused.getMessage());
            cast(touch, wizardPlayer);
            assertEquals(1, slotsUsed(2));
        }

        @Test
        @DisplayName("Ice Knife keeps its range check: its burst is centred on its main target (XGE p.157)")
        void roles() {
            shipped("Ice Knife", "60 feet");
            EncounterParticipant goblin = f.monster("Goblin", 7, 15);
            EncounterParticipant orc = f.monster("Orc", 15, 13);
            f.place(goblin, 10, 0);
            f.place(orc, 11, 0);

            cast(request("Ice Knife", 1, null, goblin, orc), wizardPlayer);

            assertEquals(1, slotsUsed(1));
        }
    }

    @Nested
    @DisplayName("Affects only (Calm Emotions' humanoids, PHB p.221)")
    class AffectsOnly {

        private EncounterParticipant fighter;
        private EncounterParticipant wolf;
        private EncounterParticipant blob;

        @BeforeEach
        void setUp() {
            shipped("Calm Emotions", "60 feet");
            fighter = f.player("Fighter", 30, 16);
            wolf = f.monster("Wolf", 11, 13);
            wolf.getMonster().setType("beast");
            // A stat block that names no type
            blob = f.monster("Blob", 10, 10);
        }

        @Test
        @DisplayName("A creature of another type in the area is unaffected, never refused; one of unknown type is "
                + "affected")
        void unaffectedNotRefused() {
            CastSpellResponse response = cast(request("Calm Emotions", 2, null, fighter, wolf, blob), wizardPlayer);

            List<String> affected = response.getTargets().stream().map(CastSpellResponse.TargetOutcome::getTargetName)
                    .toList();
            assertEquals(List.of("Fighter", "Blob"), affected);
            assertTrue(response.getResultSummary().contains("Calm Emotions has no effect on Wolf (affects only "
                    + "humanoid)"), response.getResultSummary());
        }

        @Test
        @DisplayName("On the map its targets need only be in its sphere, whatever their type")
        void onTheMap() {
            f.place(wizard, 0, 0);
            f.place(fighter, 5, 5);
            f.place(wolf, 6, 5);
            f.place(blob, 5, 6);

            CastSpellResponse response = cast(request("Calm Emotions", 2, at(5, 5), fighter, wolf, blob),
                    wizardPlayer);

            assertEquals(2, response.getTargets().size());
            assertEquals(1, slotsUsed(2));
        }
    }

    @Nested
    @DisplayName("A player-controlled creature's area action")
    class MonsterArea {

        private EncounterParticipant drake;
        private UUID druidPlayer;
        private EncounterParticipant goblin;

        @BeforeEach
        void setUp() {
            drake = f.monster("Drake", 30, 13);
            drake.getMonster().setActionTemplates(MonsterTemplates.parse("""
                    {"actions": [
                       {"name": "Fire Breath", "deliveryMethod": "SAVING_THROW", "saveDC": 12, "saveAbility": "DEX",
                        "halfOnSave": true, "targetType": "AOE_CONE", "aoeSize": 15,
                        "description": "The drake exhales fire in a 15-foot cone.",
                        "effects": [{"effectType": "DAMAGE", "damageDice": "5", "damageType": "fire",
                                     "flatDamage": true}]},
                       {"name": "Bite", "deliveryMethod": "ATTACK_ROLL", "attackBonus": 4,
                        "attackType": "MELEE_WEAPON", "reach": 5,
                        "effects": [{"effectType": "DAMAGE", "damageDice": "3", "damageType": "piercing",
                                     "flatDamage": true}]}]}"""));
            druidPlayer = f.playerControlling(drake);
            f.turnOf(drake);
            f.place(drake, 10, 10);
            goblin = f.monster("Goblin", 7, 15);
        }

        private void act(String action, UUID userId, AreaPlacement area, EncounterParticipant target) {
            f.dice.script(ones(10));
            f.monsterActions.monsterAction(f.encounterId(), new MonsterActionRequest(drake.getId(), action, "ACTION",
                    List.of(target.getId()), null, null, null, null, null, null, null, null, null, null, null, null,
                    null, area), userId);
        }

        @Test
        @DisplayName("A target outside the breath's cone is refused, and one in it is hit; the DM is never refused")
        void cone() {
            f.place(goblin, 10, 12);

            ConflictException refused = assertThrows(ConflictException.class,
                    () -> act("Fire Breath", druidPlayer, pointing(0), goblin));
            ConflictException missing = assertThrows(ConflictException.class,
                    () -> act("Fire Breath", druidPlayer, null, goblin));

            assertEquals("Goblin is outside Fire Breath's area", refused.getMessage());
            assertEquals("Place Fire Breath's area on the Battle Map first", missing.getMessage());
            assertTrue(f.log.isEmpty());
            act("Fire Breath", druidPlayer, pointing(90), goblin);
            assertTrue(goblin.getHpCurrent() < 7);
            CombatFixture.newTurn(drake);
            f.place(goblin, 30, 30);
            act("Fire Breath", f.dmUserId, null, goblin);
        }

        @Test
        @DisplayName("A placement sent with an action that has no area is a 400")
        void noArea() {
            f.place(goblin, 11, 10);

            ValidationException refused = assertThrows(ValidationException.class,
                    () -> act("Bite", druidPlayer, pointing(0), goblin));

            assertEquals("Bite has no area to place", refused.getMessage());
        }
    }

    @Nested
    @DisplayName("A monster's ranged attacks on the map (PHB p.147, p.195)")
    class MonsterRanged {

        private EncounterParticipant archer;
        private EncounterParticipant rogue;

        @BeforeEach
        void setUp() {
            archer = f.monster("Archer", 11, 12);
            archer.getMonster().setActionTemplates(MonsterTemplates.parse("""
                    {"actions": [
                       {"name": "Longbow", "deliveryMethod": "ATTACK_ROLL", "attackBonus": 4,
                        "attackType": "RANGED_WEAPON", "range": "80/320",
                        "effects": [{"effectType": "DAMAGE", "damageDice": "3", "damageType": "piercing",
                                     "flatDamage": true}]},
                       {"name": "Javelin", "deliveryMethod": "ATTACK_ROLL", "attackBonus": 4,
                        "attackType": "MELEE_OR_RANGED_WEAPON", "reach": 5, "range": "30/120",
                        "effects": [{"effectType": "DAMAGE", "damageDice": "3", "damageType": "piercing",
                                     "flatDamage": true}]},
                       {"name": "Multiattack", "isMultiattack": true,
                        "multiattackComponents": ["Longbow", "Longbow"]}]}"""));
            f.turnOf(archer);
            rogue = f.player("Rogue", 30, 14);
            f.place(archer, 0, 0);
        }

        private String act(String action, UUID userId, EncounterParticipant target, int... rolls) {
            f.dice.script(rolls);
            f.monsterActions.monsterAction(f.encounterId(), new MonsterActionRequest(archer.getId(), action, "ACTION",
                    List.of(target.getId()), null, null, null, null), userId);
            String entry = f.entriesAbout(target).getLast().getDescription();
            CombatFixture.newTurn(archer);
            return entry;
        }

        @Test
        @DisplayName("Beyond its normal range a longbow has disadvantage, for the DM's monster too")
        void longRange() {
            f.place(rogue, 20, 0);

            String entry = act("Longbow", f.dmUserId, rogue, 15, 3);

            assertTrue(entry.contains("disadvantage: long range"), entry);
            assertFalse(entry.contains("hostile creature within 5 ft"), entry);
            f.place(rogue, 16, 0);
            String near = act("Longbow", f.dmUserId, rogue, 15);
            assertFalse(near.contains("disadvantage"), near);
        }

        @Test
        @DisplayName("A ranged attack next to a hostile creature has disadvantage; a melee one doesn't")
        void closeCombat() {
            EncounterParticipant fighter = f.player("Fighter", 30, 16);
            f.place(fighter, 1, 1);
            f.place(rogue, 6, 0);

            String ranged = act("Longbow", f.dmUserId, rogue, 15, 3);
            String thrown = act("Javelin", f.dmUserId, rogue, 15, 3);
            String melee = act("Javelin", f.dmUserId, fighter, 15);

            assertTrue(ranged.contains("disadvantage: hostile creature within 5 ft"), ranged);
            assertTrue(thrown.contains("disadvantage: hostile creature within 5 ft"), thrown);
            assertFalse(melee.contains("disadvantage"), melee);
        }

        @Test
        @DisplayName("Each attack of a multiattack has its own action's disadvantages")
        void multiattack() {
            f.place(rogue, 20, 0);

            f.dice.script(15, 3, 15, 3);
            f.monsterActions.monsterAction(f.encounterId(), new MonsterActionRequest(archer.getId(), "Multiattack",
                    "ACTION", List.of(rogue.getId()), null, null, null, null), f.dmUserId);

            assertEquals(2, f.entriesAbout(rogue).stream()
                    .filter(entry -> entry.getDescription().contains("disadvantage: long range")).count());
        }

        @Test
        @DisplayName("With a token off the map, or no map at all, nothing is added")
        void noMap() {
            f.place(rogue, 20, 0);
            f.tokens.removeIf(token -> token.getParticipantId().equals(archer.getId()));

            String offTheMap = act("Longbow", f.dmUserId, rogue, 15);
            org.mockito.Mockito.when(f.battleMapRepository.findByEncounterId(f.encounterId()))
                    .thenReturn(java.util.Optional.empty());
            f.place(archer, 0, 0);
            String noMap = act("Longbow", f.dmUserId, rogue, 15);

            assertFalse(offTheMap.contains("disadvantage"), offTheMap);
            assertFalse(noMap.contains("disadvantage"), noMap);
        }
    }
}
