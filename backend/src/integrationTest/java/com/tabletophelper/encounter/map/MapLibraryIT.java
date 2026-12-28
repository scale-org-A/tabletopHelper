package com.tabletophelper.encounter.map;

import com.tabletophelper.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import tools.jackson.databind.JsonNode;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A campaign's map library (D246, V45): Battle Map setups its DM saves under a name, renames and deletes, and sets an
 * encounter's map up from. Names are unique in the campaign whatever their case, a campaign keeps at most 100, and
 * players and strangers never reach it.
 */
class MapLibraryIT extends IntegrationTest {

    private RegisteredUser dm;
    private RegisteredUser player;
    private UUID campaignId;

    @BeforeEach
    void setUp() {
        dm = register("dungeonmaster");
        player = register("aria");
        JsonNode campaign = createCampaign(dm.accessToken());
        campaignId = UUID.fromString(campaign.get("id").asString());
        expect(HttpStatus.OK, exchange(HttpMethod.POST, "/api/campaigns/join",
                Map.of("inviteCode", campaign.get("inviteCode").asString()), player.accessToken()));
    }

    private String libraryPath() {
        return "/api/campaigns/" + campaignId + "/map-library";
    }

    private static Map<String, Object> hexSettings(UUID backgroundImageId) {
        Map<String, Object> settings = new HashMap<>(Map.of("gridType", "HEX_FLAT", "widthCells", 24,
                "heightCells", 18, "coverageRule", "HALF", "cellSizePx", 96.5, "offsetXPx", 12, "offsetYPx", -4));
        if (backgroundImageId != null) {
            settings.put("backgroundImageId", backgroundImageId);
        }
        return settings;
    }

    private static Map<String, Object> request(String name, Map<String, Object> settings) {
        return Map.of("name", name, "settings", settings);
    }

    private JsonNode save(String name) {
        return expect(HttpStatus.CREATED, exchange(HttpMethod.POST, libraryPath(),
                request(name, Map.of("gridType", "SQUARE", "widthCells", 10, "heightCells", 8)), dm.accessToken()));
    }

    private UUID uploadBackground() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(300, 200, BufferedImage.TYPE_INT_RGB), "png", out);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        headers.setBearerAuth(dm.accessToken());
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", new ByteArrayResource(out.toByteArray()) {
            @Override
            public String getFilename() {
                return "map.png";
            }
        });
        return UUID.fromString(expect(HttpStatus.CREATED, restTemplate.exchange("/api/images", HttpMethod.POST,
                new HttpEntity<>(body, headers), String.class)).get("id").asString());
    }

    @Test
    @DisplayName("The DM saves a map's setup with its background, lists the library by name, renames and deletes an "
            + "entry; the Diagonal Rule left out is EVERY_FIVE")
    void savesListsRenamesAndDeletes() throws IOException {
        UUID background = uploadBackground();

        JsonNode saved = expect(HttpStatus.CREATED, exchange(HttpMethod.POST, libraryPath(),
                request("  The Sunken Crypt ", hexSettings(background)), dm.accessToken()));

        assertThat(saved.get("name").asString()).isEqualTo("The Sunken Crypt");
        assertThat(saved.get("gridType").asString()).isEqualTo("HEX_FLAT");
        assertThat(saved.get("widthCells").asInt()).isEqualTo(24);
        assertThat(saved.get("heightCells").asInt()).isEqualTo(18);
        assertThat(saved.get("diagonalRule").asString()).isEqualTo("EVERY_FIVE");
        assertThat(saved.get("coverageRule").asString()).isEqualTo("HALF");
        assertThat(saved.get("cellSizePx").asDouble()).isEqualTo(96.5);
        assertThat(saved.get("offsetXPx").asDouble()).isEqualTo(12);
        assertThat(saved.get("offsetYPx").asDouble()).isEqualTo(-4);
        assertThat(saved.get("background").get("id").asString()).isEqualTo(background.toString());
        assertThat(saved.get("background").get("url").asString()).matches("/api/images/[0-9a-f]{64}");
        save("ambush on the road");

        JsonNode library = expect(HttpStatus.OK, exchange(HttpMethod.GET, libraryPath(), null, dm.accessToken()));
        assertThat(library).hasSize(2);
        assertThat(library.get(0).get("name").asString()).isEqualTo("ambush on the road");
        assertThat(library.get(1).get("name").asString()).isEqualTo("The Sunken Crypt");

        String id = saved.get("id").asString();
        JsonNode renamed = expect(HttpStatus.OK, exchange(HttpMethod.PATCH, libraryPath() + "/" + id,
                Map.of("name", "The Drowned Crypt"), dm.accessToken()));
        assertThat(renamed.get("name").asString()).isEqualTo("The Drowned Crypt");
        assertThat(renamed.get("gridType").asString()).isEqualTo("HEX_FLAT");
        // A change of case alone is the same map's own name
        expect(HttpStatus.OK, exchange(HttpMethod.PATCH, libraryPath() + "/" + id,
                Map.of("name", "the drowned crypt"), dm.accessToken()));

        assertThat(exchange(HttpMethod.DELETE, libraryPath() + "/" + id, null, dm.accessToken()).getStatusCode())
                .isEqualTo(HttpStatus.NO_CONTENT);
        JsonNode after = expect(HttpStatus.OK, exchange(HttpMethod.GET, libraryPath(), null, dm.accessToken()));
        assertThat(after).hasSize(1);
        assertThat(exchange(HttpMethod.DELETE, libraryPath() + "/" + id, null, dm.accessToken()).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    @DisplayName("Names are unique in the campaign whatever their case, on save and rename (409); another campaign "
            + "may use the same name")
    void namesAreUniquePerCampaign() {
        save("Goblin Cave");
        JsonNode second = save("Dragon Lair");

        assertThat(json(exchange(HttpMethod.POST, libraryPath(), request("goblin cave",
                Map.of("gridType", "SQUARE", "widthCells", 10, "heightCells", 8)), dm.accessToken()))
                .get("error").asString()).isEqualTo("The map library already has a map called goblin cave");
        assertThat(exchange(HttpMethod.PATCH, libraryPath() + "/" + second.get("id").asString(),
                Map.of("name", "GOBLIN CAVE"), dm.accessToken()).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        UUID otherCampaign = UUID.fromString(createCampaign(dm.accessToken()).get("id").asString());
        expect(HttpStatus.CREATED, exchange(HttpMethod.POST, "/api/campaigns/" + otherCampaign + "/map-library",
                request("Goblin Cave", Map.of("gridType", "SQUARE", "widthCells", 10, "heightCells", 8)),
                dm.accessToken()));
    }

    @Test
    @DisplayName("A blank or over-80-character name, settings out of range and an unknown background are 400s")
    void refusesBadRequests() {
        Map<String, Object> settings = Map.of("gridType", "SQUARE", "widthCells", 10, "heightCells", 8);

        assertThat(exchange(HttpMethod.POST, libraryPath(), request("   ", settings), dm.accessToken())
                .getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(exchange(HttpMethod.POST, libraryPath(), request("x".repeat(81), settings), dm.accessToken())
                .getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(exchange(HttpMethod.POST, libraryPath(), request("Too wide", Map.of("gridType", "SQUARE",
                "widthCells", 201, "heightCells", 8)), dm.accessToken()).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(exchange(HttpMethod.POST, libraryPath(), Map.of("name", "No settings"), dm.accessToken())
                .getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(json(exchange(HttpMethod.POST, libraryPath(), request("Lost", hexSettings(UUID.randomUUID())),
                dm.accessToken())).get("error").asString()).isEqualTo("The background image was not found");
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM saved_maps", Integer.class)).isZero();
    }

    @Test
    @DisplayName("A campaign keeps at most 100 saved maps: the 101st is a 409 until one is deleted")
    void keepsAtMostAHundred() {
        for (int i = 1; i < 100; i++) {
            jdbcTemplate.update("""
                    INSERT INTO saved_maps (campaign_id, name, grid_type, width_cells, height_cells, diagonal_rule,
                        coverage_rule, cell_size_px)
                    VALUES (?, ?, 'SQUARE', 10, 8, 'EVERY_FIVE', 'CENTRE', 70)""", campaignId, "Map " + i);
        }
        JsonNode hundredth = save("Map 100");

        assertThat(json(exchange(HttpMethod.POST, libraryPath(), request("Map 101",
                Map.of("gridType", "SQUARE", "widthCells", 10, "heightCells", 8)), dm.accessToken()))
                .get("error").asString()).startsWith("The map library holds at most 100 maps");

        assertThat(exchange(HttpMethod.DELETE, libraryPath() + "/" + hundredth.get("id").asString(),
                null, dm.accessToken()).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        save("Map 101");
    }

    @Test
    @DisplayName("Only the campaign's DM reads or changes its library: a player and a stranger get 403, an unknown "
            + "campaign 404, and another campaign's saved map is a 404 here")
    void onlyTheDm() {
        String id = save("Goblin Cave").get("id").asString();
        RegisteredUser stranger = register("stranger");

        for (RegisteredUser user : new RegisteredUser[]{player, stranger}) {
            assertThat(exchange(HttpMethod.GET, libraryPath(), null, user.accessToken()).getStatusCode())
                    .isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(exchange(HttpMethod.POST, libraryPath(), request("Mine",
                    Map.of("gridType", "SQUARE", "widthCells", 10, "heightCells", 8)), user.accessToken())
                    .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(exchange(HttpMethod.PATCH, libraryPath() + "/" + id, Map.of("name", "Mine"),
                    user.accessToken()).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(exchange(HttpMethod.DELETE, libraryPath() + "/" + id, null, user.accessToken())
                    .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        }
        assertThat(exchange(HttpMethod.GET, "/api/campaigns/" + UUID.randomUUID() + "/map-library", null,
                dm.accessToken()).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        UUID otherCampaign = UUID.fromString(createCampaign(dm.accessToken()).get("id").asString());
        assertThat(exchange(HttpMethod.DELETE, "/api/campaigns/" + otherCampaign + "/map-library/" + id, null,
                dm.accessToken()).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(exchange(HttpMethod.PATCH, "/api/campaigns/" + otherCampaign + "/map-library/" + id,
                Map.of("name", "Taken"), dm.accessToken()).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(jdbcTemplate.queryForObject("SELECT name FROM saved_maps", String.class)).isEqualTo("Goblin Cave");
    }

    @Test
    @DisplayName("An encounter's map set up from a saved map is a copy: renaming or deleting the saved map leaves it "
            + "as it was")
    void encounterMapsAreCopies() throws IOException {
        UUID background = uploadBackground();
        JsonNode saved = expect(HttpStatus.CREATED, exchange(HttpMethod.POST, libraryPath(),
                request("Crypt", hexSettings(background)), dm.accessToken()));
        UUID encounterId = createEncounter(dm.accessToken(), campaignId);
        Map<String, Object> fromLibrary = new HashMap<>(hexSettings(background));
        expect(HttpStatus.OK, exchange(HttpMethod.PUT, "/api/encounters/" + encounterId + "/map", fromLibrary,
                dm.accessToken()));

        expect(HttpStatus.OK, exchange(HttpMethod.PATCH, libraryPath() + "/" + saved.get("id").asString(),
                Map.of("name", "Old Crypt"), dm.accessToken()));
        assertThat(exchange(HttpMethod.DELETE, libraryPath() + "/" + saved.get("id").asString(),
                null, dm.accessToken()).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        JsonNode map = expect(HttpStatus.OK, exchange(HttpMethod.GET, "/api/encounters/" + encounterId + "/map", null,
                dm.accessToken()));
        assertThat(map.get("gridType").asString()).isEqualTo("HEX_FLAT");
        assertThat(map.get("cellSizePx").asDouble()).isEqualTo(96.5);
        assertThat(map.get("background").get("id").asString()).isEqualTo(background.toString());
    }
}
