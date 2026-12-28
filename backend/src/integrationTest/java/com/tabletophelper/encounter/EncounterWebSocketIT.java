package com.tabletophelper.encounter;

import tools.jackson.databind.JsonNode;
import com.tabletophelper.IntegrationTest;
import com.tabletophelper.identity.internal.WebSocketAuthInterceptor;
import com.tabletophelper.monster.Monster;
import com.tabletophelper.monster.MonsterRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.messaging.converter.JacksonJsonMessageConverter;
import org.springframework.messaging.simp.broker.SimpleBrokerMessageHandler;
import org.springframework.messaging.simp.stomp.ConnectionLostException;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.messaging.support.AbstractSubscribableChannel;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;
import org.springframework.web.socket.sockjs.client.SockJsClient;
import org.springframework.web.socket.sockjs.client.WebSocketTransport;

import java.lang.reflect.Type;
import jakarta.websocket.ContainerProvider;
import jakarta.websocket.WebSocketContainer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * STOMP over SockJS, connecting as the browser does. CONNECT needs an access token (D015, D156);
 * SUBSCRIBE and SEND go through EncounterSubscriptionGuard, and each view has its own state topic
 * (D157) and its own combat log topic (D171).
 */
class EncounterWebSocketIT extends IntegrationTest {

    private static final long TIMEOUT_SECONDS = 10;

    // The interceptor's own reason never reaches the client, only the channel's wrapper message
    private static final String REFUSED = "Failed to send message to ExecutorSubscribableChannel[clientInboundChannel]";

    @Autowired
    private MonsterRepository monsterRepository;

    @Autowired
    @Qualifier("clientInboundChannel")
    private AbstractSubscribableChannel clientInboundChannel;

    @Autowired
    private WebSocketAuthInterceptor webSocketAuthInterceptor;

    @Autowired
    private EncounterSubscriptionGuard encounterSubscriptionGuard;

    @Autowired
    private SimpleBrokerMessageHandler simpleBrokerMessageHandler;

    private WebSocketStompClient stompClient;
    private final List<StompSession> sessions = new ArrayList<>();

    @BeforeEach
    void createClient() {
        // The JSR-356 client's own text buffer is 8 KB, which a SockJS-escaped DM View of a few creatures outgrows (the
        // client then closes with 1009); browsers have no such limit, so the test client is given room as they do
        WebSocketContainer container = ContainerProvider.getWebSocketContainer();
        container.setDefaultMaxTextMessageBufferSize(512 * 1024);
        stompClient = new WebSocketStompClient(new SockJsClient(
                List.of(new WebSocketTransport(new StandardWebSocketClient(container)))));
        stompClient.setInboundMessageSizeLimit(512 * 1024);
        stompClient.setMessageConverter(new JacksonJsonMessageConverter());
    }

    @AfterEach
    void disconnect() {
        sessions.stream().filter(StompSession::isConnected).forEach(StompSession::disconnect);
        stompClient.stop();
    }

    @Test
    @DisplayName("CONNECT without a token gets an ERROR frame, then the server closes the connection")
    void connectWithoutTokenIsRefused() throws Exception {
        var errorFrame = new CompletableFuture<StompHeaders>();
        var connected = stompClient.connectAsync(url(), new WebSocketHttpHeaders(), new StompHeaders(),
                new StompSessionHandlerAdapter() {
                    @Override
                    public void handleFrame(StompHeaders headers, Object payload) {
                        errorFrame.complete(headers);
                    }
                });

        assertThat(errorFrame.get(TIMEOUT_SECONDS, TimeUnit.SECONDS).getFirst("message")).isEqualTo(REFUSED);
        assertThat(connected).failsWithin(5, TimeUnit.SECONDS)
                .withThrowableOfType(ExecutionException.class)
                .withCauseInstanceOf(ConnectionLostException.class);
    }

    @Test
    @DisplayName("Subscribing to the DM View, then sending /app/encounter/{id}/join, delivers the encounter state")
    void joinDeliversState() throws Exception {
        var dm = register("dungeonmaster");
        UUID encounterId = createEncounter(dm.accessToken(), campaignId(dm));
        StompSession session = connect(dm.accessToken());
        BlockingQueue<JsonNode> states = subscribe(session, EncounterBroadcaster.dmStateDestination(encounterId));

        JsonNode state = joinUntilMessageArrives(session, encounterId, states);

        assertThat(state.get("id").asString()).isEqualTo(encounterId.toString());
        assertThat(state.get("status").asString()).isEqualTo("PREPARING");
    }

    @Test
    @DisplayName("A REST damage call broadcasts the new state to subscribers")
    void damageBroadcastsNewState() throws Exception {
        var dm = register("dungeonmaster");
        UUID encounterId = createEncounter(dm.accessToken(), campaignId(dm));
        String goblinId = addMonster(dm.accessToken(), encounterId, "Goblin", 7);
        startEncounter(dm.accessToken(), encounterId);
        StompSession session = connect(dm.accessToken());
        BlockingQueue<JsonNode> states = subscribe(session, EncounterBroadcaster.dmStateDestination(encounterId));
        joinUntilMessageArrives(session, encounterId, states);

        damage(dm.accessToken(), encounterId, goblinId, 3);

        JsonNode state = awaitMessage(states, s -> hpOf(s, goblinId) != 7);
        assertThat(hpOf(state, goblinId)).isEqualTo(4);
    }

    @Test
    @DisplayName("Each side receives its own view: the DM sees hidden monsters and exact HP, players a Health Status")
    void eachSideReceivesItsOwnView() throws Exception {
        var dm = register("dungeonmaster");
        var player = register("aria");
        UUID encounterId = createEncounter(dm.accessToken(), joinedCampaign(dm, player));
        // The player watches through their own character, since only a Participating Player sees the encounter (D245)
        String ariaId = addCharacter(dm.accessToken(), player, encounterId);
        String goblinId = addMonster(dm.accessToken(), encounterId, "Goblin", 7);
        String bugbearId = addMonster(dm.accessToken(), encounterId, "Bugbear", 27);
        hide(dm.accessToken(), encounterId, bugbearId);
        startEncounter(dm.accessToken(), encounterId);

        StompSession dmSession = connect(dm.accessToken());
        BlockingQueue<JsonNode> dmStates = subscribe(dmSession, EncounterBroadcaster.dmStateDestination(encounterId));
        joinUntilMessageArrives(dmSession, encounterId, dmStates);
        StompSession playerSession = connect(player.accessToken());
        BlockingQueue<JsonNode> playerStates = subscribe(playerSession, EncounterBroadcaster.stateDestination(encounterId));
        joinUntilMessageArrives(playerSession, encounterId, playerStates);

        damage(dm.accessToken(), encounterId, goblinId, 3);

        JsonNode dmState = awaitMessage(dmStates, s -> hpOf(s, goblinId) == 4);
        assertThat(hpOf(dmState, bugbearId)).isEqualTo(27);
        JsonNode playerState = awaitMessage(playerStates,
                s -> "INJURED".equals(participant(s, goblinId).path("healthStatus").asString()));
        assertThat(participantIds(playerState)).containsExactlyInAnyOrder(ariaId, goblinId);
        assertThat(participant(playerState, goblinId).get("hpCurrent").isNull()).isTrue();
        assertThat(participant(playerState, goblinId).get("hpMax").isNull()).isTrue();
    }

    @Test
    @DisplayName("After each change the DM receives the log's new entries and players their log's, without the hidden "
            + "monster's, until the DM reveals it and their whole log comes again; each copy matches the log endpoint "
            + "(D171, D246)")
    void eachSideReceivesItsOwnLog() throws Exception {
        var dm = register("dungeonmaster");
        var player = register("aria");
        UUID encounterId = createEncounter(dm.accessToken(), joinedCampaign(dm, player));
        // The player reads the log through their own character, since only a Participating Player sees it (D245)
        addCharacter(dm.accessToken(), player, encounterId);
        String goblinId = addMonster(dm.accessToken(), encounterId, "Goblin", 7);
        String bugbearId = addMonster(dm.accessToken(), encounterId, "Bugbear", 27);
        hide(dm.accessToken(), encounterId, bugbearId);
        startEncounter(dm.accessToken(), encounterId);

        // As the frontend does: subscribe, join, then load the log over REST; a join sends no log (D246)
        StompSession dmSession = connect(dm.accessToken());
        BlockingQueue<JsonNode> dmStates = subscribe(dmSession, EncounterBroadcaster.dmStateDestination(encounterId));
        BlockingQueue<JsonNode> dmLogs = subscribe(dmSession, EncounterBroadcaster.dmLogDestination(encounterId));
        joinUntilMessageArrives(dmSession, encounterId, dmStates);
        LogCopy dmLog = new LogCopy(restLog(dm.accessToken(), encounterId));
        StompSession playerSession = connect(player.accessToken());
        BlockingQueue<JsonNode> playerStates = subscribe(playerSession, EncounterBroadcaster.stateDestination(encounterId));
        BlockingQueue<JsonNode> playerLogs = subscribe(playerSession, EncounterBroadcaster.logDestination(encounterId));
        joinUntilMessageArrives(playerSession, encounterId, playerStates);
        LogCopy playerLog = new LogCopy(restLog(player.accessToken(), encounterId));
        assertThat(dmLogs).isEmpty();
        assertThat(playerLogs).isEmpty();

        damage(dm.accessToken(), encounterId, goblinId, 3);
        damage(dm.accessToken(), encounterId, bugbearId, 5);
        // A later change the players see, so their log is published after the bugbear's entry exists
        damage(dm.accessToken(), encounterId, goblinId, 1);

        dmLog.followUntil(dmLogs, "DM deals 1 damage to Goblin");
        assertThat(dmLog.descriptions()).containsExactly(
                "DM deals 3 damage to Goblin", "DM deals 5 damage to Bugbear", "DM deals 1 damage to Goblin");
        // The first damage follows an empty log, so it comes from 0 and isn't an append
        assertThat(dmLog.appendedFrom).containsExactly(1, 2);
        playerLog.followUntil(playerLogs, "DM deals 1 damage to Goblin");
        assertThat(playerLog.descriptions()).containsExactly("DM deals 3 damage to Goblin", "DM deals 1 damage to Goblin");
        assertThat(playerLog.appendedFrom).containsExactly(1);
        assertThat(playerLog.entries.getFirst().get("actionType").asString()).isEqualTo("DAMAGE");
        // Nothing the player received named or pointed at the hidden bugbear, including updates a later whole log
        // replaced (D245)
        assertThat(playerLog.received.toString()).doesNotContain(bugbearId).doesNotContain("Bugbear");
        assertThat(dmLog.entries).isEqualTo(restLog(dm.accessToken(), encounterId));
        assertThat(playerLog.entries).isEqualTo(restLog(player.accessToken(), encounterId));

        reveal(dm.accessToken(), encounterId, bugbearId);

        playerLog.followUntil(playerLogs, "DM deals 5 damage to Bugbear");
        assertThat(playerLog.lastWasWhole()).isTrue();
        assertThat(playerLog.descriptions()).containsExactly(
                "DM deals 3 damage to Goblin", "DM deals 5 damage to Bugbear", "DM deals 1 damage to Goblin");

        // The reveal changed nothing in the DM's log, so the DM's next update still appends, as do the players'
        damage(dm.accessToken(), encounterId, goblinId, 2);
        dmLog.followUntil(dmLogs, "DM deals 2 damage to Goblin");
        assertThat(dmLog.appendedFrom).containsExactly(1, 2, 3);
        playerLog.followUntil(playerLogs, "DM deals 2 damage to Goblin");
        assertThat(playerLog.appendedFrom).containsExactly(1, 3);
        assertThat(dmLog.entries).isEqualTo(restLog(dm.accessToken(), encounterId));
        assertThat(playerLog.entries).isEqualTo(restLog(player.accessToken(), encounterId));
    }

    @Test
    @DisplayName("Removing a hidden monster mid-fight keeps its entries from players, over REST and the WebSocket "
            + "alike (D245)")
    void removedHiddenMonsterStaysHidden() throws Exception {
        var dm = register("dungeonmaster");
        var player = register("aria");
        UUID encounterId = createEncounter(dm.accessToken(), joinedCampaign(dm, player));
        addCharacter(dm.accessToken(), player, encounterId);
        String goblinId = addMonster(dm.accessToken(), encounterId, "Goblin", 7);
        String shadeId = addMonster(dm.accessToken(), encounterId, "Sneaky Shade", 27);
        hide(dm.accessToken(), encounterId, shadeId);
        startEncounter(dm.accessToken(), encounterId);
        damage(dm.accessToken(), encounterId, shadeId, 2);
        damage(dm.accessToken(), encounterId, goblinId, 1);
        StompSession playerSession = connect(player.accessToken());
        BlockingQueue<JsonNode> playerStates = subscribe(playerSession, EncounterBroadcaster.stateDestination(encounterId));
        BlockingQueue<JsonNode> playerLogs = subscribe(playerSession, EncounterBroadcaster.logDestination(encounterId));
        joinUntilMessageArrives(playerSession, encounterId, playerStates);
        LogCopy playerLog = new LogCopy(restLog(player.accessToken(), encounterId));

        expect(HttpStatus.OK, exchange(HttpMethod.DELETE,
                "/api/encounters/" + encounterId + "/participants/" + shadeId, null, dm.accessToken()));
        damage(dm.accessToken(), encounterId, goblinId, 1);

        playerLog.followUntil(playerLogs, "DM deals 1 damage to Goblin");
        assertThat(restLog(player.accessToken(), encounterId).toString()).doesNotContain("Sneaky Shade");
        assertThat(playerLog.received.toString()).doesNotContain("Sneaky Shade").doesNotContain(shadeId);
        assertThat(playerLog.descriptions()).doesNotContain("DM deals 2 damage to Sneaky Shade");
    }

    @Test
    @DisplayName("Changes players can't see, a hidden monster's damage and a hidden monster added mid-fight, send "
            + "players no state and no log, while the DM gets each; a change players can see still arrives, and so "
            + "does a join's state (D245, D246)")
    void hiddenOnlyChangesSendPlayersNothing() throws Exception {
        var dm = register("dungeonmaster");
        var player = register("aria");
        UUID encounterId = createEncounter(dm.accessToken(), joinedCampaign(dm, player));
        String ariaId = addCharacter(dm.accessToken(), player, encounterId);
        addMonster(dm.accessToken(), encounterId, "Goblin", 7);
        String bugbearId = addMonster(dm.accessToken(), encounterId, "Bugbear", 27);
        hide(dm.accessToken(), encounterId, bugbearId);
        startEncounter(dm.accessToken(), encounterId);
        StompSession dmSession = connect(dm.accessToken());
        BlockingQueue<JsonNode> dmStates = subscribe(dmSession, EncounterBroadcaster.dmStateDestination(encounterId));
        joinUntilMessageArrives(dmSession, encounterId, dmStates);
        StompSession playerSession = connect(player.accessToken());
        BlockingQueue<JsonNode> playerStates = subscribe(playerSession, EncounterBroadcaster.stateDestination(encounterId));
        BlockingQueue<JsonNode> playerLogs = subscribe(playerSession, EncounterBroadcaster.logDestination(encounterId));
        int ariaHp = hpOf(joinUntilMessageArrives(playerSession, encounterId, playerStates), ariaId);

        // A first marker players see, so every message the joins queued has arrived before the hidden changes
        damage(dm.accessToken(), encounterId, ariaId, 1);
        awaitMessage(playerStates, s -> hpOf(s, ariaId) == ariaHp - 1);
        awaitMessage(playerLogs, update -> lastTargetId(update).equals(ariaId));
        playerStates.clear();
        playerLogs.clear();

        damage(dm.accessToken(), encounterId, bugbearId, 5);
        String wolfId = addHiddenMonster(dm.accessToken(), encounterId, "Wolf");
        // The second marker: the broker delivers each client's messages in the order published (D246), so anything
        // the hidden changes had sent players would arrive before it
        damage(dm.accessToken(), encounterId, ariaId, 1);

        JsonNode nextState = playerStates.poll(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        assertThat(nextState).isNotNull();
        assertThat(hpOf(nextState, ariaId)).isEqualTo(ariaHp - 2);
        JsonNode nextLog = playerLogs.poll(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        assertThat(nextLog).isNotNull();
        assertThat(nextLog.get("entries")).hasSize(1);
        assertThat(lastTargetId(nextLog)).isEqualTo(ariaId);
        assertThat(nextState.toString() + nextLog).doesNotContain(bugbearId).doesNotContain(wolfId)
                .doesNotContain("Bugbear").doesNotContain("Wolf");
        // The DM saw each hidden change
        JsonNode dmState = awaitMessage(dmStates, s -> hpOf(s, ariaId) == ariaHp - 2);
        assertThat(hpOf(dmState, bugbearId)).isEqualTo(22);
        assertThat(participantIds(dmState)).contains(wolfId);

        // A join gets the state though it is the one players were last sent
        JsonNode joined = joinUntilMessageArrives(playerSession, encounterId, playerStates);
        assertThat(hpOf(joined, ariaId)).isEqualTo(ariaHp - 2);
    }

    @Test
    @DisplayName("A character already in the encounter can't be added again")
    void characterJoinsOnce() {
        var dm = register("dungeonmaster");
        var player = register("aria");
        UUID encounterId = createEncounter(dm.accessToken(), joinedCampaign(dm, player));
        UUID characterId = createCharacter(player.accessToken(), insertRace("Human"), insertClass("Fighter", 10));
        Map<String, Object> request = Map.of("participantType", "PLAYER", "characterId", characterId,
                "displayName", "Aria");
        addParticipant(dm.accessToken(), encounterId, request);

        var again = exchange(HttpMethod.POST, "/api/encounters/" + encounterId + "/participants", request,
                dm.accessToken());

        assertThat(again.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    @DisplayName("The broker publishes to each client in order, as appending log updates need (D246)")
    void brokerPreservesPublishOrder() {
        assertThat(simpleBrokerMessageHandler.isPreservePublishOrder()).isTrue();
    }

    private List<JsonNode> restLog(String accessToken, UUID encounterId) {
        List<JsonNode> entries = new ArrayList<>();
        expect(HttpStatus.OK, exchange(HttpMethod.GET, "/api/encounters/" + encounterId + "/combat/log", null,
                accessToken)).forEach(entries::add);
        return entries;
    }

    /**
     * A client's copy of a combat log topic, kept as the frontend keeps it (D246): loaded over REST, then a message
     * from 0 replaces it and any other must follow its last entry.
     */
    private static final class LogCopy {
        private final List<JsonNode> entries = new ArrayList<>();
        // Every update received, as sent
        private final List<JsonNode> received = new ArrayList<>();
        // The from of each update this copy appended (from > 0)
        private final List<Integer> appendedFrom = new ArrayList<>();
        private int lastFrom;

        LogCopy(List<JsonNode> loaded) {
            entries.addAll(loaded);
        }

        void apply(JsonNode update) {
            received.add(update);
            lastFrom = update.get("from").asInt();
            if (lastFrom == 0) {
                entries.clear();
            }
            assertThat(lastFrom).as("an update follows the copy's last entry").isEqualTo(entries.size());
            if (lastFrom > 0) {
                appendedFrom.add(lastFrom);
            }
            update.get("entries").forEach(entries::add);
        }

        void followUntil(BlockingQueue<JsonNode> updates, String description) throws InterruptedException {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
            while (!descriptions().contains(description)) {
                JsonNode update = updates.poll(Math.max(deadline - System.nanoTime(), 0), TimeUnit.NANOSECONDS);
                if (update == null) {
                    throw new AssertionError("No log update with \"" + description + "\" arrived; the copy holds "
                            + descriptions());
                }
                apply(update);
            }
        }

        boolean lastWasWhole() {
            return lastFrom == 0;
        }

        List<String> descriptions() {
            return entries.stream().map(entry -> entry.get("description").asString()).toList();
        }
    }

    @Test
    @DisplayName("A user outside the campaign is refused when subscribing to the encounter")
    void nonMemberIsRefused() throws Exception {
        var dm = register("dungeonmaster");
        var outsider = register("eavesdropper");
        UUID encounterId = createEncounter(dm.accessToken(), campaignId(dm));
        WatchedSession eavesdropper = connectWatchingErrors(outsider.accessToken());

        eavesdropper.session().subscribe(EncounterBroadcaster.stateDestination(encounterId), ignoreFrames());

        assertRefused(eavesdropper);
    }

    @Test
    @DisplayName("A user outside the campaign is refused when subscribing to the players' combat log")
    void nonMemberIsRefusedOnLog() throws Exception {
        var dm = register("dungeonmaster");
        var outsider = register("eavesdropper");
        UUID encounterId = createEncounter(dm.accessToken(), campaignId(dm));
        WatchedSession eavesdropper = connectWatchingErrors(outsider.accessToken());

        eavesdropper.session().subscribe(EncounterBroadcaster.logDestination(encounterId), ignoreFrames());

        assertRefused(eavesdropper);
    }

    @Test
    @DisplayName("A player is refused when subscribing to the DM View")
    void playerIsRefusedOnDmState() throws Exception {
        var dm = register("dungeonmaster");
        var player = register("aria");
        UUID encounterId = createEncounter(dm.accessToken(), joinedCampaign(dm, player));
        WatchedSession watched = connectWatchingErrors(player.accessToken());

        watched.session().subscribe(EncounterBroadcaster.dmStateDestination(encounterId), ignoreFrames());

        assertRefused(watched);
    }

    @Test
    @DisplayName("A player is refused when subscribing to the whole combat log (D171)")
    void playerIsRefusedOnDmLog() throws Exception {
        var dm = register("dungeonmaster");
        var player = register("aria");
        UUID encounterId = createEncounter(dm.accessToken(), joinedCampaign(dm, player));
        WatchedSession watched = connectWatchingErrors(player.accessToken());

        watched.session().subscribe(EncounterBroadcaster.dmLogDestination(encounterId), ignoreFrames());

        assertRefused(watched);
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"state", "log"})
    @DisplayName("A member none of whose characters is in the encounter is refused its Player View and log (D245)")
    void nonParticipantIsRefused(String topic) throws Exception {
        var dm = register("dungeonmaster");
        var player = register("aria");
        UUID encounterId = createEncounter(dm.accessToken(), joinedCampaign(dm, player));
        addMonster(dm.accessToken(), encounterId, "Goblin", 7);
        WatchedSession watched = connectWatchingErrors(player.accessToken());

        watched.session().subscribe("/topic/encounter/" + encounterId + "/" + topic, ignoreFrames());

        assertRefused(watched);
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"/topic/**", "/topic/encounter/*/state", "/topic/encounter/%s/*"})
    @DisplayName("A wildcard subscription is refused, even for the campaign's DM")
    void wildcardSubscriptionIsRefused(String pattern) throws Exception {
        var dm = register("dungeonmaster");
        UUID encounterId = createEncounter(dm.accessToken(), campaignId(dm));
        WatchedSession watched = connectWatchingErrors(dm.accessToken());

        watched.session().subscribe(pattern.formatted(encounterId), ignoreFrames());

        assertRefused(watched);
    }

    @Test
    @DisplayName("A SEND straight to an encounter topic is refused and reaches no subscriber")
    void sendToTopicIsRefused() throws Exception {
        var dm = register("dungeonmaster");
        var player = register("aria");
        var otherPlayer = register("bram");
        var campaign = createCampaign(dm.accessToken());
        join(player.accessToken(), campaign);
        join(otherPlayer.accessToken(), campaign);
        UUID encounterId = createEncounter(dm.accessToken(), UUID.fromString(campaign.get("id").asString()));
        // The listener's character is in the encounter, so they may subscribe to its Player View (D245)
        addCharacter(dm.accessToken(), otherPlayer, encounterId);
        StompSession listener = connect(otherPlayer.accessToken());
        BlockingQueue<JsonNode> states = subscribe(listener, EncounterBroadcaster.stateDestination(encounterId));
        joinUntilMessageArrives(listener, encounterId, states);
        WatchedSession forger = connectWatchingErrors(player.accessToken());

        forger.session().send(EncounterBroadcaster.stateDestination(encounterId),
                Map.of("id", encounterId.toString(), "name", "Forged state"));

        assertRefused(forger);
        // States from the listener's own joins may still arrive; the forged one never does
        for (JsonNode state = states.poll(500, TimeUnit.MILLISECONDS); state != null;
             state = states.poll(500, TimeUnit.MILLISECONDS)) {
            assertThat(state.get("name").asString()).isEqualTo("Goblin Ambush");
        }
    }

    @Test
    @DisplayName("A handshake from an origin outside CORS_ALLOWED_ORIGINS is refused; the configured origin connects")
    void foreignOriginIsRefused() throws Exception {
        var dm = register("dungeonmaster");
        WebSocketHttpHeaders foreign = new WebSocketHttpHeaders();
        foreign.setOrigin("http://evil.example");
        WebSocketHttpHeaders devServer = new WebSocketHttpHeaders();
        devServer.setOrigin("http://localhost:5173");

        var refused = stompClient.connectAsync(url(), foreign, authHeaders(dm.accessToken()),
                new StompSessionHandlerAdapter() {});
        StompSession allowed = stompClient.connectAsync(url(), devServer, authHeaders(dm.accessToken()),
                new StompSessionHandlerAdapter() {}).get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        sessions.add(allowed);

        assertThat(refused).failsWithin(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        assertThat(allowed.isConnected()).isTrue();
    }

    @Test
    @DisplayName("The inbound channel runs the CONNECT check before the subscription guard")
    void connectCheckRunsBeforeSubscriptionGuard() {
        assertThat(clientInboundChannel.getInterceptors())
                .containsSubsequence(webSocketAuthInterceptor, encounterSubscriptionGuard);
    }

    // ── Helpers ──────────────────────────────────────────────────

    private record WatchedSession(StompSession session, CompletableFuture<StompHeaders> errorFrame,
                                  CompletableFuture<Throwable> connectionLost) {}

    private String url() {
        return "http://localhost:" + port + "/ws";
    }

    private UUID campaignId(RegisteredUser dm) {
        return UUID.fromString(createCampaign(dm.accessToken()).get("id").asString());
    }

    /** Creates the DM's campaign with the player in it, and returns its id. */
    private UUID joinedCampaign(RegisteredUser dm, RegisteredUser player) {
        JsonNode campaign = createCampaign(dm.accessToken());
        join(player.accessToken(), campaign);
        return UUID.fromString(campaign.get("id").asString());
    }

    private void join(String playerToken, JsonNode campaign) {
        expect(HttpStatus.OK, exchange(HttpMethod.POST, "/api/campaigns/join",
                Map.of("inviteCode", campaign.get("inviteCode").asString()), playerToken));
    }

    /** Creates a character for the player and adds it to the encounter as the DM; returns its participant id. */
    private String addCharacter(String dmToken, RegisteredUser player, UUID encounterId) {
        UUID characterId = createCharacter(player.accessToken(), insertRace("Human"), insertClass("Fighter", 10));
        JsonNode state = addParticipant(dmToken, encounterId,
                Map.of("participantType", "PLAYER", "characterId", characterId, "displayName", "Aria"));
        for (JsonNode participant : state.get("participants")) {
            if ("PLAYER".equals(participant.get("participantType").asString())) {
                return participant.get("id").asString();
            }
        }
        throw new AssertionError("The character is not in the encounter");
    }

    /** Adds a monster with the given HP and returns its participant id. */
    private String addMonster(String dmToken, UUID encounterId, String name, int hitPoints) {
        Monster monster = monsterRepository.save(Monster.builder()
                .name(name).type("Humanoid").challengeRating("1").source("MM")
                .hitPoints(hitPoints).armourClass(15).dexterity(14)
                .build());
        JsonNode state = addParticipant(dmToken, encounterId,
                Map.of("participantType", "MONSTER", "monsterId", monster.getId(), "displayName", name));
        for (JsonNode participant : state.get("participants")) {
            if (participant.get("displayName").asString().equals(name)) {
                return participant.get("id").asString();
            }
        }
        throw new AssertionError(name + " is not in the encounter");
    }

    /** Adds a monster hidden from players, as the DM does mid-fight, and returns its participant id. */
    private String addHiddenMonster(String dmToken, UUID encounterId, String name) {
        Monster monster = monsterRepository.save(Monster.builder()
                .name(name).type("Beast").challengeRating("1/4").source("MM")
                .hitPoints(11).armourClass(13).dexterity(15)
                .build());
        JsonNode state = addParticipant(dmToken, encounterId, Map.of("participantType", "MONSTER",
                "monsterId", monster.getId(), "displayName", name, "hidden", true));
        for (JsonNode participant : state.get("participants")) {
            if (participant.get("displayName").asString().equals(name)) {
                assertThat(participant.get("isVisibleToPlayers").asBoolean()).isFalse();
                return participant.get("id").asString();
            }
        }
        throw new AssertionError(name + " is not in the encounter");
    }

    // The target of the newest entry a combat log update carries
    private static String lastTargetId(JsonNode update) {
        JsonNode entries = update.get("entries");
        return entries.isEmpty() ? "" : entries.get(entries.size() - 1).path("targetId").asString();
    }

    private void hide(String dmToken, UUID encounterId, String participantId) {
        setVisibility(dmToken, encounterId, participantId, false);
    }

    private void reveal(String dmToken, UUID encounterId, String participantId) {
        setVisibility(dmToken, encounterId, participantId, true);
    }

    private void setVisibility(String dmToken, UUID encounterId, String participantId, boolean visible) {
        expect(HttpStatus.OK, exchange(HttpMethod.PATCH,
                "/api/encounters/" + encounterId + "/participants/" + participantId + "/visibility",
                Map.of("visible", visible), dmToken));
    }

    private void damage(String dmToken, UUID encounterId, String targetId, int amount) {
        expect(HttpStatus.OK, exchange(HttpMethod.POST, "/api/encounters/" + encounterId + "/combat/damage",
                Map.of("targetId", targetId, "amount", amount), dmToken));
    }

    private static StompHeaders authHeaders(String accessToken) {
        StompHeaders connectHeaders = new StompHeaders();
        connectHeaders.add("Authorization", "Bearer " + accessToken);
        return connectHeaders;
    }

    private StompSession connect(String accessToken) throws Exception {
        StompSession session = stompClient.connectAsync(url(), new WebSocketHttpHeaders(), authHeaders(accessToken),
                new StompSessionHandlerAdapter() {}).get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        sessions.add(session);
        return session;
    }

    /** Connects and records the ERROR frame and the connection loss that follow a refused frame. */
    private WatchedSession connectWatchingErrors(String accessToken) throws Exception {
        var errorFrame = new CompletableFuture<StompHeaders>();
        var connectionLost = new CompletableFuture<Throwable>();
        StompSession session = stompClient.connectAsync(url(), new WebSocketHttpHeaders(), authHeaders(accessToken),
                new StompSessionHandlerAdapter() {
                    @Override
                    public void handleFrame(StompHeaders headers, Object payload) {
                        errorFrame.complete(headers);
                    }

                    @Override
                    public void handleTransportError(StompSession session, Throwable exception) {
                        connectionLost.complete(exception);
                    }
                }).get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        sessions.add(session);
        return new WatchedSession(session, errorFrame, connectionLost);
    }

    // A refused frame gets an ERROR frame, and the server then closes the whole connection
    private static void assertRefused(WatchedSession watched) throws Exception {
        assertThat(watched.errorFrame().get(TIMEOUT_SECONDS, TimeUnit.SECONDS).getFirst("message")).isEqualTo(REFUSED);
        assertThat(watched.connectionLost().get(TIMEOUT_SECONDS, TimeUnit.SECONDS))
                .isInstanceOf(ConnectionLostException.class);
    }

    private static StompFrameHandler ignoreFrames() {
        return new StompFrameHandler() {
            @Override
            public Type getPayloadType(StompHeaders headers) {
                return JsonNode.class;
            }

            @Override
            public void handleFrame(StompHeaders headers, Object payload) {
            }
        };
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

    // The server handles inbound frames on a thread pool, so a SUBSCRIBE can still be in flight when
    // the next frame is handled. Each join publishes both states and both logs, so repeating it until a
    // message arrives proves the subscription is live.
    private JsonNode joinUntilMessageArrives(StompSession sender, UUID encounterId, BlockingQueue<JsonNode> messages)
            throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
        while (System.nanoTime() < deadline) {
            sender.send("/app/encounter/" + encounterId + "/join", new byte[0]);
            JsonNode message = messages.poll(250, TimeUnit.MILLISECONDS);
            if (message != null) {
                return message;
            }
        }
        throw new AssertionError("No encounter message arrived within " + TIMEOUT_SECONDS + "s");
    }

    // Skips messages queued by earlier joins and changes until one matches
    private JsonNode awaitMessage(BlockingQueue<JsonNode> messages, Predicate<JsonNode> matches) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
        for (long left = deadline - System.nanoTime(); left > 0; left = deadline - System.nanoTime()) {
            JsonNode message = messages.poll(left, TimeUnit.NANOSECONDS);
            if (message != null && matches.test(message)) {
                return message;
            }
        }
        throw new AssertionError("No matching encounter message arrived within " + TIMEOUT_SECONDS + "s");
    }

    private static JsonNode participant(JsonNode state, String participantId) {
        for (JsonNode participant : state.get("participants")) {
            if (participant.get("id").asString().equals(participantId)) {
                return participant;
            }
        }
        throw new AssertionError("Participant " + participantId + " is not in the state");
    }

    private static List<String> participantIds(JsonNode state) {
        List<String> ids = new ArrayList<>();
        state.get("participants").forEach(participant -> ids.add(participant.get("id").asString()));
        return ids;
    }

    private static int hpOf(JsonNode state, String participantId) {
        return participant(state, participantId).get("hpCurrent").asInt();
    }
}
