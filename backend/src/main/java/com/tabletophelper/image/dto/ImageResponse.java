package com.tabletophelper.image.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.UUID;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

/**
 * A stored image as uploaded, shrunk and re-encoded (D246): where to fetch it, and its size in pixels, from which the
 * DM sees a note under about 1,000 px that a map may look blurry.
 */
public record ImageResponse(
        @Schema(requiredMode = REQUIRED) UUID id,
        @Schema(requiredMode = REQUIRED, description = "The image's address, named by its SHA-256; it never changes")
        String url,
        @Schema(requiredMode = REQUIRED) String contentType,
        @Schema(requiredMode = REQUIRED) int width,
        @Schema(requiredMode = REQUIRED) int height,
        @Schema(requiredMode = REQUIRED) int byteSize) {

    public static String urlOf(String sha256) {
        return "/api/images/" + sha256;
    }
}
