package com.tabletophelper.image.internal;

import com.tabletophelper.campaign.AccessPolicy;
import com.tabletophelper.image.dto.ImageResponse;
import com.tabletophelper.shared.NotFoundException;
import com.tabletophelper.shared.ValidationException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.Duration;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Uploading and serving images (D246). An upload may be up to {@link #MAX_UPLOAD_BYTES}, which RequestSizeFilter
 * allows on this path only. An image is served to anyone signed in who has its address, which is the SHA-256 of its
 * bytes and so can't be guessed; it never changes, so the browser keeps it for good, privately, as it was fetched with
 * the user's token.
 */
@RestController
@RequestMapping("/api/images")
@RequiredArgsConstructor
class ImageController {

    /** The largest upload: a full-size phone photo or a painted battle map before it is shrunk. */
    static final long MAX_UPLOAD_BYTES = 15L * 1024 * 1024;

    private static final String NOSNIFF_HEADER = "X-Content-Type-Options";
    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");
    private static final CacheControl FOREVER = CacheControl.maxAge(Duration.ofDays(365)).cachePrivate().immutable();

    private final ImageUploads uploads;
    private final AccessPolicy accessPolicy;

    /**
     * Only a campaign's DM uploads here, a map's background; a player's token image goes up with its character
     * ({@code PUT /api/characters/{id}/token-image}), which checks it may change that character. A new image
     * that would take the DM over their quota is a 409 ({@link ImageQuota}); one already stored is always accepted.
     */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ImageResponse> upload(@RequestPart("file") MultipartFile file,
                                                Authentication authentication) {
        UUID userId = (UUID) authentication.getPrincipal();
        accessPolicy.requireAnyCampaignDm(userId, "upload a map image");
        if (file.isEmpty()) {
            throw new ValidationException("The file is empty");
        }
        if (file.getSize() > MAX_UPLOAD_BYTES) {
            throw new ValidationException("The image is over " + MAX_UPLOAD_BYTES / (1024 * 1024) + " MB");
        }
        try {
            return ResponseEntity.status(HttpStatus.CREATED).body(uploads.upload(file.getBytes(), userId));
        } catch (IOException e) {
            throw new ValidationException("The upload could not be read");
        }
    }

    /**
     * The image's bytes. A browser that already has it, and says so with its ETag, gets 304 without the image being
     * read from storage: the hash names the bytes, so they can't have changed.
     */
    @GetMapping("/{sha256}")
    public ResponseEntity<byte[]> image(@PathVariable String sha256,
                                        @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false)
                                        String ifNoneMatch) {
        if (!SHA256.matcher(sha256).matches()) {
            throw new NotFoundException("Image not found");
        }
        String eTag = "\"" + sha256 + "\"";
        if (ifNoneMatch != null && (ifNoneMatch.contains(eTag) || ifNoneMatch.trim().equals("*"))) {
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED).cacheControl(FOREVER).eTag(eTag).build();
        }
        EncodedImage image = uploads.content(sha256);
        return ResponseEntity.ok()
                .cacheControl(FOREVER)
                .eTag(eTag)
                .contentType(MediaType.parseMediaType(image.contentType()))
                // Served as exactly the type it was stored as, never sniffed as anything else (D246)
                .header(NOSNIFF_HEADER, "nosniff")
                .body(image.bytes());
    }
}
