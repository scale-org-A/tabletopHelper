package com.tabletophelper.encounter.state;

/**
 * A participant the DM removed from the encounter, as the players' combat log still needs it once its row is gone
 * (D245, D246): its name, whether it was hidden from players, whose entries stay hidden and whose name stays out of
 * other entries' text, and whether players saw it as a monster, without its numbers.
 */
public record RemovedParticipant(String displayName, boolean hidden, boolean numbersHidden) {
}
