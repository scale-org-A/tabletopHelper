package com.tabletophelper.encounter.map;

import com.tabletophelper.encounter.map.dto.BattleMapResponse;
import com.tabletophelper.encounter.map.dto.MapSettingsRequest;
import com.tabletophelper.encounter.map.dto.MapTokenResponse;
import com.tabletophelper.encounter.map.dto.MonsterImageResponse;
import com.tabletophelper.encounter.map.dto.PlaceTokenRequest;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/** An encounter's Battle Map (D246). */
@RestController
@RequestMapping("/api/encounters/{encounterId}/map")
@RequiredArgsConstructor
public class MapController {

    private final MapService mapService;
    private final MonsterImageService monsterImageService;

    @Operation(summary = "The encounter's Battle Map as the user may see it; 204 when the DM hasn't opened one")
    @GetMapping
    public ResponseEntity<BattleMapResponse> getMap(@PathVariable UUID encounterId, Authentication authentication) {
        return mapService.get(encounterId, userId(authentication))
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @Operation(summary = "Opens the encounter's Battle Map or changes it; DM only. Tokens that no longer fit come off it")
    @PutMapping
    public ResponseEntity<BattleMapResponse> openMap(@PathVariable UUID encounterId,
                                                     @Valid @RequestBody MapSettingsRequest request,
                                                     Authentication authentication) {
        return ResponseEntity.ok(mapService.open(encounterId, request, userId(authentication)));
    }

    @Operation(summary = "Places or moves a participant's token: the DM's for anyone, a player's for their own")
    @PutMapping("/tokens/{participantId}")
    public ResponseEntity<MapTokenResponse> placeToken(@PathVariable UUID encounterId, @PathVariable UUID participantId,
                                                       @Valid @RequestBody PlaceTokenRequest request,
                                                       Authentication authentication) {
        return ResponseEntity.ok(mapService.place(encounterId, participantId, request, userId(authentication)));
    }

    @Operation(summary = "Takes a participant's token off the map; DM only")
    @DeleteMapping("/tokens/{participantId}")
    public ResponseEntity<Void> removeToken(@PathVariable UUID encounterId, @PathVariable UUID participantId,
                                            Authentication authentication) {
        mapService.remove(encounterId, participantId, userId(authentication));
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "The bestiary monsters in the encounter, once each, with their pictures in its campaign; DM "
            + "only. Set one at /api/campaigns/{campaignId}/monster-images/{monsterId}")
    @GetMapping("/monster-images")
    public ResponseEntity<List<MonsterImageResponse>> monsterImages(@PathVariable UUID encounterId,
                                                                    Authentication authentication) {
        return ResponseEntity.ok(monsterImageService.forEncounter(encounterId, userId(authentication)));
    }

    private static UUID userId(Authentication authentication) {
        return (UUID) authentication.getPrincipal();
    }
}
