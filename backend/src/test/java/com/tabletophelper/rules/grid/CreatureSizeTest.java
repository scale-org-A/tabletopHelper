package com.tabletophelper.rules.grid;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;

import static org.assertj.core.api.Assertions.assertThat;

/** Reading a creature's size from a stat block or race (D246). */
class CreatureSizeTest {

    @ParameterizedTest(name = "\"{0}\" is {1}")
    @CsvSource({
            "Tiny, TINY", "Medium, MEDIUM", "Large, LARGE", "gargantuan, GARGANTUAN", "' Huge ', HUGE",
            "Small/Medium, MEDIUM", "Medium/Small, MEDIUM", "Varies, MEDIUM", "Titanic, MEDIUM"})
    @DisplayName("A named size reads as itself; of two sizes the larger; anything else is Medium")
    void reads(String name, CreatureSize expected) {
        assertThat(CreatureSize.of(name)).isEqualTo(expected);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @DisplayName("A missing size is Medium")
    void missing(String name) {
        assertThat(CreatureSize.of(name)).isEqualTo(CreatureSize.MEDIUM);
    }
}
