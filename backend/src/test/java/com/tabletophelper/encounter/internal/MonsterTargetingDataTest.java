package com.tabletophelper.encounter.internal;

import com.tabletophelper.encounter.dto.Targeting;
import com.tabletophelper.rules.grid.Area;
import com.tabletophelper.rules.grid.AreaOrigin;
import com.tabletophelper.rules.grid.AreaShape;
import com.tabletophelper.rules.grid.RangeType;
import com.tabletophelper.shared.JacksonDefaults;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.BiConsumer;

import static org.junit.jupiter.api.Assertions.*;

/**
 * MonsterTargeting over every action, legendary action, lair action, bonus action and reaction of the seeded monster
 * action data, monster-action-definitions.json (D246). Every melee attack has a reach and every ranged attack a range,
 * except the entries named here, whose data lacks them; every AOE_* action has an area. The counts are printed for the
 * Battle Map's coverage notes.
 */
class MonsterTargetingDataTest {

    private static final String FILE = "data/monster-actions/monster-action-definitions.json";
    private static final List<String> LISTS = List.of("actions", "legendaryActions", "lairActions", "bonusActions",
            "reactions");

    // Why an attack's data lacks its reach or range; the stat block's wording is in data/5etools/bestiary
    private static final String SWARM = "\"reach 0 ft., one target in the swarm's space\": the 0 was not kept";
    private static final String RANGE_FOR_REACH = "the stat block prints \"range 5 ft.\" for a melee attack's reach";
    private static final String NO_REACH = "the stat block gives no reach";
    private static final String REACTION_TEXT = "the attack's \"reach 5 ft.\" is in the reaction's second paragraph, "
            + "which was not read";
    private static final String RANGED_WORD = "the stat block's \"ranged 20/60 ft.\" was not read; the generator reads "
            + "\"range\"";
    private static final String NO_RANGE = "the stat block gives no range";

    /*
     * Melee attacks the data gives no reach, by "monster (source) list: action". Each stat block's own wording is in
     * data/5etools/bestiary. None is assumed, so their targeting has REACH and a null reach.
     */
    private static final Map<String, String> MELEE_WITHOUT_REACH = new TreeMap<>(Map.ofEntries(
            Map.entry("Cranium Rat Squeaker Swarm (MPP) actions: Bite", SWARM),
            Map.entry("Sahuagin Hatchling Swarm (GoS) actions: Bite", SWARM),
            Map.entry("Skeletal Swarm (GoS) actions: Slash", SWARM),
            Map.entry("Swarm of Animated Books (CM) actions: Book Club", SWARM),
            Map.entry("Swarm of Books (WDH) actions: Slam", SWARM),
            Map.entry("Swarm of Cranium Rats (MPMM) actions: Bite", SWARM),
            Map.entry("Swarm of Gibberlings (QftIS) actions: Gnashing Teeth", SWARM),
            Map.entry("Swarm of Gremishkas (VRGR) actions: Bite", SWARM),
            Map.entry("Swarm of Hoard Scarabs (FTD) actions: Swarm of Bites", SWARM),
            Map.entry("Swarm of Maggots (VRGR) actions: Infestation", SWARM),
            Map.entry("Swarm of Mechanical Spiders (WDH) actions: Bite", SWARM),
            Map.entry("Swarm of Rot Grubs (MPMM) actions: Bite", SWARM),
            Map.entry("Swarm of Scarabs (VRGR) actions: Ravenous Bites", SWARM),
            Map.entry("Swarm of Sorrowfish (CRCotN) actions: Swarm of Bites", SWARM),
            Map.entry("Swarm of Sunflies (MPP) actions: Stings", SWARM),
            Map.entry("Swarm of Zombie Limbs (VRGR) actions: Grasping Limbs", SWARM),
            Map.entry("Swarm of Zombie Limbs (VRGR) actions: Undead Mass", SWARM),
            Map.entry("Aeorian Reverser (EGW) actions: Bite", RANGE_FOR_REACH),
            Map.entry("Dread Doppelganger (MaBJoV) actions: Slam", RANGE_FOR_REACH),
            Map.entry("Hamadryad (MaBJoV) actions: Claw", RANGE_FOR_REACH),
            Map.entry("Sirene (MaBJoV) actions: Dagger", RANGE_FOR_REACH),
            Map.entry("Darien (MaBJoV) actions: War Pick", "\"reach 5 ft,\" without its full stop, was not read"),
            Map.entry("Big Water Slurpent (AWM) actions: Constrict", NO_REACH),
            Map.entry("Crystal Cave Merfolk (AWM) actions: Bite", NO_REACH),
            Map.entry("Dankwood Hag (AWM) actions: Claw", NO_REACH),
            Map.entry("Dum-Dum Goblin (AWM) actions: Scimitar", NO_REACH),
            Map.entry("Dwarf (AWM) actions: Shortbow", NO_REACH),
            Map.entry("Great Kroom, Purple Worm (AWM) actions: Bite", NO_REACH),
            Map.entry("Great Kroom, Purple Worm (AWM) actions: Tail Stinger", NO_REACH),
            Map.entry("Hill Giant, Blorbo (AWM) actions: Greatclub", NO_REACH),
            Map.entry("Ixitxachitl (OotA) reactions: Barbed Tail", REACTION_TEXT),
            Map.entry("Ixitxachitl Cleric (OotA) reactions: Barbed Tail", REACTION_TEXT),
            Map.entry("Vampiric Ixitxachitl (OotA) reactions: Barbed Tail", REACTION_TEXT),
            Map.entry("Vampiric Ixitxachitl Cleric (OotA) reactions: Barbed Tail", REACTION_TEXT),
            Map.entry("Piercer (MM) actions: Drop", "\"one creature directly underneath the piercer\": it drops"),
            Map.entry("Gunvald Halraggson (IDRotF) actions: Javelin",
                    "\"range 30/120 ft.\" and no reach, though it is a melee or ranged attack")));

    /* Ranged and melee-or-ranged attacks the data gives no normal range, by the same key. */
    private static final Map<String, String> RANGED_WITHOUT_RANGE = new TreeMap<>(Map.ofEntries(
            Map.entry("Azbara Jos (HotDQ) actions: Dagger", RANGED_WORD),
            Map.entry("Blaze (MCV3MC) actions: Fiery Doom", RANGED_WORD),
            Map.entry("Borivik Windheim (MaBJoV) actions: Heavy Crossbow", RANGED_WORD),
            Map.entry("Captain Othelstan (HotDQ) actions: Spear", RANGED_WORD),
            Map.entry("Dralmorrer Borngray (HotDQ) actions: Dagger", RANGED_WORD),
            Map.entry("Harshnag (SKT) actions: Weighted Net", RANGED_WORD),
            Map.entry("Jarl Storvald (SKT) actions: Weighted Net", RANGED_WORD),
            Map.entry("Kivan (MaBJoV) actions: Longbow", RANGED_WORD),
            Map.entry("Langdedrosa Cyanwrath (HotDQ) actions: Spear", RANGED_WORD),
            Map.entry("Nauk (MaBJoV) actions: Heavy Crossbow", RANGED_WORD),
            Map.entry("Olara (CRCotN) actions: Longbow", RANGED_WORD),
            Map.entry("Pharblex Spattergoo (HotDQ) actions: Spear", RANGED_WORD),
            Map.entry("Scout (MM) actions: Longbow", RANGED_WORD),
            Map.entry("Sea Elf Scout (DSotDQ) actions: Longbow", RANGED_WORD),
            Map.entry("Shoalar Quanderil (LR) actions: Dagger", RANGED_WORD),
            Map.entry("Shoalar Quanderil (PotA) actions: Dagger", RANGED_WORD),
            Map.entry("Talis the White (HotDQ) actions: Spear", RANGED_WORD),
            Map.entry("Shadar-kai Gloom Weaver (MPMM) actions: Shadow Spear",
                    "\"range 30/120\" without \"ft.\" was not read"),
            Map.entry("Kakkuu Spyder-Fiend (VEoR) actions: Web Snare",
                    "\"reach 30/60 ft.\" on a ranged attack was not read"),
            Map.entry("Kobold Scale Sorcerer (MPMM) actions: Chromatic Bolt",
                    "\"range 60 feet\" was not read; the generator reads \"ft\""),
            Map.entry("Dum-Dum Goblin (AWM) actions: Shortbow", NO_RANGE),
            Map.entry("Hill Giant, Blorbo (AWM) actions: Rock", NO_RANGE),
            Map.entry("Winged Kobold (MM) actions: Dropped Rock", NO_RANGE),
            Map.entry("Meletian Hoplite (MOT) actions: Spear",
                    "\"reach 5 ft.\" alone: the stat block gives its thrown spear no range")));

    private static JsonNode definitions;

    @BeforeAll
    static void readTheData() throws IOException {
        try (InputStream in = new ClassPathResource(FILE).getInputStream()) {
            definitions = JacksonDefaults.mapper().readTree(in);
        }
    }

    // The data is large, and the test JVM runs the other classes after this one (D203)
    @AfterAll
    static void letTheDataGo() {
        definitions = null;
    }

    @Test
    @DisplayName("Every melee attack has a reach, except the named entries whose data has none")
    void meleeReach() {
        TreeSet<String> missing = new TreeSet<>();
        each((key, action) -> {
            String attackType = string(action, "attackType");
            boolean melee = attackType.startsWith("MELEE") || attackType.equals("M");
            Targeting targeting = MonsterTargeting.of(action);
            if (melee && (targeting == null || targeting.reachFeet() == null)) {
                missing.add(key);
            }
        });
        assertEquals(MELEE_WITHOUT_REACH.keySet(), missing);
    }

    @Test
    @DisplayName("Every ranged or melee-or-ranged attack has a normal range, except the named entries whose data has "
            + "none")
    void rangedRange() {
        TreeSet<String> missing = new TreeSet<>();
        each((key, action) -> {
            Targeting targeting = MonsterTargeting.of(action);
            if (string(action, "attackType").contains("RANGED")
                    && (targeting == null || targeting.rangeFeet() == null)) {
                missing.add(key);
            }
        });
        assertEquals(RANGED_WITHOUT_RANGE.keySet(), missing);
    }

    @Test
    @DisplayName("Every AOE_* action has an area")
    void everyAreaIsTyped() {
        TreeSet<String> unclassified = new TreeSet<>();
        each((key, action) -> {
            MonsterTargeting.Reading reading = MonsterTargeting.read(action);
            if (string(action, "targetType").startsWith("AOE_")
                    && (reading.targeting() == null || reading.targeting().area() == null)) {
                unclassified.add(key + " (" + reading.unclassified() + ")");
            }
        });
        assertEquals(new TreeSet<>(), unclassified);
    }

    @Test
    @DisplayName("Areas the data once drew wrong: spheres on a point within range, a cone typed a sphere, ranges "
            + "held as an aoeSize (D246 review)")
    void correctedAreas() {
        Map<String, Targeting> found = new TreeMap<>();
        each((key, action) -> found.put(key, MonsterTargeting.of(action)));
        // "a 20-foot-radius sphere centered on a point the overlord can see within 120 feet of it" (MOT)
        assertEquals(Targeting.of(RangeType.DISTANCE, 120, null, null)
                        .withArea(Area.of(AreaShape.SPHERE, AreaOrigin.POINT, 20)),
                found.get("Abhorrent Overlord (MOT) actions: Storm of Crows"));
        // "Alustriel summons a 60-foot cone of silver fire" (VEoR)
        assertEquals(Targeting.of(RangeType.SELF, null, null, null)
                        .withArea(Area.of(AreaShape.CONE, AreaOrigin.SELF, 60)),
                found.get("Alustriel Silverhand (VEoR) actions: Argent Blaze (Requires Silver Fire)"));
        // "targets up to three creatures it can see within 120 feet of it" (MTF, MPMM): no area
        assertEquals(Targeting.of(RangeType.DISTANCE, 120, null, null),
                found.get("Sibriex (MPMM) actions: Warp Creature"));
        assertEquals(Targeting.of(RangeType.DISTANCE, 120, null, null),
                found.get("Sibriex (MTF) actions: Warp Creature"));
        // "shoots lightning at one creature within 120 feet of itself"
        assertEquals(Targeting.of(RangeType.DISTANCE, 120, null, null),
                found.get("Yggdrasti (MCV1SC) actions: Lightning Discharge (3/Day)"));
        // "a 20-foot-radius, 50-foot-high cylinder centered on that point", "within 120 feet of itself" (BGG)
        assertEquals(Targeting.of(RangeType.DISTANCE, 120, null, null)
                        .withArea(new Area(AreaShape.CYLINDER, AreaOrigin.POINT, 20, null, 50)),
                found.get("Cradle of the Fire Scion (BGG) bonusActions: Lava Geyser"));
        // "a 30-foot-radius, 100-foot-high cylinder", "at a point it can see within 90 feet of itself" (BGG)
        assertEquals(Targeting.of(RangeType.DISTANCE, 90, null, null)
                        .withArea(new Area(AreaShape.CYLINDER, AreaOrigin.POINT, 30, null, 100)),
                found.get("Cradle of the Cloud Scion (BGG) actions: Vortex"));
    }

    @Test
    @DisplayName("Coverage counts, printed: reach, range, long range, areas by shape and origin")
    void coverage() {
        Map<String, Integer> counts = new TreeMap<>();
        BiConsumer<String, Boolean> count = (name, yes) -> {
            if (yes) {
                counts.merge(name, 1, Integer::sum);
            }
        };
        each((key, action) -> {
            MonsterTargeting.Reading reading = MonsterTargeting.read(action);
            Targeting targeting = reading.targeting();
            count.accept("actions", true);
            count.accept("with targeting", targeting != null);
            if (targeting == null) {
                return;
            }
            count.accept("rangeType " + targeting.rangeType(), true);
            count.accept("with reach", targeting.reachFeet() != null);
            count.accept("with normal range", targeting.rangeFeet() != null);
            count.accept("with long range", targeting.longRangeFeet() != null);
            count.accept("with creature-type limits",
                    !targeting.targetTypes().isEmpty() || !targeting.noEffectOn().isEmpty());
            Area area = targeting.area();
            if (area != null) {
                count.accept("with area", true);
                count.accept("area " + area.shape() + " " + area.origin(), true);
                count.accept("area origin from " + reading.originBasis(), true);
                count.accept("area shape changed by its text", reading.shapeFromText());
                count.accept("area size from its text", reading.sizeFromText());
                count.accept("area size differing from aoeSize", reading.sizeCorrected());
                count.accept("area from the text of an action without targetType", reading.textOnly());
                count.accept("area line wider than 5 feet", area.widthFeet() != null && area.widthFeet() > 5);
                count.accept("area cylinder with a height", area.heightFeet() != null);
            }
        });
        StringBuilder report = new StringBuilder("Monster targeting coverage (D246):\n");
        counts.forEach((name, n) -> report.append(String.format("  %-55s %5d%n", name, n)));
        System.out.println(report);

        assertEquals(counts.get("with area"),
                counts.getOrDefault("area origin from TEXT", 0) + counts.getOrDefault("area origin from SHAPE", 0)
                        + counts.getOrDefault("area origin from ATTACK", 0)
                        + counts.getOrDefault("area origin from DEFAULT", 0));
        assertTrue(counts.get("with reach") > 3_000, "most attacks are melee, with a reach");
    }

    private static String string(JsonNode action, String key) {
        JsonNode value = action.get(key);
        return value != null && value.isString() ? value.asString() : "";
    }

    private static void each(BiConsumer<String, JsonNode> check) {
        for (JsonNode definition : definitions) {
            String monster = definition.path("monsterName").asString() + " (" + definition.path("source").asString()
                    + ")";
            for (String list : LISTS) {
                for (JsonNode action : definition.path(list)) {
                    check.accept(monster + " " + list + ": " + action.path("name").asString(), action);
                }
            }
        }
    }
}
