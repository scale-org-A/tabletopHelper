package com.tabletophelper.encounter.map;

import com.tabletophelper.IntegrationTest;
import com.tabletophelper.monster.Monster;
import com.tabletophelper.monster.MonsterRepository;
import com.tabletophelper.reference.Item;
import com.tabletophelper.reference.ItemRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The server's range checks on a Battle Map, through the real endpoints (D246). Aria, a player's fighter with a
 * longsword and a longbow, goes first against an ogre; the map is square, 5 ft a square.
 */
class MapRangeIT extends IntegrationTest {

    @Autowired private ItemRepository itemRepository;
    @Autowired private MonsterRepository monsterRepository;

    private RegisteredUser dm;
    private RegisteredUser player;
    private UUID encounterId;
    private String ariaId;
    private String ogreId;

    @BeforeEach
    void setUpTable() {
        dm = register("dungeonmaster");
        player = register("aria");
        JsonNode campaign = createCampaign(dm.accessToken());
        UUID campaignId = UUID.fromString(campaign.get("id").asString());
        expect(HttpStatus.OK, exchange(HttpMethod.POST, "/api/campaigns/join",
                Map.of("inviteCode", campaign.get("inviteCode").asString()), player.accessToken()));
        Map<String, Object> aria = new HashMap<>(Map.of("name", "Aria", "raceId", insertRace("Human"),
                "classId", insertClass("Fighter", 10), "strength", 16, "dexterity", 14, "constitution", 12,
                "intelligence", 10, "wisdom", 10, "charisma", 10));
        aria.put("weaponProficiencies", List.of("simple", "martial"));
        aria.put("campaignId", campaignId);
        UUID character = UUID.fromString(expect(HttpStatus.CREATED, exchange(HttpMethod.POST, "/api/characters",
                aria, player.accessToken())).get("id").asString());
        itemRepository.saveAll(List.of(
                Item.builder().name("Longsword").type("Melee Weapon").subtype("martial").damageDice("1d8")
                        .damageType("slashing").properties("{\"tags\": [\"V\"], \"versatile_damage\": \"1d10\"}")
                        .source("PHB").build(),
                Item.builder().name("Longbow").type("Ranged Weapon").subtype("martial").damageDice("1d8")
                        .damageType("piercing").properties("{\"tags\": [\"A\", \"H\", \"2H\"], \"range\": \"150/600\"}")
                        .source("PHB").build()));
        expect(HttpStatus.OK, exchange(HttpMethod.PUT, "/api/characters/" + character + "/inventory", Map.of(
                "equipment", List.of(Map.of("name", "Longsword", "quantity", 1),
                        Map.of("name", "Longbow", "quantity", 1)),
                "currency", Map.of("cp", 0, "sp", 0, "ep", 0, "gp", 0, "pp", 0)), player.accessToken()));

        encounterId = createEncounter(dm.accessToken(), campaignId);
        ariaId = idOf(addParticipant(dm.accessToken(), encounterId,
                Map.of("participantType", "PLAYER", "characterId", character, "displayName", "Aria")), "Aria");
        Monster ogre = monsterRepository.save(Monster.builder().name("Ogre").type("Giant").size("Large")
                .challengeRating("2").source("MM").hitPoints(59).armourClass(11).dexterity(8).build());
        ogreId = idOf(addParticipant(dm.accessToken(), encounterId,
                Map.of("participantType", "MONSTER", "monsterId", ogre.getId(), "displayName", "Ogre")), "Ogre");
        expect(HttpStatus.OK, exchange(HttpMethod.POST, "/api/encounters/" + encounterId + "/initiatives",
                Map.of("initiatives", List.of(
                        Map.of("participantId", ariaId, "initiative", 20),
                        Map.of("participantId", ogreId, "initiative", 5))),
                dm.accessToken()));
        expect(HttpStatus.OK, exchange(HttpMethod.POST, "/api/encounters/" + encounterId + "/start", null,
                dm.accessToken()));
        expect(HttpStatus.OK, exchange(HttpMethod.PUT, "/api/encounters/" + encounterId + "/map",
                Map.of("gridType", "SQUARE", "widthCells", 40, "heightCells", 10), dm.accessToken()));
    }

    @Test
    @DisplayName("A player's attack beyond reach is a 409 that spends nothing; the DM's isn't refused")
    void reach() {
        place(ariaId, 0, 0);
        place(ogreId, 3, 0);

        ResponseEntity<String> refused = attack(Map.of("targetId", ogreId, "weapon", "Longsword"), player);

        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(refused.getBody()).contains("Ogre is 15 ft from Aria, beyond the Longsword's reach of 5 ft");
        assertThat(descriptions(dmLog())).noneMatch(line -> line.contains("Aria uses"));
        // The ogre, Large, is 5 ft away when its nearest square is next to Aria's
        place(ogreId, 1, 0);
        dice.script(10, 4);
        expect(HttpStatus.OK, attack(Map.of("targetId", ogreId, "weapon", "Longsword"), player));
        nextRound();
        place(ogreId, 3, 0);
        dice.script(1);
        expect(HttpStatus.OK, attack(Map.of("targetId", ogreId, "weapon", "Longsword", "within5Ft", true), dm));
    }

    @Test
    @DisplayName("Past the longbow's normal range the attack has disadvantage, beyond its long range a player's is "
            + "refused, and a token off the map isn't measured")
    void longRange() {
        place(ariaId, 0, 0);
        place(ogreId, 35, 0);

        dice.script(15, 3);
        expect(HttpStatus.OK, attack(Map.of("targetId", ogreId, "weapon", "Longbow"), player));

        assertThat(descriptions(dmLog())).anyMatch(line -> line.contains("disadvantage: long range"));
        assertThat(exchange(HttpMethod.DELETE, "/api/encounters/" + encounterId + "/map/tokens/" + ogreId, null,
                dm.accessToken()).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        nextRound();
        dice.script(15);
        expect(HttpStatus.OK, attack(Map.of("targetId", ogreId, "weapon", "Longbow"), player));
        assertThat(descriptions(dmLog()).getLast()).doesNotContain("disadvantage");
        // Back on a wider map, 605 ft away, past the longbow's 600
        nextRound();
        expect(HttpStatus.OK, exchange(HttpMethod.PUT, "/api/encounters/" + encounterId + "/map",
                Map.of("gridType", "SQUARE", "widthCells", 130, "heightCells", 10), dm.accessToken()));
        place(ogreId, 121, 0);
        ResponseEntity<String> refused = attack(Map.of("targetId", ogreId, "weapon", "Longbow"), player);
        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(refused.getBody()).contains("Ogre is 605 ft from Aria, beyond the Longbow's long range of 600 ft");
    }

    @Test
    @DisplayName("The encounter's participants carry their side and creature type")
    void sideAndType() {
        JsonNode view = expect(HttpStatus.OK, exchange(HttpMethod.GET, "/api/encounters/" + encounterId, null,
                player.accessToken()));

        assertThat(participant(view, ariaId).get("allegiance").asString()).isEqualTo("party");
        assertThat(participant(view, ogreId).get("allegiance").asString()).isEqualTo("monsters");
        assertThat(participant(view, ogreId).get("creatureType").asString()).isEqualTo("giant");
    }

    // ── Helpers ──────────────────────────────────────────────────

    private void place(String participantId, int x, int y) {
        expect(HttpStatus.OK, exchange(HttpMethod.PUT, "/api/encounters/" + encounterId + "/map/tokens/"
                + participantId, Map.of("x", x, "y", y), dm.accessToken()));
    }

    // Past the ogre's turn to Aria's next, for an action to attack with again (D174)
    private void nextRound() {
        for (int i = 0; i < 2; i++) {
            expect(HttpStatus.OK, exchange(HttpMethod.POST, "/api/encounters/" + encounterId + "/combat/turn/next",
                    null, dm.accessToken()));
        }
    }

    private ResponseEntity<String> attack(Map<String, Object> request, RegisteredUser user) {
        return exchange(HttpMethod.POST, "/api/encounters/" + encounterId + "/combat/attack?actorId=" + ariaId,
                new HashMap<>(request), user.accessToken());
    }

    private JsonNode dmLog() {
        return expect(HttpStatus.OK, exchange(HttpMethod.GET, "/api/encounters/" + encounterId + "/combat/log", null,
                dm.accessToken()));
    }

    private static String idOf(JsonNode encounter, String displayName) {
        for (JsonNode participant : encounter.get("participants")) {
            if (participant.get("displayName").asString().equals(displayName)) {
                return participant.get("id").asString();
            }
        }
        throw new AssertionError(displayName + " is not in the encounter");
    }

    private static JsonNode participant(JsonNode encounter, String participantId) {
        for (JsonNode participant : encounter.get("participants")) {
            if (participant.get("id").asString().equals(participantId)) {
                return participant;
            }
        }
        throw new AssertionError("Participant " + participantId + " is not in the encounter");
    }

    private static List<String> descriptions(JsonNode log) {
        List<String> descriptions = new ArrayList<>();
        log.forEach(entry -> descriptions.add(entry.get("description").asString()));
        return descriptions;
    }
}
