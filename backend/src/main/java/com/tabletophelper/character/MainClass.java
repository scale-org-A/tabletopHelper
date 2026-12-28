package com.tabletophelper.character;

import com.tabletophelper.character.state.ClassEntry;

import java.util.List;

/**
 * A character's main class (D246), whose icon and colour its default token shows: the class it has the most levels
 * in, and of two with as many, the one it took first. A character with no class entries has the class it was created
 * with.
 */
public final class MainClass {

    private MainClass() {
    }

    /** The main class's name, such as "Wizard", or null for a character with no class. */
    public static String of(PlayerCharacter character) {
        List<ClassEntry> entries = character.getMulticlassEntries();
        ClassEntry main = null;
        if (entries != null) {
            // In the order they were taken, so a later class must have more levels to take its place
            for (ClassEntry entry : entries) {
                if (entry != null && entry.className() != null && (main == null || entry.level() > main.level())) {
                    main = entry;
                }
            }
        }
        return main != null ? main.className() : character.getCharacterClass();
    }
}
