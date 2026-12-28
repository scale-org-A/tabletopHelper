package com.tabletophelper.encounter.map;

import com.tabletophelper.encounter.map.dto.MonsterImageResponse;
import com.tabletophelper.shared.ValidationException;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.UUID;

/** The DM's pictures for bestiary monsters in a campaign, which the monsters' tokens show (D246); DM only. */
@RestController
@RequestMapping("/api/campaigns/{campaignId}/monster-images/{monsterId}")
@RequiredArgsConstructor
public class MonsterImageController {

    private final MonsterImageService monsterImageService;

    /**
     * Sets or replaces the monster's picture in the campaign. The browser has cropped it to a circle and shrunk it to
     * 256 px, as WebP or PNG, so the upload is at most 256 KB, well inside the API's 1 MB body cap (RequestSizeFilter).
     */
    @Operation(summary = "Sets the picture every token of the monster in the campaign shows; DM only")
    @PutMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<MonsterImageResponse> set(@PathVariable UUID campaignId, @PathVariable UUID monsterId,
                                                    @RequestPart("file") MultipartFile file,
                                                    Authentication authentication) {
        try {
            return ResponseEntity.ok(monsterImageService.set(campaignId, monsterId, file.getBytes(),
                    userId(authentication)));
        } catch (IOException e) {
            throw new ValidationException("The upload could not be read");
        }
    }

    @Operation(summary = "Removes the monster's picture in the campaign, so its tokens show its type's icon; DM only")
    @DeleteMapping
    public ResponseEntity<Void> clear(@PathVariable UUID campaignId, @PathVariable UUID monsterId,
                                      Authentication authentication) {
        monsterImageService.clear(campaignId, monsterId, userId(authentication));
        return ResponseEntity.noContent().build();
    }

    private static UUID userId(Authentication authentication) {
        return (UUID) authentication.getPrincipal();
    }
}
