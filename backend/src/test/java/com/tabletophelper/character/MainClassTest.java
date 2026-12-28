package com.tabletophelper.character;

import com.tabletophelper.character.state.ClassEntry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** A character's main class, whose icon and colour its default token shows (D246). */
class MainClassTest {

    private static ClassEntry entry(String className, int level) {
        return new ClassEntry(UUID.randomUUID(), className, null, null, level);
    }

    private static PlayerCharacter character(String createdAs, List<ClassEntry> entries) {
        return PlayerCharacter.builder().characterClass(createdAs).multiclassEntries(entries).build();
    }

    @Test
    @DisplayName("The class with the most levels is the main one, though taken later")
    void mostLevels() {
        assertThat(MainClass.of(character("Fighter", List.of(entry("Fighter", 2), entry("Wizard", 5)))))
                .isEqualTo("Wizard");
    }

    @Test
    @DisplayName("Of two classes with as many levels, the one taken first is the main one")
    void tieGoesToFirst() {
        assertThat(MainClass.of(character("Rogue", List.of(entry("Rogue", 3), entry("Warlock", 3), entry("Bard", 1)))))
                .isEqualTo("Rogue");
    }

    @Test
    @DisplayName("A single class is the main one, and without class entries the class created with is")
    void singleOrNone() {
        assertThat(MainClass.of(character("Cleric", List.of(entry("Cleric", 7))))).isEqualTo("Cleric");
        assertThat(MainClass.of(character("Druid", null))).isEqualTo("Druid");
        assertThat(MainClass.of(character("Monk", List.of()))).isEqualTo("Monk");
        assertThat(MainClass.of(character(null, null))).isNull();
    }
}
