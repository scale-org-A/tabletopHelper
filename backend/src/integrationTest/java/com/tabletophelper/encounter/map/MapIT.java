package com.tabletophelper.encounter.map;

import com.tabletophelper.IntegrationTest;
import com.tabletophelper.monster.Monster;
import com.tabletophelper.monster.MonsterRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.messaging.converter.JacksonJsonMessageConverter;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;
import org.springframework.web.socket.sockjs.client.SockJsClient;
import org.springframework.web.socket.sockjs.client.WebSocketTransport;
import tools.jackson.databind.JsonNode;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The Battle Map (D246): opening it, placing and moving tokens over REST, its own WebSocket channel with drag previews,
 * hidden creatures' tokens never reaching players (D245), and monsters joining mid-fight.
 */
class MapIT extends IntegrationTest {

    private static final long TIMEOUT_SECONDS = 10;

    @Autowired
    private MonsterRepository monsterRepository;

    private WebSocketStompClient stompClient;
    private final List<StompSession> sessions = new ArrayList<>();

    private RegisteredUser dm;
    private RegisteredUser player;
    private JsonNode campaign;
    private UUID raceId;
    private UUID classId;
    private UUID encounterId;
    private String ariaId;
    private UUID ariaCharacterId;
    // How often each token has been nudged, so each nudge moves it to the other of its two squares
    private final Map<String, Integer> nudges = new HashMap<>();

    @BeforeEach
    void setUp() {
        stompClient = new WebSocketStompClient(new SockJsClient(
                List.of(new WebSocketTransport(new StandardWebSocketClient()))));
        stompClient.setMessageConverter(new JacksonJsonMessageConverter());
        dm = register("dungeonmaster");
        player = register("aria");
        campaign = createCampaign(dm.accessToken());
        join(player);
        encounterId = createEncounter(dm.accessToken(), campaignId());
        raceId = insertRace("Human");
        classId = insertClass("Fighter", 10);
        ariaCharacterId = createCharacter(player.accessToken(), raceId, classId);
        JsonNode state = addParticipant(dm.accessToken(), encounterId,
                Map.of("participantType", "PLAYER", "characterId", ariaCharacterId, "displayName", "Aria"));
        ariaId = idOf(state, "Aria");
    }

    @AfterEach
    void disconnect() {
        sessions.stream().filter(StompSession::isConnected).forEach(StompSession::disconnect);
        stompClient.stop();
    }

    @Test
    @DisplayName("The DM opens the map; there is none before, and players can't open or change it")
    void opensTheMap() {
        assertThat(map(player).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(exchange(HttpMethod.PUT, mapPath(), settings(10, 8), player.accessToken()).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);

        JsonNode opened = expect(HttpStatus.OK, exchange(HttpMethod.PUT, mapPath(), settings(10, 8),
                dm.accessToken()));

        assertThat(opened.get("gridType").asString()).isEqualTo("SQUARE");
        assertThat(opened.get("diagonalRule").asString()).isEqualTo("EVERY_FIVE");
        assertThat(opened.get("coverageRule").asString()).isEqualTo("CENTRE");
        assertThat(opened.get("cellSizePx").asDouble()).isEqualTo(70);
        JsonNode seen = expect(HttpStatus.OK, map(player));
        assertThat(seen.get("widthCells").asInt()).isEqualTo(10);
        assertThat(seen.get("tokens")).isEmpty();
        assertThat(exchange(HttpMethod.PUT, mapPath(), Map.of("gridType", "SQUARE", "widthCells", 0,
                "heightCells", 8), dm.accessToken()).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(exchange(HttpMethod.PUT, mapPath(), withBackground(UUID.randomUUID()), dm.accessToken())
                .getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    @DisplayName("A player places and moves their own character's token, not a monster's; the DM moves any; a large "
            + "monster must fit; a Tiny one takes the first free quarter")
    void placesAndMovesTokens() {
        openMap(10, 8);
        String ogreId = addMonster("Ogre", "Large");
        String ratId = addMonster("Rat", "Tiny");
        String bat = addMonster("Bat", "Tiny");

        JsonNode aria = expect(HttpStatus.OK, place(player, ariaId, 2, 3, null));
        assertThat(aria.get("size").asString()).isEqualTo("MEDIUM");
        assertThat(place(player, ogreId, 4, 4, null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(place(dm, ogreId, 9, 4, null).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        JsonNode ogre = expect(HttpStatus.OK, place(dm, ogreId, 8, 6, null));
        assertThat(ogre.get("size").asString()).isEqualTo("LARGE");
        // A player's view carries no version count (D245); the DM's shows the ogre placed after Aria
        assertThat(aria.has("version")).isFalse();
        assertThat(ogre.get("version").asLong())
                .isGreaterThan(tokenOf(expect(HttpStatus.OK, map(dm)), ariaId).get("version").asLong());
        assertThat(expect(HttpStatus.OK, place(dm, ratId, 5, 5, null)).get("quarter").asInt()).isZero();
        assertThat(expect(HttpStatus.OK, place(dm, bat, 5, 5, null)).get("quarter").asInt()).isEqualTo(1);
        expect(HttpStatus.OK, place(player, ariaId, 3, 3, null));

        JsonNode seen = expect(HttpStatus.OK, map(player));
        assertThat(tokenOf(seen, ariaId).get("x").asInt()).isEqualTo(3);
        assertThat(seen.get("tokens")).hasSize(4);

        // Shrinking the map takes off the tokens that no longer fit
        JsonNode shrunk = expect(HttpStatus.OK, exchange(HttpMethod.PUT, mapPath(), settings(6, 6), dm.accessToken()));
        assertThat(ids(shrunk)).containsExactlyInAnyOrder(ariaId, ratId, bat);

        assertThat(exchange(HttpMethod.DELETE, tokenPath(ratId), null, dm.accessToken()).getStatusCode())
                .isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(exchange(HttpMethod.DELETE, tokenPath(ariaId), null, player.accessToken()).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(ids(expect(HttpStatus.OK, map(dm)))).doesNotContain(ratId);
    }

    @Test
    @DisplayName("A hidden creature's token never reaches players, over REST or the map channel, until it is revealed; "
            + "it goes again when hidden, and its drags reach only the DM (D245)")
    void hiddenTokensStayHidden() throws Exception {
        openMap(10, 8);
        String shadeId = addMonster("Shade", "Medium");
        String goblinId = addMonster("Goblin", "Small");
        setVisibility(shadeId, false);
        StompSession dmSession = connect(dm.accessToken());
        StompSession playerSession = connect(player.accessToken());
        BlockingQueue<JsonNode> dmMap = subscribe(dmSession, MapBroadcaster.dmMapDestination(encounterId));
        BlockingQueue<JsonNode> playerMap = subscribe(playerSession, MapBroadcaster.mapDestination(encounterId));
        // Both subscriptions are live once a move of a token both views show reaches both
        untilSubscribed(dm, encounterId, goblinId, List.of(dmMap, playerMap));

        String moveId = UUID.randomUUID().toString();
        expect(HttpStatus.OK, place(dm, shadeId, 4, 4, moveId));
        JsonNode dmMove = awaitMessage(dmMap, m -> "TOKEN".equals(type(m))
                && shadeId.equals(m.get("token").get("participantId").asString()));
        assertThat(dmMove.get("moveId").asString()).isEqualTo(moveId);
        dmSession.send("/app/encounter/" + encounterId + "/map/drag", Map.of("participantId", shadeId, "x", 4.5,
                "y", 4.25));
        awaitMessage(dmMap, m -> "DRAG".equals(type(m)) && shadeId.equals(m.get("participantId").asString()));
        assertThat(expect(HttpStatus.OK, map(player)).toString()).doesNotContain(shadeId);
        // A player can't move it, and is told it doesn't exist
        assertThat(place(player, shadeId, 2, 2, null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        // Neither its move nor its drag reached players: a later move of a token they see comes after both
        String marker = nudge(dm, encounterId, goblinId);
        List<JsonNode> beforeReveal = receivedUntil(playerMap, hasMoveId(marker));
        assertThat(beforeReveal.toString()).doesNotContain(shadeId);

        setVisibility(shadeId, true);
        JsonNode revealed = awaitMessage(playerMap, m -> "TOKEN".equals(type(m))
                && shadeId.equals(m.get("token").get("participantId").asString()));
        assertThat(revealed.get("token").get("x").asInt()).isEqualTo(4);

        setVisibility(shadeId, false);
        JsonNode gone = awaitMessage(playerMap, m -> "TOKEN_REMOVED".equals(type(m)));
        assertThat(gone.get("participantId").asString()).isEqualTo(shadeId);
    }

    @Test
    @DisplayName("A player's drag previews of their own token reach the DM's map, never more of them than were sent, "
            + "each where it was sent (DragLimiterTest covers the limit)")
    void dragsAreRelayed() throws Exception {
        openMap(10, 8);
        expect(HttpStatus.OK, place(player, ariaId, 1, 1, null));
        StompSession dmSession = connect(dm.accessToken());
        StompSession playerSession = connect(player.accessToken());
        BlockingQueue<JsonNode> dmMap = subscribe(dmSession, MapBroadcaster.dmMapDestination(encounterId));
        untilSubscribed(player, encounterId, ariaId, List.of(dmMap));

        List<Double> sent = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            sent.add(1.0 + i / 10.0);
            drag(playerSession, encounterId, ariaId, sent.getLast(), 1.0);
        }
        // The server takes inbound frames on a pool of threads, so which previews get through, and how many, depends
        // on how fast the runner handles them; those still in flight after the move below are left uncounted
        List<JsonNode> relayed = new ArrayList<>();
        relayed.add(awaitMessage(dmMap, m -> "DRAG".equals(type(m))));
        String marker = nudge(player, encounterId, ariaId);
        relayed.addAll(receivedUntil(dmMap, hasMoveId(marker)).stream().filter(m -> "DRAG".equals(type(m))).toList());

        assertThat(relayed).hasSizeBetween(1, sent.size());
        assertThat(relayed).allSatisfy(drag -> {
            assertThat(drag.get("participantId").asString()).isEqualTo(ariaId);
            assertThat(drag.get("y").asDouble()).isEqualTo(1.0);
        });
        assertThat(relayed.stream().map(m -> m.get("x").asDouble()).toList()).isSubsetOf(sent);
        assertThat(sent).contains(relayed.getLast().get("x").asDouble());
    }

    @Test
    @DisplayName("A Completed encounter's map can be read but not changed: no move, by the DM or a player, no token "
            + "taken off, no new settings, and drag previews are dropped")
    void completedMapIsReadOnly() throws Exception {
        openMap(10, 8);
        expect(HttpStatus.OK, place(dm, ariaId, 1, 1, null));
        // A second encounter whose map is still live gives the drag check below a preview that does go out
        UUID otherEncounter = createEncounter(dm.accessToken(), campaignId());
        expect(HttpStatus.OK, exchange(HttpMethod.PUT, mapPath(otherEncounter), settings(10, 8), dm.accessToken()));
        String wolfId = addMonster(otherEncounter, "Wolf", "Medium");
        StompSession dmSession = connect(dm.accessToken());
        BlockingQueue<JsonNode> completedMap = subscribe(dmSession, MapBroadcaster.dmMapDestination(encounterId));
        BlockingQueue<JsonNode> otherMap = subscribe(dmSession, MapBroadcaster.dmMapDestination(otherEncounter));
        untilSubscribed(dm, encounterId, ariaId, List.of(completedMap));
        untilSubscribed(dm, otherEncounter, wolfId, List.of(otherMap));
        startEncounter(dm.accessToken(), encounterId);
        expect(HttpStatus.OK, exchange(HttpMethod.POST, "/api/encounters/" + encounterId + "/end", null,
                dm.accessToken()));

        assertThat(place(dm, ariaId, 2, 2, null).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(place(player, ariaId, 2, 2, null).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(exchange(HttpMethod.DELETE, tokenPath(ariaId), null, dm.accessToken()).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
        assertThat(exchange(HttpMethod.PUT, mapPath(), settings(5, 5), dm.accessToken()).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
        assertThat(ids(expect(HttpStatus.OK, map(player)))).containsExactly(ariaId);

        drag(dmSession, encounterId, ariaId, 3.5, 3.5);
        drag(dmSession, otherEncounter, wolfId, 4.5, 4.5);
        awaitMessage(otherMap, m -> "DRAG".equals(type(m)) && wolfId.equals(m.get("participantId").asString()));
        List<JsonNode> completedMessages = new ArrayList<>();
        completedMap.drainTo(completedMessages);
        assertThat(completedMessages).noneMatch(m -> "DRAG".equals(type(m)));
    }

    @Test
    @DisplayName("A campaign member with no character in the encounter is told it doesn't exist, and a user outside "
            + "the campaign is refused, reading the map or moving a token (D245)")
    void outsidersNeitherSeeNorMove() {
        openMap(10, 8);
        expect(HttpStatus.OK, place(dm, ariaId, 1, 1, null));
        RegisteredUser member = register("onlooker");
        join(member);
        RegisteredUser stranger = register("stranger");

        assertThat(map(member).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(place(member, ariaId, 2, 2, null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(map(stranger).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(place(stranger, ariaId, 2, 2, null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(tokenOf(expect(HttpStatus.OK, map(dm)), ariaId).get("x").asInt()).isEqualTo(1);
    }

    @Test
    @DisplayName("A player may not move another player's character, but may move a companion they control, which the "
            + "other player may not")
    void playersMoveWhatTheyControl() {
        openMap(10, 8);
        RegisteredUser brom = register("brom");
        join(brom);
        String bromId = addPlayer(brom, "Brom");
        String owlId = addCompanion("Owl", "Tiny", player);
        expect(HttpStatus.OK, place(dm, bromId, 4, 4, null));

        assertThat(place(player, bromId, 5, 5, null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        JsonNode owl = expect(HttpStatus.OK, place(player, owlId, 6, 6, null));
        assertThat(place(brom, owlId, 7, 7, null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        assertThat(owl.get("size").asString()).isEqualTo("TINY");
        JsonNode seen = expect(HttpStatus.OK, map(dm));
        assertThat(tokenOf(seen, bromId).get("x").asInt()).isEqualTo(4);
        assertThat(tokenOf(seen, owlId).get("x").asInt()).isEqualTo(6);
    }

    @Test
    @DisplayName("Drag previews are dropped from a player dragging a monster, another player's character or a token "
            + "not on the map, and from a user outside the campaign")
    void dragsNotAllowedAreDropped() throws Exception {
        openMap(10, 8);
        String goblinId = addMonster("Goblin", "Small");
        RegisteredUser brom = register("brom");
        join(brom);
        String bromId = addPlayer(brom, "Brom");
        String owlId = addCompanion("Owl", "Tiny", player);
        expect(HttpStatus.OK, place(dm, goblinId, 3, 3, null));
        expect(HttpStatus.OK, place(dm, bromId, 4, 4, null));
        expect(HttpStatus.OK, place(player, ariaId, 1, 1, null));
        RegisteredUser stranger = register("stranger");
        StompSession dmSession = connect(dm.accessToken());
        StompSession playerSession = connect(player.accessToken());
        StompSession strangerSession = connect(stranger.accessToken());
        BlockingQueue<JsonNode> dmMap = subscribe(dmSession, MapBroadcaster.dmMapDestination(encounterId));
        untilSubscribed(dm, encounterId, goblinId, List.of(dmMap));

        drag(playerSession, encounterId, goblinId, 5.5, 5.5);
        drag(playerSession, encounterId, bromId, 6.5, 6.5);
        drag(playerSession, encounterId, owlId, 7.5, 7.5);
        drag(strangerSession, encounterId, ariaId, 8.5, 8.5);
        assertThat(map(stranger).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        // The player's drag of their own token, sent last, goes out
        drag(playerSession, encounterId, ariaId, 1.5, 1.5);
        List<JsonNode> received = receivedUntil(dmMap, m -> "DRAG".equals(type(m))
                && ariaId.equals(m.get("participantId").asString()) && m.get("x").asDouble() == 1.5);

        List<JsonNode> drags = received.stream().filter(m -> "DRAG".equals(type(m))).toList();
        assertThat(drags).hasSize(1);
        assertThat(received.toString()).doesNotContain(goblinId, bromId, owlId);
    }

    @Test
    @DisplayName("The players' view carries no version counts, over REST or the map channel, and their whole map "
            + "leaves out hidden tokens; the DM's view keeps both (D245)")
    void playersSeeNoVersions() throws Exception {
        openMap(10, 8);
        String shadeId = addMonster("Shade", "Medium");
        String goblinId = addMonster("Goblin", "Small");
        setVisibility(shadeId, false);
        expect(HttpStatus.OK, place(dm, shadeId, 6, 6, null));
        expect(HttpStatus.OK, place(dm, goblinId, 3, 3, null));

        assertThat(expect(HttpStatus.OK, place(player, ariaId, 1, 1, null)).has("version")).isFalse();
        assertThat(expect(HttpStatus.OK, place(dm, ariaId, 1, 2, null)).has("version")).isTrue();
        JsonNode playersMap = expect(HttpStatus.OK, map(player));
        assertThat(playersMap.has("version")).isFalse();
        assertThat(playersMap.get("tokens")).hasSize(2).noneMatch(token -> token.has("version"));
        JsonNode dmsMap = expect(HttpStatus.OK, map(dm));
        assertThat(dmsMap.get("version").asLong()).isPositive();
        assertThat(dmsMap.get("tokens")).hasSize(3).allMatch(token -> token.get("version").asLong() > 0);

        StompSession dmSession = connect(dm.accessToken());
        StompSession playerSession = connect(player.accessToken());
        BlockingQueue<JsonNode> dmMap = subscribe(dmSession, MapBroadcaster.dmMapDestination(encounterId));
        BlockingQueue<JsonNode> playerMap = subscribe(playerSession, MapBroadcaster.mapDestination(encounterId));
        untilSubscribed(dm, encounterId, goblinId, List.of(dmMap, playerMap));

        String moveId = UUID.randomUUID().toString();
        expect(HttpStatus.OK, place(player, ariaId, 2, 2, moveId));
        JsonNode playersToken = awaitMessage(playerMap, hasMoveId(moveId));
        JsonNode dmsToken = awaitMessage(dmMap, hasMoveId(moveId));
        assertThat(type(playersToken)).isEqualTo("TOKEN");
        assertThat(playersToken.get("token").has("version")).isFalse();
        assertThat(dmsToken.get("token").get("version").asLong()).isPositive();

        expect(HttpStatus.OK, exchange(HttpMethod.PUT, mapPath(), settings(10, 9), dm.accessToken()));
        JsonNode playersWhole = awaitMessage(playerMap, m -> "MAP".equals(type(m))).get("map");
        JsonNode dmsWhole = awaitMessage(dmMap, m -> "MAP".equals(type(m))).get("map");
        assertThat(playersWhole.get("heightCells").asInt()).isEqualTo(9);
        assertThat(playersWhole.has("version")).isFalse();
        assertThat(ids(playersWhole)).containsExactlyInAnyOrder(ariaId, goblinId);
        assertThat(playersWhole.get("tokens")).noneMatch(token -> token.has("version"));
        assertThat(dmsWhole.get("version").asLong()).isPositive();
        assertThat(ids(dmsWhole)).containsExactlyInAnyOrder(ariaId, goblinId, shadeId);

        assertThat(exchange(HttpMethod.DELETE, tokenPath(goblinId), null, dm.accessToken()).getStatusCode())
                .isEqualTo(HttpStatus.NO_CONTENT);
        JsonNode playersRemoved = awaitMessage(playerMap, m -> "TOKEN_REMOVED".equals(type(m)));
        JsonNode dmsRemoved = awaitMessage(dmMap, m -> "TOKEN_REMOVED".equals(type(m)));
        assertThat(playersRemoved.get("participantId").asString()).isEqualTo(goblinId);
        assertThat(playersRemoved.has("version")).isFalse();
        assertThat(dmsRemoved.get("version").asLong()).isPositive();
    }

    @Test
    @DisplayName("A player's Tiny creature takes its quarter as if a hidden Tiny creature in the square weren't there; "
            + "the DM's counts it, and so does the player's once it is revealed (D245)")
    void hiddenTinyCreaturesDontMoveAPlayersOne() {
        openMap(10, 8);
        String ratId = addMonster("Rat", "Tiny");
        String batId = addMonster("Bat", "Tiny");
        String owlId = addCompanion("Owl", "Tiny", player);
        setVisibility(ratId, false);

        assertThat(expect(HttpStatus.OK, place(dm, ratId, 5, 5, null)).get("quarter").asInt()).isZero();
        assertThat(expect(HttpStatus.OK, place(dm, batId, 5, 5, null)).get("quarter").asInt()).isEqualTo(1);
        assertThat(expect(HttpStatus.OK, place(player, owlId, 5, 5, null)).get("quarter").asInt()).isZero();

        expect(HttpStatus.OK, place(player, owlId, 6, 6, null));
        setVisibility(ratId, true);
        assertThat(expect(HttpStatus.OK, place(player, owlId, 5, 5, null)).get("quarter").asInt()).isEqualTo(2);
    }

    @Test
    @DisplayName("Tokens carry what they are drawn with: a character's main class and token image, a monster's creature "
            + "type, to both views; a hidden monster's reaches players by no route; a new token image reaches both "
            + "maps (D246)")
    void tokensCarryTheirLook() throws Exception {
        openMap(10, 8);
        String goblinId = addMonster("Goblin", "Small");
        Monster ghoul = monsterRepository.save(Monster.builder().name("Ghoul").type("undead").challengeRating("1")
                .source("MM").size("Medium").hitPoints(22).armourClass(12).dexterity(15).build());
        String ghoulId = idOf(addParticipant(dm.accessToken(), encounterId, Map.of("participantType", "MONSTER",
                "monsterId", ghoul.getId(), "displayName", "Ghoul")), "Ghoul");
        setVisibility(ghoulId, false);
        expect(HttpStatus.OK, place(player, ariaId, 1, 1, null));
        expect(HttpStatus.OK, place(dm, goblinId, 3, 3, null));
        expect(HttpStatus.OK, place(dm, ghoulId, 5, 5, null));

        JsonNode dmView = expect(HttpStatus.OK, map(dm));
        assertThat(tokenOf(dmView, ariaId).get("characterClass").asString()).isEqualTo("Fighter");
        assertThat(tokenOf(dmView, ariaId).hasNonNull("imageUrl")).isFalse();
        assertThat(tokenOf(dmView, ariaId).hasNonNull("creatureType")).isFalse();
        assertThat(tokenOf(dmView, goblinId).get("creatureType").asString()).isEqualTo("BEAST");
        assertThat(tokenOf(dmView, ghoulId).get("creatureType").asString()).isEqualTo("UNDEAD");
        JsonNode playerView = expect(HttpStatus.OK, map(player));
        assertThat(tokenOf(playerView, goblinId).get("creatureType").asString()).isEqualTo("BEAST");
        assertThat(playerView.toString()).doesNotContain(ghoulId).doesNotContain("UNDEAD");

        StompSession dmSession = connect(dm.accessToken());
        StompSession playerSession = connect(player.accessToken());
        BlockingQueue<JsonNode> dmMap = subscribe(dmSession, MapBroadcaster.dmMapDestination(encounterId));
        BlockingQueue<JsonNode> playerMap = subscribe(playerSession, MapBroadcaster.mapDestination(encounterId));
        untilSubscribed(dm, encounterId, goblinId, List.of(dmMap, playerMap));

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        headers.setBearerAuth(player.accessToken());
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", new ByteArrayResource(Base64.getDecoder().decode(
                "UklGRhoAAABXRUJQVlA4TA0AAAAvAAAAEAcQERGIiP4HAA==")) {
            @Override
            public String getFilename() {
                return "token.webp";
            }
        });
        String url = expect(HttpStatus.OK, restTemplate.exchange("/api/characters/" + ariaCharacterId
                + "/token-image", HttpMethod.PUT, new HttpEntity<>(body, headers), String.class))
                .get("tokenImageUrl").asString();

        for (BlockingQueue<JsonNode> queue : List.of(dmMap, playerMap)) {
            JsonNode message = awaitMessage(queue, m -> "TOKEN".equals(type(m))
                    && ariaId.equals(m.get("token").get("participantId").asString()));
            assertThat(message.get("token").get("imageUrl").asString()).isEqualTo(url);
            assertThat(message.get("token").get("x").asInt()).isEqualTo(1);
        }
        assertThat(tokenOf(expect(HttpStatus.OK, map(player)), ariaId).get("imageUrl").asString()).isEqualTo(url);
    }

    @Test
    @DisplayName("A monster's new picture reaches both maps on the token of each of that monster, but a hidden one's "
            + "only the DM's (D246)")
    void monsterImageReachesTheMaps() throws Exception {
        openMap(10, 8);
        Monster wolf = monster("Wolf", "Medium");
        String wolf1 = idOf(addParticipant(dm.accessToken(), encounterId, Map.of("participantType", "MONSTER",
                "monsterId", wolf.getId(), "displayName", "Wolf 1")), "Wolf 1");
        String wolf2 = idOf(addParticipant(dm.accessToken(), encounterId, Map.of("participantType", "MONSTER",
                "monsterId", wolf.getId(), "displayName", "Wolf 2")), "Wolf 2");
        setVisibility(wolf2, false);
        expect(HttpStatus.OK, place(player, ariaId, 1, 1, null));
        expect(HttpStatus.OK, place(dm, wolf1, 3, 3, null));
        expect(HttpStatus.OK, place(dm, wolf2, 5, 5, null));

        StompSession dmSession = connect(dm.accessToken());
        StompSession playerSession = connect(player.accessToken());
        BlockingQueue<JsonNode> dmMap = subscribe(dmSession, MapBroadcaster.dmMapDestination(encounterId));
        BlockingQueue<JsonNode> playerMap = subscribe(playerSession, MapBroadcaster.mapDestination(encounterId));
        untilSubscribed(player, encounterId, ariaId, List.of(dmMap, playerMap));

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        headers.setBearerAuth(dm.accessToken());
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", new ByteArrayResource(Base64.getDecoder().decode(
                "UklGRhoAAABXRUJQVlA4TA0AAAAvAAAAEAcQERGIiP4HAA==")) {
            @Override
            public String getFilename() {
                return "token.webp";
            }
        });
        String url = expect(HttpStatus.OK, restTemplate.exchange("/api/campaigns/" + campaignId()
                + "/monster-images/" + wolf.getId(), HttpMethod.PUT, new HttpEntity<>(body, headers), String.class))
                .get("imageUrl").asString();

        // Both wolves' tokens, in whatever order they are sent
        Map<String, String> dmUrls = new HashMap<>();
        while (dmUrls.size() < 2) {
            JsonNode token = awaitMessage(dmMap, m -> "TOKEN".equals(type(m))
                    && List.of(wolf1, wolf2).contains(m.get("token").get("participantId").asString())).get("token");
            dmUrls.put(token.get("participantId").asString(), token.get("imageUrl").asString());
        }
        assertThat(dmUrls).containsEntry(wolf1, url).containsEntry(wolf2, url);
        JsonNode seen = awaitMessage(playerMap, m -> "TOKEN".equals(type(m))
                && wolf1.equals(m.get("token").get("participantId").asString()));
        assertThat(seen.get("token").get("imageUrl").asString()).isEqualTo(url);
        // One last move, whose message comes after any other; nothing about the hidden wolf came before it
        String moveId = nudge(player, encounterId, ariaId);
        assertThat(receivedUntil(playerMap, hasMoveId(moveId)).toString()).doesNotContain(wolf2);
    }

    @Test
    @DisplayName("A drop where the token already is changes nothing and sends nothing, to either view")
    void dropInPlaceSendsNothing() throws Exception {
        openMap(10, 8);
        String goblinId = addMonster("Goblin", "Small");
        expect(HttpStatus.OK, place(dm, goblinId, 3, 3, null));
        expect(HttpStatus.OK, place(player, ariaId, 2, 2, null));
        StompSession dmSession = connect(dm.accessToken());
        StompSession playerSession = connect(player.accessToken());
        BlockingQueue<JsonNode> dmMap = subscribe(dmSession, MapBroadcaster.dmMapDestination(encounterId));
        BlockingQueue<JsonNode> playerMap = subscribe(playerSession, MapBroadcaster.mapDestination(encounterId));
        untilSubscribed(dm, encounterId, goblinId, List.of(dmMap, playerMap));
        JsonNode before = expect(HttpStatus.OK, map(dm));

        JsonNode playersDrop = expect(HttpStatus.OK, place(player, ariaId, 2, 2, null));
        JsonNode dmsDrop = expect(HttpStatus.OK, place(dm, ariaId, 2, 2, null));

        assertThat(playersDrop.get("x").asInt()).isEqualTo(2);
        assertThat(dmsDrop.get("version").asLong()).isEqualTo(tokenOf(before, ariaId).get("version").asLong());
        assertThat(expect(HttpStatus.OK, map(dm)).get("version").asLong()).isEqualTo(before.get("version").asLong());
        // A later move of another token comes after anything the drops sent
        String marker = nudge(dm, encounterId, goblinId);
        assertThat(receivedUntil(dmMap, hasMoveId(marker)).toString()).doesNotContain(ariaId);
        assertThat(receivedUntil(playerMap, hasMoveId(marker)).toString()).doesNotContain(ariaId);
    }

    @Test
    @DisplayName("A monster added mid-fight, hidden, rolls initiative as it arrives, keeps whose turn it is, and undo "
            + "takes it and its token away (D246)")
    void monsterJoinsMidFight() {
        openMap(10, 8);
        addMonster("Goblin", "Small");
        startEncounter(dm.accessToken(), encounterId);
        JsonNode before = expect(HttpStatus.OK, exchange(HttpMethod.GET, "/api/encounters/" + encounterId, null,
                dm.accessToken()));
        String turn = currentTurn(before);
        Monster wolf = monster("Wolf", "Medium");

        JsonNode state = addParticipant(dm.accessToken(), encounterId, Map.of("participantType", "MONSTER",
                "monsterId", wolf.getId(), "displayName", "Wolf", "hidden", true));

        String wolfId = idOf(state, "Wolf");
        JsonNode wolfRow = participant(state, wolfId);
        assertThat(wolfRow.get("initiative").asInt()).isBetween(3, 22);
        assertThat(wolfRow.get("isVisibleToPlayers").asBoolean()).isFalse();
        assertThat(currentTurn(state)).isEqualTo(turn);
        expect(HttpStatus.OK, place(dm, wolfId, 3, 3, null));
        JsonNode playerState = expect(HttpStatus.OK, exchange(HttpMethod.GET, "/api/encounters/" + encounterId, null,
                player.accessToken()));
        assertThat(playerState.toString()).doesNotContain(wolfId);
        assertThat(exchange(HttpMethod.GET, "/api/encounters/" + encounterId + "/combat/log", null,
                player.accessToken()).getBody()).doesNotContain("Wolf");

        JsonNode undone = expect(HttpStatus.OK, exchange(HttpMethod.POST, "/api/encounters/" + encounterId
                + "/combat/undo", Map.of("expectedCommandId", state.get("undo").get("commandId").asString()),
                dm.accessToken()));

        assertThat(undone.toString()).doesNotContain(wolfId);
        assertThat(ids(expect(HttpStatus.OK, map(dm)))).doesNotContain(wolfId);
        assertThat(exchange(HttpMethod.POST, "/api/encounters/" + encounterId + "/pause", null, dm.accessToken())
                .getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(exchange(HttpMethod.POST, "/api/encounters/" + encounterId + "/participants",
                Map.of("participantType", "MONSTER", "monsterId", wolf.getId(), "displayName", "Wolf"),
                dm.accessToken()).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    @DisplayName("Deleting a Preparing encounter with a map and placed tokens takes the map with it (review 25 L6: "
            + "the delete locks the map first, the order a move takes)")
    void deletingAnEncounterTakesItsMap() {
        openMap(10, 8);
        String ogreId = addMonster("Ogre", "Large");
        expect(HttpStatus.OK, place(player, ariaId, 2, 3, null));
        expect(HttpStatus.OK, place(dm, ogreId, 5, 5, null));

        assertThat(exchange(HttpMethod.DELETE, "/api/encounters/" + encounterId, null, dm.accessToken())
                .getStatusCode().is2xxSuccessful()).isTrue();

        assertThat(map(dm).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(place(dm, ogreId, 6, 5, null).getStatusCode().is4xxClientError()).isTrue();
    }

    private UUID campaignId() {
        return UUID.fromString(campaign.get("id").asString());
    }

    private void join(RegisteredUser user) {
        expect(HttpStatus.OK, exchange(HttpMethod.POST, "/api/campaigns/join",
                Map.of("inviteCode", campaign.get("inviteCode").asString()), user.accessToken()));
    }

    private String mapPath() {
        return mapPath(encounterId);
    }

    private static String mapPath(UUID encounter) {
        return "/api/encounters/" + encounter + "/map";
    }

    private String tokenPath(String participantId) {
        return tokenPath(encounterId, participantId);
    }

    private static String tokenPath(UUID encounter, String participantId) {
        return mapPath(encounter) + "/tokens/" + participantId;
    }

    private static Map<String, Object> settings(int width, int height) {
        return Map.of("gridType", "SQUARE", "widthCells", width, "heightCells", height);
    }

    private static Map<String, Object> withBackground(UUID imageId) {
        Map<String, Object> settings = new HashMap<>(settings(10, 8));
        settings.put("backgroundImageId", imageId);
        return settings;
    }

    private void openMap(int width, int height) {
        expect(HttpStatus.OK, exchange(HttpMethod.PUT, mapPath(), settings(width, height), dm.accessToken()));
    }

    private ResponseEntity<String> map(RegisteredUser user) {
        return exchange(HttpMethod.GET, mapPath(), null, user.accessToken());
    }

    private ResponseEntity<String> place(RegisteredUser user, String participantId, int x, int y, String moveId) {
        return place(encounterId, user, participantId, x, y, moveId);
    }

    private ResponseEntity<String> place(UUID encounter, RegisteredUser user, String participantId, int x, int y,
                                         String moveId) {
        Map<String, Object> body = new HashMap<>(Map.of("x", x, "y", y));
        if (moveId != null) {
            body.put("moveId", moveId);
        }
        return exchange(HttpMethod.PUT, tokenPath(encounter, participantId), body, user.accessToken());
    }

    // Moves a token to the other of two squares in the map's bottom row, so each call is a change that sends a
    // message; returns the move's ID, which comes back on the token's message
    private String nudge(RegisteredUser user, UUID encounter, String participantId) {
        int count = nudges.merge(participantId, 1, Integer::sum);
        String moveId = UUID.randomUUID().toString();
        expect(HttpStatus.OK, place(encounter, user, participantId, count % 2 == 0 ? 8 : 9, 7, moveId));
        return moveId;
    }

    private static void drag(StompSession session, UUID encounter, String participantId, double x, double y) {
        session.send("/app/encounter/" + encounter + "/map/drag", Map.of("participantId", participantId, "x", x,
                "y", y));
    }

    private Monster monster(String name, String size) {
        return monsterRepository.save(Monster.builder()
                .name(name).type("Beast").challengeRating("1").source("MM").size(size)
                .hitPoints(11).armourClass(13).dexterity(14)
                .build());
    }

    private String addMonster(String name, String size) {
        return addMonster(encounterId, name, size);
    }

    private String addMonster(UUID encounter, String name, String size) {
        JsonNode state = addParticipant(dm.accessToken(), encounter, Map.of("participantType", "MONSTER",
                "monsterId", monster(name, size).getId(), "displayName", name));
        return idOf(state, name);
    }

    // A creature with a monster's statistics on the party's side, controlled by the player (D182)
    private String addCompanion(String name, String size, RegisteredUser controller) {
        JsonNode state = addParticipant(dm.accessToken(), encounterId, Map.of("participantType", "COMPANION",
                "monsterId", monster(name, size).getId(), "displayName", name, "controlledByUserId", controller.id()));
        return idOf(state, name);
    }

    // The user's own character, of the campaign, added to the encounter
    private String addPlayer(RegisteredUser user, String name) {
        JsonNode character = expect(HttpStatus.CREATED, exchange(HttpMethod.POST, "/api/characters", Map.of(
                "name", name, "raceId", raceId, "classId", classId,
                "strength", 10, "dexterity", 12, "constitution", 12,
                "intelligence", 10, "wisdom", 10, "charisma", 10), user.accessToken()));
        JsonNode state = addParticipant(dm.accessToken(), encounterId, Map.of("participantType", "PLAYER",
                "characterId", character.get("id").asString()));
        return idOf(state, name);
    }

    private void setVisibility(String participantId, boolean visible) {
        expect(HttpStatus.OK, exchange(HttpMethod.PATCH,
                "/api/encounters/" + encounterId + "/participants/" + participantId + "/visibility",
                Map.of("visible", visible), dm.accessToken()));
    }

    private static String idOf(JsonNode state, String name) {
        for (JsonNode participant : state.get("participants")) {
            if (participant.get("displayName").asString().equals(name)) {
                return participant.get("id").asString();
            }
        }
        throw new AssertionError(name + " is not in the encounter");
    }

    private static JsonNode participant(JsonNode state, String participantId) {
        for (JsonNode participant : state.get("participants")) {
            if (participant.get("id").asString().equals(participantId)) {
                return participant;
            }
        }
        throw new AssertionError("Participant " + participantId + " is not in the state");
    }

    private static String currentTurn(JsonNode state) {
        for (JsonNode participant : state.get("participants")) {
            if (participant.path("isCurrentTurn").asBoolean()) {
                return participant.get("id").asString();
            }
        }
        throw new AssertionError("Nobody's turn");
    }

    private static JsonNode tokenOf(JsonNode map, String participantId) {
        for (JsonNode token : map.get("tokens")) {
            if (token.get("participantId").asString().equals(participantId)) {
                return token;
            }
        }
        throw new AssertionError("No token for " + participantId);
    }

    private static List<String> ids(JsonNode map) {
        List<String> ids = new ArrayList<>();
        map.get("tokens").forEach(token -> ids.add(token.get("participantId").asString()));
        return ids.stream().sorted().toList();
    }

    private static String type(JsonNode message) {
        return message.get("type").asString();
    }

    private StompSession connect(String accessToken) throws Exception {
        StompHeaders headers = new StompHeaders();
        headers.add("Authorization", "Bearer " + accessToken);
        StompSession session = stompClient.connectAsync("http://localhost:" + port + "/ws", new WebSocketHttpHeaders(),
                headers, new StompSessionHandlerAdapter() {}).get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        sessions.add(session);
        return session;
    }

    private BlockingQueue<JsonNode> subscribe(StompSession session, String destination) {
        BlockingQueue<JsonNode> messages = new LinkedBlockingQueue<>();
        session.subscribe(destination, new StompFrameHandler() {
            @Override
            public Type getPayloadType(StompHeaders headers) {
                return JsonNode.class;
            }

            @Override
            public void handleFrame(StompHeaders headers, Object payload) {
                messages.add((JsonNode) payload);
            }
        });
        return messages;
    }

    // A SUBSCRIBE can still be in flight when the next request is handled, so the token is moved until each queue gets
    // a message; then one last move, whose message arrives after every earlier one, leaves each queue empty
    private void untilSubscribed(RegisteredUser user, UUID encounter, String participantId,
                                 List<BlockingQueue<JsonNode>> queues) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
        for (BlockingQueue<JsonNode> queue : queues) {
            while (queue.isEmpty()) {
                if (System.nanoTime() > deadline) {
                    throw new AssertionError("No map message arrived within " + TIMEOUT_SECONDS + "s");
                }
                nudge(user, encounter, participantId);
                JsonNode message = queue.poll(250, TimeUnit.MILLISECONDS);
                if (message != null) {
                    break;
                }
            }
        }
        String moveId = nudge(user, encounter, participantId);
        for (BlockingQueue<JsonNode> queue : queues) {
            receivedUntil(queue, hasMoveId(moveId));
        }
    }

    private static Predicate<JsonNode> hasMoveId(String moveId) {
        return message -> message.has("moveId") && moveId.equals(message.get("moveId").asString());
    }

    // Every message up to and including the first that matches
    private List<JsonNode> receivedUntil(BlockingQueue<JsonNode> messages, Predicate<JsonNode> matches)
            throws InterruptedException {
        List<JsonNode> received = new ArrayList<>();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
        for (long left = deadline - System.nanoTime(); left > 0; left = deadline - System.nanoTime()) {
            JsonNode message = messages.poll(left, TimeUnit.NANOSECONDS);
            if (message != null) {
                received.add(message);
                if (matches.test(message)) {
                    return received;
                }
            }
        }
        throw new AssertionError("No matching map message arrived within " + TIMEOUT_SECONDS + "s; received "
                + received);
    }

    private JsonNode awaitMessage(BlockingQueue<JsonNode> messages, Predicate<JsonNode> matches)
            throws InterruptedException {
        return receivedUntil(messages, matches).getLast();
    }
}
