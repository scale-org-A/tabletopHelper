package com.tabletophelper.encounter.state;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;
import java.util.UUID;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

/**
 * Where a lasting Spell Effect's area sits on the Battle Map (D246 phase 5), kept on the effect in its caster's
 * {@code active_effects}, so undo puts it back with the rest of the caster's combat state and it goes when the effect
 * ends. Its shape and size are never stored: they are read from the spell each time ({@code LastingAreas}).
 *
 * @param placement  where its Area Template was put: a point area's point of origin, a Self cone's, cube's or line's
 *                   direction; null for a Self sphere or cylinder, which surrounds its caster wherever its token is,
 *                   and for an area nobody has placed yet
 * @param unaffected the creatures the area leaves alone, as those Spirit Guardians' caster designates (PHB p.278);
 *                   empty, and left out of the JSON, for none
 */
public record LastingArea(
        @JsonInclude(JsonInclude.Include.NON_NULL) AreaPlacement placement,
        @Schema(requiredMode = REQUIRED) @JsonInclude(JsonInclude.Include.NON_EMPTY) List<UUID> unaffected) {

    public LastingArea {
        unaffected = unaffected != null ? List.copyOf(unaffected) : List.of();
    }

    /** The same area put here. */
    public LastingArea withPlacement(AreaPlacement moved) {
        return new LastingArea(moved, unaffected);
    }

    /** The same area leaving these creatures alone. */
    public LastingArea withUnaffected(List<UUID> creatures) {
        return new LastingArea(placement, creatures);
    }
}
