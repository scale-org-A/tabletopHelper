package com.tabletophelper.encounter;

import com.tabletophelper.campaign.AccessPolicy;
import com.tabletophelper.shared.ForbiddenException;
import com.tabletophelper.shared.NotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

import java.util.Collections;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class EncounterSubscriptionGuardTest {

    @Mock private EncounterRepository encounterRepository;
    @Mock private AccessPolicy accessPolicy;

    private EncounterSubscriptionGuard guard;

    private final UUID userId = UUID.randomUUID();
    private final UUID encounterId = UUID.randomUUID();
    private final UUID campaignId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        guard = new EncounterSubscriptionGuard(encounterRepository, accessPolicy,
                new EncounterVisibility(encounterRepository));
        lenient().when(encounterRepository.findCampaignIdById(encounterId)).thenReturn(Optional.of(campaignId));
    }

    private Message<byte[]> frame(StompCommand command, String destination) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(command);
        accessor.setDestination(destination);
        accessor.setUser(new UsernamePasswordAuthenticationToken(userId, null, Collections.emptyList()));
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    private void send(StompCommand command, String destination) {
        guard.preSend(frame(command, destination), null);
    }

    @Test
    @DisplayName("A campaign member who may see the encounter may subscribe to its Player View")
    void memberSubscribesToState() {
        when(encounterRepository.isVisibleTo(encounterId, userId)).thenReturn(true);
        var message = frame(StompCommand.SUBSCRIBE, "/topic/encounter/" + encounterId + "/state");

        assertSame(message, guard.preSend(message, null));
        verify(accessPolicy).requireMember(campaignId, userId);
        verify(accessPolicy, never()).requireDm(any(), any());
    }

    @Test
    @DisplayName("Subscribing to the Player View is refused for a user outside the campaign")
    void nonMemberIsRefusedOnState() {
        doThrow(new ForbiddenException("You are not a member of this campaign"))
                .when(accessPolicy).requireMember(campaignId, userId);

        var ex = assertThrows(ForbiddenException.class,
                () -> send(StompCommand.SUBSCRIBE, "/topic/encounter/" + encounterId + "/state"));

        assertEquals("You are not a member of this campaign", ex.getMessage());
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"state", "log", "map"})
    @DisplayName("A member none of whose characters is in the encounter is refused its Player View, log and map as an "
            + "unknown encounter (D245, D246)")
    void nonParticipantIsRefused(String topic) {
        when(encounterRepository.isVisibleTo(encounterId, userId)).thenReturn(false);

        var ex = assertThrows(NotFoundException.class,
                () -> send(StompCommand.SUBSCRIBE, "/topic/encounter/" + encounterId + "/" + topic));

        assertEquals("Encounter not found", ex.getMessage());
        verify(accessPolicy).requireMember(campaignId, userId);
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"dm-state", "dm-log", "dm-map"})
    @DisplayName("The DM's topics need the DM alone, without asking who plays in the encounter (D245)")
    void dmTopicsDoNotAskWhoPlays(String topic) {
        send(StompCommand.SUBSCRIBE, "/topic/encounter/" + encounterId + "/" + topic);

        verify(accessPolicy).requireDm(campaignId, userId);
        verify(encounterRepository, never()).isVisibleTo(any(), any());
    }

    @Test
    @DisplayName("The DM View needs the campaign's DM, not just a member")
    void dmStateNeedsTheDm() {
        doThrow(new ForbiddenException("Only the DM can perform this action"))
                .when(accessPolicy).requireDm(campaignId, userId);

        assertThrows(ForbiddenException.class,
                () -> send(StompCommand.SUBSCRIBE, "/topic/encounter/" + encounterId + "/dm-state"));
        verify(accessPolicy, never()).requireMember(any(), any());
    }

    @Test
    @DisplayName("The DM may subscribe to the DM View")
    void dmSubscribesToDmState() {
        send(StompCommand.SUBSCRIBE, "/topic/encounter/" + encounterId + "/dm-state");

        verify(accessPolicy).requireDm(campaignId, userId);
    }

    @Test
    @DisplayName("A campaign member who may see the encounter may subscribe to the players' combat log (D171)")
    void memberSubscribesToLog() {
        when(encounterRepository.isVisibleTo(encounterId, userId)).thenReturn(true);
        var message = frame(StompCommand.SUBSCRIBE, "/topic/encounter/" + encounterId + "/log");

        assertSame(message, guard.preSend(message, null));
        verify(accessPolicy).requireMember(campaignId, userId);
        verify(accessPolicy, never()).requireDm(any(), any());
    }

    @Test
    @DisplayName("Subscribing to the players' combat log is refused for a user outside the campaign")
    void nonMemberIsRefusedOnLog() {
        doThrow(new ForbiddenException("You are not a member of this campaign"))
                .when(accessPolicy).requireMember(campaignId, userId);

        var ex = assertThrows(ForbiddenException.class,
                () -> send(StompCommand.SUBSCRIBE, "/topic/encounter/" + encounterId + "/log"));

        assertEquals("You are not a member of this campaign", ex.getMessage());
    }

    @Test
    @DisplayName("The whole combat log needs the campaign's DM, not just a member (D171)")
    void dmLogNeedsTheDm() {
        doThrow(new ForbiddenException("Only the DM can perform this action"))
                .when(accessPolicy).requireDm(campaignId, userId);

        assertThrows(ForbiddenException.class,
                () -> send(StompCommand.SUBSCRIBE, "/topic/encounter/" + encounterId + "/dm-log"));
        verify(accessPolicy, never()).requireMember(any(), any());
    }

    @Test
    @DisplayName("The DM may subscribe to the whole combat log")
    void dmSubscribesToDmLog() {
        var message = frame(StompCommand.SUBSCRIBE, "/topic/encounter/" + encounterId + "/dm-log");

        assertSame(message, guard.preSend(message, null));
        verify(accessPolicy).requireDm(campaignId, userId);
    }

    @Test
    @DisplayName("The DM's Battle Map needs the campaign's DM, not just a member (D246)")
    void dmMapNeedsTheDm() {
        doThrow(new ForbiddenException("Only the DM can perform this action"))
                .when(accessPolicy).requireDm(campaignId, userId);

        assertThrows(ForbiddenException.class,
                () -> send(StompCommand.SUBSCRIBE, "/topic/encounter/" + encounterId + "/dm-map"));
        verify(accessPolicy, never()).requireMember(any(), any());
    }

    @Test
    @DisplayName("A player one of whose characters is in the encounter may subscribe to the players' Battle Map (D246)")
    void participatingPlayerSubscribesToMap() {
        when(encounterRepository.isVisibleTo(encounterId, userId)).thenReturn(true);
        var message = frame(StompCommand.SUBSCRIBE, "/topic/encounter/" + encounterId + "/map");

        assertSame(message, guard.preSend(message, null));
        verify(accessPolicy).requireMember(campaignId, userId);
        verify(accessPolicy, never()).requireDm(any(), any());
    }

    @Test
    @DisplayName("The DM may subscribe to both Battle Maps, the players' passing the visibility check as the DM's "
            + "(D246)")
    void dmSubscribesToBothMaps() {
        // The visibility query counts the campaign's DM as able to see the encounter
        when(encounterRepository.isVisibleTo(encounterId, userId)).thenReturn(true);
        var players = frame(StompCommand.SUBSCRIBE, "/topic/encounter/" + encounterId + "/map");
        var dms = frame(StompCommand.SUBSCRIBE, "/topic/encounter/" + encounterId + "/dm-map");

        assertSame(players, guard.preSend(players, null));
        assertSame(dms, guard.preSend(dms, null));
        verify(accessPolicy).requireMember(campaignId, userId);
        verify(accessPolicy).requireDm(campaignId, userId);
    }

    @Test
    @DisplayName("Subscribing to the players' Battle Map is refused for a user outside the campaign (D246)")
    void nonMemberIsRefusedOnMap() {
        doThrow(new ForbiddenException("You are not a member of this campaign"))
                .when(accessPolicy).requireMember(campaignId, userId);

        assertThrows(ForbiddenException.class,
                () -> send(StompCommand.SUBSCRIBE, "/topic/encounter/" + encounterId + "/map"));
        verify(encounterRepository, never()).isVisibleTo(any(), any());
    }

    @Test
    @DisplayName("Anyone signed in may subscribe to their own error queue")
    void errorQueueIsAllowed() {
        send(StompCommand.SUBSCRIBE, "/user/queue/encounter/errors");

        verifyNoInteractions(encounterRepository, accessPolicy);
    }

    @Test
    @DisplayName("Subscribing to an encounter that does not exist is refused")
    void unknownEncounterIsRefused() {
        UUID unknownId = UUID.randomUUID();
        when(encounterRepository.findCampaignIdById(unknownId)).thenReturn(Optional.empty());

        assertThrows(NotFoundException.class,
                () -> send(StompCommand.SUBSCRIBE, "/topic/encounter/" + unknownId + "/state"));
        verifyNoInteractions(accessPolicy);
    }

    @ParameterizedTest(name = "\"{0}\"")
    @ValueSource(strings = {
            "/topic/**",
            "/topic/encounter/**",
            "/topic/encounter/*/state",
            "/topic/encounter/*/log",
            "/topic/encounter/*/map",
            "/topic/encounter/*/dm-map",
            "/topic/encounter/{id}/state",
            "/topic/encounter/not-a-uuid/state",
            "/topic/encounter/not-a-uuid/dm-log",
            "/topic/encounter/state",
            "/topic/encounter/log",
            "/queue/encounter/errors",
            "/user/queue/encounter/errors/**",
            "/app/encounter/join",
            ""})
    @DisplayName("Any other subscription, wildcards included, is refused before any lookup")
    void otherSubscriptionsAreRefused(String destination) {
        assertThrows(ForbiddenException.class, () -> send(StompCommand.SUBSCRIBE, destination));
        verifyNoInteractions(encounterRepository, accessPolicy);
    }

    @Test
    @DisplayName("A subscription must match exactly, so a trailing segment, an upper-case ID or another topic is refused")
    void subscriptionMustMatchExactly() {
        assertThrows(ForbiddenException.class,
                () -> send(StompCommand.SUBSCRIBE, "/topic/encounter/" + encounterId + "/action"));
        assertThrows(ForbiddenException.class,
                () -> send(StompCommand.SUBSCRIBE, "/topic/encounter/" + encounterId + "/state/extra"));
        assertThrows(ForbiddenException.class,
                () -> send(StompCommand.SUBSCRIBE, "/topic/encounter/" + encounterId + "/log/extra"));
        assertThrows(ForbiddenException.class,
                () -> send(StompCommand.SUBSCRIBE, "/topic/encounter/" + encounterId.toString().toUpperCase() + "/state"));
        assertThrows(ForbiddenException.class,
                () -> send(StompCommand.SUBSCRIBE, "/topic/encounter/" + encounterId + "/dm-actions"));
        verifyNoInteractions(encounterRepository, accessPolicy);
    }

    @Test
    @DisplayName("A subscription without a signed-in user is refused")
    void subscriptionWithoutUserIsRefused() {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        accessor.setDestination("/user/queue/encounter/errors");
        var message = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());

        assertThrows(ForbiddenException.class, () -> guard.preSend(message, null));
    }

    @Test
    @DisplayName("A client may send to the application's handlers under /app")
    void sendToAppIsAllowed() {
        var message = frame(StompCommand.SEND, "/app/encounter/" + encounterId + "/join");

        assertSame(message, guard.preSend(message, null));
        verifyNoInteractions(encounterRepository, accessPolicy);
    }

    @ParameterizedTest(name = "\"{0}\"")
    @ValueSource(strings = {
            "/topic/encounter/00000000-0000-0000-0000-000000000000/state",
            "/queue/encounter/errors",
            "/user/someone/queue/encounter/errors",
            "/app/encounter/*/join",
            "/application/encounter/join",
            ""})
    @DisplayName("Sending anywhere but /app, or to a pattern, is refused")
    void otherSendsAreRefused(String destination) {
        assertThrows(ForbiddenException.class, () -> send(StompCommand.SEND, destination));
    }

    @Test
    @DisplayName("Frames other than SUBSCRIBE and SEND pass unchecked")
    void otherFramesPass() {
        send(StompCommand.UNSUBSCRIBE, null);
        send(StompCommand.DISCONNECT, null);
        send(StompCommand.CONNECT, null);

        verifyNoInteractions(encounterRepository, accessPolicy);
    }
}
