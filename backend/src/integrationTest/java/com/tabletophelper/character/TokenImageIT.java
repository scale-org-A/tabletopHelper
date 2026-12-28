package com.tabletophelper.character;

import com.tabletophelper.IntegrationTest;
import com.tabletophelper.image.internal.UnusedImageCleanup;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import tools.jackson.databind.JsonNode;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A character's token image (D246): only its owner sets, replaces or clears it; it is stored as uploaded, once per
 * content, counted in the owner's quota, served as its own type with nosniff, and kept by the unused-image cleanup while
 * a character uses it.
 */
class TokenImageIT extends IntegrationTest {

    // Modernizr's 1×1 lossless WebP probe: a real WebP, square and within 256 px
    private static final byte[] WEBP = Base64.getDecoder().decode("UklGRhoAAABXRUJQVlA4TA0AAAAvAAAAEAcQERGIiP4HAA==");

    @Autowired
    private UnusedImageCleanup cleanup;

    private RegisteredUser owner;
    private UUID raceId;
    private UUID classId;
    private UUID characterId;

    @BeforeEach
    void setUp() {
        owner = register("aria");
        raceId = insertRace("Human");
        classId = insertClass("Fighter", 10);
        characterId = createCharacter(owner.accessToken(), raceId, classId);
    }

    private static byte[] png(int width, int height) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB), "png", out);
        return out.toByteArray();
    }

    private ResponseEntity<String> setImage(UUID character, byte[] bytes, String accessToken) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        headers.setBearerAuth(accessToken);
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", new ByteArrayResource(bytes) {
            @Override
            public String getFilename() {
                return "token.webp";
            }
        });
        return restTemplate.exchange(path(character), HttpMethod.PUT, new HttpEntity<>(body, headers), String.class);
    }

    /** The form written out by hand, so that it is sent with its Content-Length rather than chunked. */
    private ResponseEntity<String> setImageWithLength(UUID character, byte[] bytes, String accessToken) {
        String boundary = "token-image-boundary";
        String crlf = "\r\n";
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.writeBytes(("--" + boundary + crlf
                + "Content-Disposition: form-data; name=\"file\"; filename=\"token.webp\"" + crlf
                + "Content-Type: image/webp" + crlf + crlf).getBytes(StandardCharsets.US_ASCII));
        body.writeBytes(bytes);
        body.writeBytes((crlf + "--" + boundary + "--" + crlf).getBytes(StandardCharsets.US_ASCII));
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType("multipart/form-data; boundary=" + boundary));
        headers.setContentLength(body.size());
        headers.setBearerAuth(accessToken);
        return restTemplate.exchange(path(character), HttpMethod.PUT, new HttpEntity<>(body.toByteArray(), headers),
                String.class);
    }

    private static String path(UUID character) {
        return "/api/characters/" + character + "/token-image";
    }

    private ResponseEntity<byte[]> fetch(String url, String accessToken) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(accessToken);
        return restTemplate.exchange(url, HttpMethod.GET, new HttpEntity<>(headers), byte[].class);
    }

    private UUID tokenImageId(UUID character) {
        return jdbcTemplate.queryForObject("SELECT token_image_id FROM player_characters WHERE id = ?", UUID.class,
                character);
    }

    private int imageCount() {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM image_assets", Integer.class);
    }

    @Test
    @DisplayName("The owner sets a WebP token image, which is stored as uploaded and served as image/webp with nosniff; "
            + "a PNG replaces it, and clearing it leaves the default token")
    void setReplaceAndClear() throws IOException {
        JsonNode set = expect(HttpStatus.OK, setImage(characterId, WEBP, owner.accessToken()));

        String url = set.get("tokenImageUrl").asString();
        assertThat(url).matches("/api/images/[0-9a-f]{64}");
        assertThat(expect(HttpStatus.OK, exchange(HttpMethod.GET, "/api/characters/" + characterId, null,
                owner.accessToken())).get("tokenImageUrl").asString()).isEqualTo(url);
        ResponseEntity<byte[]> served = fetch(url, owner.accessToken());
        assertThat(served.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(served.getHeaders().getContentType()).isEqualTo(MediaType.parseMediaType("image/webp"));
        assertThat(served.getHeaders().get("X-Content-Type-Options")).containsExactly("nosniff");
        assertThat(served.getBody()).isEqualTo(WEBP);
        assertThat(jdbcTemplate.queryForObject("SELECT uploaded_by FROM image_assets", UUID.class))
                .isEqualTo(owner.id());

        byte[] png = png(256, 256);
        JsonNode replaced = expect(HttpStatus.OK, setImage(characterId, png, owner.accessToken()));
        String pngUrl = replaced.get("tokenImageUrl").asString();
        assertThat(pngUrl).isNotEqualTo(url);
        ResponseEntity<byte[]> servedPng = fetch(pngUrl, owner.accessToken());
        assertThat(servedPng.getHeaders().getContentType()).isEqualTo(MediaType.IMAGE_PNG);
        assertThat(servedPng.getBody()).isEqualTo(png);

        JsonNode cleared = expect(HttpStatus.OK, exchange(HttpMethod.DELETE, path(characterId), null,
                owner.accessToken()));
        assertThat(cleared.hasNonNull("tokenImageUrl")).isFalse();
        assertThat(tokenImageId(characterId)).isNull();
    }

    @Test
    @DisplayName("Only the owner may set or clear it: the DM of its campaign and a stranger get 403, an unknown "
            + "character 404, and nothing is stored")
    void onlyTheOwner() {
        RegisteredUser dm = register("dungeonmaster");
        JsonNode campaign = createCampaign(dm.accessToken());
        jdbcTemplate.update("UPDATE player_characters SET campaign_id = ? WHERE id = ?",
                UUID.fromString(campaign.get("id").asString()), characterId);
        RegisteredUser stranger = register("stranger");

        assertThat(setImage(characterId, WEBP, dm.accessToken()).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(setImage(characterId, WEBP, stranger.accessToken()).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(exchange(HttpMethod.DELETE, path(characterId), null, stranger.accessToken()).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(setImage(UUID.randomUUID(), WEBP, owner.accessToken()).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(imageCount()).isZero();
    }

    @Test
    @DisplayName("A JPEG, a non-square or over-256 px image, and a file over 256 KB are 400s; a body over 1 MB is "
            + "refused as too large before it is read; nothing is stored")
    void refusesWhatIsntATokenImage() throws IOException {
        ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB), "jpeg", jpeg);

        assertThat(setImage(characterId, jpeg.toByteArray(), owner.accessToken()).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(json(setImage(characterId, png(256, 200), owner.accessToken())).get("error").asString())
                .isEqualTo("A token image must be square");
        assertThat(setImage(characterId, png(512, 512), owner.accessToken()).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        byte[] padded = Arrays.copyOf(WEBP, 300 * 1024);
        assertThat(json(setImage(characterId, padded, owner.accessToken())).get("error").asString())
                .isEqualTo("A token image may be at most 256 KB");
        // Over the 1 MB cap every other API body has (RequestSizeFilter): with its length given, a 413 before anything
        // reads it; sent chunked, as RestTemplate sends a multipart form, cut off at the cap and unreadable, a 400
        assertThat(setImageWithLength(characterId, new byte[2 * 1024 * 1024], owner.accessToken()).getStatusCode())
                .isEqualTo(HttpStatus.CONTENT_TOO_LARGE);
        assertThat(setImage(characterId, new byte[2 * 1024 * 1024], owner.accessToken()).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(imageCount()).isZero();
        assertThat(tokenImageId(characterId)).isNull();
    }

    @Test
    @DisplayName("The same image for two characters is stored once")
    void storedOncePerContent() {
        UUID second = createCharacter(owner.accessToken(), raceId, classId);

        String first = expect(HttpStatus.OK, setImage(characterId, WEBP, owner.accessToken()))
                .get("tokenImageUrl").asString();
        String again = expect(HttpStatus.OK, setImage(second, WEBP, owner.accessToken()))
                .get("tokenImageUrl").asString();

        assertThat(again).isEqualTo(first);
        assertThat(imageCount()).isEqualTo(1);
        assertThat(tokenImageId(second)).isEqualTo(tokenImageId(characterId));
    }

    @Test
    @DisplayName("The cleanup keeps a token image a character uses however old, and deletes it a day after the "
            + "character drops it (D246)")
    void cleanupKeepsTokenImagesInUse() throws IOException {
        expect(HttpStatus.OK, setImage(characterId, WEBP, owner.accessToken()));
        UUID webp = tokenImageId(characterId);
        expect(HttpStatus.OK, setImage(characterId, png(64, 64), owner.accessToken()));
        UUID png = tokenImageId(characterId);
        jdbcTemplate.update("UPDATE image_assets SET created_at = now() - interval '25 hours'");

        // The replaced WebP goes; the PNG the character uses stays
        assertThat(cleanup.run()).isEqualTo(1);
        assertThat(jdbcTemplate.queryForList("SELECT id FROM image_assets", UUID.class)).containsExactly(png);
        assertThat(webp).isNotEqualTo(png);

        expect(HttpStatus.OK, exchange(HttpMethod.DELETE, path(characterId), null, owner.accessToken()));
        assertThat(cleanup.run()).isEqualTo(1);
        assertThat(imageCount()).isZero();
    }
}
