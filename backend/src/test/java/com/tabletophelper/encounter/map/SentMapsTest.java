package com.tabletophelper.encounter.map;

import com.tabletophelper.encounter.map.dto.BattleMapResponse;
import com.tabletophelper.encounter.map.dto.MapMessage;
import com.tabletophelper.encounter.map.dto.MapTokenResponse;
import com.tabletophelper.rules.grid.CoverageRule;
import com.tabletophelper.rules.grid.CreatureSize;
import com.tabletophelper.rules.grid.DiagonalRule;
import com.tabletophelper.rules.grid.GridType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

class SentMapsTest {

    private static final String DESTINATION = "/topic/encounter/x/map";
    private final SentMaps sent = new SentMaps();
    private final UUID aria = UUID.randomUUID();
    private final UUID goblin = UUID.randomUUID();

    private static MapTokenResponse token(UUID id, int x, Long version) {
        return new MapTokenResponse(id, x, 0, CreatureSize.MEDIUM, null, version, null, null, null);
    }

    private static final UUID ENCOUNTER = UUID.randomUUID();

    private static BattleMapResponse map(int width, Long version, MapTokenResponse... tokens) {
        return new BattleMapResponse(ENCOUNTER, GridType.SQUARE, width, 8, DiagonalRule.EVERY_FIVE,
                CoverageRule.CENTRE, null, 70, 0, 0, version, List.of(tokens));
    }

    private static List<String> types(List<MapMessage> messages) {
        return messages.stream().map(MapMessage::type).toList();
    }

    @Test
    @DisplayName("A destination not sent to yet gets the whole map")
    void firstSendIsWhole() {
        assertThat(types(sent.messagesFor(DESTINATION, map(10, 1L), null, null))).containsExactly("MAP");
    }

    @Test
    @DisplayName("A token whose look changed, as a new token image, is sent again where it stands (D246)")
    void lookChangeIsSent() {
        sent.messagesFor(DESTINATION, map(10, 2L, token(aria, 1, 1L), token(goblin, 2, 2L)), null, null);
        MapTokenResponse withImage = new MapTokenResponse(aria, 1, 0, CreatureSize.MEDIUM, null, 1L,
                "/api/images/" + "b".repeat(64), "Wizard", null);

        List<MapMessage> messages = sent.messagesFor(DESTINATION, map(10, 2L, withImage, token(goblin, 2, 2L)),
                null, null);

        assertThat(messages).containsExactly(MapMessage.token(withImage, null));
    }

    @Test
    @DisplayName("A moved token goes alone, with the move's ID; an unchanged map sends nothing")
    void movedTokenGoesAlone() {
        UUID moveId = UUID.randomUUID();
        sent.messagesFor(DESTINATION, map(10, 2L, token(aria, 1, 1L), token(goblin, 2, 2L)), null, null);

        List<MapMessage> messages = sent.messagesFor(DESTINATION, map(10, 3L, token(aria, 4, 3L), token(goblin, 2, 2L)),
                aria, moveId);

        assertThat(messages).containsExactly(MapMessage.token(token(aria, 4, 3L), moveId));
        assertThat(sent.messagesFor(DESTINATION, map(10, 3L, token(aria, 4, 3L), token(goblin, 2, 2L)), null, null))
                .isEmpty();
    }

    @Test
    @DisplayName("A token the view no longer shows goes as removed, at the map's version; one it shows again comes back")
    void hiddenTokenIsRemovedThenRestored() {
        sent.messagesFor(DESTINATION, map(10, 2L, token(aria, 1, 1L), token(goblin, 2, 2L)), null, null);

        assertThat(sent.messagesFor(DESTINATION, map(10, 2L, token(aria, 1, 1L)), null, null))
                .containsExactly(MapMessage.removed(goblin, 2L));
        assertThat(sent.messagesFor(DESTINATION, map(10, 2L, token(aria, 1, 1L), token(goblin, 2, 2L)), null, null))
                .containsExactly(MapMessage.token(token(goblin, 2, 2L), null));
    }

    @Test
    @DisplayName("A change to the grid or background, many tokens changing at once, or a failed send sends the whole map")
    void wholeMapWhenNeeded() {
        sent.messagesFor(DESTINATION, map(10, 2L, token(aria, 1, 1L)), null, null);
        assertThat(types(sent.messagesFor(DESTINATION, map(12, 3L, token(aria, 1, 1L)), null, null)))
                .containsExactly("MAP");

        List<MapTokenResponse> many = new ArrayList<>();
        IntStream.range(0, SentMaps.MOST_TOKEN_MESSAGES + 1).forEach(i -> many.add(token(UUID.randomUUID(), i, 4L)));
        assertThat(types(sent.messagesFor(DESTINATION, map(12, 4L, many.toArray(MapTokenResponse[]::new)), null,
                null))).containsExactly("MAP");

        sent.forget(DESTINATION);
        assertThat(types(sent.messagesFor(DESTINATION, map(12, 4L, many.toArray(MapTokenResponse[]::new)), null,
                null))).containsExactly("MAP");
    }

    @Test
    @DisplayName("On the players' map, which has no versions, a token goes again only when its place changed (D245)")
    void playersMapComparesPlaces() {
        sent.messagesFor(DESTINATION, map(10, null, token(aria, 1, null)), null, null);

        // A change to a hidden token counts the map's version on the DM's side; the players' copy is the same
        assertThat(sent.messagesFor(DESTINATION, map(10, null, token(aria, 1, null)), null, null)).isEmpty();
        assertThat(sent.messagesFor(DESTINATION, map(10, null, token(aria, 2, null)), aria, null))
                .containsExactly(MapMessage.token(token(aria, 2, null), null));
        assertThat(sent.messagesFor(DESTINATION, map(10, null), null, null))
                .containsExactly(MapMessage.removed(aria, null));
    }
}
