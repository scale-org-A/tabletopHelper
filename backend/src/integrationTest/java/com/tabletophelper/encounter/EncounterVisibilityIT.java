package com.tabletophelper.encounter;

import tools.jackson.databind.JsonNode;
import com.tabletophelper.IntegrationTest;
import com.tabletophelper.monster.Monster;
import com.tabletophelper.monster.MonsterRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A player sees only the encounters they take part in (D245). A campaign with a DM and two players: Aria's character
 * is in "Aria's fight" and Bram has no character in any encounter. "The DM's ambush" has only a goblin in it. Both
 * encounters are started, so each has a session code.
 */
class EncounterVisibilityIT extends IntegrationTest {

    @Autowired
    private MonsterRepository monsterRepository;

    private RegisteredUser dm;
    private RegisteredUser aria;
    private RegisteredUser bram;
    private UUID campaignId;
    private UUID ariasFight;
    private UUID ambush;
    private String ariasFightCode;
    private String ambushCode;

    @BeforeEach
    void setUpCampaign() {
        dm = register("dungeonmaster");
        aria = register("aria");
        bram = register("bram");
        JsonNode campaign = createCampaign(dm.accessToken());
        campaignId = UUID.fromString(campaign.get("id").asString());
        for (RegisteredUser player : List.of(aria, bram)) {
            expect(HttpStatus.OK, exchange(HttpMethod.POST, "/api/campaigns/join",
                    Map.of("inviteCode", campaign.get("inviteCode").asString()), player.accessToken()));
        }

        ariasFight = encounter("Aria's fight");
        UUID character = createCharacter(aria.accessToken(), insertRace("Human"), insertClass("Fighter", 10));
        addParticipant(dm.accessToken(), ariasFight, Map.of("participantType", "PLAYER", "characterId", character));
        addGoblin(ariasFight);
        ariasFightCode = startEncounter(dm.accessToken(), ariasFight).get("sessionCode").asString();

        ambush = encounter("The DM's ambush");
        addGoblin(ambush);
        ambushCode = startEncounter(dm.accessToken(), ambush).get("sessionCode").asString();
    }

    @Test
    @DisplayName("A player's encounter list holds only the encounters they take part in; the DM's holds every one")
    void listHoldsOnlyTheirEncounters() {
        assertThat(listedIds(aria)).containsExactly(ariasFight.toString());
        assertThat(listedIds(bram)).isEmpty();
        assertThat(listedIds(dm)).containsExactlyInAnyOrder(ariasFight.toString(), ambush.toString());
    }

    @Test
    @DisplayName("Reading an encounter is a 404 for a member who isn't in it, as for an unknown one; its player and DM "
            + "read it")
    void readingNeedsParticipation() {
        ResponseEntity<String> ariaReadsAmbush = get("/api/encounters/" + ambush, aria);
        ResponseEntity<String> bramReadsAriasFight = get("/api/encounters/" + ariasFight, bram);

        assertThat(ariaReadsAmbush.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(json(ariaReadsAmbush).get("error").asString()).isEqualTo("Encounter not found");
        assertThat(bramReadsAriasFight.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(expect(HttpStatus.OK, get("/api/encounters/" + ariasFight, aria)).get("id").asString())
                .isEqualTo(ariasFight.toString());
        assertThat(expect(HttpStatus.OK, get("/api/encounters/" + ambush, dm)).get("id").asString())
                .isEqualTo(ambush.toString());
    }

    @Test
    @DisplayName("Joining by session code tells a member who isn't in the encounter that none of their characters is")
    void sessionCodeNeedsParticipation() {
        ResponseEntity<String> ariaJoinsAmbush = get("/api/encounters/join/" + ambushCode, aria);

        assertThat(ariaJoinsAmbush.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(json(ariaJoinsAmbush).get("error").asString())
                .isEqualTo("None of your characters is in this encounter");
        assertThat(expect(HttpStatus.OK, get("/api/encounters/join/" + ariasFightCode, aria)).get("id").asString())
                .isEqualTo(ariasFight.toString());
        assertThat(expect(HttpStatus.OK, get("/api/encounters/join/" + ambushCode, dm)).get("id").asString())
                .isEqualTo(ambush.toString());
    }

    @Test
    @DisplayName("The combat log is a 404 for a member who isn't in the encounter; its player and DM read it")
    void combatLogNeedsParticipation() {
        ResponseEntity<String> ariaReadsAmbushLog = get("/api/encounters/" + ambush + "/combat/log", aria);

        assertThat(ariaReadsAmbushLog.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(json(ariaReadsAmbushLog).get("error").asString()).isEqualTo("Encounter not found");
        expect(HttpStatus.OK, get("/api/encounters/" + ariasFight + "/combat/log", aria));
        expect(HttpStatus.OK, get("/api/encounters/" + ambush + "/combat/log", dm));
    }

    @Test
    @DisplayName("A player whose character the DM removes no longer sees the encounter")
    void removedCharacterTakesTheEncounterAway() {
        String ariaParticipant = null;
        for (JsonNode participant : expect(HttpStatus.OK, get("/api/encounters/" + ariasFight, dm)).get("participants")) {
            if ("PLAYER".equals(participant.get("participantType").asString())) {
                ariaParticipant = participant.get("id").asString();
            }
        }

        expect(HttpStatus.OK, exchange(HttpMethod.DELETE,
                "/api/encounters/" + ariasFight + "/participants/" + ariaParticipant, null, dm.accessToken()));

        assertThat(get("/api/encounters/" + ariasFight, aria).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(listedIds(aria)).isEmpty();
    }

    // ── Helpers ──────────────────────────────────────────────────

    private UUID encounter(String name) {
        JsonNode encounter = expect(HttpStatus.CREATED, exchange(HttpMethod.POST, "/api/encounters",
                Map.of("campaignId", campaignId, "name", name), dm.accessToken()));
        return UUID.fromString(encounter.get("id").asString());
    }

    // One goblin stat block, as monsters are unique by name and source
    private void addGoblin(UUID encounterId) {
        Monster goblin = monsterRepository.findAll().stream().findFirst()
                .orElseGet(() -> monsterRepository.save(Monster.builder()
                        .name("Goblin").type("Humanoid").challengeRating("1/4").source("MM")
                        .hitPoints(7).armourClass(15).dexterity(14)
                        .build()));
        addParticipant(dm.accessToken(), encounterId,
                Map.of("participantType", "MONSTER", "monsterId", goblin.getId(), "displayName", "Goblin"));
    }

    private ResponseEntity<String> get(String path, RegisteredUser user) {
        return exchange(HttpMethod.GET, path, null, user.accessToken());
    }

    private List<String> listedIds(RegisteredUser user) {
        List<String> ids = new ArrayList<>();
        expect(HttpStatus.OK, get("/api/encounters/campaign/" + campaignId, user))
                .forEach(encounter -> ids.add(encounter.get("id").asString()));
        return ids;
    }
}
