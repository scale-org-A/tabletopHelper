package com.tabletophelper.encounter.map;

import com.tabletophelper.campaign.AccessPolicy;
import com.tabletophelper.encounter.Encounter;
import com.tabletophelper.encounter.EncounterParticipant;
import com.tabletophelper.encounter.EncounterRepository;
import com.tabletophelper.encounter.EncounterVisibility;
import com.tabletophelper.encounter.internal.EncounterTurns;
import com.tabletophelper.encounter.map.dto.MapTokenResponse;
import com.tabletophelper.encounter.map.dto.MonsterImageResponse;
import com.tabletophelper.image.ImageService;
import com.tabletophelper.image.dto.ImageResponse;
import com.tabletophelper.monster.Monster;
import com.tabletophelper.monster.MonsterRepository;
import com.tabletophelper.shared.ConflictException;
import com.tabletophelper.shared.NotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Monster images (D246): the DM's picture for a bestiary monster in one campaign, which every token of that monster in
 * the campaign's encounters shows in place of its creature-type icon, players' maps included for the tokens they may
 * see. Only the campaign's DM sets, replaces, removes or lists them. The picture is a token image, as a character's is:
 * cropped to a circle and shrunk to 256 px by the browser, stored as uploaded in the image module and counted in the
 * DM's quota, in the same transaction that takes it, so the unused-image cleanup can't delete it in between. A replaced
 * or removed picture is left for that cleanup. The campaign's maps show the change once it commits
 * ({@link MonsterImageChanged}).
 */
@Service
@RequiredArgsConstructor
public class MonsterImageService {

    private final MonsterImageRepository monsterImages;
    private final MonsterRepository monsters;
    private final EncounterRepository encounters;
    private final AccessPolicy accessPolicy;
    private final ImageService images;
    private final ApplicationEventPublisher events;

    /** Sets or replaces the monster's picture in the campaign: a WebP or PNG of at most 256 px square, or a 400. */
    @Transactional
    public MonsterImageResponse set(UUID campaignId, UUID monsterId, byte[] image, UUID userId) {
        accessPolicy.requireDm(campaignId, userId);
        Monster monster = requireMonster(monsterId);
        ImageResponse stored = images.storeTokenImage(image, userId);
        MonsterImage row = monsterImages.findByCampaignIdAndMonsterId(campaignId, monsterId)
                .orElseGet(() -> MonsterImage.builder().campaignId(campaignId).monsterId(monsterId).build());
        row.setImageId(stored.id());
        try {
            monsterImages.saveAndFlush(row);
        } catch (DataIntegrityViolationException clash) {
            // The image deleted by the unused-image cleanup meanwhile, or the same monster's picture set at the same
            // moment from another tab
            throw new ConflictException(Clashes.broke(clash, "fk_monster_images_image") ? Clashes.IMAGE_GONE
                    : "Someone else changed " + monster.getName() + "'s picture at the same time. Please try again.");
        }
        events.publishEvent(new MonsterImageChanged(campaignId, monsterId));
        return response(monster, stored.url());
    }

    /** Removes the monster's picture in the campaign, so its tokens show its creature type's icon again. */
    @Transactional
    public void clear(UUID campaignId, UUID monsterId, UUID userId) {
        accessPolicy.requireDm(campaignId, userId);
        requireMonster(monsterId);
        monsterImages.findByCampaignIdAndMonsterId(campaignId, monsterId).ifPresent(row -> {
            monsterImages.delete(row);
            events.publishEvent(new MonsterImageChanged(campaignId, monsterId));
        });
    }

    /**
     * The bestiary monsters among the encounter's participants, once each, by name, with their pictures in its
     * campaign; the DM's only. A creature that has left the fight isn't counted.
     */
    @Transactional(readOnly = true)
    public List<MonsterImageResponse> forEncounter(UUID encounterId, UUID userId) {
        Encounter encounter = encounters.findById(encounterId)
                .orElseThrow(() -> new NotFoundException(EncounterVisibility.NOT_FOUND));
        UUID campaignId = encounter.getCampaign().getId();
        accessPolicy.requireDm(campaignId, userId);
        Map<UUID, Monster> present = new LinkedHashMap<>();
        encounter.getParticipants().stream()
                .filter(p -> p.getCharacter() == null && p.getMonster() != null && !EncounterTurns.dismissed(p))
                .map(EncounterParticipant::getMonster)
                .forEach(monster -> present.putIfAbsent(monster.getId(), monster));
        Map<UUID, String> urls = urls(campaignId, present.keySet());
        return present.values().stream()
                .sorted(Comparator.comparing(Monster::getName, String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(monster -> Objects.toString(monster.getSource(), "")))
                .map(monster -> response(monster, urls.get(monster.getId())))
                .toList();
    }

    /** The pictures the campaign has for these monsters, by monster; a monster without one isn't in it. */
    @Transactional(readOnly = true)
    public Map<UUID, String> urls(UUID campaignId, Collection<UUID> monsterIds) {
        if (monsterIds.isEmpty()) {
            return Map.of();
        }
        List<MonsterImage> rows = monsterImages.findByCampaignIdAndMonsterIdIn(campaignId, monsterIds);
        // Every picture's address in one read (review 25 L3)
        Map<UUID, String> byImage = images.urls(rows.stream().map(MonsterImage::getImageId).toList());
        Map<UUID, String> urls = new HashMap<>();
        for (MonsterImage row : rows) {
            String url = byImage.get(row.getImageId());
            if (url != null) {
                urls.put(row.getMonsterId(), url);
            }
        }
        return urls;
    }

    private Monster requireMonster(UUID monsterId) {
        return monsters.findById(monsterId).orElseThrow(() -> new NotFoundException("Monster not found"));
    }

    private static MonsterImageResponse response(Monster monster, String imageUrl) {
        return new MonsterImageResponse(monster.getId(), monster.getName(), monster.getSource(),
                MapTokenResponse.CreatureType.of(monster.getType()), imageUrl);
    }
}
