package com.tabletophelper.reference;

import com.tabletophelper.rules.grid.Area;
import com.tabletophelper.rules.grid.AreaOrigin;
import com.tabletophelper.rules.grid.AreaShape;
import com.tabletophelper.shared.JacksonDefaults;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The spells' areas and creature-type limits as the game data ships them (D246): every area reads, a spell whose range
 * is an area from its caster has that area from its caster, and the dimensions below are typed out from the books.
 */
class SpellAreaDataTest {

    private static final String DEFINITIONS = "/data/spell-effects/spell-effect-definitions.json";
    private static final String RAW_SPELLS = "classpath:data/5etools/spells/spells-*.json";

    /**
     * Spells whose range 5etools gives as a radius from the caster but which have no area: the radius is how far their
     * single target can be, as Booming Blade's 5 feet (TCE p.106), or Control Weather's 5 miles of weather (PHB p.228).
     */
    private static final Set<String> RADIUS_RANGE_WITHOUT_AREA = Set.of("Booming Blade", "Green-Flame Blade",
            "Lightning Lure", "Control Weather");

    private static final Map<String, JsonNode> DEFINITIONS_READ = definitions();
    private static final Map<String, JsonNode> RAW_READ = rawSpells();

    private static Map<String, JsonNode> definitions() {
        Map<String, JsonNode> byName = new LinkedHashMap<>();
        try (InputStream in = SpellAreaDataTest.class.getResourceAsStream(DEFINITIONS)) {
            for (JsonNode definition : JacksonDefaults.mapper().readTree(in)) {
                byName.put(definition.path("spellName").asString(), definition);
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return byName;
    }

    // The raw 5etools spells by lower-case name
    private static Map<String, JsonNode> rawSpells() {
        Map<String, JsonNode> byName = new HashMap<>();
        try {
            for (Resource file : new PathMatchingResourcePatternResolver().getResources(RAW_SPELLS)) {
                try (InputStream in = file.getInputStream()) {
                    for (JsonNode spell : JacksonDefaults.mapper().readTree(in).path("spell")) {
                        byName.put(spell.path("name").asString().toLowerCase(Locale.ROOT), spell);
                    }
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return byName;
    }

    private static SpellTemplate template(String spell) {
        JsonNode definition = DEFINITIONS_READ.get(spell);
        assertNotNull(definition, spell);
        return SpellTemplate.of(definition);
    }

    @Test
    @DisplayName("Every definition's area reads into an Area, and a definition without one has none")
    void everyAreaReads() {
        int areas = 0;
        for (var entry : DEFINITIONS_READ.entrySet()) {
            SpellTemplate template = SpellTemplate.of(entry.getValue());
            assertNull(template.unreadable(), entry.getKey());
            if (entry.getValue().has("area")) {
                assertNotNull(template.area(), entry.getKey());
                areas++;
            } else {
                assertNull(template.area(), entry.getKey());
            }
        }
        assertTrue(areas > 100, "only " + areas + " areas");
    }

    @Test
    @DisplayName("A spell whose range is an area from its caster, as Self (15-foot cone), has that area from its "
            + "caster: a cone, line or cube of that size, and a sphere for a radius, sphere or hemisphere")
    void selfRangesAreSelfAreas() {
        List<String> checked = new ArrayList<>();
        for (String spell : DEFINITIONS_READ.keySet()) {
            JsonNode raw = RAW_READ.get(spell.toLowerCase(Locale.ROOT));
            assertNotNull(raw, spell + " has no 5etools spell");
            JsonNode range = raw.path("range");
            AreaShape expected = switch (range.path("type").asString()) {
                case "cone" -> AreaShape.CONE;
                case "line" -> AreaShape.LINE;
                case "cube" -> AreaShape.CUBE;
                case "radius", "sphere", "hemisphere" -> AreaShape.SPHERE;
                default -> null;
            };
            if (expected == null) {
                continue;
            }
            Area area = template(spell).area();
            if (RADIUS_RANGE_WITHOUT_AREA.contains(spell)) {
                assertNull(area, spell);
                continue;
            }
            assertEquals("feet", range.path("distance").path("type").asString(), spell);
            assertNotNull(area, spell + " has no area");
            assertEquals(expected, area.shape(), spell);
            assertEquals(AreaOrigin.SELF, area.origin(), spell);
            assertEquals(range.path("distance").path("amount").asInt(), area.sizeFeet(), spell);
            checked.add(spell);
        }
        assertTrue(checked.containsAll(List.of("Burning Hands", "Thunderwave", "Lightning Bolt", "Spirit Guardians",
                "Antimagic Field", "Leomund's Tiny Hut")), checked.toString());
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', nullValues = "-", value = {
            "Fireball|SPHERE|POINT|20|-|-",                   // PHB p.241
            "Lightning Bolt|LINE|SELF|100|5|-",               // PHB p.255
            "Gust of Wind|LINE|SELF|60|10|-",                 // PHB p.248
            "Burning Hands|CONE|SELF|15|-|-",                 // PHB p.220
            "Thunderwave|CUBE|SELF|15|-|-",                   // PHB p.282
            "Moonbeam|CYLINDER|POINT|5|-|40",                 // PHB p.261
            "Spirit Guardians|SPHERE|SELF|15|-|-",            // PHB p.278
            "Cone of Cold|CONE|SELF|60|-|-",                  // PHB p.224
            "Flame Strike|CYLINDER|POINT|10|-|40",            // PHB p.242
            "Sleet Storm|CYLINDER|POINT|40|-|20",             // PHB p.276
            "Entangle|CUBE|POINT|20|-|-",                     // PHB p.238, a 20-foot square
            "Spike Growth|CYLINDER|POINT|20|-|-",             // PHB p.277, a 20-foot radius on the ground
            "Leomund's Tiny Hut|SPHERE|SELF|10|-|-",          // PHB p.255, a 10-foot-radius dome
            "Ice Knife|SPHERE|POINT|5|-|-",                   // XGE p.157, around its target
            "Aganazzar's Scorcher|LINE|SELF|30|5|-"})         // XGE p.150, emanating from the caster
    @DisplayName("Areas typed out from the books")
    void spotChecks(String spell, AreaShape shape, AreaOrigin origin, int size, Integer width, Integer height) {
        assertEquals(new Area(shape, origin, size, width, height), template(spell).area());
    }

    @Test
    @DisplayName("A wall has no area, as none of the five shapes draws it (Wall of Fire, PHB p.285)")
    void wallsHaveNone() {
        for (var entry : DEFINITIONS_READ.entrySet()) {
            if ("wall".equalsIgnoreCase(entry.getValue().path("aoeShape").asString(""))) {
                assertNull(template(entry.getKey()).area(), entry.getKey());
            }
        }
        assertNull(template("Wall of Fire").area());
        assertNull(template("Blade Barrier").area());
    }

    @Test
    @DisplayName("Creature-type limits from the text: Hold Person and Charm Person take a humanoid, Animal Friendship "
            + "a beast, and Cure Wounds, Healing Word and Cause Fear do nothing to undead or constructs")
    void creatureTypes() {
        assertEquals(List.of("humanoid"), template("Hold Person").targetTypes());     // PHB p.251
        assertEquals(List.of("humanoid"), template("Charm Person").targetTypes());    // PHB p.221
        assertEquals(List.of("beast"), template("Animal Friendship").targetTypes());  // PHB p.212
        assertEquals(List.of("undead", "construct"), template("Cure Wounds").noEffectOn());   // PHB p.230
        assertEquals(List.of("undead", "construct"), template("Healing Word").noEffectOn());  // PHB p.250
        assertEquals(List.of("undead", "construct"), template("Cause Fear").noEffectOn());    // XGE p.151
        // Each humanoid in its sphere, a limit on what the area affects rather than on what it can target (PHB p.221)
        assertTrue(template("Calm Emotions").targetTypes().isEmpty());
    }

    @Test
    @DisplayName("What an area alone affects (D246): Calm Emotions' humanoids, and the five kinds Hallow, Forbiddance "
            + "and Temple of the Gods name; Magic Circle's targets are the creatures it protects, of any type")
    void affectsOnly() {
        List<String> five = List.of("celestial", "elemental", "fey", "fiend", "undead");
        Map<String, List<String>> expected = Map.of(
                "Calm Emotions", List.of("humanoid"),   // PHB p.221
                "Hallow", five,                         // PHB p.249
                "Forbiddance", five,                    // PHB p.243
                "Temple of the Gods", five);            // XGE p.167
        for (String name : DEFINITIONS_READ.keySet()) {
            assertEquals(expected.getOrDefault(name, List.of()), template(name).affectsOnly(), name);
        }
    }

    @Test
    @DisplayName("Spells whose cast isn't aimed with their area's one template (D246): a later use's area, as Dragon's "
            + "Breath's, or several areas, as Meteor Swarm's")
    void areaOnCast() {
        Set<String> later = Set.of("Dragon's Breath", "Illusory Dragon", "Investiture of Flame", "Investiture of Ice",
                "Investiture of Stone", "Investiture of Wind", "Draconic Transformation", "Meteor Swarm",
                "Melf's Minute Meteors");
        for (String name : DEFINITIONS_READ.keySet()) {
            assertEquals(!later.contains(name), template(name).areaOnCast(), name);
        }
    }
}
