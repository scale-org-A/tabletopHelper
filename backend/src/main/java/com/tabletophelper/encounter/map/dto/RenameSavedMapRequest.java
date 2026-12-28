package com.tabletophelper.encounter.map.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Renames a map in the campaign's map library (D246); the name is unique in the campaign whatever its case. */
@Schema(description = "Renames a map in the campaign's map library (D246)")
public record RenameSavedMapRequest(@NotBlank @Size(max = 80) String name) {
}
