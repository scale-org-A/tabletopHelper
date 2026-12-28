package com.tabletophelper.encounter.map;

import com.tabletophelper.encounter.map.dto.TokenDrag;
import lombok.RequiredArgsConstructor;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;

import java.util.UUID;

/** Drag previews on the Battle Map (D246): relayed, never saved. */
@Controller
@RequiredArgsConstructor
public class MapWebSocketController {

    private final MapService mapService;
    private final MapBroadcaster broadcaster;
    private final DragLimiter limiter;
    private final DragPermits permits;

    /**
     * Relays where a token being dragged is now to the others looking at the map, as often as {@link DragLimiter}
     * allows, from a user who may move it. One that isn't allowed, or comes too soon, is dropped without an error,
     * since the next one or the drop itself follows. Who may drag what is remembered for a moment ({@link DragPermits}).
     */
    @MessageMapping("/encounter/{encounterId}/map/drag")
    public void drag(@DestinationVariable UUID encounterId, @Payload TokenDrag drag,
                     SimpMessageHeaderAccessor headerAccessor) {
        if (drag == null || drag.participantId() == null || !DragLimiter.onTheMap(drag.x(), drag.y())
                || !(headerAccessor.getUser() instanceof Authentication authentication)
                || !(authentication.getPrincipal() instanceof UUID userId)
                || !limiter.allow(userId, drag.participantId())) {
            return;
        }
        permits.shownToPlayers(encounterId, userId, drag.participantId(),
                        () -> mapService.dragShownToPlayers(encounterId, drag.participantId(), userId))
                .ifPresent(shownToPlayers -> broadcaster.drag(encounterId, drag.participantId(), drag.x(), drag.y(),
                        shownToPlayers));
    }
}
