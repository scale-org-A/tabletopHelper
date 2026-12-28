package com.tabletophelper.encounter.internal;

import com.tabletophelper.encounter.dto.Targeting;
import com.tabletophelper.reference.SpellTemplate;
import com.tabletophelper.rules.grid.Area;
import com.tabletophelper.rules.grid.AreaOrigin;
import com.tabletophelper.rules.grid.AreaShape;
import com.tabletophelper.rules.grid.RangeType;
import com.tabletophelper.shared.JacksonDefaults;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.io.InputStream;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A spell's range, area and creature-type limits for the Battle Map (D246): the range read back from the spells
 * table's wording, which SpellLoader writes from 5etools' numbers, and the template's area and types.
 */
class SpellTargetingTest {

    private static final String DEFINITIONS = "/data/spell-effects/spell-effect-definitions.json";
    private static final Map<String, JsonNode> TEMPLATES = new LinkedHashMap<>();
    private static final Map<String, JsonNode> SPELLS = new LinkedHashMap<>();

    @BeforeAll
    static void read() throws IOException {
        try (InputStream in = SpellTargetingTest.class.getResourceAsStream(DEFINITIONS)) {
            for (JsonNode definition : JacksonDefaults.mapper().readTree(in)) {
                TEMPLATES.put(key(definition.path("spellName").asString()), definition);
            }
        }
        Resource[] files = new PathMatchingResourcePatternResolver()
                .getResources("classpath:data/5etools/spells/spells-*.json");
        for (Resource file : files) {
            try (InputStream in = file.getInputStream()) {
                for (JsonNode spell : JacksonDefaults.mapper().readTree(in).path("spell")) {
                    SPELLS.putIfAbsent(key(spell.path("name").asString()), spell);
                }
            }
        }
    }

    @ParameterizedTest(name = "\"{0}\" is {1} {2}")
    @CsvSource(nullValues = "-", value = {
            "150 feet, DISTANCE, 150",
            "1 foot, DISTANCE, 1",
            "5 feet, DISTANCE, 5",
            "1 mile, DISTANCE, 5280",
            "500 miles, DISTANCE, 2640000",
            "Self, SELF, -",
            "Self (15-foot cone), SELF, -",
            "Self (1-mile radius), SELF, -",
            "Touch, TOUCH, -",
            "Sight, SIGHT, -",
            "Unlimited, UNLIMITED, -",
            "Special, SPECIAL, -"})
    @DisplayName("Every wording the spells table uses reads back as a range, miles in feet")
    void wordings(String text, RangeType type, Integer feet) {
        Targeting targeting = SpellTargeting.range(text);

        assertThat(targeting.rangeType()).isEqualTo(type);
        assertThat(targeting.rangeFeet()).isEqualTo(feet);
        assertThat(targeting.longRangeFeet()).isNull();
        assertThat(targeting.reachFeet()).isNull();
    }

    @Test
    @DisplayName("No range, or one in no known wording, gives no targeting")
    void unreadable() {
        assertThat(SpellTargeting.range(null)).isNull();
        assertThat(SpellTargeting.range("  ")).isNull();
        assertThat(SpellTargeting.of("about 30 paces", null)).isNull();
    }

    @Test
    @DisplayName("Fireball reaches 150 feet with a 20-foot sphere on a point (PHB p.241)")
    void fireball() {
        Targeting targeting = SpellTargeting.of("150 feet", template("Fireball"));

        assertThat(targeting.rangeType()).isEqualTo(RangeType.DISTANCE);
        assertThat(targeting.rangeFeet()).isEqualTo(150);
        assertThat(targeting.area()).isEqualTo(Area.of(AreaShape.SPHERE, AreaOrigin.POINT, 20));
        assertThat(targeting.targetTypes()).isEmpty();
    }

    @Test
    @DisplayName("Burning Hands is Self with a 15-foot cone from the caster (PHB p.220)")
    void burningHands() {
        Targeting targeting = SpellTargeting.of("Self (15-foot cone)", template("Burning Hands"));

        assertThat(targeting.rangeType()).isEqualTo(RangeType.SELF);
        assertThat(targeting.rangeFeet()).isNull();
        assertThat(targeting.area()).isEqualTo(Area.of(AreaShape.CONE, AreaOrigin.SELF, 15));
    }

    @Test
    @DisplayName("Green-Flame Blade's and Lightning Lure's radius is how far their target may be (TCE p.107, D246)")
    void radiusAsTargetDistance() {
        Targeting blade = SpellTargeting.of("Self (5-foot radius)", template("Green-Flame Blade"));
        Targeting lure = SpellTargeting.of("Self (15-foot radius)", template("Lightning Lure"));

        assertThat(blade.rangeType()).isEqualTo(RangeType.DISTANCE);
        assertThat(blade.rangeFeet()).isEqualTo(5);
        assertThat(blade.area()).isNull();
        assertThat(lure.rangeFeet()).isEqualTo(15);
        // A radius that is the spell's area stays Self
        assertThat(SpellTargeting.of("Self (10-foot radius)", template("Arms of Hadar")).rangeType())
                .isEqualTo(RangeType.SELF);
    }

    @Test
    @DisplayName("Hold Person takes only humanoids, and Hold Monster has no effect on undead (PHB p.251)")
    void creatureTypes() {
        assertThat(SpellTargeting.of("60 feet", template("Hold Person")).targetTypes()).containsExactly("humanoid");
        Targeting monster = SpellTargeting.of("90 feet", template("Hold Monster"));
        assertThat(monster.targetTypes()).isEmpty();
        assertThat(monster.noEffectOn()).containsExactly("undead");
    }

    @Test
    @DisplayName("Calm Emotions' area affects only humanoids (PHB p.221), and Dragon's Breath's cast isn't aimed with "
            + "its cone (XGE p.154); Fireball's is (D246)")
    void affectsOnlyAndAreaOnCast() {
        Targeting calm = SpellTargeting.of("60 feet", template("Calm Emotions"));
        Targeting breath = SpellTargeting.of("Touch", template("Dragon's Breath"));
        Targeting fireball = SpellTargeting.of("150 feet", template("Fireball"));

        assertThat(calm.affectsOnly()).containsExactly("humanoid");
        assertThat(calm.targetTypes()).isEmpty();
        assertThat(calm.areaOnCast()).isNull();
        assertThat(calm.placesArea()).isTrue();
        assertThat(breath.areaOnCast()).isFalse();
        assertThat(breath.placesArea()).isFalse();
        assertThat(fireball.affectsOnly()).isEmpty();
        assertThat(fireball.areaOnCast()).isNull();
    }

    @ParameterizedTest(name = "{0}''s cast affects {2} in its area")
    @DisplayName("Which creatures in its area a cast affects, from what the spell does rather than its side flags "
            + "(D246, review 25 recheck N1)")
    @CsvSource(nullValues = "-", delimiter = '|', value = {
            // Every creature covered: harmful areas, whatever their old side flags said (PHB p.241), and those that
            // also act later as they appear (PHB p.246, p.254)
            "Fireball|150 feet|-",
            "Grease|60 feet|-",
            "Insect Plague|300 feet|-",
            // Neither harmful nor a boon: Darkness and Silence fall on whoever is there (PHB p.230, p.275)
            "Darkness|60 feet|-",
            "Silence|120 feet|-",
            // A cast that resolves nothing, its area acting later (PHB p.277, p.278, p.248), as on a creature that
            // enters it or starts its turn there (PHB p.222, p.261, p.278, D246), a boon's included (XGE p.157, PHB
            // p.216)
            "Spike Growth|150 feet|NONE",
            "Cloud of Daggers|60 feet|NONE",
            "Moonbeam|120 feet|NONE",
            "Spirit Guardians|Self (15-foot radius)|NONE",
            "Healing Spirit|60 feet|NONE",
            "Aura of Vitality|Self (30-foot radius)|NONE",
            // and one with no area for the map, as Flaming Sphere's sphere (PHB p.242)
            "Flaming Sphere|60 feet|NONE",
            "Stinking Cloud|90 feet|NONE",
            "Gust of Wind|Self (60-foot line)|NONE",
            // Boons for the caster's side: healing and buffs (PHB p.258, p.221, p.251)
            "Mass Cure Wounds|60 feet|ALLIES",
            "Circle of Power|Self (30-foot radius)|ALLIES",
            "Holy Aura|Self (30-foot radius)|ALLIES",
            // The data's own word wins (PHB p.231, p.246)
            "Destructive Wave|Self (30-foot radius)|CHOSEN",
            "Guardian of Faith|30 feet|NONE",
            // An area that isn't the cast's: Dragon's Breath's exhalation (XGE p.154)
            "Dragon's Breath|Touch|-",
    })
    void areaTargets(String spell, String range, String expected) {
        assertThat(SpellTargeting.of(range, template(spell)).areaTargets()).isEqualTo(expected);
    }

    @Test
    @DisplayName("Cloud of Daggers' and Spike Growth's areas reach foes as well as allies (PHB p.222, p.277)")
    void harmfulAreasReachFoes() {
        for (String spell : List.of("Cloud of Daggers", "Spike Growth")) {
            SpellTemplate template = template(spell);
            assertThat(template.canTargetEnemies()).as(spell).isTrue();
            assertThat(template.canTargetAllies()).as(spell).isTrue();
            assertThat(template.harmful()).as(spell).isTrue();
            assertThat(template.helpsOwnSide()).as(spell).isFalse();
        }
    }

    @Test
    @DisplayName("A template that doesn't fit its records still gives the range")
    void unreadableTemplate() {
        SpellTemplate broken = SpellTemplate.of(JacksonDefaults.mapper().readTree(
                "{\"spellName\": \"Broken\", \"area\": {\"shape\": \"BLOB\", \"origin\": \"POINT\", \"sizeFeet\": 5}}"));

        Targeting targeting = SpellTargeting.of("30 feet", broken);

        assertThat(broken.unreadable()).isNotNull();
        assertThat(targeting).isEqualTo(Targeting.of(RangeType.DISTANCE, 30, null, null));
    }

    @Test
    @DisplayName("Every spell's range reads back from the spells table's wording, and a Self area has a Self template")
    void everySpell() {
        Map<RangeType, Integer> byType = new EnumMap<>(RangeType.class);
        Map<String, Integer> areas = new TreeMap<>();
        TEMPLATES.forEach((key, definition) -> {
            JsonNode spell = SPELLS.get(key);
            assertThat(spell).as(key).isNotNull();
            String wording = range(spell);
            Targeting targeting = SpellTargeting.of(wording, SpellTemplate.of(definition));

            assertThat(targeting).as(key + ": " + wording).isNotNull();
            byType.merge(targeting.rangeType(), 1, Integer::sum);
            if (targeting.area() != null) {
                areas.merge(targeting.area().shape() + " " + targeting.area().origin(), 1, Integer::sum);
            }
            // A radius that isn't an area is a target distance (Green-Flame Blade, Booming Blade, Lightning Lure)
            if (wording.startsWith("Self (") && wording.contains("-foot")) {
                assertThat(targeting.rangeType()).as(key)
                        .isEqualTo(targeting.area() == null && wording.endsWith("radius)") ? RangeType.DISTANCE
                                : RangeType.SELF);
            }
            if (targeting.rangeType() == RangeType.DISTANCE) {
                assertThat(targeting.rangeFeet()).as(key).isPositive();
            }
        });
        System.out.println("Spell ranges by type: " + byType + "; areas: " + areas);

        assertThat(byType.values().stream().mapToInt(Integer::intValue).sum()).isEqualTo(TEMPLATES.size());
        assertThat(byType.get(RangeType.DISTANCE)).isGreaterThan(300);
    }

    private static SpellTemplate template(String name) {
        return SpellTemplate.of(TEMPLATES.get(key(name)));
    }

    // The range as SpellLoader.parseRange words it, a unit of one in the singular
    private static String range(JsonNode spell) {
        JsonNode range = spell.path("range");
        String type = range.path("type").asString("");
        JsonNode distance = range.path("distance");
        String unit = distance.path("type").asString("");
        if (type.equals("special")) {
            return "Special";
        }
        if (!type.equals("point")) {
            return "Self (" + distance.path("amount").asInt() + "-" + (unit.startsWith("mile") ? "mile" : "foot")
                    + " " + type + ")";
        }
        int amount = distance.path("amount").asInt();
        return switch (unit) {
            case "self" -> "Self";
            case "touch" -> "Touch";
            case "sight" -> "Sight";
            case "unlimited" -> "Unlimited";
            default -> amount + " " + (amount == 1 ? List.of("feet", "foot").contains(unit) ? "foot"
                    : unit.replaceAll("s$", "") : unit);
        };
    }

    private static String key(String name) {
        return name.toLowerCase(Locale.ROOT);
    }
}
