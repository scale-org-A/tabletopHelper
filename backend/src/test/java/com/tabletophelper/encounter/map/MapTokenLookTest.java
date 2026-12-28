package com.tabletophelper.encounter.map;

import com.tabletophelper.encounter.map.dto.MapTokenResponse.CreatureType;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The creature type a token's icon shows, read from a stat block's text (D246). */
class MapTokenLookTest {

    @ParameterizedTest(name = "\"{0}\" is {1}")
    @CsvSource({
            "humanoid, HUMANOID",
            "Undead, UNDEAD",
            "beast, BEAST",
            "celestial or fiend, CELESTIAL",
            "fiend or celestial, FIEND",
            "monstrosity, MONSTROSITY",
            "ooze, OOZE",
            "plant, PLANT",
            "fey, FEY",
            "giant, GIANT",
            "dragon, DRAGON",
            "construct, CONSTRUCT",
            "elemental, ELEMENTAL",
            "aberration, ABERRATION"
    })
    @DisplayName("Each of the fourteen types is read, and of two named the first")
    void readsType(String text, CreatureType type) {
        assertThat(CreatureType.of(text)).isEqualTo(type);
    }

    @Test
    @DisplayName("No type, or one that isn't among the fourteen, shows the plain icon")
    void unknownType() {
        assertThat(CreatureType.of(null)).isNull();
        assertThat(CreatureType.of("")).isNull();
        assertThat(CreatureType.of("swarm")).isNull();
    }
}
