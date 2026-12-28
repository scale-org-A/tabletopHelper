package com.tabletophelper.encounter.map;

import com.tabletophelper.campaign.AccessPolicy;
import com.tabletophelper.character.MainClass;
import com.tabletophelper.character.PlayerCharacter;
import com.tabletophelper.encounter.Encounter;
import com.tabletophelper.encounter.EncounterParticipant;
import com.tabletophelper.encounter.EncounterRepository;
import com.tabletophelper.encounter.EncounterStatus;
import com.tabletophelper.encounter.EncounterVisibility;
import com.tabletophelper.encounter.internal.AreaPrompts;
import com.tabletophelper.encounter.internal.CreatureStats;
import com.tabletophelper.encounter.internal.EncounterTurns;
import com.tabletophelper.encounter.map.dto.BattleMapResponse;
import com.tabletophelper.encounter.map.dto.MapSettingsRequest;
import com.tabletophelper.encounter.map.dto.MapTokenResponse;
import com.tabletophelper.encounter.map.dto.PlaceTokenRequest;
import com.tabletophelper.encounter.state.AreaPrompt;
import com.tabletophelper.encounter.state.WildShapeForm;
import com.tabletophelper.image.ImageService;
import com.tabletophelper.image.dto.ImageResponse;
import com.tabletophelper.monster.Monster;
import com.tabletophelper.rules.grid.CreatureSize;
import com.tabletophelper.rules.grid.Footprints;
import com.tabletophelper.rules.grid.GridDistance;
import com.tabletophelper.shared.ConflictException;
import com.tabletophelper.shared.ForbiddenException;
import com.tabletophelper.shared.NotFoundException;
import com.tabletophelper.shared.ValidationException;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * An encounter's Battle Map (D246). The DM opens it and changes its grid and background; tokens are placed and moved by
 * the DM for anyone and by a player for their own character and the creatures they control, on any turn and any
 * distance, and may overlap. A Completed encounter's map can be read but not changed. Moves aren't written to the combat
 * log and can't be undone. Every change counts the map's version and is broadcast once it commits
 * ({@link MapBroadcaster}). Two changes at once take turns on the map's row lock, so the last move wins; one that
 * clashes with a row made at the same moment, as two first openings of the map, is refused with a 409.
 */
@Service
@RequiredArgsConstructor
public class MapService {

    static final String NO_MAP = "The DM hasn't opened a battle map for this encounter";
    static final String NOT_YOURS = "You can only move your own character and the creatures you control";
    static final String CLASHED = "Someone else changed the map at the same time. Please try again.";

    private final BattleMapRepository maps;
    private final MapTokenRepository tokens;
    private final EncounterRepository encounters;
    private final AccessPolicy accessPolicy;
    private final EncounterVisibility visibility;
    private final ImageService images;
    private final MonsterImageService monsterImages;
    private final ApplicationEventPublisher events;
    private final AreaPrompts areaPrompts;

    /** The encounter's map as the user may see it, or empty if none is open. */
    @Transactional(readOnly = true)
    public Optional<BattleMapResponse> get(UUID encounterId, UUID userId) {
        Encounter encounter = visibleEncounter(encounterId, userId);
        boolean forPlayers = !isDm(encounter, userId);
        return maps.findByEncounterId(encounterId)
                .map(map -> view(map, tokens.findByMapId(map.getId()), encounter, looks(encounter), forPlayers));
    }

    /** Opens the encounter's map, or changes it; DM only. Tokens that no longer fit come off it. */
    @Transactional
    public BattleMapResponse open(UUID encounterId, MapSettingsRequest request, UUID userId) {
        Encounter encounter = loadEncounter(encounterId);
        accessPolicy.requireDm(encounter.getCampaign().getId(), userId);
        requireChangeable(encounter);
        if (request.backgroundImageId() != null && images.find(request.backgroundImageId()).isEmpty()) {
            throw new ValidationException("The background image was not found");
        }
        BattleMap map = maps.lockByEncounterId(encounterId)
                .orElseGet(() -> BattleMap.builder().encounterId(encounterId).build());
        map.setGridType(request.gridType());
        map.setWidthCells(request.widthCells());
        map.setHeightCells(request.heightCells());
        map.setDiagonalRule(request.diagonalRuleOrDefault());
        map.setCoverageRule(request.coverageRuleOrDefault());
        map.setBackgroundImageId(request.backgroundImageId());
        map.setCellSizePx(request.cellSizePxOrDefault());
        map.setOffsetXPx(request.offsetXPxOrDefault());
        map.setOffsetYPx(request.offsetYPxOrDefault());
        map.nextVersion();
        BattleMap saved = saveNow(() -> maps.saveAndFlush(map));

        List<MapToken> placed = saved.getId() != null ? tokens.findByMapId(saved.getId()) : List.of();
        List<MapToken> offTheMap = placed.stream()
                .filter(token -> !Footprints.fits(saved.getGridType(), token.getSize(), token.getCellX(),
                        token.getCellY(), saved.getWidthCells(), saved.getHeightCells()))
                .toList();
        tokens.deleteAll(offTheMap);
        List<MapToken> kept = placed.stream().filter(token -> !offTheMap.contains(token)).toList();
        events.publishEvent(new MapChanged(encounterId, null, null));
        return view(saved, kept, encounter, looks(encounter), false);
    }

    /**
     * Places a participant's token on the map or moves it: the DM's for anyone, a player's for their own character or a
     * creature they control. Its size is the creature's, from its stat block or race; a Tiny creature takes the quarter
     * of its square asked for, or the first not taken by another Tiny creature there.
     */
    @Transactional
    public MapTokenResponse place(UUID encounterId, UUID participantId, PlaceTokenRequest request, UUID userId) {
        Encounter encounter = visibleEncounter(encounterId, userId);
        requireChangeable(encounter);
        EncounterParticipant participant = mayMove(encounter, participantId, userId);
        boolean dm = isDm(encounter, userId);
        // A move into a lasting area prompts the DM (D246 phase 5), which changes the encounter: its row lock first,
        // and the encounter as it is under the lock
        boolean mayPrompt = areaPrompts.movesMayPrompt(encounter);
        if (mayPrompt) {
            encounter = areaPrompts.lockForMove(encounter);
            requireChangeable(encounter);
            participant = mayMove(encounter, participantId, userId);
        }
        BattleMap map = maps.lockByEncounterId(encounterId).orElseThrow(() -> new ConflictException(NO_MAP));
        CreatureSize size = sizeOf(participant);
        int x = request.x();
        int y = request.y();
        if (!Footprints.fits(map.getGridType(), size, x, y, map.getWidthCells(), map.getHeightCells())) {
            throw new ValidationException("The token doesn't fit on the map there");
        }
        List<MapToken> onMap = tokens.findByMapId(map.getId());
        MapToken token = onMap.stream().filter(t -> t.getParticipantId().equals(participantId)).findFirst()
                .orElseGet(() -> MapToken.builder().mapId(map.getId()).participantId(participantId).build());
        // A drop where the token already is changes nothing, so nothing is saved or sent
        if (token.getId() != null && token.getCellX() == x && token.getCellY() == y && token.getSize() == size
                && (request.quarter() == null || request.quarter().equals(token.getQuarter()))) {
            MapTokenResponse unchanged = MapTokenResponse.of(token, looks(encounter).apply(participant));
            return dm ? unchanged : unchanged.withoutVersion();
        }
        // A player's Tiny creature doesn't step aside for a hidden one, which would show it is there (D245)
        GridDistance.Placed before = token.getId() != null
                ? new GridDistance.Placed(token.getSize(), new Footprints.Cell(token.getCellX(), token.getCellY()))
                : null;
        Set<UUID> unseen = dm ? Set.of() : encounter.getParticipants().stream()
                .filter(p -> !MapViews.shown(p, true)).map(EncounterParticipant::getId).collect(Collectors.toSet());
        List<MapToken> seen = onMap.stream().filter(t -> !unseen.contains(t.getParticipantId())).toList();
        token.setQuarter(size == CreatureSize.TINY ? quarter(token, seen, x, y, request.quarter()) : null);
        token.setCellX(x);
        token.setCellY(y);
        token.setSize(size);
        token.setVersion(map.nextVersion());
        MapToken saved = saveNow(() -> tokens.saveAndFlush(token));
        events.publishEvent(new MapChanged(encounterId, participantId, request.moveId()));
        if (mayPrompt) {
            AreaPrompt.State was = AreaPrompt.State.of(encounter.getAreaPrompts());
            areaPrompts.afterMove(encounter, participantId, before);
            if (!was.equals(AreaPrompt.State.of(encounter.getAreaPrompts()))) {
                events.publishEvent(new com.tabletophelper.encounter.EncounterChanged(encounterId));
            }
        }
        MapTokenResponse placed = MapTokenResponse.of(saved, looks(encounter).apply(participant));
        return dm ? placed : placed.withoutVersion();
    }

    /** Takes a participant's token off the map, so it is unplaced again; DM only. */
    @Transactional
    public void remove(UUID encounterId, UUID participantId, UUID userId) {
        Encounter encounter = loadEncounter(encounterId);
        accessPolicy.requireDm(encounter.getCampaign().getId(), userId);
        requireChangeable(encounter);
        BattleMap map = maps.lockByEncounterId(encounterId).orElseThrow(() -> new ConflictException(NO_MAP));
        MapToken token = tokens.findByParticipantId(participantId)
                .filter(t -> t.getMapId().equals(map.getId()))
                .orElseThrow(() -> new NotFoundException("That participant has no token on the map"));
        tokens.delete(token);
        map.nextVersion();
        events.publishEvent(new MapChanged(encounterId, participantId, null));
    }

    /**
     * Whether the user may drag the participant's token now, and if so whether players see it: the drag preview goes to
     * the DM's map and, for a creature players can see, to theirs (D245). Empty when the drag isn't allowed, as for a
     * token the user may not move or one not on the map, so it is dropped without an error.
     */
    @Transactional(readOnly = true)
    public Optional<Boolean> dragShownToPlayers(UUID encounterId, UUID participantId, UUID userId) {
        try {
            Encounter encounter = visibleEncounter(encounterId, userId);
            requireChangeable(encounter);
            EncounterParticipant participant = mayMove(encounter, participantId, userId);
            if (tokens.findByParticipantId(participantId).isEmpty()) {
                return Optional.empty();
            }
            return Optional.of(MapViews.shown(participant, true));
        } catch (ForbiddenException | NotFoundException | ConflictException refused) {
            return Optional.empty();
        }
    }

    // Writes now rather than at commit, so a row made at the same moment by another request, a participant removed
    // meanwhile, or a background the unused-image cleanup deleted meanwhile, is refused as a clash rather than failing
    // the commit with a 500
    private static <T> T saveNow(Supplier<T> save) {
        try {
            return save.get();
        } catch (DataIntegrityViolationException clash) {
            throw new ConflictException(Clashes.broke(clash, "fk_battle_maps_background_image") ? Clashes.IMAGE_GONE
                    : CLASHED);
        }
    }

    /**
     * The map as the DM or the players see it, with its background image's details and each token's look from
     * {@link #looks}, which two views of one change can share.
     */
    BattleMapResponse view(BattleMap map, List<MapToken> placed, Encounter encounter,
                           Function<EncounterParticipant, MapTokenResponse.Look> looks, boolean forPlayers) {
        ImageResponse background = map.getBackgroundImageId() != null
                ? images.find(map.getBackgroundImageId()).orElse(null) : null;
        Map<UUID, EncounterParticipant> byId = encounter.getParticipants().stream()
                .collect(Collectors.toMap(EncounterParticipant::getId, Function.identity(), (a, b) -> a));
        return MapViews.view(map, background, placed, byId, looks, forPlayers);
    }

    /**
     * What each of the encounter's participants' tokens is drawn with, each worked out once, as a character's token
     * image is read from storage; the campaign's monster images are read the first time a monster is asked about.
     */
    Function<EncounterParticipant, MapTokenResponse.Look> looks(Encounter encounter) {
        Map<UUID, MapTokenResponse.Look> looks = new HashMap<>();
        AtomicReference<Map<UUID, String>> monsterImageUrls = new AtomicReference<>();
        Supplier<Map<UUID, String>> monsterImageUrlsOnce = () -> {
            if (monsterImageUrls.get() == null) {
                Set<UUID> monsterIds = encounter.getParticipants().stream()
                        .map(EncounterParticipant::getMonster).filter(Objects::nonNull).map(Monster::getId)
                        .collect(Collectors.toSet());
                monsterImageUrls.set(monsterImages.urls(encounter.getCampaign().getId(), monsterIds));
            }
            return monsterImageUrls.get();
        };
        // The player characters' token images, read in one query the first time a look needs one (review 25 L3)
        AtomicReference<Map<UUID, String>> tokenImageUrls = new AtomicReference<>();
        Supplier<Map<UUID, String>> tokenImageUrlsOnce = () -> {
            if (tokenImageUrls.get() == null) {
                tokenImageUrls.set(images.urls(encounter.getParticipants().stream()
                        .map(EncounterParticipant::getCharacter).filter(Objects::nonNull)
                        .map(PlayerCharacter::getTokenImageId).filter(Objects::nonNull)
                        .collect(Collectors.toSet())));
            }
            return tokenImageUrls.get();
        };
        return participant -> looks.computeIfAbsent(participant.getId(),
                id -> lookOf(participant, tokenImageUrlsOnce, monsterImageUrlsOnce));
    }

    /**
     * What the participant's token is drawn with (D246): a player character's token image, or else its main class's
     * icon and colour; any other creature's type, as its form, summoning or stat block gives it, for its icon, and for
     * a bestiary monster its picture in the campaign, unless a spell has turned it into another creature.
     */
    private static MapTokenResponse.Look lookOf(EncounterParticipant participant,
                                                Supplier<Map<UUID, String>> tokenImageUrls,
                                                Supplier<Map<UUID, String>> monsterImageUrls) {
        PlayerCharacter character = participant.getCharacter();
        if (character != null) {
            String imageUrl = character.getTokenImageId() == null ? null
                    : tokenImageUrls.get().get(character.getTokenImageId());
            return new MapTokenResponse.Look(imageUrl, MainClass.of(character), null);
        }
        Monster monster = participant.getMonster();
        String imageUrl = monster != null && WildShapeForm.of(participant).isEmpty()
                ? monsterImageUrls.get().get(monster.getId()) : null;
        return new MapTokenResponse.Look(imageUrl, null,
                MapTokenResponse.CreatureType.of(CreatureStats.creatureType(participant)));
    }

    /**
     * The creature's size: its stat block's for a monster or a summoned creature, its race's for a player character,
     * Medium when neither says.
     */
    static CreatureSize sizeOf(EncounterParticipant participant) {
        if (participant.getMonster() != null) {
            return CreatureSize.of(participant.getMonster().getSize());
        }
        PlayerCharacter character = participant.getCharacter();
        if (character != null && character.getRaceRef() != null) {
            return CreatureSize.of(character.getRaceRef().getSize());
        }
        return CreatureSize.MEDIUM;
    }

    // The quarter asked for, the token's own if it stays in its square, or the first another Tiny creature there
    // doesn't take; the first if all four are taken, since tokens may overlap
    private static int quarter(MapToken token, List<MapToken> onMap, int x, int y, Integer asked) {
        if (asked != null) {
            return asked;
        }
        if (token.getQuarter() != null && token.getCellX() == x && token.getCellY() == y && token.getId() != null) {
            return token.getQuarter();
        }
        BitSet taken = new BitSet(4);
        onMap.stream()
                .filter(other -> !other.getParticipantId().equals(token.getParticipantId())
                        && other.getSize() == CreatureSize.TINY && other.getCellX() == x && other.getCellY() == y
                        && other.getQuarter() != null)
                .forEach(other -> taken.set(other.getQuarter()));
        int free = taken.nextClearBit(0);
        return free < 4 ? free : 0;
    }

    // The participant, if the user may move it: the DM any, a player their own character and the creatures they
    // control. A dismissed creature is gone from the fight (D182)
    private EncounterParticipant mayMove(Encounter encounter, UUID participantId, UUID userId) {
        EncounterParticipant participant = encounter.getParticipants().stream()
                .filter(p -> p.getId().equals(participantId) && !EncounterTurns.dismissed(p))
                .findFirst()
                .orElseThrow(() -> new NotFoundException("Participant not found"));
        if (!isDm(encounter, userId) && !userId.equals(participant.getControlledByUserId())) {
            // A creature hidden from players is answered as an unknown one, as the rest of the API answers it (D245)
            if (!MapViews.shown(participant, true)) {
                throw new NotFoundException("Participant not found");
            }
            throw new ForbiddenException(NOT_YOURS);
        }
        return participant;
    }

    private Encounter visibleEncounter(UUID encounterId, UUID userId) {
        Encounter encounter = loadEncounter(encounterId);
        accessPolicy.requireMember(encounter.getCampaign().getId(), userId);
        visibility.requireVisible(encounter, userId);
        return encounter;
    }

    private Encounter loadEncounter(UUID encounterId) {
        return encounters.findById(encounterId).orElseThrow(() -> new NotFoundException(EncounterVisibility.NOT_FOUND));
    }

    private static void requireChangeable(Encounter encounter) {
        if (encounter.getStatus() == EncounterStatus.COMPLETED) {
            throw new ConflictException("A completed encounter's map can't be changed");
        }
    }

    private static boolean isDm(Encounter encounter, UUID userId) {
        return encounter.getCampaign().getDm().getId().equals(userId);
    }
}
