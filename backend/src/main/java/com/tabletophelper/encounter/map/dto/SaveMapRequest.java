package com.tabletophelper.encounter.map.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Saves a map's setup to the campaign's map library under a name (D246).
 *
 * @param name     unique in the campaign whatever its case; spaces around it are dropped
 * @param settings the setup, as an encounter's map is opened with
 */
@Schema(description = "Saves a map's setup to the campaign's map library (D246)")
public record SaveMapRequest(@NotBlank @Size(max = 80) String name,
                             @NotNull @Valid MapSettingsRequest settings) {
}
