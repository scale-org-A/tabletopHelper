package com.tabletophelper.encounter.internal;

import com.tabletophelper.encounter.dto.Targeting;
import com.tabletophelper.monster.MonsterTemplates;
import com.tabletophelper.rules.grid.Area;
import com.tabletophelper.rules.grid.AreaOrigin;
import com.tabletophelper.rules.grid.AreaShape;
import com.tabletophelper.rules.grid.RangeType;
import com.tabletophelper.shared.JacksonDefaults;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * MonsterTargeting reads a monster action's reach, range and area from its template (D246). The examples are the seeded
 * data's own entries, copied from monster-action-definitions.json, their effects left out.
 */
class MonsterTargetingTest {

    // The JSON with its line breaks, inside strings too, as single spaces: the text blocks wrap long descriptions
    private static JsonNode node(String json) {
        return JacksonDefaults.mapper().readTree(json.replaceAll("\\s*\\n\\s*", " "));
    }

    private static Targeting read(String json) {
        return MonsterTargeting.of(node(json));
    }

    @Nested
    @DisplayName("Attacks")
    class Attacks {

        @Test
        @DisplayName("A bite with reach 10 ft. has REACH 10 and no range (Young Red Dragon, MM p.98)")
        void reachTen() {
            assertEquals(Targeting.of(RangeType.REACH, null, null, 10), read("""
                    {"name": "Bite", "actionType": "ACTION", "deliveryMethod": "ATTACK_ROLL",
                     "attackType": "MELEE_WEAPON", "attackBonus": 10, "reach": 10, "targetCount": 1}"""));
        }

        @Test
        @DisplayName("A tail with reach 10 ft. has REACH 10 (Aboleth, MM p.13)")
        void tail() {
            assertEquals(Targeting.of(RangeType.REACH, null, null, 10), read("""
                    {"name": "Tail", "actionType": "ACTION", "deliveryMethod": "ATTACK_ROLL",
                     "attackType": "MELEE_WEAPON", "attackBonus": 9, "reach": 10, "targetCount": 1}"""));
        }

        @Test
        @DisplayName("A longbow's range 150/600 ft. reads alike in each of the data's spellings")
        void bow() {
            Targeting bow = Targeting.of(RangeType.DISTANCE, 150, 600, null);
            // Hobgoblin (MM p.186)
            assertEquals(bow, read("""
                    {"name": "Longbow", "attackType": "RANGED_WEAPON", "attackBonus": 3,
                     "range": {"normal": 150, "long": 600}, "targetCount": 1}"""));
            // Archer (VGM)
            assertEquals(bow, read("""
                    {"name": "Longbow", "attackType": "RANGED_WEAPON", "attackBonus": 6, "range": "150/600"}"""));
            assertEquals(bow, read("""
                    {"name": "Longbow", "attackType": "RANGED_WEAPON", "attackBonus": 6, "rangeNormal": 150,
                     "rangeLong": 600}"""));
            assertEquals(bow, read("""
                    {"name": "Longbow", "attackType": "RANGED_WEAPON", "attackBonus": 6, "range": 150,
                     "rangeLong": 600}"""));
        }

        @Test
        @DisplayName("A javelin, melee or ranged, has REACH 5 and range 30/120 ft. (Aarakocra, MM p.12)")
        void javelin() {
            assertEquals(Targeting.of(RangeType.REACH, 30, 120, 5), read("""
                    {"name": "Javelin", "actionType": "ACTION", "deliveryMethod": "ATTACK_ROLL",
                     "attackType": "MELEE_OR_RANGED_WEAPON", "attackBonus": 4, "reach": 5,
                     "range": {"normal": 30, "long": 120}, "targetCount": 1}"""));
        }

        @Test
        @DisplayName("A ranged spell attack has its range alone, a long range of null kept null")
        void spellAttack() {
            assertEquals(Targeting.of(RangeType.DISTANCE, 60, null, null), read("""
                    {"name": "Radiant Pellet", "attackType": "RANGED_SPELL",
                     "range": {"normal": 60, "long": null}}"""));
            assertEquals(Targeting.of(RangeType.DISTANCE, 120, null, null), read("""
                    {"name": "Arcane Bolt", "attackType": "RANGED_SPELL", "range": "120"}"""));
        }

        @Test
        @DisplayName("Without the fields, the description's \"range 120 feet\", \"reach 5ft.\" and a ranged attack's "
                + "\"reach 60/240 ft.\" are read")
        void fromText() {
            assertEquals(Targeting.of(RangeType.DISTANCE, 120, null, null), read("""
                    {"name": "Psychic Orb", "attackType": "RANGED_SPELL", "description": "Ranged Spell Attack: +11 to
                     hit, range 120 feet, one creature. Hit: 27 (5d10) psychic damage."}"""));
            assertEquals(Targeting.of(RangeType.REACH, null, null, 5), read("""
                    {"name": "Longsword", "attackType": "MELEE_WEAPON", "description": "Melee Weapon Attack: +11 to
                     hit, reach 5ft., one target."}"""));
            assertEquals(Targeting.of(RangeType.DISTANCE, 60, 240, null), read("""
                    {"name": "Rock", "attackType": "RANGED_WEAPON", "description": "Ranged Weapon Attack: +14 to hit,
                     reach 60/240 ft., one target. Hit: 35 (4d12 + 9) bludgeoning damage."}"""));
        }

        @Test
        @DisplayName("A ranged attack whose data has only a reach takes it as its range (Asteroid Spider's Web Strand)")
        void rangedReach() {
            assertEquals(Targeting.of(RangeType.DISTANCE, 120, null, null), read("""
                    {"name": "Web Strand", "attackType": "RANGED_WEAPON", "reach": 120}"""));
        }

        @Test
        @DisplayName("A melee attack the data gives no reach keeps a null reach rather than an assumed 5 feet (a "
                + "swarm's is 0)")
        void noReach() {
            assertEquals(Targeting.of(RangeType.REACH, null, null, null), read("""
                    {"name": "Bite", "deliveryMethod": "ATTACK_ROLL", "attackType": "MELEE_WEAPON",
                     "attackBonus": 5}"""));
        }

        @Test
        @DisplayName("An attack's area surrounds its target: Web Bomb's 10-foot sphere within its 300-foot range")
        void attackArea() {
            assertEquals(Targeting.of(RangeType.DISTANCE, 300, null, null)
                            .withArea(Area.of(AreaShape.SPHERE, AreaOrigin.POINT, 10)), read("""
                    {"name": "Web Bomb", "deliveryMethod": "ATTACK_ROLL", "attackType": "RANGED_WEAPON",
                     "range": {"normal": 300, "long": null}, "targetType": "AOE_SPHERE", "aoeSize": 10}"""));
        }
    }

    @Nested
    @DisplayName("Areas")
    class Areas {

        @Test
        @DisplayName("Fire Breath: a 60-foot cone from the dragon (Adult Red Dragon, MM p.98)")
        void cone() {
            assertEquals(Targeting.of(RangeType.SELF, null, null, null)
                            .withArea(Area.of(AreaShape.CONE, AreaOrigin.SELF, 60)), read("""
                    {"name": "Fire Breath", "actionType": "ACTION", "recharge": "5-6",
                     "deliveryMethod": "SAVING_THROW", "saveDC": 21, "saveAbility": "DEX", "halfOnSave": true,
                     "targetType": "AOE_CONE", "aoeSize": 60}"""));
        }

        @Test
        @DisplayName("Acid Breath: a 60-foot line 5 feet wide from the dragon (Adult Black Dragon, MM p.88)")
        void line() {
            Targeting breath = read("""
                    {"name": "Acid Breath", "actionType": "ACTION", "recharge": "5-6",
                     "deliveryMethod": "SAVING_THROW", "saveDC": 18, "saveAbility": "DEX", "halfOnSave": true,
                     "targetType": "AOE_LINE", "aoeSize": 60}""");
            assertEquals(new Area(AreaShape.LINE, AreaOrigin.SELF, 60, 5, null), breath.area());
            assertEquals(RangeType.SELF, breath.rangeType());
        }

        @Test
        @DisplayName("A line \"that is 10 feet wide\" is 10 feet wide (Ancient Brass Dragon, MM p.104)")
        void wideLine() {
            assertEquals(new Area(AreaShape.LINE, AreaOrigin.SELF, 90, 10, null), read("""
                    {"name": "Fire Breath", "deliveryMethod": "SAVING_THROW", "targetType": "AOE_LINE",
                     "aoeSize": 90, "description": "The dragon exhales fire in a 90-foot line that is 10 feet wide.
                     Each creature in that line must make a DC 21 Dexterity saving throw."}""").area());
        }

        @Test
        @DisplayName("A save action the data gives no targetType has the area its text names: the behir's line of "
                + "lightning 20 feet long and 5 feet wide (MM p.25)")
        void lineFromTextAlone() {
            assertEquals(new Area(AreaShape.LINE, AreaOrigin.SELF, 20, 5, null), read("""
                    {"name": "Lightning Breath", "actionType": "ACTION", "recharge": "5-6",
                     "deliveryMethod": "SAVING_THROW", "saveDC": 16, "saveAbility": "DEX", "halfOnSave": true,
                     "description": "The behir exhales a line of lightning that is 20 feet long and 5 feet wide.
                     Each creature in that line must make a DC 16 Dexterity saving throw."}""").area());
        }

        @Test
        @DisplayName("Volcanic Gases: a 20-foot-radius sphere on a point within 120 feet (Adult Red Dragon's lair, "
                + "MM p.97)")
        void lairSphereOnAPoint() {
            assertEquals(Targeting.of(RangeType.DISTANCE, 120, null, null)
                            .withArea(Area.of(AreaShape.SPHERE, AreaOrigin.POINT, 20)), read("""
                    {"actionType": "LAIR", "name": "Volcanic Gases", "description": "Volcanic gases form a cloud in a
                     20-foot-radius sphere centered on a point the dragon can see within 120 feet of it. The sphere
                     spreads around corners, and its area is lightly obscured.", "deliveryMethod": "SAVING_THROW",
                     "saveDC": 13, "saveAbility": "CON", "aoeSize": 20, "targetType": "AOE_RADIUS"}"""));
        }

        @Test
        @DisplayName("Tremor: a 60-foot radius around the dragon is a sphere centred on it (MM p.97)")
        void lairEmanation() {
            assertEquals(Targeting.of(RangeType.SELF, null, null, null)
                            .withArea(Area.of(AreaShape.SPHERE, AreaOrigin.SELF, 60)), read("""
                    {"actionType": "LAIR", "name": "Tremor", "description": "A tremor shakes the lair in a 60-foot
                     radius around the dragon. Each creature other than the dragon on the ground in that area must
                     succeed on a DC 15 Dexterity saving throw or be knocked prone.", "aoeSize": 60,
                     "targetType": "AOE_RADIUS"}"""));
        }

        @Test
        @DisplayName("Magma Eruption: the text's 20-foot-high, 5-foot-radius geyser is a cylinder on a point within "
                + "120 feet (MM p.97)")
        void cylinderFromText() {
            assertEquals(Targeting.of(RangeType.DISTANCE, 120, null, null)
                            .withArea(new Area(AreaShape.CYLINDER, AreaOrigin.POINT, 5, null, 20)), read("""
                    {"actionType": "LAIR", "name": "Magma Eruption", "description": "Magma erupts from a point on the
                     ground the dragon can see within 120 feet of it, creating a 20-foot-high, 5-foot-radius geyser.",
                     "aoeSize": 5, "targetType": "AOE_RADIUS"}"""));
        }

        @Test
        @DisplayName("The text's size wins over aoeSize: Radiant Strike's 30-foot-radius, 40-foot-high cylinder on a "
                + "point within 60 feet, which the data calls a sphere")
        void textOverData() {
            MonsterTargeting.Reading reading = MonsterTargeting.read(node("""
                    {"name": "Radiant Strike (1/Day)", "deliveryMethod": "SAVING_THROW", "targetType": "AOE_SPHERE",
                     "aoeSize": 20, "description": "The radiant idol chooses a point on the ground it can see within 60
                     feet of it. A 30-foot-radius, 40-foot-high cylinder of bright light appears there."}"""));
            assertEquals(Targeting.of(RangeType.DISTANCE, 60, null, null)
                    .withArea(new Area(AreaShape.CYLINDER, AreaOrigin.POINT, 30, null, 40)), reading.targeting());
            assertTrue(reading.shapeFromText());
            assertTrue(reading.sizeCorrected());
        }

        @Test
        @DisplayName("A point within 1 mile is 5,280 feet away (Sofina's Swarm of Meteors)")
        void mile() {
            Targeting meteors = read("""
                    {"name": "Swarm of Meteors (1/Day)", "deliveryMethod": "SAVING_THROW", "targetType": "AOE_SPHERE",
                     "aoeSize": 40, "description": "Sofina magically calls down a meteor swarm that detonates in four
                     40-foot-radius spheres, each one centered on a point she can see within 1 mile of herself."}""");
            assertEquals(Targeting.of(RangeType.DISTANCE, 5280, null, null)
                    .withArea(Area.of(AreaShape.SPHERE, AreaOrigin.POINT, 40)), meteors);
        }

        @Test
        @DisplayName("A cube originating from the monster starts at it; a cube it can see within 120 feet is on a "
                + "point")
        void cubes() {
            assertEquals(Area.of(AreaShape.CUBE, AreaOrigin.SELF, 30), read("""
                    {"name": "Lightning Network", "deliveryMethod": "SAVING_THROW", "targetType": "AOE_CUBE",
                     "aoeSize": 30, "description": "The septon conjures a field of electricity that fills a 30-foot
                     cube originating from itself before dissipating."}""").area());
            assertEquals(Targeting.of(RangeType.DISTANCE, 120, null, null)
                    .withArea(Area.of(AreaShape.CUBE, AreaOrigin.POINT, 20)), read("""
                    {"name": "Toxic Spores", "deliveryMethod": "SAVING_THROW", "targetType": "AOE_CUBE",
                     "aoeSize": 20, "description": "The dragon fills a 20-foot cube it can see within 120 feet of
                     itself with toxic spores."}"""));
        }

        @Test
        @DisplayName("AOE_SQUARE is a cube of that side on a point: Mud Trap's 10-foot square within 120 feet (MM "
                + "p.110)")
        void square() {
            assertEquals(Targeting.of(RangeType.DISTANCE, 120, null, null)
                    .withArea(Area.of(AreaShape.CUBE, AreaOrigin.POINT, 10)), read("""
                    {"actionType": "LAIR", "name": "Mud Trap", "description": "The dragon chooses a 10-foot-square
                     area on the ground that it can see within 120 feet of it.", "aoeSize": 10,
                     "targetType": "AOE_SQUARE"}"""));
        }

        @Test
        @DisplayName("\"Each creature within 30 feet of her\" is a 30-foot sphere around the monster, and the "
                + "creature types it has no effect on come with it (Banshee's Wail, MM p.23)")
        void emanationWithExemptTypes() {
            assertEquals(Targeting.of(RangeType.SELF, null, null, null)
                    .withArea(Area.of(AreaShape.SPHERE, AreaOrigin.SELF, 30))
                    .withTypes(List.of(), List.of("construct", "undead")), read("""
                    {"name": "Wail", "deliveryMethod": "SAVING_THROW", "targetType": "AOE_SPHERE", "aoeSize": 30,
                     "exemptTypes": ["construct", "undead"], "description": "All other creatures within 30 feet of
                     her that can hear her must make a DC 13 Constitution saving throw."}"""));
        }

        @Test
        @DisplayName("A sphere without text is around the monster; a cylinder without text is on a point")
        void defaults() {
            MonsterTargeting.Reading sphere = MonsterTargeting.read(node("""
                    {"name": "Horrifying Visage", "deliveryMethod": "SAVING_THROW", "targetType": "AOE_SPHERE",
                     "aoeSize": 60}"""));
            assertEquals(Area.of(AreaShape.SPHERE, AreaOrigin.SELF, 60), sphere.targeting().area());
            assertEquals(MonsterTargeting.OriginBasis.DEFAULT, sphere.originBasis());
            assertEquals(Targeting.of(RangeType.SPECIAL, null, null, null)
                    .withArea(new Area(AreaShape.CYLINDER, AreaOrigin.POINT, 20, null, null)), read("""
                    {"name": "Stomp", "deliveryMethod": "SAVING_THROW", "targetType": "AOE_CYLINDER",
                     "aoeSize": 20}"""));
        }

        @Test
        @DisplayName("A text that mentions a cylinder its cone leaves stays a cone")
        void ownShapeFirst() {
            assertEquals(Area.of(AreaShape.CONE, AreaOrigin.SELF, 60), read("""
                    {"name": "Poison Breath", "deliveryMethod": "SAVING_THROW", "targetType": "AOE_CONE",
                     "aoeSize": 60, "description": "The dragon exhales poison in a 60-foot cone. The cone leaves a
                     10-foot-radius, 10-foot-high cylinder of gas until the start of the dragon's next turn."}""")
                    .area());
            // Ender Dragon's Harmful Breath, whose note names only the cylinder its cone leaves
            assertEquals(Area.of(AreaShape.CONE, AreaOrigin.SELF, 60), read("""
                    {"name": "Harmful Breath", "deliveryMethod": "SAVING_THROW", "targetType": "AOE_CONE",
                     "aoeSize": 60, "dmNote": "The cone leaves a 10-foot-radius, 10-foot-high cylinder of gas until
                     the start of the dragon's next turn."}""").area());
        }

        @Test
        @DisplayName("A monster that gives an area off starts it; one that \"releases\" its grasp doesn't (Venom "
                + "Troll, MPMM; Orcus's lair, MTF)")
        void givenOff() {
            assertEquals(Area.of(AreaShape.CUBE, AreaOrigin.SELF, 15), read("""
                    {"name": "Venom Spray", "deliveryMethod": "SAVING_THROW", "targetType": "AOE_CUBE",
                     "aoeSize": 15, "description": "The troll slices itself with a claw, releasing a spray of poison
                     in a 15-foot cube."}""").area());
            assertEquals(Targeting.of(RangeType.SIGHT, null, null, null)
                    .withArea(Area.of(AreaShape.CUBE, AreaOrigin.POINT, 20)), read("""
                    {"actionType": "LAIR", "name": "Grasp of the Dead", "targetType": "AOE_SQUARE", "aoeSize": 20,
                     "description": "Orcus causes skeletal arms to rise from an area on the ground in a 20-foot
                     square that he can see. Each creature in that area when the arms appear must succeed on a DC 23
                     Strength saving throw or be restrained until the arms disappear or until Orcus releases them
                     (no action required)."}"""));
        }

        @Test
        @DisplayName("A sphere with no description is placed where its stat block's words (areaText) put it, on a "
                + "point within 120 feet (Abhorrent Overlord's Storm of Crows, MOT); without them it stays SELF")
        void areaText() {
            assertEquals(Targeting.of(RangeType.DISTANCE, 120, null, null)
                    .withArea(Area.of(AreaShape.SPHERE, AreaOrigin.POINT, 20)), read("""
                    {"name": "Storm of Crows", "actionType": "ACTION", "recharge": "6",
                     "deliveryMethod": "SAVING_THROW", "saveDC": 15, "halfOnSave": true, "saveAbility": "CON",
                     "targetType": "AOE_SPHERE", "aoeSize": 20, "areaText": "The abhorrent overlord conjures a swarm of
                     spectral crows and harpies in a 20-foot-radius sphere centered on a point the overlord can see
                     within 120 feet of it."}"""));
            assertEquals(Targeting.of(RangeType.SELF, null, null, null)
                    .withArea(Area.of(AreaShape.SPHERE, AreaOrigin.SELF, 20)), read("""
                    {"name": "Storm of Crows", "deliveryMethod": "SAVING_THROW", "targetType": "AOE_SPHERE",
                     "aoeSize": 20}"""));
        }
    }

    @Nested
    @DisplayName("Nothing known")
    class NothingKnown {

        @Test
        @DisplayName("A multiattack, a trait and anything that isn't an object have no targeting")
        void none() {
            assertNull(read("""
                    {"name": "Multiattack", "isMultiattack": true, "multiattackComponents": ["Bite", "Claw"]}"""));
            assertNull(read("""
                    {"name": "Amphibious", "description": "The dragon can breathe air and water."}"""));
            assertNull(MonsterTargeting.of(null));
            assertNull(read("[]"));
        }

        @Test
        @DisplayName("An action with only a creature-type limit has SPECIAL range and the limit (Ghost's Possession)")
        void typesAlone() {
            assertEquals(Targeting.of(RangeType.SPECIAL, null, null, null).withTypes(List.of("humanoid"), List.of()),
                    read("""
                            {"name": "Possession", "deliveryMethod": "SAVING_THROW", "targetTypes": ["humanoid"]}"""));
        }
    }

    @Test
    @DisplayName("A multiattack's component is found by name in any case, the actions first")
    void actionJson() {
        MonsterTemplates templates = MonsterTemplates.parse("""
                {"actions": [{"name": "Claw", "attackType": "MELEE_WEAPON", "reach": 5}],
                 "legendaryActions": [{"name": "Tail Attack", "attackType": "MELEE_WEAPON", "reach": 15}]}""");
        JsonNode tail = MonsterTargeting.actionJson(templates, " tail attack");
        assertEquals(15, tail.get("reach").asInt());
        assertEquals(5, MonsterTargeting.actionJson(templates, "CLAW").get("reach").asInt());
        assertNull(MonsterTargeting.actionJson(templates, "Bite"));
        assertNull(MonsterTargeting.actionJson(null, "Claw"));
    }
}
