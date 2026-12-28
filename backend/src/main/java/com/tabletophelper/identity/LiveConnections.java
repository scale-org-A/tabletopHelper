package com.tabletophelper.identity;

import com.tabletophelper.identity.internal.WebSocketSessions;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.UUID;

/**
 * How other modules close a user's open WebSocket connections (D245), so that only identity holds them (D151).
 */
@Service
@RequiredArgsConstructor
public class LiveConnections {

    private final WebSocketSessions webSocketSessions;

    /**
     * Closes the user's open connections because a campaign membership of theirs ended, with code 1008 "Campaign
     * membership ended". It is not a logout: the client reconnects at once with a fresh token, and a connection opened
     * afterwards is kept, but can no longer subscribe to the campaign's encounters.
     *
     * @return how many connections were closed
     */
    public int closeForMembershipEnded(UUID userId) {
        return webSocketSessions.closeOpenSessionsOf(userId);
    }
}
