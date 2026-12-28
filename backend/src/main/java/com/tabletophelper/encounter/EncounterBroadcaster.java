package com.tabletophelper.encounter;

import com.tabletophelper.encounter.dto.CombatLogResponse;
import com.tabletophelper.encounter.dto.CombatLogUpdate;
import com.tabletophelper.encounter.dto.EncounterResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.MessagingException;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Publishes the full encounter state after every change (D004), once per view (D157): the Player
 * View to every campaign member, the DM View to the DM. The combat log follows on topics of its own, the
 * players' copy without the entries about participants marked hidden (D171), dismissed ones included, as the log
 * endpoint leaves them out. A change sends each log topic only its new entries, or the whole log when earlier entries
 * changed, as when revealing a monster restores its entries (D246, {@link SentCombatLogs}). The Player View goes only
 * when it differs from the one last sent ({@link SentPlayerStates}), so a change players can't see, as one to a hidden
 * creature alone, sends them nothing; the DM View goes after every change. A join sends both states, whatever was sent
 * before, and no log: the joining client loads the log over REST once it has subscribed, and the other clients already hold
 * theirs. {@link EncounterSubscriptionGuard} decides who may subscribe to which.
 *
 * <p>Each publication reads the encounter, its participants and its combat log in one read-only REPEATABLE READ
 * transaction (D228), so every statement sees the same committed state and a broadcast never mixes two commands'
 * results. That transaction begins only once the encounter's stripe is held, and ends before the messages are
 * sent: a broadcast queued behind another for the same encounter waits holding only its request's connection, not a
 * second one, and holds that second connection only for the reads.
 */
@Slf4j
@Component
public class EncounterBroadcaster {

    private final SimpMessagingTemplate messagingTemplate;
    private final CombatLogReader combatLogReader;
    private final EncounterRepository encounterRepository;
    private final EncounterService encounterService;
    // A transaction of its own (the request's has committed by the time a change is published), read-only and
    // REPEATABLE READ, so the reads share one snapshot (D228)
    private final TransactionTemplate snapshotReads;

    private final SentCombatLogs sentLogs = new SentCombatLogs();
    private final SentPlayerStates sentPlayerStates = new SentPlayerStates();

    public EncounterBroadcaster(SimpMessagingTemplate messagingTemplate, CombatLogReader combatLogReader,
                                EncounterRepository encounterRepository, EncounterService encounterService,
                                PlatformTransactionManager transactionManager) {
        this.messagingTemplate = messagingTemplate;
        this.combatLogReader = combatLogReader;
        this.encounterRepository = encounterRepository;
        this.encounterService = encounterService;
        this.snapshotReads = new TransactionTemplate(transactionManager);
        snapshotReads.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        snapshotReads.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        snapshotReads.setReadOnly(true);
    }

    public static String stateDestination(UUID encounterId) {
        return "/topic/encounter/" + encounterId + "/state";
    }

    public static String dmStateDestination(UUID encounterId) {
        return "/topic/encounter/" + encounterId + "/dm-state";
    }

    public static String logDestination(UUID encounterId) {
        return "/topic/encounter/" + encounterId + "/log";
    }

    public static String dmLogDestination(UUID encounterId) {
        return "/topic/encounter/" + encounterId + "/dm-log";
    }

    /**
     * Publishes an encounter once a command that changed it commits (D160), and never for one that rolled
     * back. It reloads the committed state in a transaction of its own, so a late broadcast never sends an
     * older state than the one committed. It runs on the request's thread before the response is written,
     * so the WebSocket message for a change is published before the HTTP response that reports it, which
     * useEncounterAction relies on. The change is committed whatever happens here, so a messaging failure
     * is logged rather than failing the request; clients catch up with the next change or on reconnecting.
     *
     * <p>The request's connection is still checked out while this runs, as Spring releases it only after the
     * after-commit callbacks, so the reload's transaction is opened inside the stripe rather than around this method
     * (D228): threads queued for the same encounter don't each hold a second connection while they wait. Publishing
     * from another thread once the request's connection is released would free that one too, but would let the HTTP
     * response overtake the WebSocket message.
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void encounterChanged(EncounterChanged event) {
        UUID encounterId = event.encounterId();
        synchronized (PublishStripes.of(encounterId)) {
            // Empty once the encounter is deleted, which leaves nothing to show
            Optional<Snapshot> snapshot = snapshotReads.execute(status -> encounterRepository.findById(encounterId)
                    .map(this::snapshot));
            if (snapshot == null || snapshot.isEmpty()) {
                forget(encounterId);
                return;
            }
            try {
                publish(snapshot.get());
            } catch (MessagingException e) {
                log.error("Could not broadcast encounter {} after its change committed", encounterId, e);
            }
        }
    }

    /**
     * Publishes both states for a client that has just joined (D157, D171), read by {@code read} while holding the
     * encounter's stripe, as a change's broadcast does: a join read before a change commits is published before
     * that change's broadcast, never after it, so no client is left showing the older state. The log is left out
     * (D246): the joining client loads it over REST once subscribed, and sending it here would send every other
     * client the whole log again on every reconnect. The Player View goes even when it is the one last sent, as the
     * joining client has none yet, and is remembered as sent, since every subscriber received it.
     */
    public void publishOnJoin(UUID encounterId, Supplier<EncounterResponse> read) {
        synchronized (PublishStripes.of(encounterId)) {
            EncounterResponse dmView = snapshotReads.execute(status -> read.get());
            publishStates(dmView, true);
        }
    }

    // The players' log is filtered by every participant, dismissed and removed ones included, as the log endpoint
    // filters it, so a hidden creature's entries stay hidden after it leaves and both copies agree
    private Snapshot snapshot(Encounter encounter) {
        List<CombatLogResponse> dmLog = combatLogReader.dmLog(encounter.getId());
        return new Snapshot(encounterService.toResponse(encounter), dmLog,
                EncounterViews.playerLog(dmLog, encounter));
    }

    // Both states, then what each log topic hasn't been sent yet, and nothing to a topic whose log is unchanged
    private void publish(Snapshot snapshot) {
        UUID encounterId = snapshot.dmView().getId();
        publishStates(snapshot.dmView(), false);
        sendLog(dmLogDestination(encounterId), snapshot.dmLog());
        sendLog(logDestination(encounterId), snapshot.playerLog());
    }

    // The DM View always; the Player View on a join, and after a change only when it differs from the one last sent
    // (SentPlayerStates). A Player View that fails to send may or may not have reached clients, so the next one goes
    private void publishStates(EncounterResponse dmView, boolean join) {
        messagingTemplate.convertAndSend(dmStateDestination(dmView.getId()), dmView);
        String destination = stateDestination(dmView.getId());
        EncounterResponse playerView = EncounterViews.playerView(dmView);
        if (join) {
            sentPlayerStates.sent(destination, playerView);
        } else if (!sentPlayerStates.changed(destination, playerView)) {
            return;
        }
        try {
            messagingTemplate.convertAndSend(destination, playerView);
        } catch (MessagingException e) {
            sentPlayerStates.forget(destination);
            throw e;
        }
    }

    // The encounter is gone, so nothing need be remembered of what its topics were sent
    private void forget(UUID encounterId) {
        sentPlayerStates.forget(stateDestination(encounterId));
        sentLogs.forget(dmLogDestination(encounterId));
        sentLogs.forget(logDestination(encounterId));
    }

    // A send that fails may or may not have reached clients, so the next update to that topic is the whole log
    private void sendLog(String destination, List<CombatLogResponse> log) {
        Optional<CombatLogUpdate> update = sentLogs.updateFor(destination, log);
        if (update.isEmpty()) {
            return;
        }
        try {
            messagingTemplate.convertAndSend(destination, update.get());
        } catch (MessagingException e) {
            sentLogs.forget(destination);
            throw e;
        }
    }

    // The encounter's DM View, its whole combat log and the players' copy of it, read in one transaction
    private record Snapshot(EncounterResponse dmView, List<CombatLogResponse> dmLog,
                            List<CombatLogResponse> playerLog) {
    }
}
