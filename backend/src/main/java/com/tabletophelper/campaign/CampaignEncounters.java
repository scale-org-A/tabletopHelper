package com.tabletophelper.campaign;

import java.util.Optional;
import java.util.UUID;

/**
 * What leaving, removing and deleting need to know about and do to a campaign's encounters (D245). The encounter module
 * implements it, so the campaign module depends on nothing there (D151).
 *
 * <p>Call {@link #lockUnfinished} first, inside the caller's transaction: the other methods then read encounters no
 * other command can start or change until the transaction ends.
 */
public interface CampaignEncounters {

    /**
     * Locks the campaign's Preparing, Active and Paused encounters, in ID order, until the transaction ends, so none
     * starts while a player leaves or the campaign is deleted.
     */
    void lockUnfinished(UUID campaignId);

    /**
     * One of the user's characters, or a creature they control, taking part in an Active or Paused encounter of the
     * campaign; empty when there is none.
     */
    Optional<LiveParticipation> liveParticipation(UUID campaignId, UUID userId);

    /** The name of one of the campaign's Active or Paused encounters; empty when none is under way. */
    Optional<String> liveEncounterName(UUID campaignId);

    /**
     * Takes the user out of the campaign's Preparing encounters: their characters leave them, with the creatures those
     * characters summoned, and any other creature the user controls there passes to the DM.
     */
    void removePlayer(UUID campaignId, UUID userId);

    /**
     * A participant the user plays in an encounter under way.
     *
     * @param participantName the participant's name, as the encounter shows it
     * @param encounterName   the encounter's name
     */
    record LiveParticipation(String participantName, String encounterName) {}
}
