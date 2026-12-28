package com.tabletophelper.encounter.map;

import com.tabletophelper.encounter.map.dto.RenameSavedMapRequest;
import com.tabletophelper.encounter.map.dto.SaveMapRequest;
import com.tabletophelper.encounter.map.dto.SavedMapResponse;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/** A campaign's map library (D246): Battle Map setups saved under a name; its DM's only. */
@RestController
@RequestMapping("/api/campaigns/{campaignId}/map-library")
@RequiredArgsConstructor
public class MapLibraryController {

    private final MapLibraryService mapLibraryService;

    @Operation(summary = "The campaign's saved maps by name; DM only")
    @GetMapping
    public ResponseEntity<List<SavedMapResponse>> list(@PathVariable UUID campaignId, Authentication authentication) {
        return ResponseEntity.ok(mapLibraryService.list(campaignId, userId(authentication)));
    }

    @Operation(summary = "Saves a map's setup to the campaign's library under a new name; DM only. At most 100 maps")
    @PostMapping
    public ResponseEntity<SavedMapResponse> save(@PathVariable UUID campaignId,
                                                 @Valid @RequestBody SaveMapRequest request,
                                                 Authentication authentication) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(mapLibraryService.save(campaignId, request, userId(authentication)));
    }

    @Operation(summary = "Renames a saved map; DM only")
    @PatchMapping("/{savedMapId}")
    public ResponseEntity<SavedMapResponse> rename(@PathVariable UUID campaignId, @PathVariable UUID savedMapId,
                                                   @Valid @RequestBody RenameSavedMapRequest request,
                                                   Authentication authentication) {
        return ResponseEntity.ok(mapLibraryService.rename(campaignId, savedMapId, request.name(),
                userId(authentication)));
    }

    @Operation(summary = "Deletes a saved map; DM only. Encounter maps set up from it don't change")
    @DeleteMapping("/{savedMapId}")
    public ResponseEntity<Void> delete(@PathVariable UUID campaignId, @PathVariable UUID savedMapId,
                                       Authentication authentication) {
        mapLibraryService.delete(campaignId, savedMapId, userId(authentication));
        return ResponseEntity.noContent().build();
    }

    private static UUID userId(Authentication authentication) {
        return (UUID) authentication.getPrincipal();
    }
}
