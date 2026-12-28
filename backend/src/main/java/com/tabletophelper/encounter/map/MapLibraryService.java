package com.tabletophelper.encounter.map;

import com.tabletophelper.campaign.AccessPolicy;
import com.tabletophelper.encounter.map.dto.MapSettingsRequest;
import com.tabletophelper.encounter.map.dto.SaveMapRequest;
import com.tabletophelper.encounter.map.dto.SavedMapResponse;
import com.tabletophelper.image.ImageService;
import com.tabletophelper.image.dto.ImageResponse;
import com.tabletophelper.shared.ConflictException;
import com.tabletophelper.shared.NotFoundException;
import com.tabletophelper.shared.ValidationException;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/**
 * A campaign's map library (D246): Battle Map setups the DM saved under a name, to set up an encounter's map from
 * later. A saved map has the grid, its size, the Diagonal Rule and Coverage Rule and the background, and no tokens.
 * Setting up a map from one copies those settings into the encounter's map in the browser, which opens it as any map is
 * opened, so a later rename or delete changes no encounter. Names are unique in the campaign whatever their case, and a
 * campaign keeps at most {@link #MOST_SAVED_MAPS}. Only the campaign's DM reads or changes its library.
 */
@Service
@RequiredArgsConstructor
public class MapLibraryService {

    static final int MOST_SAVED_MAPS = 100;
    static final String NOT_FOUND = "Saved map not found";

    private final SavedMapRepository savedMaps;
    private final AccessPolicy accessPolicy;
    private final ImageService images;

    /** The campaign's saved maps by name. */
    @Transactional(readOnly = true)
    public List<SavedMapResponse> list(UUID campaignId, UUID userId) {
        accessPolicy.requireDm(campaignId, userId);
        return savedMaps.findLibrary(campaignId).stream().map(this::response).toList();
    }

    /** Saves a map's setup to the campaign's library under a new name. */
    @Transactional
    public SavedMapResponse save(UUID campaignId, SaveMapRequest request, UUID userId) {
        accessPolicy.requireDm(campaignId, userId);
        MapSettingsRequest settings = request.settings();
        if (settings.backgroundImageId() != null && images.find(settings.backgroundImageId()).isEmpty()) {
            throw new ValidationException("The background image was not found");
        }
        String name = request.name().strip();
        lock(campaignId);
        if (savedMaps.countByCampaignId(campaignId) >= MOST_SAVED_MAPS) {
            throw new ConflictException("The map library holds at most " + MOST_SAVED_MAPS
                    + " maps. Delete one you no longer need, then try again.");
        }
        requireFreeName(savedMaps.nameTaken(campaignId, name), name);
        SavedMap saved = SavedMap.builder()
                .campaignId(campaignId)
                .name(name)
                .gridType(settings.gridType())
                .widthCells(settings.widthCells())
                .heightCells(settings.heightCells())
                .diagonalRule(settings.diagonalRuleOrDefault())
                .coverageRule(settings.coverageRuleOrDefault())
                .backgroundImageId(settings.backgroundImageId())
                .cellSizePx(settings.cellSizePxOrDefault())
                .offsetXPx(settings.offsetXPxOrDefault())
                .offsetYPx(settings.offsetYPxOrDefault())
                .build();
        return response(saveNow(saved));
    }

    /** Renames one of the campaign's saved maps. */
    @Transactional
    public SavedMapResponse rename(UUID campaignId, UUID savedMapId, String newName, UUID userId) {
        accessPolicy.requireDm(campaignId, userId);
        String name = newName.strip();
        lock(campaignId);
        SavedMap saved = require(campaignId, savedMapId);
        requireFreeName(savedMaps.nameTakenByAnother(campaignId, name, savedMapId), name);
        saved.setName(name);
        return response(saveNow(saved));
    }

    /** Deletes one of the campaign's saved maps; no encounter's map changes. */
    @Transactional
    public void delete(UUID campaignId, UUID savedMapId, UUID userId) {
        accessPolicy.requireDm(campaignId, userId);
        savedMaps.delete(require(campaignId, savedMapId));
    }

    private SavedMap require(UUID campaignId, UUID savedMapId) {
        return savedMaps.findByIdAndCampaignId(savedMapId, campaignId)
                .orElseThrow(() -> new NotFoundException(NOT_FOUND));
    }

    private void lock(UUID campaignId) {
        savedMaps.lockLibrary(campaignId.getMostSignificantBits() ^ campaignId.getLeastSignificantBits());
    }

    private static void requireFreeName(boolean taken, String name) {
        if (taken) {
            throw new ConflictException("The map library already has a map called " + name);
        }
    }

    // Written now, so a background the unused-image cleanup deleted meanwhile is a 409 to try again, not a 500; the
    // name is checked under the library's lock, so its index only refuses a save that slipped past that
    private SavedMap saveNow(SavedMap saved) {
        try {
            return savedMaps.saveAndFlush(saved);
        } catch (DataIntegrityViolationException clash) {
            if (Clashes.broke(clash, "fk_saved_maps_background_image")) {
                throw new ConflictException(Clashes.IMAGE_GONE);
            }
            if (Clashes.broke(clash, "uq_saved_maps_campaign_name")) {
                throw new ConflictException(Clashes.NAME_TAKEN);
            }
            throw new ConflictException(MapService.CLASHED);
        }
    }

    private SavedMapResponse response(SavedMap saved) {
        ImageResponse background = saved.getBackgroundImageId() != null
                ? images.find(saved.getBackgroundImageId()).orElse(null) : null;
        return new SavedMapResponse(saved.getId(), saved.getName(), saved.getGridType(), saved.getWidthCells(),
                saved.getHeightCells(), saved.getDiagonalRule(), saved.getCoverageRule(), background,
                saved.getCellSizePx(), saved.getOffsetXPx(), saved.getOffsetYPx());
    }
}
