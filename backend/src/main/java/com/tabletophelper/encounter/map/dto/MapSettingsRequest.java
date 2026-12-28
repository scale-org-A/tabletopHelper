package com.tabletophelper.encounter.map.dto;

import com.tabletophelper.rules.grid.CoverageRule;
import com.tabletophelper.rules.grid.DiagonalRule;
import com.tabletophelper.rules.grid.GridType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.util.UUID;

/**
 * Opens an encounter's Battle Map, or changes it (D246). Tokens that no longer fit come off the map.
 *
 * @param diagonalRule      EVERY_FIVE if left out
 * @param coverageRule      CENTRE if left out
 * @param backgroundImageId an image uploaded to /api/images, or null for a plain grid
 * @param cellSizePx        70 if left out
 * @param offsetXPx         0 if left out
 */
@Schema(description = "Opens or changes an encounter's Battle Map (D246)")
public record MapSettingsRequest(
        @NotNull GridType gridType,
        @NotNull @Min(1) @Max(200) Integer widthCells,
        @NotNull @Min(1) @Max(200) Integer heightCells,
        DiagonalRule diagonalRule,
        CoverageRule coverageRule,
        UUID backgroundImageId,
        @DecimalMin("8") @DecimalMax("1024") Double cellSizePx,
        @DecimalMin("-4096") @DecimalMax("4096") Double offsetXPx,
        @DecimalMin("-4096") @DecimalMax("4096") Double offsetYPx) {

    /** A plain grid's cell size, and an uploaded image's when the request gives none. */
    public static final double DEFAULT_CELL_SIZE_PX = 70;

    /** The Diagonal Rule asked for, or EVERY_FIVE. */
    public DiagonalRule diagonalRuleOrDefault() {
        return diagonalRule != null ? diagonalRule : DiagonalRule.EVERY_FIVE;
    }

    /** The Coverage Rule asked for, or CENTRE. */
    public CoverageRule coverageRuleOrDefault() {
        return coverageRule != null ? coverageRule : CoverageRule.CENTRE;
    }

    public double cellSizePxOrDefault() {
        return cellSizePx != null ? cellSizePx : DEFAULT_CELL_SIZE_PX;
    }

    public double offsetXPxOrDefault() {
        return offsetXPx != null ? offsetXPx : 0;
    }

    public double offsetYPxOrDefault() {
        return offsetYPx != null ? offsetYPx : 0;
    }
}
