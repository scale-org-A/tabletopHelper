package com.tabletophelper.encounter.map.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.util.UUID;

/**
 * Places a participant's token on the Battle Map, or moves it (D246).
 *
 * @param quarter for a Tiny creature, the quarter of the square to take; the first free one if left out
 * @param moveId  any ID the client chooses, echoed on the token's message so it knows its own move came back
 */
@Schema(description = "Places or moves a participant's token on the Battle Map (D246)")
public record PlaceTokenRequest(@NotNull @Min(0) @Max(199) Integer x, @NotNull @Min(0) @Max(199) Integer y,
                                @Min(0) @Max(3) Integer quarter, UUID moveId) {
}
