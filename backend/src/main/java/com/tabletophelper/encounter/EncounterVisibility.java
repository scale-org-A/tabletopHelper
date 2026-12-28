package com.tabletophelper.encounter;

import com.tabletophelper.campaign.Campaign;
import com.tabletophelper.shared.ForbiddenException;
import com.tabletophelper.shared.NotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/**
 * Who may see an encounter (D245): the campaign's DM always, and anyone else only while one of their characters is a
 * player participant in it (a Participating Player), whatever the encounter's status. It decides nothing about
 * membership: callers check that first with {@code AccessPolicy.requireMember}, so a user outside the campaign keeps
 * the membership refusal. The participant condition is {@link EncounterRepository#HAS_PLAYER_OF}.
 *
 * <p>An encounter a member may not see is answered as an unknown one ("Encounter not found"), so a request can't find
 * out that it exists; joining by session code says why instead, since the player typed the code in.
 */
@Component
@RequiredArgsConstructor
public class EncounterVisibility {

    public static final String NOT_FOUND = "Encounter not found";

    /** Why joining by session code is refused for a member none of whose characters is in the encounter. */
    public static final String NOT_PARTICIPATING = "None of your characters is in this encounter";

    private final EncounterRepository encounterRepository;

    /** Whether the user may see the loaded encounter: its DM, without a query, or a Participating Player. */
    public boolean canSee(Encounter encounter, UUID userId) {
        return isDm(encounter.getCampaign(), userId) || encounterRepository.hasPlayerOf(encounter.getId(), userId);
    }

    /** Refuses an encounter the user may not see as an unknown one: a 404. */
    public void requireVisible(Encounter encounter, UUID userId) {
        if (!canSee(encounter, userId)) {
            throw new NotFoundException(NOT_FOUND);
        }
    }

    /** As {@link #requireVisible(Encounter, UUID)}, by ID in one query, for a check that loads no entity. */
    public void requireVisible(UUID encounterId, UUID userId) {
        if (!encounterRepository.isVisibleTo(encounterId, userId)) {
            throw new NotFoundException(NOT_FOUND);
        }
    }

    /** Refuses joining by session code for a member who isn't a Participating Player, saying why: a 403. */
    public void requireParticipating(Encounter encounter, UUID userId) {
        if (!canSee(encounter, userId)) {
            throw new ForbiddenException(NOT_PARTICIPATING);
        }
    }

    /** The campaign's encounters the user may see, newest first: all of them for its DM, one query either way. */
    public List<Encounter> visibleIn(Campaign campaign, UUID userId) {
        return isDm(campaign, userId)
                ? encounterRepository.findByCampaignIdOrderByCreatedAtDesc(campaign.getId())
                : encounterRepository.findByCampaignIdWithPlayerOf(campaign.getId(), userId);
    }

    private static boolean isDm(Campaign campaign, UUID userId) {
        return campaign.getDm().getId().equals(userId);
    }
}
