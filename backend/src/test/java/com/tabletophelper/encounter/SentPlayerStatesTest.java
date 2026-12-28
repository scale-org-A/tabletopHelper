package com.tabletophelper.encounter;

import com.tabletophelper.character.state.SpellSlot;
import com.tabletophelper.encounter.dto.EncounterResponse;
import com.tabletophelper.encounter.dto.EncounterResponse.ParticipantResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Working out whether a Player View destination needs a state (D245, D246). */
class SentPlayerStatesTest {

    private final SentPlayerStates sent = new SentPlayerStates();
    private final UUID encounterId = UUID.randomUUID();
    private final UUID ariaId = UUID.randomUUID();

    private EncounterResponse state(int ariaHp) {
        return EncounterResponse.builder()
                .id(encounterId)
                .name("Goblin Ambush")
                .status("ACTIVE")
                .roundNumber(1)
                .participants(List.of(ParticipantResponse.builder()
                        .id(ariaId).participantType("PLAYER").displayName("Aria")
                        .hpMax(20).hpCurrent(ariaHp).lifeState("ALIVE")
                        .build()))
                .build();
    }

    @Test
    @DisplayName("A destination sent nothing yet needs the state")
    void firstIsChanged() {
        assertTrue(sent.changed("x", state(20)));
    }

    @Test
    @DisplayName("An equal state, though a different object, needs nothing; a different one is needed again")
    void equalStateIsUnchanged() {
        sent.changed("x", state(20));

        assertFalse(sent.changed("x", state(20)));
        assertTrue(sent.changed("x", state(19)));
        assertFalse(sent.changed("x", state(19)));
    }

    @Test
    @DisplayName("Going back to a state sent before the last is a change, as clients hold the last one")
    void backToAnEarlierStateIsChanged() {
        sent.changed("x", state(20));
        sent.changed("x", state(19));

        assertTrue(sent.changed("x", state(20)));
    }

    @Test
    @DisplayName("Each destination is compared with what it was sent")
    void destinationsAreSeparate() {
        sent.changed("x", state(20));

        assertTrue(sent.changed("y", state(20)));
        assertFalse(sent.changed("x", state(20)));
    }

    @Test
    @DisplayName("Fields left out of the JSON, as the DM's ID, are never sent and so don't count")
    void ignoredFieldsDontCount() {
        EncounterResponse before = state(20);
        before.setDmUserId(UUID.randomUUID());
        sent.changed("x", before);
        EncounterResponse after = state(20);
        after.setDmUserId(UUID.randomUUID());

        assertFalse(sent.changed("x", after));
    }

    @Test
    @DisplayName("Maps with the same entries in a different order are the same state")
    void mapOrderDoesntCount() {
        Map<String, SpellSlot> slots = new LinkedHashMap<>();
        slots.put("1", new SpellSlot(4, 1));
        slots.put("2", new SpellSlot(3, 0));
        Map<String, SpellSlot> reversed = new LinkedHashMap<>();
        reversed.put("2", new SpellSlot(3, 0));
        reversed.put("1", new SpellSlot(4, 1));
        sent.changed("x", withSlots(slots));

        assertFalse(sent.changed("x", withSlots(reversed)));
    }

    private EncounterResponse withSlots(Map<String, SpellSlot> slots) {
        EncounterResponse state = state(20);
        state.getParticipants().getFirst().setSpellSlotsCurrent(slots);
        return state;
    }

    @Test
    @DisplayName("A state sent whatever came before, as a join's, is what the next change is compared with")
    void sentIsRemembered() {
        sent.changed("x", state(20));

        sent.sent("x", state(19));

        assertFalse(sent.changed("x", state(19)));
        assertTrue(sent.changed("x", state(20)));
    }

    @Test
    @DisplayName("A forgotten destination, after a failed send or once its encounter is gone, needs its next state")
    void forgottenIsChanged() {
        sent.changed("x", state(20));

        sent.forget("x");

        assertTrue(sent.changed("x", state(20)));
    }

    @Test
    @DisplayName("Only the destinations most recently sent are remembered, so the memory is bounded")
    void memoryIsBounded() {
        sent.changed("first", state(20));
        for (int i = 0; i < SentPlayerStates.REMEMBERED_DESTINATIONS; i++) {
            sent.changed("other" + i, state(20));
        }

        assertTrue(sent.changed("first", state(20)));
        assertFalse(sent.changed("other" + (SentPlayerStates.REMEMBERED_DESTINATIONS - 1), state(20)));
    }
}
