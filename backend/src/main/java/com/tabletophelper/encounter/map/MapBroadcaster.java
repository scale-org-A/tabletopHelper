package com.tabletophelper.encounter.map;

import com.tabletophelper.character.CharacterTokenChanged;
import com.tabletophelper.encounter.EncounterChanged;
import com.tabletophelper.encounter.EncounterRepository;
import com.tabletophelper.encounter.EncounterStatus;
import com.tabletophelper.encounter.PublishStripes;
import com.tabletophelper.encounter.map.dto.BattleMapResponse;
import com.tabletophelper.encounter.map.dto.MapMessage;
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

/**
 * Publishes an encounter's Battle Map on its own channel (D246), apart from the encounter's state: the DM's map on
 * {@code dm-map} and the players' on {@code map}, without the tokens of hidden creatures (D245). Each change sends each
 * topic only what it shows that changed ({@link SentMaps}). Besides the map's own changes it looks at every change to
 * the encounter, since hiding, revealing, dismissing or removing a creature changes which tokens a view shows, and at
 * a character's token image or a campaign's monster image changing, which changes how tokens are drawn.
 *
 * <p>As {@code EncounterBroadcaster} does, it reads what it publishes in a read-only REPEATABLE READ transaction of its
 * own once the change has committed, holding the encounter's publish stripe from that read to its last message, so its
 * messages go out in the order the changes committed. Drag previews ({@link #drag}) are never saved and skip all that.
 */
@Slf4j
@Component
public class MapBroadcaster {

    private final SimpMessagingTemplate messagingTemplate;
    private final BattleMapRepository maps;
    private final MapTokenRepository tokens;
    private final EncounterRepository encounters;
    private final MapService mapService;
    private final TransactionTemplate snapshotReads;
    private final SentMaps sentMaps = new SentMaps();

    public MapBroadcaster(SimpMessagingTemplate messagingTemplate, BattleMapRepository maps, MapTokenRepository tokens,
                          EncounterRepository encounters, MapService mapService,
                          PlatformTransactionManager transactionManager) {
        this.messagingTemplate = messagingTemplate;
        this.maps = maps;
        this.tokens = tokens;
        this.encounters = encounters;
        this.mapService = mapService;
        this.snapshotReads = new TransactionTemplate(transactionManager);
        snapshotReads.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        snapshotReads.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        snapshotReads.setReadOnly(true);
    }

    public static String mapDestination(UUID encounterId) {
        return "/topic/encounter/" + encounterId + "/map";
    }

    public static String dmMapDestination(UUID encounterId) {
        return "/topic/encounter/" + encounterId + "/dm-map";
    }

    /** The map or a token changed. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void mapChanged(MapChanged event) {
        publish(event.encounterId(), event.participantId(), event.moveId());
    }

    /** The encounter changed, which may change which tokens a view shows. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void encounterChanged(EncounterChanged event) {
        publish(event.encounterId(), null, null);
    }

    /**
     * A character's token image changed (D246): each map it is on whose encounter hasn't ended sends its token again,
     * to the players' map too unless the character is hidden from them.
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void characterTokenChanged(CharacterTokenChanged event) {
        List<UUID> encounterIds = snapshotReads.execute(status ->
                maps.findEncounterIdsWithCharacter(event.characterId(), EncounterStatus.COMPLETED));
        if (encounterIds != null) {
            encounterIds.forEach(encounterId -> publish(encounterId, null, null));
        }
    }

    /**
     * The DM changed a monster's picture in a campaign (D246): each map of the campaign's unfinished encounters with
     * that monster sends its tokens again, to the players' map too for those not hidden from them.
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void monsterImageChanged(MonsterImageChanged event) {
        List<UUID> encounterIds = snapshotReads.execute(status -> maps.findEncounterIdsWithMonster(event.campaignId(),
                event.monsterId(), EncounterStatus.COMPLETED));
        if (encounterIds != null) {
            encounterIds.forEach(encounterId -> publish(encounterId, null, null));
        }
    }

    /**
     * Sends a drag preview to the DM's map and, for a creature players can see, to theirs. It isn't saved, so a client
     * that misses one loses nothing: the move's own message follows when the token is dropped.
     */
    public void drag(UUID encounterId, UUID participantId, double x, double y, boolean shownToPlayers) {
        MapMessage message = MapMessage.drag(participantId, x, y);
        messagingTemplate.convertAndSend(dmMapDestination(encounterId), message);
        if (shownToPlayers) {
            messagingTemplate.convertAndSend(mapDestination(encounterId), message);
        }
    }

    private void publish(UUID encounterId, UUID participantId, UUID moveId) {
        synchronized (PublishStripes.of(encounterId)) {
            Optional<Views> views = snapshotReads.execute(status -> read(encounterId));
            if (views == null || views.isEmpty()) {
                return;
            }
            try {
                send(dmMapDestination(encounterId), views.get().dm(), participantId, moveId);
                send(mapDestination(encounterId), views.get().players(), participantId, moveId);
            } catch (MessagingException e) {
                log.error("Could not broadcast encounter {}'s map after its change committed", encounterId, e);
            }
        }
    }

    // Empty when the encounter has no map, or is gone
    private Optional<Views> read(UUID encounterId) {
        return maps.findByEncounterId(encounterId).flatMap(map -> encounters.findById(encounterId).map(encounter -> {
            List<MapToken> placed = tokens.findByMapId(map.getId());
            var looks = mapService.looks(encounter);
            return new Views(mapService.view(map, placed, encounter, looks, false),
                    mapService.view(map, placed, encounter, looks, true));
        }));
    }

    // A send that fails may or may not have reached clients, so the destination next gets the whole map
    private void send(String destination, BattleMapResponse map, UUID participantId, UUID moveId) {
        for (MapMessage message : sentMaps.messagesFor(destination, map, participantId, moveId)) {
            try {
                messagingTemplate.convertAndSend(destination, message);
            } catch (MessagingException e) {
                sentMaps.forget(destination);
                throw e;
            }
        }
    }

    private record Views(BattleMapResponse dm, BattleMapResponse players) {
    }
}
