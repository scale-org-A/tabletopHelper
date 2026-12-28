package com.tabletophelper.campaign;

import com.tabletophelper.campaign.dto.CampaignCreateRequest;
import com.tabletophelper.campaign.dto.CampaignJoinRequest;
import com.tabletophelper.campaign.dto.CampaignResponse;
import com.tabletophelper.campaign.dto.CampaignSettingsRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/campaigns")
@RequiredArgsConstructor
public class CampaignController {

    private final CampaignService campaignService;

    @PostMapping
    public ResponseEntity<CampaignResponse> createCampaign(
            @Valid @RequestBody CampaignCreateRequest request,
            Authentication authentication) {
        UUID userId = (UUID) authentication.getPrincipal();
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(campaignService.createCampaign(request, userId));
    }

    @PostMapping("/join")
    public ResponseEntity<CampaignResponse> joinCampaign(
            @Valid @RequestBody CampaignJoinRequest request,
            Authentication authentication) {
        UUID userId = (UUID) authentication.getPrincipal();
        return ResponseEntity.ok(campaignService.joinCampaign(request.getInviteCode(), userId));
    }

    @GetMapping
    public ResponseEntity<List<CampaignResponse>> getMyCampaigns(Authentication authentication) {
        UUID userId = (UUID) authentication.getPrincipal();
        return ResponseEntity.ok(campaignService.getMyCampaigns(userId));
    }

    @GetMapping("/{campaignId}")
    public ResponseEntity<CampaignResponse> getCampaign(
            @PathVariable UUID campaignId,
            Authentication authentication) {
        UUID userId = (UUID) authentication.getPrincipal();
        return ResponseEntity.ok(campaignService.getCampaign(campaignId, userId));
    }

    @PatchMapping("/{campaignId}/settings")
    public ResponseEntity<CampaignResponse> updateSettings(
            @PathVariable UUID campaignId,
            @RequestBody CampaignSettingsRequest request,
            Authentication authentication) {
        UUID userId = (UUID) authentication.getPrincipal();
        return ResponseEntity.ok(campaignService.updateSettings(campaignId, request, userId));
    }

    /** A player leaves the campaign; their characters leave it too, and are kept (D245). */
    @PostMapping("/{campaignId}/leave")
    public ResponseEntity<Void> leaveCampaign(@PathVariable UUID campaignId, Authentication authentication) {
        UUID userId = (UUID) authentication.getPrincipal();
        campaignService.leaveCampaign(campaignId, userId);
        return ResponseEntity.noContent().build();
    }

    /** The DM removes a player; their characters leave the campaign too, and are kept (D245). */
    @DeleteMapping("/{campaignId}/members/{memberUserId}")
    public ResponseEntity<CampaignResponse> removeMember(
            @PathVariable UUID campaignId,
            @PathVariable UUID memberUserId,
            Authentication authentication) {
        UUID userId = (UUID) authentication.getPrincipal();
        return ResponseEntity.ok(campaignService.removeMember(campaignId, memberUserId, userId));
    }

    /** The DM closes the campaign: nobody can join and no encounter can be created or started until it reopens (D245). */
    @PostMapping("/{campaignId}/close")
    public ResponseEntity<CampaignResponse> closeCampaign(
            @PathVariable UUID campaignId,
            Authentication authentication) {
        UUID userId = (UUID) authentication.getPrincipal();
        return ResponseEntity.ok(campaignService.setOpen(campaignId, false, userId));
    }

    /** The DM reopens a closed campaign (D245). */
    @PostMapping("/{campaignId}/reopen")
    public ResponseEntity<CampaignResponse> reopenCampaign(
            @PathVariable UUID campaignId,
            Authentication authentication) {
        UUID userId = (UUID) authentication.getPrincipal();
        return ResponseEntity.ok(campaignService.setOpen(campaignId, true, userId));
    }

    /** The DM deletes the campaign permanently, with its encounters; its characters are kept (D245). */
    @DeleteMapping("/{campaignId}")
    public ResponseEntity<Void> deleteCampaign(@PathVariable UUID campaignId, Authentication authentication) {
        UUID userId = (UUID) authentication.getPrincipal();
        campaignService.deleteCampaign(campaignId, userId);
        return ResponseEntity.noContent().build();
    }
}
