package com.tabletophelper.image;

import com.tabletophelper.IntegrationTest;
import com.tabletophelper.image.internal.UnusedImageCleanup;
import com.tabletophelper.monster.Monster;
import com.tabletophelper.monster.MonsterRepository;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import tools.jackson.databind.JsonNode;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

import static org.assertj.core.api.Assertions.assertThat;

/** Uploading a map background and fetching it back (D246). */
class ImageIT extends IntegrationTest {

    /** ImageQuota's limit: a user's stored images may total 200 MB. */
    private static final long QUOTA = 200L * 1024 * 1024;

    @Autowired
    private UnusedImageCleanup cleanup;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private MonsterRepository monsterRepository;

    private static byte[] png(int width, int height) throws IOException {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(Color.DARK_GRAY);
        graphics.fillRect(0, 0, width, height);
        graphics.setColor(Color.WHITE);
        graphics.drawLine(0, 0, width - 1, height - 1);
        graphics.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    private ResponseEntity<String> upload(byte[] bytes, String accessToken) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        headers.setBearerAuth(accessToken);
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", new ByteArrayResource(bytes) {
            @Override
            public String getFilename() {
                return "map.png";
            }
        });
        return restTemplate.exchange("/api/images", HttpMethod.POST, new HttpEntity<>(body, headers), String.class);
    }

    private ResponseEntity<byte[]> fetch(String url, String accessToken) {
        return fetch(url, accessToken, null);
    }

    private ResponseEntity<byte[]> fetch(String url, String accessToken, String ifNoneMatch) {
        HttpHeaders headers = new HttpHeaders();
        if (accessToken != null) {
            headers.setBearerAuth(accessToken);
        }
        if (ifNoneMatch != null) {
            headers.setIfNoneMatch(ifNoneMatch);
        }
        return restTemplate.exchange(url, HttpMethod.GET, new HttpEntity<>(headers), byte[].class);
    }

    // Random pixels hardly compress, so a PNG of them is about three bytes a pixel
    private static byte[] noisyPng(int side) throws IOException {
        BufferedImage image = new BufferedImage(side, side, BufferedImage.TYPE_INT_RGB);
        Random random = new Random(246);
        for (int y = 0; y < side; y++) {
            for (int x = 0; x < side; x++) {
                image.setRGB(x, y, random.nextInt(0x1000000));
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    @Test
    @DisplayName("A DM's upload is shrunk to 4,096 px, stored, and served at its hash's address to anyone signed in, "
            + "cached privately for good")
    void uploadAndFetch() throws IOException {
        var dm = register("dungeonmaster");
        createCampaign(dm.accessToken());
        var player = register("aria");

        JsonNode image = expect(HttpStatus.CREATED, upload(png(5000, 2500), dm.accessToken()));

        assertThat(image.get("width").asInt()).isEqualTo(4096);
        assertThat(image.get("height").asInt()).isEqualTo(2048);
        // Drawn in flat colour, it is smaller kept as PNG
        assertThat(image.get("contentType").asString()).isEqualTo("image/png");
        assertThat(image.get("url").asString()).matches("/api/images/[0-9a-f]{64}");
        ResponseEntity<byte[]> served = fetch(image.get("url").asString(), player.accessToken());
        assertThat(served.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(served.getHeaders().getContentType()).isEqualTo(MediaType.IMAGE_PNG);
        assertThat(served.getHeaders().getCacheControl()).contains("private").contains("immutable")
                .contains("max-age=31536000");
        assertThat(served.getBody()).hasSize(image.get("byteSize").asInt());
        BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(served.getBody()));
        assertThat(decoded.getWidth()).isEqualTo(4096);
    }

    @Test
    @DisplayName("The same image uploaded twice is stored once")
    void sameImageStoredOnce() throws IOException {
        var dm = register("dungeonmaster");
        createCampaign(dm.accessToken());
        byte[] bytes = png(300, 200);

        JsonNode first = expect(HttpStatus.CREATED, upload(bytes, dm.accessToken()));
        JsonNode second = expect(HttpStatus.CREATED, upload(bytes, dm.accessToken()));

        assertThat(second.get("id")).isEqualTo(first.get("id"));
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM image_assets", Integer.class)).isEqualTo(1);
    }

    @Test
    @DisplayName("Only a campaign's DM may upload, for now")
    void onlyDmsUpload() throws IOException {
        var player = register("aria");

        assertThat(upload(png(10, 10), player.accessToken()).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    @DisplayName("A file that isn't an image is refused")
    void refusesFilesThatArentImages() {
        var dm = register("dungeonmaster");
        createCampaign(dm.accessToken());

        ResponseEntity<String> text = upload("not an image".getBytes(), dm.accessToken());

        assertThat(text.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(json(text).get("error").asString()).contains("PNG, JPEG or WebP");
    }

    // RequestSizeFilterTest covers a body over 16 MB, which is refused before it is read; over the network the server
    // answers while the client is still sending, which a test client reports as a broken connection
    @Test
    @DisplayName("A file over 15 MB within a 16 MB body is refused by the multipart limit as too large")
    void overFifteenMegabytes() {
        var dm = register("dungeonmaster");
        createCampaign(dm.accessToken());
        String boundary = "imageittestboundary";
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        String crlf = "\r\n";
        body.writeBytes(("--" + boundary + crlf
                + "Content-Disposition: form-data; name=\"file\"; filename=\"map.png\"" + crlf
                + "Content-Type: image/png" + crlf + crlf).getBytes());
        body.writeBytes(new byte[15 * 1024 * 1024 + 1024]);
        body.writeBytes((crlf + "--" + boundary + "--" + crlf).getBytes());
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType("multipart/form-data; boundary=" + boundary));
        headers.setContentLength(body.size());
        headers.setBearerAuth(dm.accessToken());

        ResponseEntity<String> over = restTemplate.exchange("/api/images", HttpMethod.POST,
                new HttpEntity<>(body.toByteArray(), headers), String.class);

        assertThat(over.getStatusCode()).isEqualTo(HttpStatus.CONTENT_TOO_LARGE);
        assertThat(json(over).get("error").asString()).contains("15 MB");
    }

    @Test
    @DisplayName("An unknown or malformed address is a 404, and fetching needs a sign-in")
    void unknownImages() {
        var dm = register("dungeonmaster");

        assertThat(fetch("/api/images/" + "a".repeat(64), dm.accessToken()).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(fetch("/api/images/not-a-hash", dm.accessToken()).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(fetch("/api/images/" + "a".repeat(64), null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    @DisplayName("A file of about 14 MB, under the 15 MB limit, is accepted by the multipart limits in application.yml")
    void acceptsFourteenMegabytes() throws IOException {
        var dm = register("dungeonmaster");
        createCampaign(dm.accessToken());
        byte[] bytes = noisyPng(2160);
        assertThat(bytes.length).isBetween(13 * 1024 * 1024, 15 * 1024 * 1024);

        JsonNode image = expect(HttpStatus.CREATED, upload(bytes, dm.accessToken()));

        assertThat(image.get("width").asInt()).isEqualTo(2160);
        assertThat(image.get("height").asInt()).isEqualTo(2160);
    }

    @Test
    @DisplayName("A browser that already has the image gets 304 with no body; its hash is its ETag, so the image isn't "
            + "read, and any other ETag gets the image")
    void notModified() throws IOException {
        var dm = register("dungeonmaster");
        createCampaign(dm.accessToken());
        JsonNode image = expect(HttpStatus.CREATED, upload(png(30, 20), dm.accessToken()));
        String url = image.get("url").asString();
        String sha256 = url.substring(url.lastIndexOf('/') + 1);

        ResponseEntity<byte[]> cached = fetch(url, dm.accessToken(), "\"" + sha256 + "\"");
        ResponseEntity<byte[]> other = fetch(url, dm.accessToken(), "\"" + "b".repeat(64) + "\"");
        // An address nothing is stored at still answers 304 to its own ETag, since storage isn't read for it
        ResponseEntity<byte[]> unread = fetch("/api/images/" + "c".repeat(64), dm.accessToken(),
                "\"" + "c".repeat(64) + "\"");

        assertThat(cached.getStatusCode()).isEqualTo(HttpStatus.NOT_MODIFIED);
        assertThat(cached.getBody()).isNullOrEmpty();
        assertThat(cached.getHeaders().getETag()).isEqualTo("\"" + sha256 + "\"");
        assertThat(other.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(other.getBody()).hasSize(image.get("byteSize").asInt());
        assertThat(unread.getStatusCode()).isEqualTo(HttpStatus.NOT_MODIFIED);
    }
    // ── The quota (D154, D246) ────────────────────────────────────

    @Test
    @DisplayName("A new image that would take the DM over 200 MB is refused with a 409 before it is stored; another "
            + "DM's upload is counted against their own quota")
    void overQuotaIsRefused() throws IOException {
        var dm = register("dungeonmaster");
        createCampaign(dm.accessToken());
        var otherDm = register("otherdm");
        createCampaign(otherDm.accessToken());
        storedImage(dm.id(), QUOTA - 100, 1);

        ResponseEntity<String> refused = upload(png(300, 200), dm.accessToken());

        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(json(refused).get("error").asString()).isEqualTo("You've used your 200 MB of uploaded images. Remove a "
                + "map's background or a token image, or wait for unused images to be cleared, then try again.");
        assertThat(imageCount()).isEqualTo(1);
        expect(HttpStatus.CREATED, upload(png(300, 200), otherDm.accessToken()));
    }

    @Test
    @DisplayName("Uploading an image already stored costs nothing, so it is accepted though the DM is at their quota")
    void storedImageIsAcceptedOverQuota() throws IOException {
        var dm = register("dungeonmaster");
        createCampaign(dm.accessToken());
        byte[] bytes = png(300, 200);
        JsonNode first = expect(HttpStatus.CREATED, upload(bytes, dm.accessToken()));
        storedImage(dm.id(), QUOTA, 1);

        JsonNode again = expect(HttpStatus.CREATED, upload(bytes, dm.accessToken()));

        assertThat(again.get("id")).isEqualTo(first.get("id"));
        assertThat(upload(png(301, 200), dm.accessToken()).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }

    // ── Deleting unused images (D246) ─────────────────────────────

    @Test
    @DisplayName("The cleanup deletes an image no map uses that was uploaded over a day ago, and keeps one a map uses "
            + "and one uploaded within the day; once the map drops its background, that image goes too")
    void cleanupDeletesOnlyOldUnusedImages() throws IOException {
        var dm = register("dungeonmaster");
        UUID campaignId = UUID.fromString(createCampaign(dm.accessToken()).get("id").asString());
        UUID unused = uploadedId(png(300, 200), dm.accessToken());
        UUID onMap = uploadedId(png(301, 200), dm.accessToken());
        UUID fresh = uploadedId(png(302, 200), dm.accessToken());
        UUID encounterId = createEncounter(dm.accessToken(), campaignId);
        expect(HttpStatus.OK, exchange(HttpMethod.PUT, mapPath(encounterId), mapWithBackground(onMap),
                dm.accessToken()));
        uploadedHoursAgo(unused, 25);
        uploadedHoursAgo(onMap, 25);
        uploadedHoursAgo(fresh, 23);

        assertThat(cleanup.run()).isEqualTo(1);

        assertThat(stored(unused)).isFalse();
        assertThat(stored(onMap)).isTrue();
        assertThat(stored(fresh)).isTrue();
        expect(HttpStatus.OK, exchange(HttpMethod.PUT, mapPath(encounterId), mapWithBackground(null),
                dm.accessToken()));
        assertThat(cleanup.run()).isEqualTo(1);
        assertThat(stored(onMap)).isFalse();
        assertThat(stored(fresh)).isTrue();
    }

    @Test
    @DisplayName("The cleanup keeps an image a saved map has as its background or a campaign has as a monster's "
            + "picture, however old; once the saved map is deleted and the picture removed, both go (D246, V45)")
    void cleanupKeepsSavedMapsAndMonsterImages() throws IOException {
        var dm = register("dungeonmaster");
        UUID campaignId = UUID.fromString(createCampaign(dm.accessToken()).get("id").asString());
        UUID inLibrary = uploadedId(png(300, 200), dm.accessToken());
        UUID monsterPicture = uploadedId(png(301, 200), dm.accessToken());
        JsonNode saved = expect(HttpStatus.CREATED, exchange(HttpMethod.POST,
                "/api/campaigns/" + campaignId + "/map-library",
                Map.of("name", "Crypt", "settings", mapWithBackground(inLibrary)), dm.accessToken()));
        UUID monsterId = monsterRepository.save(Monster.builder().name("Goblin").type("humanoid")
                .challengeRating("1/4").source("MM").hitPoints(7).armourClass(15).dexterity(14).build()).getId();
        jdbcTemplate.update("INSERT INTO monster_images (campaign_id, monster_id, image_id) VALUES (?, ?, ?)",
                campaignId, monsterId, monsterPicture);
        uploadedHoursAgo(inLibrary, 48);
        uploadedHoursAgo(monsterPicture, 48);

        assertThat(cleanup.run()).isZero();
        assertThat(stored(inLibrary)).isTrue();
        assertThat(stored(monsterPicture)).isTrue();

        assertThat(exchange(HttpMethod.DELETE, "/api/campaigns/" + campaignId + "/map-library/"
                + saved.get("id").asString(), null, dm.accessToken()).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(cleanup.run()).isEqualTo(1);
        assertThat(stored(inLibrary)).isFalse();
        assertThat(stored(monsterPicture)).isTrue();
        assertThat(exchange(HttpMethod.DELETE, "/api/campaigns/" + campaignId + "/monster-images/"
                + monsterId, null, dm.accessToken()).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(cleanup.run()).isEqualTo(1);
        assertThat(stored(monsterPicture)).isFalse();
    }

    @Test
    @DisplayName("Uploading an old unused image again starts its day again, so the next cleanup keeps it")
    void reuploadedImageSurvivesTheCleanup() throws IOException {
        var dm = register("dungeonmaster");
        createCampaign(dm.accessToken());
        byte[] bytes = png(300, 200);
        UUID image = uploadedId(bytes, dm.accessToken());
        uploadedHoursAgo(image, 48);

        assertThat(uploadedId(bytes, dm.accessToken())).isEqualTo(image);

        assertThat(cleanup.run()).isZero();
        assertThat(stored(image)).isTrue();
    }

    @Test
    @DisplayName("A map that takes an image while the cleanup is deleting it waits for the deletion and is refused with "
            + "a 409 saying the image is gone, never a 500, and no map is left without its image")
    void mapTakingAnImageBeingDeletedIsAConflict() throws Exception {
        var dm = register("dungeonmaster");
        UUID campaignId = UUID.fromString(createCampaign(dm.accessToken()).get("id").asString());
        UUID image = uploadedId(png(300, 200), dm.accessToken());
        UUID encounterId = createEncounter(dm.accessToken(), campaignId);
        CountDownLatch deleting = new CountDownLatch(1);
        CountDownLatch commit = new CountDownLatch(1);
        // The cleanup's deletion, held open until the map's change is waiting for it
        CompletableFuture<Void> deletion = CompletableFuture.runAsync(() ->
                new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                    jdbcTemplate.update("DELETE FROM image_assets WHERE id = ?", image);
                    deleting.countDown();
                    awaitLatch(commit);
                }));
        assertThat(deleting.await(10, TimeUnit.SECONDS)).isTrue();

        CompletableFuture<ResponseEntity<String>> save = CompletableFuture.supplyAsync(() ->
                exchange(HttpMethod.PUT, mapPath(encounterId), mapWithBackground(image), dm.accessToken()));
        awaitLockWait();
        commit.countDown();
        deletion.get(10, TimeUnit.SECONDS);

        ResponseEntity<String> refused = save.get(10, TimeUnit.SECONDS);
        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(json(refused).get("error").asString())
                .isEqualTo("That image is no longer available. Please upload it again.");
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM battle_maps", Integer.class)).isZero();
    }

    @Test
    @DisplayName("A saved map that takes an image while the cleanup is deleting it is refused with a 409 saying the "
            + "image is gone, not that someone changed the map (review 25 L10)")
    void savedMapTakingAnImageBeingDeletedSaysTheImageIsGone() throws Exception {
        var dm = register("dungeonmaster");
        UUID campaignId = UUID.fromString(createCampaign(dm.accessToken()).get("id").asString());
        UUID image = uploadedId(png(300, 200), dm.accessToken());
        CountDownLatch deleting = new CountDownLatch(1);
        CountDownLatch commit = new CountDownLatch(1);
        CompletableFuture<Void> deletion = CompletableFuture.runAsync(() ->
                new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                    jdbcTemplate.update("DELETE FROM image_assets WHERE id = ?", image);
                    deleting.countDown();
                    awaitLatch(commit);
                }));
        assertThat(deleting.await(10, TimeUnit.SECONDS)).isTrue();

        CompletableFuture<ResponseEntity<String>> save = CompletableFuture.supplyAsync(() ->
                exchange(HttpMethod.POST, "/api/campaigns/" + campaignId + "/map-library",
                        Map.of("name", "Crypt", "settings", mapWithBackground(image)), dm.accessToken()));
        awaitLockWait();
        commit.countDown();
        deletion.get(10, TimeUnit.SECONDS);

        ResponseEntity<String> refused = save.get(10, TimeUnit.SECONDS);
        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(json(refused).get("error").asString())
                .isEqualTo("That image is no longer available. Please upload it again.");
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM saved_maps", Integer.class)).isZero();
    }

    private UUID uploadedId(byte[] bytes, String accessToken) {
        return UUID.fromString(expect(HttpStatus.CREATED, upload(bytes, accessToken)).get("id").asString());
    }

    // A stored image that claims byteSize bytes, which is what the quota counts
    private void storedImage(UUID uploadedBy, long byteSize, int seed) {
        jdbcTemplate.update("""
                INSERT INTO image_assets (sha256, content_type, width, height, byte_size, bytes, uploaded_by)
                VALUES (?, 'image/png', 1, 1, ?, ?, ?)""",
                String.valueOf(seed).repeat(64).substring(0, 64), (int) byteSize, new byte[]{1}, uploadedBy);
    }

    private void uploadedHoursAgo(UUID imageId, int hours) {
        jdbcTemplate.update("UPDATE image_assets SET created_at = now() - make_interval(hours => ?) WHERE id = ?",
                hours, imageId);
    }

    private boolean stored(UUID imageId) {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM image_assets WHERE id = ?", Integer.class,
                imageId) == 1;
    }

    private int imageCount() {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM image_assets", Integer.class);
    }

    private static String mapPath(UUID encounterId) {
        return "/api/encounters/" + encounterId + "/map";
    }

    private static Map<String, Object> mapWithBackground(UUID imageId) {
        Map<String, Object> settings = new HashMap<>(Map.of("gridType", "SQUARE", "widthCells", 10, "heightCells", 8));
        settings.put("backgroundImageId", imageId);
        return settings;
    }

    // Until a session of this database waits on a row lock, as the map's change does on the image being deleted
    private void awaitLockWait() {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (jdbcTemplate.queryForObject("""
                SELECT count(*) FROM pg_stat_activity
                WHERE datname = current_database() AND wait_event_type = 'Lock'""", Integer.class) == 0) {
            assertThat(System.nanoTime()).as("a session waiting on a lock").isLessThan(deadline);
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
        }
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
