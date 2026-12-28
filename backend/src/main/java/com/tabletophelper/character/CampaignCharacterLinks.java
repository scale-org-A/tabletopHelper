package com.tabletophelper.character;

import com.tabletophelper.campaign.CampaignCharacters;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * Takes a departing player's characters out of the campaign (D245), as {@link CharacterSheetService#setCampaign} does
 * when a player moves one: the characters are kept, in no campaign. Each row is locked in ID order, after the
 * campaign's encounters, the order Write-back takes them in (D166), and the version rises as with any change.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class CampaignCharacterLinks implements CampaignCharacters {

    private final CharacterRepository characterRepository;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void unlinkPlayer(UUID campaignId, UUID userId) {
        var ids = characterRepository.findIdsByUserIdAndCampaignId(userId, campaignId);
        if (ids.isEmpty()) {
            return;
        }
        characterRepository.limitLockWaits();
        for (UUID id : ids) {
            characterRepository.lockById(id).ifPresent(character -> character.setCampaign(null));
        }
        log.info("Took {} character(s) of user {} out of campaign {}", ids.size(), userId, campaignId);
    }
}
