package com.tabletophelper.encounter.map.dto;

import com.tabletophelper.image.dto.ImageResponse;
import com.tabletophelper.rules.grid.CoverageRule;
import com.tabletophelper.rules.grid.DiagonalRule;
import com.tabletophelper.rules.grid.GridType;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.UUID;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

/**
 * A map in the campaign's map library (D246): a Battle Map's setup under a name, without tokens. The DM's only.
 *
 * @param background the uploaded background image, or null for a plain grid
 */
@Schema(description = "A map in the campaign's map library (D246)")
public record SavedMapResponse(@Schema(requiredMode = REQUIRED) UUID id,
                               @Schema(requiredMode = REQUIRED) String name,
                               @Schema(requiredMode = REQUIRED) GridType gridType,
                               @Schema(requiredMode = REQUIRED) int widthCells,
                               @Schema(requiredMode = REQUIRED) int heightCells,
                               @Schema(requiredMode = REQUIRED) DiagonalRule diagonalRule,
                               @Schema(requiredMode = REQUIRED) CoverageRule coverageRule,
                               ImageResponse background,
                               @Schema(requiredMode = REQUIRED) double cellSizePx,
                               @Schema(requiredMode = REQUIRED) double offsetXPx,
                               @Schema(requiredMode = REQUIRED) double offsetYPx) {
}
