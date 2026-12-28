package com.tabletophelper.campaign;

import com.tabletophelper.identity.LiveConnections;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Closes a departed player's open WebSockets once their membership's deletion commits (D245), so the live updates of
 * the campaign's encounters stop at once rather than when their token expires. The client reconnects with a fresh
 * token, and the subscription check then refuses the campaign's encounters.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class MemberSocketCloser {

    private final LiveConnections liveConnections;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void memberRemoved(CampaignMemberRemoved event) {
        int closed = liveConnections.closeForMembershipEnded(event.userId());
        log.info("User {} left campaign {}: closed {} WebSocket connection(s)", event.userId(), event.campaignId(),
                closed);
    }
}
