package com.tabletophelper.encounter.map;

import com.tabletophelper.IntegrationTest;
import com.tabletophelper.image.internal.UnusedImageCleanup;
import com.tabletophelper.monster.Monster;
import com.tabletophelper.monster.MonsterRepository;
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
import java.util.Base64;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Monster images (D246, V45): the DM's picture for a bestiary monster in one campaign, which every token of that
 * monster in the campaign's encounters shows, to players too for the tokens they see. Only the campaign's DM sets, replaces,
 * removes or lists them; they are token images, checked, stored and counted as a character's are.
 */
class MonsterImageIT extends IntegrationTest {

    // Modernizr's 1×1 lossless WebP probe: a real WebP, square and within 256 px
    private static final byte[] WEBP = Base64.getDecoder().decode("UklGRhoAAABXRUJQVlA4TA0AAAAvAAAAEAcQERGIiP4HAA==");

    @Autowired
    private MonsterRepository monsterRepository;

    @Autowired
    private UnusedImageCleanup cleanup;

    private RegisteredUser dm;
    private RegisteredUser player;
    private UUID campaignId;
    private UUID encounterId;
    private Monster goblin;
    private Monster ghoul;

    @BeforeEach
    void setUp() {
        dm = register("dungeonmaster");
        player = register("aria");
        JsonNode campaign = createCampaign(dm.accessToken());
        campaignId = UUID.fromString(campaign.get("id").asString());
        expect(HttpStatus.OK, exchange(HttpMethod.POST, "/api/campaigns/join",
                Map.of("inviteCode", campaign.get("inviteCode").asString()), player.accessToken()));
        UUID characterId = createCharacter(player.accessToken(), insertRace("Human"), insertClass("Fighter", 10));
        encounterId = createEncounter(dm.accessToken(), campaignId);
        addParticipant(dm.accessToken(), encounterId,
                Map.of("participantType", "PLAYER", "characterId", characterId, "displayName", "Aria"));
        goblin = monster("Goblin", "humanoid");
        ghoul = monster("Ghoul", "undead");
    }

    private Monster monster(String name, String type) {
        return monsterRepository.save(Monster.builder().name(name).type(type).challengeRating("1").source("MM")
                .size("Medium").hitPoints(10).armourClass(12).dexterity(12).build());
    }

    private String addMonster(Monster monster, String displayName) {
        JsonNode state = addParticipant(dm.accessToken(), encounterId, Map.of("participantType", "MONSTER",
                "monsterId", monster.getId(), "displayName", displayName));
        for (JsonNode participant : state.get("participants")) {
            if (participant.get("displayName").asString().equals(displayName)) {
                return participant.get("id").asString();
            }
        }
        throw new AssertionError(displayName + " is not in the encounter");
    }

    private ResponseEntity<String> setImage(UUID campaign, UUID monsterId, byte[] bytes, String accessToken) {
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
        return restTemplate.exchange(path(campaign, monsterId), HttpMethod.PUT, new HttpEntity<>(body, headers),
                String.class);
    }

    private static String path(UUID campaign, UUID monsterId) {
        return "/api/campaigns/" + campaign + "/monster-images/" + monsterId;
    }

    private ResponseEntity<String> list(String accessToken) {
        return exchange(HttpMethod.GET, "/api/encounters/" + encounterId + "/map/monster-images", null, accessToken);
    }

    private static byte[] png(int side) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(side, side, BufferedImage.TYPE_INT_ARGB), "png", out);
        return out.toByteArray();
    }

    private static JsonNode tokenOf(JsonNode map, String participantId) {
        for (JsonNode token : map.get("tokens")) {
            if (token.get("participantId").asString().equals(participantId)) {
                return token;
            }
        }
        throw new AssertionError("No token for " + participantId);
    }

    private JsonNode map(RegisteredUser user) {
        return expect(HttpStatus.OK, exchange(HttpMethod.GET, "/api/encounters/" + encounterId + "/map", null,
                user.accessToken()));
    }

    private void place(String participantId, int x) {
        expect(HttpStatus.OK, exchange(HttpMethod.PUT, "/api/encounters/" + encounterId + "/map/tokens/"
                + participantId, Map.of("x", x, "y", 1), dm.accessToken()));
    }

    @Test
    @DisplayName("The DM sets a monster's picture: every token of that monster shows it, to the DM and to players, a "
            + "hidden one's to nobody but the DM, and another monster keeps its icon; removing it brings the icon back")
    void everyTokenOfTheMonsterShowsIt() {
        String goblin1 = addMonster(goblin, "Goblin 1");
        String goblin2 = addMonster(goblin, "Goblin 2");
        String ghoul1 = addMonster(ghoul, "Ghoul");
        expect(HttpStatus.OK, exchange(HttpMethod.PATCH, "/api/encounters/" + encounterId + "/participants/" + goblin2
                + "/visibility", Map.of("visible", false), dm.accessToken()));
        expect(HttpStatus.OK, exchange(HttpMethod.PUT, "/api/encounters/" + encounterId + "/map",
                Map.of("gridType", "SQUARE", "widthCells", 10, "heightCells", 8), dm.accessToken()));
        place(goblin1, 1);
        place(goblin2, 3);
        place(ghoul1, 5);

        JsonNode set = expect(HttpStatus.OK, setImage(campaignId, goblin.getId(), WEBP, dm.accessToken()));

        String url = set.get("imageUrl").asString();
        assertThat(url).matches("/api/images/[0-9a-f]{64}");
        assertThat(set.get("monsterId").asString()).isEqualTo(goblin.getId().toString());
        assertThat(set.get("monsterName").asString()).isEqualTo("Goblin");
        assertThat(set.get("creatureType").asString()).isEqualTo("HUMANOID");
        JsonNode dmMap = map(dm);
        assertThat(tokenOf(dmMap, goblin1).get("imageUrl").asString()).isEqualTo(url);
        assertThat(tokenOf(dmMap, goblin2).get("imageUrl").asString()).isEqualTo(url);
        assertThat(tokenOf(dmMap, goblin1).get("creatureType").asString()).isEqualTo("HUMANOID");
        assertThat(tokenOf(dmMap, ghoul1).hasNonNull("imageUrl")).isFalse();
        JsonNode playerMap = map(player);
        assertThat(tokenOf(playerMap, goblin1).get("imageUrl").asString()).isEqualTo(url);
        assertThat(playerMap.toString()).doesNotContain(goblin2);
        assertThat(jdbcTemplate.queryForObject("SELECT uploaded_by FROM image_assets", UUID.class)).isEqualTo(dm.id());

        assertThat(exchange(HttpMethod.DELETE, path(campaignId, goblin.getId()), null,
                dm.accessToken()).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        assertThat(tokenOf(map(dm), goblin1).hasNonNull("imageUrl")).isFalse();
        assertThat(tokenOf(map(player), goblin1).hasNonNull("imageUrl")).isFalse();
        // Removing a picture there isn't is no error
        assertThat(exchange(HttpMethod.DELETE, path(campaignId, goblin.getId()), null,
                dm.accessToken()).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
    }

    @Test
    @DisplayName("A picture belongs to its campaign: the same monster in another campaign's encounter keeps its icon")
    void picturesBelongToTheirCampaign() {
        String goblin1 = addMonster(goblin, "Goblin");
        UUID otherCampaign = UUID.fromString(createCampaign(dm.accessToken()).get("id").asString());
        UUID otherEncounter = createEncounter(dm.accessToken(), otherCampaign);
        JsonNode state = addParticipant(dm.accessToken(), otherEncounter, Map.of("participantType", "MONSTER",
                "monsterId", goblin.getId(), "displayName", "Goblin"));
        String otherGoblin = state.get("participants").get(0).get("id").asString();
        for (UUID encounter : new UUID[]{encounterId, otherEncounter}) {
            expect(HttpStatus.OK, exchange(HttpMethod.PUT, "/api/encounters/" + encounter + "/map",
                    Map.of("gridType", "SQUARE", "widthCells", 10, "heightCells", 8), dm.accessToken()));
        }
        place(goblin1, 1);
        expect(HttpStatus.OK, exchange(HttpMethod.PUT, "/api/encounters/" + otherEncounter + "/map/tokens/"
                + otherGoblin, Map.of("x", 1, "y", 1), dm.accessToken()));

        expect(HttpStatus.OK, setImage(campaignId, goblin.getId(), WEBP, dm.accessToken()));

        assertThat(tokenOf(map(dm), goblin1).hasNonNull("imageUrl")).isTrue();
        JsonNode other = expect(HttpStatus.OK, exchange(HttpMethod.GET, "/api/encounters/" + otherEncounter + "/map",
                null, dm.accessToken()));
        assertThat(tokenOf(other, otherGoblin).hasNonNull("imageUrl")).isFalse();
    }

    @Test
    @DisplayName("The encounter's monsters are listed once each, by name, with their pictures; the list is the DM's")
    void listsTheEncountersMonsters() {
        addMonster(goblin, "Goblin 1");
        addMonster(goblin, "Goblin 2");
        addMonster(ghoul, "Ghoul");
        expect(HttpStatus.OK, setImage(campaignId, goblin.getId(), WEBP, dm.accessToken()));

        JsonNode listed = expect(HttpStatus.OK, list(dm.accessToken()));

        assertThat(listed).hasSize(2);
        assertThat(listed.get(0).get("monsterName").asString()).isEqualTo("Ghoul");
        assertThat(listed.get(0).hasNonNull("imageUrl")).isFalse();
        assertThat(listed.get(0).get("creatureType").asString()).isEqualTo("UNDEAD");
        assertThat(listed.get(0).get("source").asString()).isEqualTo("MM");
        assertThat(listed.get(1).get("monsterName").asString()).isEqualTo("Goblin");
        assertThat(listed.get(1).get("imageUrl").asString()).matches("/api/images/[0-9a-f]{64}");
        assertThat(list(player.accessToken()).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(list(register("stranger").accessToken()).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(exchange(HttpMethod.GET, "/api/encounters/" + UUID.randomUUID() + "/map/monster-images", null,
                dm.accessToken()).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    @DisplayName("Only the campaign's DM sets or removes a picture: a player and a stranger get 403; an unknown "
            + "campaign or monster is a 404; nothing is stored")
    void onlyTheDm() {
        RegisteredUser stranger = register("stranger");

        assertThat(setImage(campaignId, goblin.getId(), WEBP, player.accessToken()).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(setImage(campaignId, goblin.getId(), WEBP, stranger.accessToken()).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(exchange(HttpMethod.DELETE, path(campaignId, goblin.getId()), null, player.accessToken())
                .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(setImage(UUID.randomUUID(), goblin.getId(), WEBP, dm.accessToken()).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(setImage(campaignId, UUID.randomUUID(), WEBP, dm.accessToken()).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(exchange(HttpMethod.DELETE, path(campaignId, UUID.randomUUID()), null, dm.accessToken())
                .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM image_assets", Integer.class)).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM monster_images", Integer.class)).isZero();
    }

    @Test
    @DisplayName("A picture is checked as a token image is: one that isn't square, or is over 256 px, is a 400 and "
            + "nothing is stored; a PNG replaces a WebP, and the same picture for two monsters is stored once")
    void checkedAsATokenImage() throws IOException {
        BufferedImage wide = new BufferedImage(64, 32, BufferedImage.TYPE_INT_ARGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(wide, "png", out);

        assertThat(json(setImage(campaignId, goblin.getId(), out.toByteArray(), dm.accessToken())).get("error")
                .asString()).isEqualTo("A token image must be square");
        assertThat(setImage(campaignId, goblin.getId(), png(512), dm.accessToken()).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM monster_images", Integer.class)).isZero();

        String webp = expect(HttpStatus.OK, setImage(campaignId, goblin.getId(), WEBP, dm.accessToken()))
                .get("imageUrl").asString();
        String png = expect(HttpStatus.OK, setImage(campaignId, goblin.getId(), png(64), dm.accessToken()))
                .get("imageUrl").asString();
        assertThat(png).isNotEqualTo(webp);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM monster_images", Integer.class)).isOne();
        assertThat(expect(HttpStatus.OK, setImage(campaignId, ghoul.getId(), png(64), dm.accessToken()))
                .get("imageUrl").asString()).isEqualTo(png);
        assertThat(jdbcTemplate.queryForObject("SELECT count(DISTINCT image_id) FROM monster_images", Integer.class))
                .isOne();
    }

    @Test
    @DisplayName("The cleanup keeps a monster's picture however old, and deletes a replaced one, and the last once "
            + "it is removed (D246)")
    void cleanupKeepsMonsterImagesInUse() throws IOException {
        expect(HttpStatus.OK, setImage(campaignId, goblin.getId(), WEBP, dm.accessToken()));
        expect(HttpStatus.OK, setImage(campaignId, goblin.getId(), png(64), dm.accessToken()));
        UUID inUse = jdbcTemplate.queryForObject("SELECT image_id FROM monster_images", UUID.class);
        jdbcTemplate.update("UPDATE image_assets SET created_at = now() - interval '25 hours'");

        assertThat(cleanup.run()).isOne();
        assertThat(jdbcTemplate.queryForList("SELECT id FROM image_assets", UUID.class)).containsExactly(inUse);

        assertThat(exchange(HttpMethod.DELETE, path(campaignId, goblin.getId()), null,
                dm.accessToken()).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(cleanup.run()).isOne();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM image_assets", Integer.class)).isZero();
    }
}
