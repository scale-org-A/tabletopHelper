package com.tabletophelper.encounter;

import com.tabletophelper.encounter.dto.CombatLogResponse;
import com.tabletophelper.encounter.dto.CombatLogUpdate;
import com.tabletophelper.encounter.dto.EncounterResponse;
import com.tabletophelper.encounter.dto.EncounterResponse.ParticipantResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * A table of one player character against a visible goblin and a bugbear the DM may hide, with one
 * log entry about each monster.
 */
@ExtendWith(MockitoExtension.class)
class EncounterBroadcasterTest {

    @Mock private SimpMessagingTemplate messagingTemplate;
    @Mock private CombatLogRepository combatLogRepository;
    @Mock private CombatCommandRepository combatCommandRepository;
    @Mock private EncounterRepository encounterRepository;
    @Mock private EncounterService encounterService;

    private EncounterBroadcaster broadcaster;
    private final RecordingTransactionManager transactionManager = new RecordingTransactionManager();

    private final UUID encounterId = UUID.randomUUID();
    private final UUID ariaId = UUID.randomUUID();
    private final UUID goblinId = UUID.randomUUID();
    private final UUID bugbearId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        broadcaster = new EncounterBroadcaster(messagingTemplate, new CombatLogReader(combatLogRepository, combatCommandRepository),
                encounterRepository, encounterService, transactionManager);
        lenient().when(combatLogRepository.findByEncounterIdOrderByCreatedAtAscSeqAsc(encounterId)).thenReturn(List.of(
                logEntry("Aria hits Goblin", ariaId, goblinId),
                logEntry("Bugbear hits Aria", bugbearId, ariaId)));
    }

    private ParticipantResponse participant(UUID id, String name, ParticipantType type, boolean visible) {
        return ParticipantResponse.builder()
                .id(id)
                .participantType(type.name())
                .displayName(name)
                .hpMax(20)
                .hpCurrent(20)
                .armourClass(14)
                .isVisibleToPlayers(visible)
                .lifeState("ALIVE")
                .build();
    }

    private EncounterResponse dmView(boolean bugbearVisible) {
        return EncounterResponse.builder()
                .id(encounterId)
                .name("Goblin Ambush")
                .status("ACTIVE")
                .roundNumber(1)
                .participants(List.of(
                        participant(ariaId, "Aria", ParticipantType.PLAYER, true),
                        participant(goblinId, "Goblin", ParticipantType.MONSTER, true),
                        participant(bugbearId, "Bugbear", ParticipantType.MONSTER, bugbearVisible)))
                .build();
    }

    private static EncounterParticipant row(UUID id, String name, ParticipantType type, boolean visible) {
        return EncounterParticipant.builder().id(id).displayName(name).participantType(type)
                .isVisibleToPlayers(visible).build();
    }

    /** The encounter's rows, which the players' log is filtered by, as the DM View lists them. */
    private Encounter committed(UUID id, boolean bugbearVisible, EncounterParticipant... more) {
        List<EncounterParticipant> rows = new ArrayList<>(List.of(
                row(ariaId, "Aria", ParticipantType.PLAYER, true),
                row(goblinId, "Goblin", ParticipantType.MONSTER, true),
                row(bugbearId, "Bugbear", ParticipantType.MONSTER, bugbearVisible)));
        rows.addAll(List.of(more));
        return Encounter.builder().id(id).participants(rows).build();
    }

    private CombatLog logEntry(String description, UUID actorId, UUID targetId) {
        return CombatLog.builder()
                .id(UUID.randomUUID())
                .roundNumber(1)
                .actorId(actorId)
                .targetId(targetId)
                .actionType(CombatActionType.ATTACK)
                .description(description)
                .createdAt(Instant.now())
                .build();
    }

    /** One message the broadcaster sent. */
    private record Sent(String destination, Object payload) {
    }

    /** What a change to the encounter publishes, with the bugbear shown or hidden; see {@link #sent()}. */
    private Map<String, Object> publish(boolean bugbearVisible, EncounterParticipant... moreRows) {
        Encounter encounter = committed(encounterId, bugbearVisible, moreRows);
        when(encounterRepository.findById(encounterId)).thenReturn(Optional.of(encounter));
        when(encounterService.toResponse(encounter)).thenReturn(dmView(bugbearVisible));
        broadcaster.encounterChanged(new EncounterChanged(encounterId));
        return sent();
    }

    /**
     * What each destination received since the last call, in the order sent. No destination may receive two messages
     * in one publish, which a map keyed by destination would otherwise hide.
     */
    private Map<String, Object> sent() {
        List<Sent> messages = messages();
        Map<String, Object> sent = new LinkedHashMap<>();
        for (Sent message : messages) {
            assertNull(sent.put(message.destination(), message.payload()),
                    "Two messages to " + message.destination() + " in one publish");
        }
        return sent;
    }

    /** Every message sent since the last call, in order; the tests assert the counts themselves. */
    private List<Sent> messages() {
        var destinations = ArgumentCaptor.forClass(String.class);
        var payloads = ArgumentCaptor.forClass(Object.class);
        verify(messagingTemplate, atLeast(0)).convertAndSend(destinations.capture(), payloads.capture());
        clearInvocations(messagingTemplate);
        List<Sent> messages = new ArrayList<>();
        for (int i = 0; i < destinations.getAllValues().size(); i++) {
            messages.add(new Sent(destinations.getAllValues().get(i), payloads.getAllValues().get(i)));
        }
        return messages;
    }

    private static List<UUID> participantIds(Object state) {
        return ((EncounterResponse) state).getParticipants().stream().map(ParticipantResponse::getId).toList();
    }

    private static List<String> descriptions(Object update) {
        return ((CombatLogUpdate) update).entries().stream().map(CombatLogResponse::getDescription).toList();
    }

    private static int from(Object update) {
        return ((CombatLogUpdate) update).from();
    }

    private Object dmLog(Map<String, Object> sent) {
        return sent.get(EncounterBroadcaster.dmLogDestination(encounterId));
    }

    private Object playerLog(Map<String, Object> sent) {
        return sent.get(EncounterBroadcaster.logDestination(encounterId));
    }

    private void logIs(CombatLog... entries) {
        when(combatLogRepository.findByEncounterIdOrderByCreatedAtAscSeqAsc(encounterId)).thenReturn(List.of(entries));
    }

    @Test
    @DisplayName("Publishes the DM View to the DM and the Player View, without the hidden monster, to players")
    void publishesBothViews() {
        var sent = publish(false);

        assertEquals(List.of(ariaId, goblinId, bugbearId),
                participantIds(sent.get(EncounterBroadcaster.dmStateDestination(encounterId))));
        assertEquals(List.of(ariaId, goblinId),
                participantIds(sent.get(EncounterBroadcaster.stateDestination(encounterId))));
    }

    @Test
    @DisplayName("Publishes the combat log to the DM, and to players the log without the hidden monster's entries (D171)")
    void publishesBothLogs() {
        var sent = publish(false);

        assertEquals(List.of("Aria hits Goblin", "Bugbear hits Aria"), descriptions(dmLog(sent)));
        assertEquals(List.of("Aria hits Goblin"), descriptions(playerLog(sent)));
    }

    @Test
    @DisplayName("Sends both states before both logs, reading the log once")
    void sendsStatesBeforeLogs() {
        var sent = publish(false);

        assertEquals(List.of(
                EncounterBroadcaster.dmStateDestination(encounterId),
                EncounterBroadcaster.stateDestination(encounterId),
                EncounterBroadcaster.dmLogDestination(encounterId),
                EncounterBroadcaster.logDestination(encounterId)), List.copyOf(sent.keySet()));
        verify(combatLogRepository).findByEncounterIdOrderByCreatedAtAscSeqAsc(encounterId);
    }

    @Test
    @DisplayName("A hidden summon the DM dismissed is gone from the DM View, and its entries stay hidden from players, "
            + "as the log endpoint keeps them (D245)")
    void dismissedHiddenSummonStaysHidden() {
        UUID dretchId = UUID.randomUUID();
        logIs(logEntry("Aria hits Goblin", ariaId, goblinId), logEntry("Dretch hits Aria", dretchId, ariaId));

        var sent = publish(true, row(dretchId, "Dretch", ParticipantType.COMPANION, false));

        assertEquals(List.of("Aria hits Goblin"), descriptions(playerLog(sent)));
    }

    @Test
    @DisplayName("Maps every field of a log entry, as the log endpoint does")
    void mapsEveryLogField() {
        UUID entryId = UUID.randomUUID();
        Instant createdAt = Instant.parse("2026-11-02T10:15:30Z");
        logIs(CombatLog.builder()
                .id(entryId).roundNumber(3)
                .actorId(goblinId).actorName("Goblin").targetId(ariaId).targetName("Aria")
                .actionType(CombatActionType.MONSTER_ACTION).description("Goblin slashes Aria")
                .rollValue(15).rollTotal(19).damageDealt(5).healingDone(null)
                .turnParticipantName("Goblin")
                .legendaryResistanceEligible(true).lrTargetId(ariaId).lrDamageDealt(5)
                .lrConditionsApplied("prone").lrResolved(false)
                .createdAt(createdAt)
                .build());

        var entries = ((CombatLogUpdate) dmLog(publish(false))).entries();

        assertEquals(CombatLogResponse.builder()
                .id(entryId).roundNumber(3)
                .actorId(goblinId).actorName("Goblin").targetId(ariaId).targetName("Aria")
                .actionType("MONSTER_ACTION").description("Goblin slashes Aria")
                .rollValue(15).rollTotal(19).damageDealt(5)
                .turnParticipantName("Goblin")
                .legendaryResistanceEligible(true).lrTargetId(ariaId).lrDamageDealt(5)
                .lrConditionsApplied("prone").lrResolved(false)
                .createdAt(createdAt)
                .build(), entries.getFirst());
    }

    // ── Sending only new log entries (D246) ────────────────────────

    @Test
    @DisplayName("The first publish since the server started sends each log whole")
    void firstPublishSendsWholeLogs() {
        var sent = publish(false);

        assertEquals(0, from(dmLog(sent)));
        assertEquals(0, from(playerLog(sent)));
    }

    @Test
    @DisplayName("An empty log's first publish is an empty whole log")
    void emptyLogIsSentWhole() {
        logIs();

        var sent = publish(false);

        assertEquals(new CombatLogUpdate(0, List.of()), dmLog(sent));
        assertEquals(new CombatLogUpdate(0, List.of()), playerLog(sent));
    }

    @Test
    @DisplayName("A change after the first sends each log only the entries added since, and the players' copy "
            + "counts from its own length")
    void appendsFromEachTopicsLength() {
        CombatLog ariaHits = logEntry("Aria hits Goblin", ariaId, goblinId);
        CombatLog bugbearHits = logEntry("Bugbear hits Aria", bugbearId, ariaId);
        logIs(ariaHits, bugbearHits);
        publish(false);
        logIs(ariaHits, bugbearHits, logEntry("Goblin misses Aria", goblinId, ariaId));

        var sent = publish(false);

        assertEquals(2, from(dmLog(sent)));
        assertEquals(List.of("Goblin misses Aria"), descriptions(dmLog(sent)));
        // Players never saw the hidden bugbear's entry, so theirs follows one entry
        assertEquals(1, from(playerLog(sent)));
        assertEquals(List.of("Goblin misses Aria"), descriptions(playerLog(sent)));
    }

    @Test
    @DisplayName("A change that adds no entry sends both states and no log")
    void unchangedLogSendsNoLog() {
        publish(false);
        EncounterResponse ariaHurt = dmView(false);
        ariaHurt.getParticipants().getFirst().setHpCurrent(15);

        var sent = publishView(ariaHurt, false);

        assertEquals(List.of(EncounterBroadcaster.dmStateDestination(encounterId),
                EncounterBroadcaster.stateDestination(encounterId)), List.copyOf(sent.keySet()));
    }

    // ── Sending players only a Player View that changed (D245, D246) ────────────────────────

    @Test
    @DisplayName("A change players can't see, as to the hidden bugbear's HP, sends players nothing and the DM the DM "
            + "View, so nothing tells players that something hidden happened")
    void hiddenOnlyChangeSendsPlayersNothing() {
        publish(false);
        EncounterResponse hurt = dmView(false);
        hurt.getParticipants().get(2).setHpCurrent(12);

        var sent = publishView(hurt, false);

        assertEquals(List.of(EncounterBroadcaster.dmStateDestination(encounterId)), List.copyOf(sent.keySet()));
        assertSame(hurt, sent.get(EncounterBroadcaster.dmStateDestination(encounterId)));
    }

    @Test
    @DisplayName("A hidden monster added mid-fight, with an entry about it in the log, sends players nothing")
    void hiddenMonsterAddedSendsPlayersNothing() {
        UUID wolfId = UUID.randomUUID();
        CombatLog ariaHits = logEntry("Aria hits Goblin", ariaId, goblinId);
        CombatLog bugbearHits = logEntry("Bugbear hits Aria", bugbearId, ariaId);
        logIs(ariaHits, bugbearHits);
        publish(false);
        logIs(ariaHits, bugbearHits, logEntry("The DM adds Wolf", null, wolfId));
        EncounterResponse withWolf = dmView(false);
        withWolf.setParticipants(new ArrayList<>(withWolf.getParticipants()));
        withWolf.getParticipants().add(participant(wolfId, "Wolf", ParticipantType.MONSTER, false));

        var sent = publishView(withWolf, false, row(wolfId, "Wolf", ParticipantType.MONSTER, false));

        assertEquals(List.of(EncounterBroadcaster.dmStateDestination(encounterId),
                EncounterBroadcaster.dmLogDestination(encounterId)), List.copyOf(sent.keySet()));
    }

    @Test
    @DisplayName("A change players can see after hidden ones sends them the new Player View")
    void visibleChangeAfterHiddenOnesIsSent() {
        publish(false);
        EncounterResponse bugbearHurt = dmView(false);
        bugbearHurt.getParticipants().get(2).setHpCurrent(12);
        publishView(bugbearHurt, false);
        EncounterResponse ariaHurt = dmView(false);
        ariaHurt.getParticipants().get(2).setHpCurrent(12);
        ariaHurt.getParticipants().get(0).setHpCurrent(15);

        var sent = publishView(ariaHurt, false);

        var playerState = (EncounterResponse) sent.get(EncounterBroadcaster.stateDestination(encounterId));
        assertEquals(15, playerState.getParticipants().getFirst().getHpCurrent());
    }

    @Test
    @DisplayName("A join sends players the Player View though it is the one last sent, and the next change players "
            + "can't see still sends them nothing")
    void joinAlwaysSendsThePlayerView() {
        publish(false);

        broadcaster.publishOnJoin(encounterId, () -> dmView(false));

        assertEquals(List.of(EncounterBroadcaster.dmStateDestination(encounterId),
                EncounterBroadcaster.stateDestination(encounterId)), List.copyOf(sent().keySet()));
        EncounterResponse hurt = dmView(false);
        hurt.getParticipants().get(2).setHpCurrent(12);
        assertNull(publishView(hurt, false).get(EncounterBroadcaster.stateDestination(encounterId)));
    }

    @Test
    @DisplayName("What a join sends is what the next change is compared with, so a change back to an older state is "
            + "sent")
    void joinIsRememberedAsSent() {
        publish(false);
        EncounterResponse round2 = dmView(false);
        round2.setRoundNumber(2);

        broadcaster.publishOnJoin(encounterId, () -> round2);
        sent();

        assertNotNull(publish(false).get(EncounterBroadcaster.stateDestination(encounterId)));
    }

    @Test
    @DisplayName("After a Player View fails to send, the next one goes though it is the same, as clients may not have "
            + "it")
    void failedPlayerViewIsSentAgain() {
        publish(false);
        EncounterResponse ariaHurt = dmView(false);
        ariaHurt.getParticipants().getFirst().setHpCurrent(15);
        lenient().doThrow(new MessageDeliveryException("Broker unavailable")).doNothing()
                .when(messagingTemplate).convertAndSend(eq(EncounterBroadcaster.stateDestination(encounterId)),
                        any(Object.class));
        publishView(ariaHurt, false);

        var sent = publishView(ariaHurt, false);

        assertNotNull(sent.get(EncounterBroadcaster.stateDestination(encounterId)));
    }

    @Test
    @DisplayName("Once an encounter is deleted, what its Player View was sent is forgotten")
    void deletedEncounterIsForgotten() {
        publish(false);
        when(encounterRepository.findById(encounterId)).thenReturn(Optional.empty());
        broadcaster.encounterChanged(new EncounterChanged(encounterId));

        var sent = publish(false);

        assertNotNull(sent.get(EncounterBroadcaster.stateDestination(encounterId)));
        assertEquals(0, from(playerLog(sent)));
    }

    /** As {@link #publish}, with the DM View given. */
    private Map<String, Object> publishView(EncounterResponse dmView, boolean bugbearVisible,
                                            EncounterParticipant... moreRows) {
        Encounter encounter = committed(encounterId, bugbearVisible, moreRows);
        when(encounterRepository.findById(encounterId)).thenReturn(Optional.of(encounter));
        when(encounterService.toResponse(encounter)).thenReturn(dmView);
        broadcaster.encounterChanged(new EncounterChanged(encounterId));
        return sent();
    }

    @Test
    @DisplayName("Revealing a monster whose entry comes before one players hold sends players their whole log again, "
            + "and the DM, whose log is unchanged, none")
    void revealingEarlierEntriesSendsWholeLog() {
        logIs(logEntry("Bugbear hits Aria", bugbearId, ariaId), logEntry("Aria hits Goblin", ariaId, goblinId));
        publish(false);

        var sent = publish(true);

        assertEquals(0, from(playerLog(sent)));
        assertEquals(List.of("Bugbear hits Aria", "Aria hits Goblin"), descriptions(playerLog(sent)));
        assertNull(dmLog(sent));
        assertEquals(List.of(ariaId, goblinId, bugbearId),
                participantIds(sent.get(EncounterBroadcaster.stateDestination(encounterId))));
    }

    @Test
    @DisplayName("Revealing a monster whose entries are the newest sends players just those entries, appended")
    void revealingNewestEntriesAppends() {
        publish(false);

        var sent = publish(true);

        assertEquals(1, from(playerLog(sent)));
        assertEquals(List.of("Bugbear hits Aria"), descriptions(playerLog(sent)));
    }

    @Test
    @DisplayName("Revealing a monster an earlier entry names puts its name back in that entry, so players get their "
            + "whole log, though the monster's own entries are the newest (D245)")
    void revealingANamedMonsterSendsWholeLog() {
        logIs(logEntry("Aria gains condition: frightened of Bugbear", ariaId, ariaId),
                logEntry("Bugbear hits Aria", bugbearId, ariaId));
        assertEquals(List.of("Aria gains condition: frightened of a hidden creature"),
                descriptions(playerLog(publish(false))));

        var sent = publish(true);

        assertEquals(0, from(playerLog(sent)));
        assertEquals(List.of("Aria gains condition: frightened of Bugbear", "Bugbear hits Aria"),
                descriptions(playerLog(sent)));
    }

    @Test
    @DisplayName("Hiding a monster sends players their whole, shorter log, never an append that leaves its entries "
            + "on their screens, and the DM no log (D245)")
    void hidingAMonsterSendsWholeShorterLog() {
        publish(true);

        var sent = publish(false);

        assertEquals(0, from(playerLog(sent)));
        assertEquals(List.of("Aria hits Goblin"), descriptions(playerLog(sent)));
        assertNull(dmLog(sent));
    }

    @Test
    @DisplayName("An undo that marks earlier entries undone sends the DM the whole log, the entries marked, and "
            + "players the whole log without them")
    void undoSendsWholeLogs() {
        UUID commandId = UUID.randomUUID();
        CombatLog ariaHits = logEntry("Aria hits Goblin", ariaId, goblinId);
        ariaHits.setCommandId(commandId);
        logIs(ariaHits);
        publish(false);
        when(combatCommandRepository.undoneIds(encounterId)).thenReturn(Set.of(commandId));

        var sent = publish(false);

        var dmLog = (CombatLogUpdate) dmLog(sent);
        assertEquals(0, dmLog.from());
        assertTrue(dmLog.entries().getFirst().isUndone());
        assertEquals(new CombatLogUpdate(0, List.of()), playerLog(sent));
    }

    @Test
    @DisplayName("Resolving Legendary Resistance on an entry sends the DM the whole log, and players, who never see "
            + "Legendary Resistance, nothing")
    void legendaryResistanceSendsTheDmWholeLog() {
        UUID entryId = UUID.randomUUID();
        Instant createdAt = Instant.now();
        CombatLog.CombatLogBuilder entry = CombatLog.builder()
                .id(entryId).roundNumber(1).actorId(ariaId).targetId(goblinId)
                .actionType(CombatActionType.ATTACK).description("Aria's Hold Person: Goblin fails")
                .legendaryResistanceEligible(true).lrTargetId(goblinId).createdAt(createdAt);
        logIs(entry.lrResolved(false).build());
        publish(false);
        logIs(entry.lrResolved(true).build());

        var sent = publish(false);

        assertEquals(0, from(dmLog(sent)));
        assertEquals(Boolean.TRUE, ((CombatLogUpdate) dmLog(sent)).entries().getFirst().getLrResolved());
        assertNull(playerLog(sent));
    }

    @Test
    @DisplayName("After a log message fails to send, that topic's next update is the whole log, as the client may "
            + "not have it; the other topic, not sent to, still appends")
    void failedSendMakesTheNextUpdateWhole() {
        CombatLog ariaHits = logEntry("Aria hits Goblin", ariaId, goblinId);
        CombatLog bugbearHits = logEntry("Bugbear hits Aria", bugbearId, ariaId);
        CombatLog goblinMisses = logEntry("Goblin misses Aria", goblinId, ariaId);
        logIs(ariaHits, bugbearHits);
        publish(false);
        lenient().doThrow(new MessageDeliveryException("Broker unavailable")).doNothing()
                .when(messagingTemplate).convertAndSend(eq(EncounterBroadcaster.dmLogDestination(encounterId)),
                        any(Object.class));
        logIs(ariaHits, bugbearHits, goblinMisses);
        publish(false);
        logIs(ariaHits, bugbearHits, goblinMisses, logEntry("Aria misses Goblin", ariaId, goblinId));

        var sent = publish(false);

        assertEquals(0, from(dmLog(sent)));
        assertEquals(4, ((CombatLogUpdate) dmLog(sent)).entries().size());
        assertEquals(1, from(playerLog(sent)));
        assertEquals(List.of("Goblin misses Aria", "Aria misses Goblin"), descriptions(playerLog(sent)));
    }

    @Test
    @DisplayName("Each encounter's logs are tracked separately: a change to one between two of another's still "
            + "appends to the other's")
    void encountersAreTrackedSeparately() {
        CombatLog ariaHits = logEntry("Aria hits Goblin", ariaId, goblinId);
        CombatLog bugbearHits = logEntry("Bugbear hits Aria", bugbearId, ariaId);
        logIs(ariaHits, bugbearHits);
        publish(false);
        UUID otherId = UUID.randomUUID();
        Encounter other = committed(otherId, true);
        EncounterResponse otherView = dmView(true);
        otherView.setId(otherId);
        when(encounterRepository.findById(otherId)).thenReturn(Optional.of(other));
        when(encounterService.toResponse(other)).thenReturn(otherView);
        when(combatLogRepository.findByEncounterIdOrderByCreatedAtAscSeqAsc(otherId))
                .thenReturn(List.of(logEntry("Goblin misses Aria", goblinId, ariaId)));
        broadcaster.encounterChanged(new EncounterChanged(otherId));
        assertEquals(0, from(sent().get(EncounterBroadcaster.dmLogDestination(otherId))));
        logIs(ariaHits, bugbearHits, logEntry("Aria misses Goblin", ariaId, goblinId));

        var sent = publish(false);

        assertEquals(2, from(dmLog(sent)));
        assertEquals(List.of("Aria misses Goblin"), descriptions(dmLog(sent)));
    }

    @Test
    @DisplayName("A join sends both states and no log, and leaves what the log topics were sent as it was, so the "
            + "next change still appends (D246)")
    void joinSendsStatesOnly() {
        CombatLog ariaHits = logEntry("Aria hits Goblin", ariaId, goblinId);
        CombatLog bugbearHits = logEntry("Bugbear hits Aria", bugbearId, ariaId);
        logIs(ariaHits, bugbearHits);
        publish(false);

        broadcaster.publishOnJoin(encounterId, () -> dmView(false));

        assertEquals(List.of(EncounterBroadcaster.dmStateDestination(encounterId),
                EncounterBroadcaster.stateDestination(encounterId)), List.copyOf(sent().keySet()));
        verify(combatLogRepository, times(1)).findByEncounterIdOrderByCreatedAtAscSeqAsc(encounterId);
        logIs(ariaHits, bugbearHits, logEntry("Goblin misses Aria", goblinId, ariaId));
        var sent = publish(false);
        assertEquals(2, from(dmLog(sent)));
        assertEquals(1, from(playerLog(sent)));
    }

    // ── Broadcasting after commit (D160) ────────────────────────

    /** The committed encounter the listener reloads, which toResponse turns into the DM View. */
    private void stubCommittedEncounter(boolean bugbearVisible) {
        Encounter committed = Encounter.builder().id(encounterId).build();
        when(encounterRepository.findById(encounterId)).thenReturn(Optional.of(committed));
        when(encounterService.toResponse(committed)).thenReturn(dmView(bugbearVisible));
    }

    private List<String> sentDestinations() {
        var destinations = ArgumentCaptor.forClass(String.class);
        verify(messagingTemplate, atLeastOnce()).convertAndSend(destinations.capture(), any(Object.class));
        return destinations.getAllValues();
    }

    @Test
    @DisplayName("After a change, reloads the committed encounter and publishes both views and both logs")
    void encounterChangedPublishesCommittedState() {
        stubCommittedEncounter(false);

        broadcaster.encounterChanged(new EncounterChanged(encounterId));

        assertEquals(List.of(
                EncounterBroadcaster.dmStateDestination(encounterId),
                EncounterBroadcaster.stateDestination(encounterId),
                EncounterBroadcaster.dmLogDestination(encounterId),
                EncounterBroadcaster.logDestination(encounterId)), sentDestinations());
    }

    @Test
    @DisplayName("A join read before a change commits is published before that change's broadcast, never after it, "
            + "so clients don't end on the older state")
    void joinNeverPublishesAfterANewerChange() throws Exception {
        EncounterResponse before = dmView(false);
        before.setRoundNumber(1);
        Encounter committed = Encounter.builder().id(encounterId).build();
        EncounterResponse after = dmView(false);
        after.setRoundNumber(2);
        when(encounterRepository.findById(encounterId)).thenReturn(Optional.of(committed));
        when(encounterService.toResponse(committed)).thenReturn(after);
        CountDownLatch joinRead = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        Thread join = new Thread(() -> broadcaster.publishOnJoin(encounterId, () -> {
            joinRead.countDown();
            await(release);
            return before;
        }));
        join.start();
        assertTrue(joinRead.await(5, TimeUnit.SECONDS));
        Thread change = new Thread(() -> broadcaster.encounterChanged(new EncounterChanged(encounterId)));
        change.start();
        // The change's broadcast either waits for the join or, without the wait, publishes first
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (change.getState() != Thread.State.BLOCKED && change.isAlive() && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        release.countDown();
        join.join(5000);
        change.join(5000);

        var destinations = ArgumentCaptor.forClass(String.class);
        var payloads = ArgumentCaptor.forClass(Object.class);
        // The join sends both states; the change, the first publish, both states and both whole logs
        verify(messagingTemplate, times(6)).convertAndSend(destinations.capture(), payloads.capture());
        Object lastDmState = null;
        for (int i = 0; i < destinations.getAllValues().size(); i++) {
            if (destinations.getAllValues().get(i).equals(EncounterBroadcaster.dmStateDestination(encounterId))) {
                lastDmState = payloads.getAllValues().get(i);
            }
        }
        assertSame(after, lastDmState);
    }

    @Test
    @DisplayName("A change's broadcast queued behind another for the same encounter opens its reads' transaction, and "
            + "so takes a connection, only once it holds the stripe (D228)")
    void queuedBroadcastTakesNoConnectionWhileWaiting() throws Exception {
        stubCommittedEncounter(false);
        CountDownLatch joinRead = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread join = new Thread(() -> broadcaster.publishOnJoin(encounterId, () -> {
            joinRead.countDown();
            await(release);
            return dmView(false);
        }));
        join.start();
        assertTrue(joinRead.await(5, TimeUnit.SECONDS));
        assertEquals(1, transactionManager.begun.size());

        Thread change = new Thread(() -> broadcaster.encounterChanged(new EncounterChanged(encounterId)));
        change.start();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (change.getState() != Thread.State.BLOCKED && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        assertEquals(Thread.State.BLOCKED, change.getState());
        assertEquals(1, transactionManager.begun.size());

        release.countDown();
        join.join(5000);
        change.join(5000);
        assertEquals(2, transactionManager.begun.size());
        // The join sends both states; the change both whole logs and the DM View, as its Player View is the join's
        verify(messagingTemplate, times(5)).convertAndSend(anyString(), any(Object.class));
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(5, TimeUnit.SECONDS));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    @Test
    @DisplayName("An encounter deleted by the change has nothing to publish")
    void deletedEncounterPublishesNothing() {
        when(encounterRepository.findById(encounterId)).thenReturn(Optional.empty());

        broadcaster.encounterChanged(new EncounterChanged(encounterId));

        verifyNoInteractions(messagingTemplate);
    }

    @Test
    @DisplayName("A messaging failure after the commit is logged rather than thrown, so the request still succeeds")
    void messagingFailureIsNotThrown() {
        stubCommittedEncounter(false);
        doThrow(new MessageDeliveryException("Broker unavailable"))
                .when(messagingTemplate).convertAndSend(anyString(), any(Object.class));

        assertDoesNotThrow(() -> broadcaster.encounterChanged(new EncounterChanged(encounterId)));
    }

    /**
     * The broadcaster in a bare Spring context (no Spring Boot) with a transaction manager that changes
     * nothing but runs Spring's transaction synchronization as a real one does, so the after-commit listener
     * and its own transaction behave as they do in the application.
     */
    @Nested
    class InTransactions {

        private AnnotationConfigApplicationContext context;
        private TransactionTemplate transaction;

        @BeforeEach
        void startContext() {
            context = new AnnotationConfigApplicationContext();
            context.register(TransactionManagement.class);
            context.registerBean("transactionManager", PlatformTransactionManager.class, () -> transactionManager);
            context.registerBean("encounterBroadcaster", EncounterBroadcaster.class, () -> broadcaster);
            context.refresh();
            transaction = new TransactionTemplate(transactionManager);
        }

        @AfterEach
        void closeContext() {
            context.close();
        }

        @Test
        @DisplayName("Nothing is published when the transaction rolls back, whether marked for rollback or failing")
        void rollbackPublishesNothing() {
            transaction.executeWithoutResult(status -> {
                context.publishEvent(new EncounterChanged(encounterId));
                status.setRollbackOnly();
            });
            assertThrows(IllegalStateException.class, () -> transaction.executeWithoutResult(status -> {
                context.publishEvent(new EncounterChanged(encounterId));
                throw new IllegalStateException("Command failed after announcing its change");
            }));

            verifyNoInteractions(messagingTemplate);
            verify(encounterRepository, never()).findById(any());
        }

        @Test
        @DisplayName("Publishes only after the commit, on the committing thread, before the committing call returns")
        void publishesAfterCommitBeforeReturning() {
            Thread committingThread = Thread.currentThread();
            List<Thread> reloadThreads = new ArrayList<>();
            when(encounterRepository.findById(encounterId)).thenAnswer(invocation -> {
                reloadThreads.add(Thread.currentThread());
                return Optional.of(Encounter.builder().id(encounterId).build());
            });
            when(encounterService.toResponse(any(Encounter.class))).thenReturn(dmView(false));

            transaction.executeWithoutResult(status -> {
                context.publishEvent(new EncounterChanged(encounterId));
                verifyNoInteractions(messagingTemplate);
            });

            // The service call that committed has returned to its controller, which has not answered yet
            assertEquals(4, sentDestinations().size());
            assertEquals(List.of(committingThread), reloadThreads);
        }

        @Test
        @DisplayName("Reloads the committed state in a read-only REPEATABLE READ transaction of its own, the encounter "
                + "and its log in the same one (D228)")
        void reloadsInItsOwnReadOnlyTransaction() {
            List<Boolean> readOnlyDuringReload = new ArrayList<>();
            List<Integer> isolationDuringReads = new ArrayList<>();
            Encounter committed = Encounter.builder().id(encounterId).build();
            when(encounterRepository.findById(encounterId)).thenAnswer(invocation -> {
                readOnlyDuringReload.add(TransactionSynchronizationManager.isCurrentTransactionReadOnly());
                isolationDuringReads.add(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel());
                return Optional.of(committed);
            });
            when(encounterService.toResponse(committed)).thenReturn(dmView(false));
            when(combatLogRepository.findByEncounterIdOrderByCreatedAtAscSeqAsc(encounterId)).thenAnswer(invocation -> {
                isolationDuringReads.add(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel());
                return List.of();
            });
            List<Integer> commitsAtEachSend = new ArrayList<>();
            doAnswer(invocation -> commitsAtEachSend.add(transactionManager.commits.get()))
                    .when(messagingTemplate).convertAndSend(anyString(), any(Object.class));

            transaction.executeWithoutResult(status -> context.publishEvent(new EncounterChanged(encounterId)));

            assertEquals(List.of(true), readOnlyDuringReload);
            assertEquals(List.of(TransactionDefinition.ISOLATION_REPEATABLE_READ,
                    TransactionDefinition.ISOLATION_REPEATABLE_READ), isolationDuringReads);
            assertEquals(2, transactionManager.begun.size());
            TransactionDefinition reload = transactionManager.begun.get(1);
            assertEquals(TransactionDefinition.PROPAGATION_REQUIRES_NEW, reload.getPropagationBehavior());
            assertEquals(TransactionDefinition.ISOLATION_REPEATABLE_READ, reload.getIsolationLevel());
            assertTrue(reload.isReadOnly());
            // The messages go once the reads' transaction has ended, as well as the command's
            assertEquals(List.of(2, 2, 2, 2), commitsAtEachSend);
        }
    }

    @Configuration
    @EnableTransactionManagement
    static class TransactionManagement {
    }

    /** Begins, commits and rolls back nothing, and records each transaction it is asked to begin. */
    private static final class RecordingTransactionManager extends AbstractPlatformTransactionManager {

        private final List<TransactionDefinition> begun = java.util.Collections.synchronizedList(new ArrayList<>());
        private final java.util.concurrent.atomic.AtomicInteger commits = new java.util.concurrent.atomic.AtomicInteger();

        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
            begun.add(definition);
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
            commits.incrementAndGet();
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
        }
    }
}
