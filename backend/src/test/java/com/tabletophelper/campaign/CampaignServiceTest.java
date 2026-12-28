package com.tabletophelper.campaign;

import com.tabletophelper.campaign.dto.CampaignCreateRequest;
import com.tabletophelper.campaign.dto.CampaignResponse;
import com.tabletophelper.campaign.dto.CampaignSettingsRequest;
import com.tabletophelper.identity.User;
import com.tabletophelper.identity.UserRole;
import com.tabletophelper.identity.UserService;
import com.tabletophelper.shared.ConflictException;
import com.tabletophelper.shared.ForbiddenException;
import com.tabletophelper.shared.NotFoundException;
import com.tabletophelper.shared.ValidationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.springframework.context.ApplicationEventPublisher;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CampaignServiceTest {

    @Mock private CampaignRepository campaignRepository;
    @Mock private CampaignMemberRepository campaignMemberRepository;
    @Mock private UserService userService;
    @Mock private CampaignEncounters campaignEncounters;
    @Mock private CampaignCharacters campaignCharacters;
    @Mock private ApplicationEventPublisher eventPublisher;

    private CampaignService campaignService;

    private UUID dmUserId;
    private UUID playerUserId;
    private User dmUser;
    private User playerUser;

    @BeforeEach
    void setUp() {
        campaignService = new CampaignService(campaignRepository, campaignMemberRepository, userService,
                new AccessPolicy(campaignRepository, campaignMemberRepository), campaignEncounters, campaignCharacters,
                eventPublisher);

        dmUserId = UUID.randomUUID();
        playerUserId = UUID.randomUUID();

        dmUser = User.builder()
                .id(dmUserId)
                .username("dm_user")
                .email("dm@test.com")
                .passwordHash("hash")
                .displayName("DM User")
                .build();

        playerUser = User.builder()
                .id(playerUserId)
                .username("player_user")
                .email("player@test.com")
                .passwordHash("hash")
                .displayName("Player User")
                .build();
    }

    @Test
    @DisplayName("Create campaign auto-adds DM as member with invite code")
    void createCampaign_autoAddsDmAsMember() {
        CampaignCreateRequest request = new CampaignCreateRequest();
        request.setName("Mines of Phandelver");
        request.setDescription("A classic adventure");

        when(userService.getUser(dmUserId)).thenReturn(dmUser);
        when(campaignRepository.save(any(Campaign.class))).thenAnswer(invocation -> {
            Campaign camp = invocation.getArgument(0);
            camp.setId(UUID.randomUUID());
            return camp;
        });
        when(campaignMemberRepository.save(any(CampaignMember.class))).thenAnswer(invocation -> {
            CampaignMember member = invocation.getArgument(0);
            member.setId(UUID.randomUUID());
            return member;
        });
        when(campaignRepository.findByInviteCode(anyString())).thenReturn(Optional.empty());

        CampaignResponse response = campaignService.createCampaign(request, dmUserId);

        assertNotNull(response);
        assertEquals("Mines of Phandelver", response.getName());
        assertEquals(dmUserId, response.getDmUserId());
        assertNotNull(response.getInviteCode());
        assertEquals(8, response.getInviteCode().length());
        // DM should be auto-added as a member
        assertEquals(1, response.getMembers().size());
        assertEquals(dmUserId, response.getMembers().get(0).getUserId());
        assertEquals("DM", response.getMembers().get(0).getRole());
    }

    @Test
    @DisplayName("Join campaign adds player as member")
    void joinCampaign_addsPlayerAsMember() {
        UUID campaignId = UUID.randomUUID();
        String inviteCode = "ABC12345";

        Campaign campaign = Campaign.builder()
                .id(campaignId)
                .name("Test Campaign")
                .dm(dmUser)
                .inviteCode(inviteCode)
                .members(new ArrayList<>())
                .build();

        when(campaignRepository.findByInviteCode(inviteCode)).thenReturn(Optional.of(campaign));
        when(campaignMemberRepository.existsByCampaignIdAndUserId(campaignId, playerUserId)).thenReturn(false);
        when(userService.getUser(playerUserId)).thenReturn(playerUser);
        when(campaignMemberRepository.saveAndFlush(any(CampaignMember.class))).thenAnswer(invocation -> {
            CampaignMember member = invocation.getArgument(0);
            member.setId(UUID.randomUUID());
            return member;
        });

        CampaignResponse response = campaignService.joinCampaign(inviteCode, playerUserId);

        assertNotNull(response);
        assertEquals("Test Campaign", response.getName());
        verify(campaignMemberRepository).saveAndFlush(any(CampaignMember.class));
    }

    @Test
    @DisplayName("Join campaign with invalid invite code fails")
    void joinCampaign_invalidCodeFails() {
        String invalidCode = "ZZZZZ999";

        when(campaignRepository.findByInviteCode(invalidCode)).thenReturn(Optional.empty());

        ValidationException ex = assertThrows(ValidationException.class,
                () -> campaignService.joinCampaign(invalidCode, playerUserId));

        assertEquals("Invalid invite code", ex.getMessage());
    }

    @Test
    @DisplayName("Joining a campaign twice is a conflict")
    void joinCampaign_alreadyMemberConflicts() {
        Campaign campaign = Campaign.builder()
                .id(UUID.randomUUID())
                .name("Test Campaign")
                .dm(dmUser)
                .inviteCode("ABC12345")
                .members(new ArrayList<>())
                .build();

        when(campaignRepository.findByInviteCode("ABC12345")).thenReturn(Optional.of(campaign));
        when(campaignMemberRepository.existsByCampaignIdAndUserId(campaign.getId(), playerUserId)).thenReturn(true);

        ConflictException ex = assertThrows(ConflictException.class,
                () -> campaignService.joinCampaign("ABC12345", playerUserId));

        assertEquals("Already a member of this campaign", ex.getMessage());
        verify(campaignMemberRepository, never()).save(any());
    }

    @Test
    @DisplayName("getCampaign refuses a user who is not a member")
    void getCampaign_nonMemberIsForbidden() {
        UUID campaignId = UUID.randomUUID();
        Campaign campaign = Campaign.builder()
                .id(campaignId)
                .name("Test Campaign")
                .dm(dmUser)
                .inviteCode("ABC12345")
                .members(new ArrayList<>())
                .build();

        when(campaignRepository.findById(campaignId)).thenReturn(Optional.of(campaign));

        ForbiddenException ex = assertThrows(ForbiddenException.class,
                () -> campaignService.getCampaign(campaignId, playerUserId));

        assertEquals("You are not a member of this campaign", ex.getMessage());
    }

    @Test
    @DisplayName("getMyCampaigns returns only campaigns where user is a member")
    void getMyCampaigns_returnsOnlyMemberCampaigns() {
        Campaign campaign1 = Campaign.builder()
                .id(UUID.randomUUID())
                .name("Campaign 1")
                .dm(dmUser)
                .inviteCode("CODE0001")
                .members(new ArrayList<>())
                .build();

        Campaign campaign2 = Campaign.builder()
                .id(UUID.randomUUID())
                .name("Campaign 2")
                .dm(dmUser)
                .inviteCode("CODE0002")
                .members(new ArrayList<>())
                .build();

        CampaignMember membership1 = CampaignMember.builder()
                .id(UUID.randomUUID())
                .campaign(campaign1)
                .user(playerUser)
                .role(UserRole.PLAYER)
                .build();

        CampaignMember membership2 = CampaignMember.builder()
                .id(UUID.randomUUID())
                .campaign(campaign2)
                .user(playerUser)
                .role(UserRole.PLAYER)
                .build();

        when(campaignMemberRepository.findByUserId(playerUserId)).thenReturn(List.of(membership1, membership2));

        List<CampaignResponse> responses = campaignService.getMyCampaigns(playerUserId);

        assertEquals(2, responses.size());
        assertTrue(responses.stream().anyMatch(r -> r.getName().equals("Campaign 1")));
        assertTrue(responses.stream().anyMatch(r -> r.getName().equals("Campaign 2")));
    }

    // ── Settings (D157) ──────────────────────────────────────────

    private Campaign savedCampaign() {
        Campaign campaign = Campaign.builder()
                .id(UUID.randomUUID())
                .name("Test Campaign")
                .dm(dmUser)
                .inviteCode("ABC12345")
                .members(new ArrayList<>())
                .build();
        lenient().when(campaignRepository.findById(campaign.getId())).thenReturn(Optional.of(campaign));
        lenient().when(campaignRepository.save(any(Campaign.class))).thenAnswer(invocation -> invocation.getArgument(0));
        return campaign;
    }

    @Test
    @DisplayName("A new campaign hides exact monster HP from players")
    void newCampaign_hidesExactMonsterHp() {
        assertFalse(savedCampaign().getShowExactMonsterHp());
    }

    @Test
    @DisplayName("A new campaign has the server roll player characters' Repeat Saves (D162)")
    void newCampaign_serverRollsRepeatSaves() {
        assertFalse(savedCampaign().getPromptPlayerRepeatSaves());
    }

    @Test
    @DisplayName("The DM can have players roll their characters' Repeat Saves, leaving the HP setting alone")
    void updateSettings_dmPromptsPlayerRepeatSaves() {
        Campaign campaign = savedCampaign();

        CampaignResponse response = campaignService.updateSettings(campaign.getId(),
                new CampaignSettingsRequest(null, true, null), dmUserId);

        assertTrue(response.getPromptPlayerRepeatSaves());
        assertTrue(campaign.getPromptPlayerRepeatSaves());
        assertFalse(response.getShowExactMonsterHp());
    }

    @Test
    @DisplayName("A new campaign allows players Manual Modifiers (D164)")
    void newCampaign_allowsPlayerManualModifiers() {
        assertTrue(savedCampaign().getAllowPlayerManualModifiers());
    }

    @Test
    @DisplayName("The DM can turn on showing exact monster HP")
    void updateSettings_dmTurnsOnExactMonsterHp() {
        Campaign campaign = savedCampaign();

        CampaignResponse response = campaignService.updateSettings(campaign.getId(),
                new CampaignSettingsRequest(true, null, null), dmUserId);

        assertTrue(response.getShowExactMonsterHp());
        assertTrue(campaign.getShowExactMonsterHp());
    }

    @Test
    @DisplayName("The DM can turn off players' Manual Modifiers, leaving the other settings as they were (D164)")
    void updateSettings_dmTurnsOffPlayerManualModifiers() {
        Campaign campaign = savedCampaign();

        CampaignResponse response = campaignService.updateSettings(campaign.getId(),
                new CampaignSettingsRequest(null, null, false), dmUserId);

        assertFalse(response.getAllowPlayerManualModifiers());
        assertFalse(campaign.getAllowPlayerManualModifiers());
        assertFalse(response.getShowExactMonsterHp());
        assertFalse(response.getPromptPlayerRepeatSaves());
    }

    @Test
    @DisplayName("A setting left out of the request keeps its value")
    void updateSettings_missingSettingIsKept() {
        Campaign campaign = savedCampaign();
        campaign.setShowExactMonsterHp(true);

        CampaignResponse response = campaignService.updateSettings(campaign.getId(),
                new CampaignSettingsRequest(null, null, null), dmUserId);

        assertTrue(response.getShowExactMonsterHp());
        assertTrue(response.getAllowPlayerManualModifiers());
        assertFalse(response.getPromptPlayerRepeatSaves());
    }

    @Test
    @DisplayName("Only the DM can change campaign settings")
    void updateSettings_refusesPlayer() {
        Campaign campaign = savedCampaign();

        ForbiddenException ex = assertThrows(ForbiddenException.class, () ->
                campaignService.updateSettings(campaign.getId(), new CampaignSettingsRequest(true, true, false),
                        playerUserId));

        assertEquals("Only the DM can perform this action", ex.getMessage());
        assertFalse(campaign.getShowExactMonsterHp());
        assertFalse(campaign.getPromptPlayerRepeatSaves());
        assertTrue(campaign.getAllowPlayerManualModifiers());
        verify(campaignRepository, never()).save(any());
    }

    @Test
    @DisplayName("Two joins at once: the second, stopped by the unique membership, is a 409, not a 500")
    void joinCampaign_concurrentDuplicateIsConflict() {
        UUID campaignId = UUID.randomUUID();
        String inviteCode = "RACE1234";
        Campaign campaign = Campaign.builder()
                .id(campaignId)
                .name("Test Campaign")
                .dm(dmUser)
                .inviteCode(inviteCode)
                .members(new ArrayList<>())
                .build();
        when(campaignRepository.findByInviteCode(inviteCode)).thenReturn(Optional.of(campaign));
        when(campaignMemberRepository.existsByCampaignIdAndUserId(campaignId, playerUserId)).thenReturn(false);
        when(userService.getUser(playerUserId)).thenReturn(playerUser);
        when(campaignMemberRepository.saveAndFlush(any(CampaignMember.class)))
                .thenThrow(new org.springframework.dao.DataIntegrityViolationException("uq_campaign_members"));

        assertThrows(ConflictException.class, () -> campaignService.joinCampaign(inviteCode, playerUserId));
    }

    // ── Leaving, removing, closing and deleting (D245) ───────────

    /** A saved campaign with the DM and the player as members, each found by the repositories. */
    private Campaign campaignWithPlayer() {
        Campaign campaign = savedCampaign();
        CampaignMember dmMember = CampaignMember.builder().id(UUID.randomUUID()).campaign(campaign).user(dmUser)
                .role(UserRole.DM).build();
        CampaignMember playerMember = CampaignMember.builder().id(UUID.randomUUID()).campaign(campaign)
                .user(playerUser).role(UserRole.PLAYER).build();
        campaign.getMembers().addAll(List.of(dmMember, playerMember));
        lenient().when(campaignMemberRepository.existsByCampaignIdAndUserId(campaign.getId(), dmUserId))
                .thenReturn(true);
        lenient().when(campaignMemberRepository.existsByCampaignIdAndUserId(campaign.getId(), playerUserId))
                .thenReturn(true);
        lenient().when(campaignMemberRepository.findByCampaignIdAndUserId(campaign.getId(), dmUserId))
                .thenReturn(Optional.of(dmMember));
        lenient().when(campaignMemberRepository.findByCampaignIdAndUserId(campaign.getId(), playerUserId))
                .thenReturn(Optional.of(playerMember));
        return campaign;
    }

    @Test
    @DisplayName("A player leaves: their encounters are locked, they leave the Preparing ones, their characters leave "
            + "the campaign, the membership goes and their sockets are closed after commit")
    void leaveCampaign_playerLeaves() {
        Campaign campaign = campaignWithPlayer();
        when(campaignEncounters.liveParticipation(campaign.getId(), playerUserId)).thenReturn(Optional.empty());

        campaignService.leaveCampaign(campaign.getId(), playerUserId);

        InOrder order = inOrder(campaignEncounters, campaignCharacters, eventPublisher);
        order.verify(campaignEncounters).lockUnfinished(campaign.getId());
        order.verify(campaignEncounters).liveParticipation(campaign.getId(), playerUserId);
        order.verify(campaignEncounters).removePlayer(campaign.getId(), playerUserId);
        order.verify(campaignCharacters).unlinkPlayer(campaign.getId(), playerUserId);
        order.verify(eventPublisher).publishEvent(new CampaignMemberRemoved(campaign.getId(), playerUserId));
        assertEquals(1, campaign.getMembers().size());
        assertEquals(dmUserId, campaign.getMembers().get(0).getUser().getId());
    }

    @Test
    @DisplayName("The DM can't leave their own campaign: a 409 that changes nothing")
    void leaveCampaign_dmRefused() {
        Campaign campaign = campaignWithPlayer();

        ConflictException ex = assertThrows(ConflictException.class,
                () -> campaignService.leaveCampaign(campaign.getId(), dmUserId));

        assertEquals("The DM can't leave their own campaign; delete it instead", ex.getMessage());
        assertEquals(2, campaign.getMembers().size());
        verifyNoInteractions(campaignEncounters, campaignCharacters, eventPublisher);
    }

    @Test
    @DisplayName("Someone who isn't a member can't leave the campaign")
    void leaveCampaign_nonMemberForbidden() {
        Campaign campaign = campaignWithPlayer();
        UUID strangerId = UUID.randomUUID();

        assertThrows(ForbiddenException.class, () -> campaignService.leaveCampaign(campaign.getId(), strangerId));
        verifyNoInteractions(campaignEncounters, campaignCharacters, eventPublisher);
    }

    @Test
    @DisplayName("Leaving is refused while one of the player's characters is in an encounter under way, naming both")
    void leaveCampaign_refusedDuringLiveEncounter() {
        Campaign campaign = campaignWithPlayer();
        when(campaignEncounters.liveParticipation(campaign.getId(), playerUserId))
                .thenReturn(Optional.of(new CampaignEncounters.LiveParticipation("Thorin", "Goblin Ambush")));

        ConflictException ex = assertThrows(ConflictException.class,
                () -> campaignService.leaveCampaign(campaign.getId(), playerUserId));

        assertEquals("You can't leave while Thorin is in the encounter Goblin Ambush, which is under way; the DM "
                + "must end it or remove them from it first", ex.getMessage());
        assertEquals(2, campaign.getMembers().size());
        verify(campaignEncounters, never()).removePlayer(any(), any());
        verifyNoInteractions(campaignCharacters, eventPublisher);
    }

    @Test
    @DisplayName("The DM removes a player, with the same effects as leaving, and gets the campaign without them")
    void removeMember_dmRemovesPlayer() {
        Campaign campaign = campaignWithPlayer();
        when(campaignEncounters.liveParticipation(campaign.getId(), playerUserId)).thenReturn(Optional.empty());

        CampaignResponse response = campaignService.removeMember(campaign.getId(), playerUserId, dmUserId);

        assertEquals(1, response.getMembers().size());
        assertEquals(dmUserId, response.getMembers().get(0).getUserId());
        verify(campaignEncounters).removePlayer(campaign.getId(), playerUserId);
        verify(campaignCharacters).unlinkPlayer(campaign.getId(), playerUserId);
        verify(eventPublisher).publishEvent(new CampaignMemberRemoved(campaign.getId(), playerUserId));
    }

    @Test
    @DisplayName("A player can't remove another member: 403, nothing changes")
    void removeMember_nonDmForbidden() {
        Campaign campaign = campaignWithPlayer();

        ForbiddenException ex = assertThrows(ForbiddenException.class,
                () -> campaignService.removeMember(campaign.getId(), playerUserId, playerUserId));

        assertEquals("Only the DM can perform this action", ex.getMessage());
        assertEquals(2, campaign.getMembers().size());
        verifyNoInteractions(campaignEncounters, campaignCharacters, eventPublisher);
    }

    @Test
    @DisplayName("The DM can't remove themself: 409")
    void removeMember_dmCantRemoveThemself() {
        Campaign campaign = campaignWithPlayer();

        ConflictException ex = assertThrows(ConflictException.class,
                () -> campaignService.removeMember(campaign.getId(), dmUserId, dmUserId));

        assertEquals("The DM can't be removed from their own campaign", ex.getMessage());
        verifyNoInteractions(campaignEncounters, campaignCharacters, eventPublisher);
    }

    @Test
    @DisplayName("Removing someone who isn't a member is a 404")
    void removeMember_unknownMemberNotFound() {
        Campaign campaign = campaignWithPlayer();
        UUID strangerId = UUID.randomUUID();
        when(campaignMemberRepository.findByCampaignIdAndUserId(campaign.getId(), strangerId))
                .thenReturn(Optional.empty());

        assertThrows(NotFoundException.class, () -> campaignService.removeMember(campaign.getId(), strangerId,
                dmUserId));
        verifyNoInteractions(campaignCharacters, eventPublisher);
    }

    @Test
    @DisplayName("Removal is refused while the player's character is in an encounter under way, naming both")
    void removeMember_refusedDuringLiveEncounter() {
        Campaign campaign = campaignWithPlayer();
        when(campaignEncounters.liveParticipation(campaign.getId(), playerUserId))
                .thenReturn(Optional.of(new CampaignEncounters.LiveParticipation("Thorin", "Goblin Ambush")));

        ConflictException ex = assertThrows(ConflictException.class,
                () -> campaignService.removeMember(campaign.getId(), playerUserId, dmUserId));

        assertTrue(ex.getMessage().startsWith("This player can't be removed while Thorin is in the encounter "
                + "Goblin Ambush"));
        assertEquals(2, campaign.getMembers().size());
        verifyNoInteractions(campaignCharacters, eventPublisher);
    }

    @Test
    @DisplayName("The DM closes the campaign, and then nobody can join it: 409 \"This campaign is closed\"")
    void closeCampaign_blocksJoining() {
        Campaign campaign = campaignWithPlayer();
        when(campaignRepository.findByInviteCode("ABC12345")).thenReturn(Optional.of(campaign));

        CampaignResponse response = campaignService.setOpen(campaign.getId(), false, dmUserId);

        assertFalse(response.getIsActive());
        assertTrue(campaign.isClosed());
        UUID newcomerId = UUID.randomUUID();
        ConflictException ex = assertThrows(ConflictException.class,
                () -> campaignService.joinCampaign("abc12345", newcomerId));
        assertEquals("This campaign is closed", ex.getMessage());
        verify(campaignMemberRepository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("The DM reopens a closed campaign, and joining works again")
    void reopenCampaign_allowsJoining() {
        Campaign campaign = campaignWithPlayer();
        campaign.setIsActive(false);
        UUID newcomerId = UUID.randomUUID();
        when(campaignRepository.findByInviteCode("ABC12345")).thenReturn(Optional.of(campaign));
        when(userService.getUser(newcomerId)).thenReturn(User.builder().id(newcomerId).username("new")
                .displayName("New").email("n@test.com").passwordHash("hash").build());
        when(campaignMemberRepository.saveAndFlush(any(CampaignMember.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        CampaignResponse response = campaignService.setOpen(campaign.getId(), true, dmUserId);
        campaignService.joinCampaign("ABC12345", newcomerId);

        assertTrue(response.getIsActive());
        assertFalse(campaign.isClosed());
        assertEquals(3, campaign.getMembers().size());
    }

    @Test
    @DisplayName("Only the DM closes or reopens a campaign")
    void closeCampaign_nonDmForbidden() {
        Campaign campaign = campaignWithPlayer();

        assertThrows(ForbiddenException.class, () -> campaignService.setOpen(campaign.getId(), false, playerUserId));
        assertFalse(campaign.isClosed());
    }

    @Test
    @DisplayName("A campaign with no is_active value, from before closing existed, reads as open")
    void campaignWithoutValue_isOpen() {
        Campaign campaign = campaignWithPlayer();
        campaign.setIsActive(null);

        assertFalse(campaign.isClosed());
        assertTrue(campaignService.getCampaign(campaign.getId(), dmUserId).getIsActive());
    }

    @Test
    @DisplayName("Deleting is refused while one of the campaign's encounters is under way, after locking them")
    void deleteCampaign_refusedWhileLive() {
        Campaign campaign = campaignWithPlayer();
        when(campaignEncounters.liveEncounterName(campaign.getId())).thenReturn(Optional.of("Goblin Ambush"));

        ConflictException ex = assertThrows(ConflictException.class,
                () -> campaignService.deleteCampaign(campaign.getId(), dmUserId));

        assertEquals("This campaign can't be deleted while its encounter Goblin Ambush is under way; end it first",
                ex.getMessage());
        verify(campaignEncounters).lockUnfinished(campaign.getId());
        verify(campaignRepository, never()).deleteCampaignById(any());
    }

    @Test
    @DisplayName("The DM deletes the campaign: its row goes, the database cascading the rest (V42)")
    void deleteCampaign_deletes() {
        Campaign campaign = campaignWithPlayer();
        when(campaignEncounters.liveEncounterName(campaign.getId())).thenReturn(Optional.empty());

        campaignService.deleteCampaign(campaign.getId(), dmUserId);

        InOrder order = inOrder(campaignEncounters, campaignRepository);
        order.verify(campaignEncounters).lockUnfinished(campaign.getId());
        order.verify(campaignEncounters).liveEncounterName(campaign.getId());
        order.verify(campaignRepository).deleteCampaignById(campaign.getId());
    }

    @Test
    @DisplayName("A player can't delete the campaign: 403, nothing locked or deleted")
    void deleteCampaign_nonDmForbidden() {
        Campaign campaign = campaignWithPlayer();

        assertThrows(ForbiddenException.class, () -> campaignService.deleteCampaign(campaign.getId(), playerUserId));
        verifyNoInteractions(campaignEncounters);
        verify(campaignRepository, never()).deleteCampaignById(any());
    }
}
