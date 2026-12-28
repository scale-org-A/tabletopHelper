package com.tabletophelper.encounter.map.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.tabletophelper.image.dto.ImageResponse;
import com.tabletophelper.rules.grid.CoverageRule;
import com.tabletophelper.rules.grid.DiagonalRule;
import com.tabletophelper.rules.grid.GridType;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;
import java.util.UUID;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

/**
 * An encounter's Battle Map as one view sees it (D246): players get no token of a hidden participant (D245), and nobody
 * gets a dismissed one's.
 *
 * @param background the uploaded background image, or null for a plain grid
 * @param cellSizePx the side of a square, or a hex's width (pointy-top) or height (flat-top), in the background's
 *                   pixels; on a plain grid, the size it is drawn at
 * @param offsetXPx  where the grid's first cell starts in the background, in its pixels
 * @param version    the DM's view only: counts every change to the map and its tokens. The players' view has none,
 *                   since its gaps would show changes to hidden tokens (D245)
 */
@Schema(description = "An encounter's Battle Map as one view sees it (D246)")
public record BattleMapResponse(@Schema(requiredMode = REQUIRED) UUID encounterId,
                                @Schema(requiredMode = REQUIRED) GridType gridType,
                                @Schema(requiredMode = REQUIRED) int widthCells,
                                @Schema(requiredMode = REQUIRED) int heightCells,
                                @Schema(requiredMode = REQUIRED) DiagonalRule diagonalRule,
                                @Schema(requiredMode = REQUIRED) CoverageRule coverageRule,
                                ImageResponse background,
                                @Schema(requiredMode = REQUIRED) double cellSizePx,
                                @Schema(requiredMode = REQUIRED) double offsetXPx,
                                @Schema(requiredMode = REQUIRED) double offsetYPx,
                                @JsonInclude(JsonInclude.Include.NON_NULL) Long version,
                                @Schema(requiredMode = REQUIRED) List<MapTokenResponse> tokens) {
}
