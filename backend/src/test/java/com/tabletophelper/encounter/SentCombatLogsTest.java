package com.tabletophelper.encounter;

import com.tabletophelper.encounter.dto.CombatLogResponse;
import com.tabletophelper.encounter.dto.CombatLogUpdate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/** Working out what a combat log destination needs to catch up (D246). */
class SentCombatLogsTest {

    private final SentCombatLogs sent = new SentCombatLogs();

    private static CombatLogResponse entry(String description) {
        return CombatLogResponse.builder().description(description).build();
    }

    private static final CombatLogResponse A = entry("a");
    private static final CombatLogResponse B = entry("b");
    private static final CombatLogResponse C = entry("c");

    @Test
    @DisplayName("A destination sent nothing yet gets the whole log, an empty one included")
    void firstIsWhole() {
        assertEquals(Optional.of(new CombatLogUpdate(0, List.of(A))), sent.updateFor("x", List.of(A)));
        assertEquals(Optional.of(new CombatLogUpdate(0, List.of())), sent.updateFor("y", List.of()));
    }

    @Test
    @DisplayName("A log that begins with what was sent gets the entries after it")
    void appends() {
        sent.updateFor("x", List.of(A));

        assertEquals(Optional.of(new CombatLogUpdate(1, List.of(B, C))), sent.updateFor("x", List.of(A, B, C)));
        assertEquals(Optional.of(new CombatLogUpdate(3, List.of(A))), sent.updateFor("x", List.of(A, B, C, A)));
    }

    @Test
    @DisplayName("A log sent before was empty: what follows is a whole log, which clients treat as a replacement")
    void appendToEmptyIsWhole() {
        sent.updateFor("x", List.of());

        assertEquals(Optional.of(new CombatLogUpdate(0, List.of(A))), sent.updateFor("x", List.of(A)));
    }

    @Test
    @DisplayName("An unchanged log needs nothing")
    void unchangedNeedsNothing() {
        sent.updateFor("x", List.of(A, B));

        assertEquals(Optional.empty(), sent.updateFor("x", List.of(A, B)));
    }

    @Test
    @DisplayName("A shorter log, one of the same length with an entry changed, or a longer one whose start changed, "
            + "is sent whole")
    void changedStartIsWhole() {
        sent.updateFor("x", List.of(A, B));
        assertEquals(Optional.of(new CombatLogUpdate(0, List.of(A))), sent.updateFor("x", List.of(A)));

        sent.updateFor("x", List.of(A, B));
        assertEquals(Optional.of(new CombatLogUpdate(0, List.of(A, C))), sent.updateFor("x", List.of(A, C)));

        sent.updateFor("x", List.of(A, B));
        assertEquals(Optional.of(new CombatLogUpdate(0, List.of(B, A, C))), sent.updateFor("x", List.of(B, A, C)));
    }

    @Test
    @DisplayName("A forgotten destination's next update is whole")
    void forgetMakesNextWhole() {
        sent.updateFor("x", List.of(A));

        sent.forget("x");

        assertEquals(Optional.of(new CombatLogUpdate(0, List.of(A, B))), sent.updateFor("x", List.of(A, B)));
    }

    @Test
    @DisplayName("Destinations are tracked separately")
    void destinationsApart() {
        sent.updateFor("x", List.of(A));
        sent.updateFor("y", List.of(B, C));

        assertEquals(Optional.of(new CombatLogUpdate(1, List.of(C))), sent.updateFor("x", List.of(A, C)));
    }

    @Test
    @DisplayName("Past the limit the destination least recently sent is dropped, and its next update is whole; one "
            + "sent again since is kept")
    void dropsTheLeastRecentlySent() {
        sent.updateFor("first", List.of(A));
        sent.updateFor("second", List.of(A));
        for (int i = 2; i < SentCombatLogs.REMEMBERED_DESTINATIONS; i++) {
            sent.updateFor("filler " + i, List.of(A));
        }
        // "first" is sent again, so "second" is now the least recently sent
        sent.updateFor("first", List.of(A));

        sent.updateFor("one too many", List.of(A));

        assertEquals(Optional.of(new CombatLogUpdate(1, List.of(B))), sent.updateFor("first", List.of(A, B)));
        assertEquals(Optional.of(new CombatLogUpdate(0, List.of(A, B))), sent.updateFor("second", List.of(A, B)));
    }
}
