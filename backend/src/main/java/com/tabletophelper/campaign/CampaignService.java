package com.tabletophelper.campaign;

import com.tabletophelper.campaign.dto.CampaignCreateRequest;
import com.tabletophelper.campaign.dto.CampaignResponse;
import com.tabletophelper.campaign.dto.CampaignSettingsRequest;
import com.tabletophelper.identity.User;
import com.tabletophelper.identity.UserRole;
import com.tabletophelper.identity.UserService;
import com.tabletophelper.shared.ConflictException;
import com.tabletophelper.shared.NotFoundException;
import com.tabletophelper.shared.ValidationException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class CampaignService {

    private final CampaignRepository campaignRepository;
    private final CampaignMemberRepository campaignMemberRepository;
    private final UserService userService;
    private final AccessPolicy accessPolicy;
    private final CampaignEncounters campaignEncounters;
    private final CampaignCharacters campaignCharacters;
    private final ApplicationEventPublisher eventPublisher;

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String CODE_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

    @Transactional
    public CampaignResponse createCampaign(CampaignCreateRequest request, UUID dmUserId) {
        User dm = userService.getUser(dmUserId);

        Campaign campaign = Campaign.builder()
                .name(request.getName())
                .description(request.getDescription())
                .dm(dm)
                .inviteCode(generateInviteCode())
                .build();

        campaign = campaignRepository.save(campaign);

        CampaignMember dmMember = CampaignMember.builder()
                .campaign(campaign)
                .user(dm)
                .role(UserRole.DM)
                .build();
        campaignMemberRepository.save(dmMember);

        campaign.getMembers().add(dmMember);

        return toResponse(campaign);
    }

    @Transactional
    public CampaignResponse joinCampaign(String inviteCode, UUID userId) {
        Campaign campaign = campaignRepository.findByInviteCode(inviteCode.toUpperCase())
                .orElseThrow(() -> new ValidationException("Invalid invite code"));
        // A Closed Campaign takes no new members until its DM reopens it (D245)
        if (campaign.isClosed()) {
            throw new ConflictException("This campaign is closed");
        }

        if (campaignMemberRepository.existsByCampaignIdAndUserId(campaign.getId(), userId)) {
            throw new ConflictException("Already a member of this campaign");
        }

        User user = userService.getUser(userId);

        CampaignMember member = CampaignMember.builder()
                .campaign(campaign)
                .user(user)
                .role(UserRole.PLAYER)
                .build();
        // Two joins at once both pass the check above; the unique membership constraint stops the second, which is
        // then the same 409 as a join after the first, not a 500
        try {
            campaignMemberRepository.saveAndFlush(member);
        } catch (DataIntegrityViolationException e) {
            throw new ConflictException("Already a member of this campaign");
        }

        campaign.getMembers().add(member);

        return toResponse(campaign);
    }

    @Transactional(readOnly = true)
    public List<CampaignResponse> getMyCampaigns(UUID userId) {
        List<CampaignMember> memberships = campaignMemberRepository.findByUserId(userId);
        return memberships.stream()
                .map(m -> toResponse(m.getCampaign()))
                .toList();
    }

    @Transactional(readOnly = true)
    public CampaignResponse getCampaign(UUID campaignId, UUID userId) {
        accessPolicy.requireMember(campaignId, userId);

        Campaign campaign = campaignRepository.findById(campaignId)
                .orElseThrow(() -> new NotFoundException("Campaign not found"));
        return toResponse(campaign);
    }

    // A live encounter's Player View picks up a change with its next update (D157)
    @Transactional
    public CampaignResponse updateSettings(UUID campaignId, CampaignSettingsRequest request, UUID userId) {
        accessPolicy.requireDm(campaignId, userId);

        Campaign campaign = campaignRepository.findById(campaignId)
                .orElseThrow(() -> new NotFoundException("Campaign not found"));
        if (request.showExactMonsterHp() != null) {
            campaign.setShowExactMonsterHp(request.showExactMonsterHp());
        }
        if (request.promptPlayerRepeatSaves() != null) {
            campaign.setPromptPlayerRepeatSaves(request.promptPlayerRepeatSaves());
        }
        if (request.allowPlayerManualModifiers() != null) {
            campaign.setAllowPlayerManualModifiers(request.allowPlayerManualModifiers());
        }
        if (request.dmChoosesConjuredCreatures() != null) {
            campaign.setDmChoosesConjuredCreatures(request.dmChoosesConjuredCreatures());
        }
        return toResponse(campaignRepository.save(campaign));
    }

    /**
     * A player leaves the campaign (D245); the DM can't leave their own. See {@link #removeMember} for what leaving
     * does and when it is refused.
     */
    @Transactional
    public void leaveCampaign(UUID campaignId, UUID userId) {
        accessPolicy.requireMember(campaignId, userId);
        Campaign campaign = loadCampaign(campaignId);
        if (campaign.getDm().getId().equals(userId)) {
            throw new ConflictException("The DM can't leave their own campaign; delete it instead");
        }
        endMembership(campaign, userId, "You can't leave");
    }

    /**
     * The DM removes a player from the campaign (D245). As when a player leaves, their characters are taken out of the
     * campaign, and kept, and out of its encounters still being prepared, with the creatures they summoned there; any
     * other creature the player controls in those passes to the DM. The membership goes, and once that commits the
     * player's open WebSockets are closed, so the campaign's live updates stop at once. Refused while one of the
     * player's characters, or a creature they control, is in an Active or Paused encounter of the campaign.
     *
     * @return the campaign without the player
     */
    @Transactional
    public CampaignResponse removeMember(UUID campaignId, UUID memberUserId, UUID userId) {
        accessPolicy.requireDm(campaignId, userId);
        Campaign campaign = loadCampaign(campaignId);
        if (campaign.getDm().getId().equals(memberUserId)) {
            throw new ConflictException("The DM can't be removed from their own campaign");
        }
        endMembership(campaign, memberUserId, "This player can't be removed");
        return toResponse(campaign);
    }

    /**
     * Closes the campaign or reopens it (D245): while it is a Closed Campaign nobody can join it and no encounter can
     * be created or started in it; everything else, reading included, goes on. Closing a closed campaign, or reopening
     * an open one, changes nothing.
     */
    @Transactional
    public CampaignResponse setOpen(UUID campaignId, boolean open, UUID userId) {
        accessPolicy.requireDm(campaignId, userId);
        Campaign campaign = loadCampaign(campaignId);
        campaign.setIsActive(open);
        return toResponse(campaignRepository.save(campaign));
    }

    /**
     * Deletes the campaign permanently (D245): its encounters, with their participants, combat logs and commands, its
     * memberships, and its monster images and map library (D246, V45) go, and its characters are kept in no campaign
     * (V42). The images themselves are left for the unused-image cleanup. Refused while any of its encounters is
     * Active or Paused, as Write-back would have nowhere to go.
     */
    @Transactional
    public void deleteCampaign(UUID campaignId, UUID userId) {
        accessPolicy.requireDm(campaignId, userId);
        // No encounter of the campaign can start, or be changed, between this check and the delete
        campaignEncounters.lockUnfinished(campaignId);
        campaignEncounters.liveEncounterName(campaignId).ifPresent(name -> {
            throw new ConflictException("This campaign can't be deleted while its encounter " + name
                    + " is under way; end it first");
        });
        campaignRepository.deleteCampaignById(campaignId);
        log.info("DM {} deleted campaign {}", userId, campaignId);
    }

    private void endMembership(Campaign campaign, UUID memberUserId, String refusal) {
        CampaignMember member = campaignMemberRepository.findByCampaignIdAndUserId(campaign.getId(), memberUserId)
                .orElseThrow(() -> new NotFoundException("That user isn't a member of this campaign"));
        // Encounters first and then characters, the order every encounter command takes its locks in (D166)
        campaignEncounters.lockUnfinished(campaign.getId());
        campaignEncounters.liveParticipation(campaign.getId(), memberUserId).ifPresent(live -> {
            throw new ConflictException(refusal + " while " + live.participantName() + " is in the encounter "
                    + live.encounterName() + ", which is under way; the DM must end it or remove them from it first");
        });
        campaignEncounters.removePlayer(campaign.getId(), memberUserId);
        campaignCharacters.unlinkPlayer(campaign.getId(), memberUserId);
        // Orphan removal deletes the row
        campaign.getMembers().remove(member);
        eventPublisher.publishEvent(new CampaignMemberRemoved(campaign.getId(), memberUserId));
        log.info("User {} is no longer a member of campaign {}", memberUserId, campaign.getId());
    }

    private Campaign loadCampaign(UUID campaignId) {
        return campaignRepository.findById(campaignId)
                .orElseThrow(() -> new NotFoundException("Campaign not found"));
    }

    private CampaignResponse toResponse(Campaign campaign) {
        List<CampaignResponse.MemberResponse> memberResponses = campaign.getMembers().stream()
                .map(m -> CampaignResponse.MemberResponse.builder()
                        .userId(m.getUser().getId())
                        .username(m.getUser().getUsername())
                        .displayName(m.getUser().getDisplayName())
                        .role(m.getRole().name())
                        .joinedAt(m.getJoinedAt())
                        .build())
                .toList();

        return CampaignResponse.builder()
                .id(campaign.getId())
                .name(campaign.getName())
                .description(campaign.getDescription())
                .dmUserId(campaign.getDm().getId())
                .dmDisplayName(campaign.getDm().getDisplayName())
                .inviteCode(campaign.getInviteCode())
                .isActive(!campaign.isClosed())
                .showExactMonsterHp(campaign.getShowExactMonsterHp())
                .promptPlayerRepeatSaves(campaign.getPromptPlayerRepeatSaves())
                .allowPlayerManualModifiers(campaign.getAllowPlayerManualModifiers())
                .dmChoosesConjuredCreatures(campaign.getDmChoosesConjuredCreatures())
                .members(memberResponses)
                .createdAt(campaign.getCreatedAt())
                .build();
    }

    private String generateInviteCode() {
        StringBuilder sb = new StringBuilder(8);
        for (int i = 0; i < 8; i++) {
            sb.append(CODE_CHARS.charAt(RANDOM.nextInt(CODE_CHARS.length())));
        }
        String code = sb.toString();
        if (campaignRepository.findByInviteCode(code).isPresent()) {
            return generateInviteCode();
        }
        return code;
    }
}
