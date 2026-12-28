package com.tabletophelper.encounter;

import com.tabletophelper.campaign.CampaignEncounters;
import com.tabletophelper.encounter.internal.EffectApplier;
import com.tabletophelper.encounter.internal.EncounterTurns;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * The campaign module's questions and changes about a campaign's encounters when a player leaves or is removed, or the
 * campaign is deleted (D245). The dependency runs from encounter to campaign only (D151).
 *
 * <p>A departing player's characters leave the Preparing encounters as {@link EncounterService#removeParticipant} takes
 * a character out of one: the creatures it summoned go with it (D182). A creature the player controls there that isn't
 * one of those, such as a companion the DM gave them, stays and passes to the DM, who controls every creature with no
 * controller. Encounters under way aren't changed: leaving is refused while the player has a participant in one.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class CampaignEncounterLinks implements CampaignEncounters {

    private static final Set<EncounterStatus> UNFINISHED =
            EnumSet.of(EncounterStatus.PREPARING, EncounterStatus.ACTIVE, EncounterStatus.PAUSED);
    private static final Set<EncounterStatus> LIVE = EnumSet.of(EncounterStatus.ACTIVE, EncounterStatus.PAUSED);

    private final EncounterRepository encounterRepository;
    private final EffectApplier effectApplier;
    private final ApplicationEventPublisher eventPublisher;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockUnfinished(UUID campaignId) {
        List<UUID> ids = encounterRepository.findIdsByCampaignIdAndStatusIn(campaignId, UNFINISHED);
        if (ids.isEmpty()) {
            return;
        }
        encounterRepository.limitLockWaits();
        ids.forEach(encounterRepository::lockById);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<LiveParticipation> liveParticipation(UUID campaignId, UUID userId) {
        for (Encounter encounter : encounterRepository.findByCampaignIdAndStatusIn(campaignId, LIVE)) {
            for (EncounterParticipant participant : encounter.getParticipants()) {
                if (!EncounterTurns.dismissed(participant) && playedBy(participant, userId)) {
                    return Optional.of(new LiveParticipation(participant.getDisplayName(), encounter.getName()));
                }
            }
        }
        return Optional.empty();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<String> liveEncounterName(UUID campaignId) {
        return encounterRepository.findByCampaignIdAndStatusIn(campaignId, LIVE).stream()
                .map(Encounter::getName)
                .findFirst();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void removePlayer(UUID campaignId, UUID userId) {
        for (Encounter encounter : encounterRepository.findByCampaignIdAndStatusIn(campaignId,
                EnumSet.of(EncounterStatus.PREPARING))) {
            boolean changed = false;
            List<EncounterParticipant> characters = encounter.getParticipants().stream()
                    .filter(p -> p.getParticipantType() == ParticipantType.PLAYER && ownedBy(p, userId))
                    .toList();
            for (EncounterParticipant character : characters) {
                // Its summoned creatures go with it (D182), as when the DM removes it
                effectApplier.dismissSummonsOf(encounter, character,
                        character.getDisplayName() + " leaves the campaign");
                encounter.getParticipants().remove(character);
                changed = true;
            }
            for (EncounterParticipant participant : encounter.getParticipants()) {
                if (userId.equals(participant.getControlledByUserId())) {
                    participant.setControlledByUserId(null);
                    changed = true;
                }
            }
            if (changed) {
                encounterRepository.save(encounter);
                // The DM's builder and anyone watching see it once the change commits (D160)
                eventPublisher.publishEvent(new EncounterChanged(encounter.getId()));
                log.info("User {} left campaign {}: took {} character(s) out of encounter {}", userId, campaignId,
                        characters.size(), encounter.getId());
            }
        }
    }

    private static boolean playedBy(EncounterParticipant participant, UUID userId) {
        return userId.equals(participant.getControlledByUserId()) || ownedBy(participant, userId);
    }

    private static boolean ownedBy(EncounterParticipant participant, UUID userId) {
        return participant.getCharacter() != null && participant.getCharacter().getUser() != null
                && userId.equals(participant.getCharacter().getUser().getId());
    }
}
