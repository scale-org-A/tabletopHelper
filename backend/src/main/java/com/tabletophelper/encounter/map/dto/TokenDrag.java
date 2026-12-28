package com.tabletophelper.encounter.map.dto;

import java.util.UUID;

/** Where a token being dragged is now, in cells from the grid's origin (D246); sent at most 15 times a second. */
public record TokenDrag(UUID participantId, double x, double y) {
}
