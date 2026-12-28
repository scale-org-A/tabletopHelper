package com.tabletophelper.campaign;

import com.tabletophelper.IntegrationTest;
import com.tabletophelper.monster.Monster;
import com.tabletophelper.monster.MonsterRepository;
import com.tabletophelper.reference.Spell;
import com.tabletophelper.reference.SpellRepository;
import com.tabletophelper.reference.SpellTemplate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Leaving, removing, closing and deleting a campaign through the full stack (D245, V42). A table of a DM and one
 * player, Aria, whose character is in the campaign.
 */
class CampaignLifecycleIT extends IntegrationTest {

    private static final String SUMMON_TEMPLATE = """
            {"spellLevel": 1, "concentration": false, "durationRounds": 600, "deliveryMethod": "NONE",
             "effects": [{"effectType": "SUMMON"}], "requiresManualResolution": true,
             "manualResolutionReason": "Summons creatures"}""";

    @Autowired private MonsterRepository monsterRepository;
    @Autowired private SpellRepository spellRepository;

    private RegisteredUser dm;
    private RegisteredUser player;
    private UUID campaignId;
    private String inviteCode;
    private UUID characterId;
    private Monster goblin;

    @BeforeEach
    void setUpTable() {
        dm = register("dungeonmaster");
        player = register("aria");
        JsonNode campaign = createCampaign(dm.accessToken());
        campaignId = UUID.fromString(campaign.get("id").asString());
        inviteCode = campaign.get("inviteCode").asString();
        expect(HttpStatus.OK, exchange(HttpMethod.POST, "/api/campaigns/join", Map.of("inviteCode", inviteCode),
                player.accessToken()));
        characterId = createCharacter(player.accessToken(), insertRace("Human"), insertClass("Fighter", 10));
        expect(HttpStatus.OK, exchange(HttpMethod.PUT, "/api/characters/" + characterId + "/campaign",
                Map.of("campaignId", campaignId), player.accessToken()));
        goblin = monsterRepository.save(Monster.builder().name("Goblin").type("humanoid").challengeRating("1/4")
                .source("MM").hitPoints(7).armourClass(15).dexterity(14).build());
    }

    // ── Deleting ─────────────────────────────────────────────────

    @Test
    @DisplayName("Deleting a campaign takes its completed encounter, with participants, log and commands, a prepared "
            + "encounter, the memberships, its monster images and map library; the character is kept, in no campaign")
    void deleteRemovesEverythingButCharacters() {
        UUID completed = encounterWithAriaAndGoblin();
        startEncounter(dm.accessToken(), completed);
        String goblinId = participantId(dm(completed), "Goblin");
        expect(HttpStatus.OK, exchange(HttpMethod.POST, "/api/encounters/" + completed + "/combat/damage",
                Map.of("targetId", goblinId, "amount", 3), dm.accessToken()));
        expect(HttpStatus.OK, exchange(HttpMethod.POST, "/api/encounters/" + completed + "/end",
                Map.of("applyResults", false), dm.accessToken()));
        UUID preparing = encounterWithAriaAndGoblin();
        assertThat(count("combat_logs WHERE encounter_id = ?", completed)).isPositive();
        assertThat(count("combat_commands WHERE encounter_id = ?", completed)).isPositive();
        // The campaign's monster images and map library (D246, V45)
        expect(HttpStatus.CREATED, exchange(HttpMethod.POST, "/api/campaigns/" + campaignId + "/map-library",
                Map.of("name", "Crypt", "settings", Map.of("gridType", "SQUARE", "widthCells", 10, "heightCells", 8)),
                dm.accessToken()));
        UUID picture = jdbcTemplate.queryForObject("""
                INSERT INTO image_assets (sha256, content_type, width, height, byte_size, bytes, uploaded_by)
                VALUES (repeat('a', 64), 'image/png', 1, 1, 1, '\\x01', ?) RETURNING id""", UUID.class, dm.id());
        jdbcTemplate.update("INSERT INTO monster_images (campaign_id, monster_id, image_id) VALUES (?, ?, ?)",
                campaignId, goblin.getId(), picture);

        expect(HttpStatus.FORBIDDEN, exchange(HttpMethod.DELETE, "/api/campaigns/" + campaignId, null,
                player.accessToken()));
        assertThat(count("campaigns WHERE id = ?", campaignId)).isOne();

        var deleted = exchange(HttpMethod.DELETE, "/api/campaigns/" + campaignId, null, dm.accessToken());

        assertThat(deleted.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(count("campaigns WHERE id = ?", campaignId)).isZero();
        assertThat(count("campaign_members WHERE campaign_id = ?", campaignId)).isZero();
        assertThat(count("encounters WHERE campaign_id = ?", campaignId)).isZero();
        assertThat(count("saved_maps WHERE campaign_id = ?", campaignId)).isZero();
        assertThat(count("monster_images WHERE campaign_id = ?", campaignId)).isZero();
        // The picture itself is left for the unused-image cleanup
        assertThat(count("image_assets WHERE id = ?", picture)).isOne();
        for (UUID encounterId : new UUID[] {completed, preparing}) {
            assertThat(count("encounter_participants WHERE encounter_id = ?", encounterId)).isZero();
            assertThat(count("combat_logs WHERE encounter_id = ?", encounterId)).isZero();
            assertThat(count("combat_commands WHERE encounter_id = ?", encounterId)).isZero();
        }
        assertThat(jdbcTemplate.queryForObject("SELECT campaign_id FROM player_characters WHERE id = ?", UUID.class,
                characterId)).isNull();
        JsonNode character = expect(HttpStatus.OK, exchange(HttpMethod.GET, "/api/characters/" + characterId, null,
                player.accessToken()));
        assertThat(character.get("name").asString()).isEqualTo("Aria");
        expect(HttpStatus.NOT_FOUND, exchange(HttpMethod.GET, "/api/campaigns/" + campaignId, null,
                dm.accessToken()));
        assertThat(expect(HttpStatus.OK, exchange(HttpMethod.GET, "/api/campaigns", null, player.accessToken())))
                .isEmpty();
    }

    @Test
    @DisplayName("Deleting is refused with a 409 naming the encounter while it is Active or Paused, and nothing goes")
    void deleteRefusedWhileEncounterUnderWay() {
        UUID encounterId = encounterWithAriaAndGoblin();
        startEncounter(dm.accessToken(), encounterId);

        var whileActive = exchange(HttpMethod.DELETE, "/api/campaigns/" + campaignId, null, dm.accessToken());
        expect(HttpStatus.OK, exchange(HttpMethod.POST, "/api/encounters/" + encounterId + "/pause", null,
                dm.accessToken()));
        var whilePaused = exchange(HttpMethod.DELETE, "/api/campaigns/" + campaignId, null, dm.accessToken());

        assertThat(json(expectConflict(whileActive)).get("error").asString())
                .isEqualTo("This campaign can't be deleted while its encounter Goblin Ambush is under way; end it "
                        + "first");
        expectConflict(whilePaused);
        assertThat(count("campaigns WHERE id = ?", campaignId)).isOne();
        assertThat(count("encounters WHERE id = ?", encounterId)).isOne();
    }

    // ── Leaving and removal ──────────────────────────────────────

    @Test
    @DisplayName("A player leaves: their character leaves the campaign and the prepared encounter with the familiar it "
            + "summoned, a companion they controlled passes to the DM, the monster stays, a completed encounter keeps "
            + "them, and they can no longer read the campaign")
    void leaveTakesCharactersOutOfCampaignAndPreparedEncounters() {
        UUID completed = encounterWithAriaAndGoblin();
        startEncounter(dm.accessToken(), completed);
        expect(HttpStatus.OK, exchange(HttpMethod.POST, "/api/encounters/" + completed + "/end",
                Map.of("applyResults", false), dm.accessToken()));
        UUID preparing = encounterWithAriaAndGoblin();
        String ariaId = participantId(dm(preparing), "Aria");
        spellRepository.save(Spell.builder().name("Find Familiar").level(1).source("PHB").castingTime("1 hour")
                .effectTemplate(SpellTemplate.parse(SUMMON_TEMPLATE)).build());
        Monster owl = monsterRepository.save(Monster.builder().name("Owl").type("beast").challengeRating("0")
                .source("MM").hitPoints(1).armourClass(11).dexterity(13).build());
        dice.script(12, 12);
        addParticipant(dm.accessToken(), preparing, Map.of("participantType", "COMPANION", "displayName", "Owl",
                "monsterId", owl.getId(), "summonerParticipantId", ariaId, "spellName", "Find Familiar",
                "creatureType", "fey"));
        addParticipant(dm.accessToken(), preparing, Map.of("participantType", "COMPANION", "displayName", "Mastiff",
                "monsterId", owl.getId(), "controlledByUserId", player.id()));

        var left = exchange(HttpMethod.POST, "/api/campaigns/" + campaignId + "/leave", null, player.accessToken());

        assertThat(left.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(jdbcTemplate.queryForObject("SELECT campaign_id FROM player_characters WHERE id = ?", UUID.class,
                characterId)).isNull();
        assertThat(count("campaign_members WHERE campaign_id = ? AND user_id = '" + player.id() + "'", campaignId))
                .isZero();
        JsonNode prepared = dm(preparing);
        assertThat(names(prepared)).containsExactlyInAnyOrder("Goblin", "Mastiff");
        assertThat(participant(prepared, "Mastiff").get("controlledByUserId").isNull()).isTrue();
        assertThat(count("encounter_participants WHERE character_id = ? AND encounter_id = '" + completed + "'",
                characterId)).isOne();
        expect(HttpStatus.FORBIDDEN, exchange(HttpMethod.GET, "/api/campaigns/" + campaignId, null,
                player.accessToken()));
        JsonNode campaign = expect(HttpStatus.OK, exchange(HttpMethod.GET, "/api/campaigns/" + campaignId, null,
                dm.accessToken()));
        assertThat(campaign.get("members")).hasSize(1);
    }

    @Test
    @DisplayName("The DM can't leave their own campaign: 409, still its DM")
    void dmCantLeave() {
        var refused = exchange(HttpMethod.POST, "/api/campaigns/" + campaignId + "/leave", null, dm.accessToken());

        assertThat(json(expectConflict(refused)).get("error").asString())
                .isEqualTo("The DM can't leave their own campaign; delete it instead");
        assertThat(count("campaign_members WHERE campaign_id = ?", campaignId)).isEqualTo(2);
    }

    @Test
    @DisplayName("Leaving and removal are refused with a 409 naming the character and encounter while it is under "
            + "way; once it ends, the DM removes the player")
    void refusedWhileCharacterInEncounterUnderWay() {
        UUID encounterId = encounterWithAriaAndGoblin();
        startEncounter(dm.accessToken(), encounterId);

        var leave = exchange(HttpMethod.POST, "/api/campaigns/" + campaignId + "/leave", null, player.accessToken());
        var removal = exchange(HttpMethod.DELETE, "/api/campaigns/" + campaignId + "/members/" + player.id(), null,
                dm.accessToken());

        assertThat(json(expectConflict(leave)).get("error").asString()).isEqualTo("You can't leave while Aria is in "
                + "the encounter Goblin Ambush, which is under way; the DM must end it or remove them from it first");
        assertThat(json(expectConflict(removal)).get("error").asString())
                .startsWith("This player can't be removed while Aria is in the encounter Goblin Ambush");
        assertThat(count("campaign_members WHERE campaign_id = ?", campaignId)).isEqualTo(2);
        assertThat(jdbcTemplate.queryForObject("SELECT campaign_id FROM player_characters WHERE id = ?", UUID.class,
                characterId)).isEqualTo(campaignId);

        expect(HttpStatus.OK, exchange(HttpMethod.POST, "/api/encounters/" + encounterId + "/end",
                Map.of("applyResults", false), dm.accessToken()));
        JsonNode campaign = expect(HttpStatus.OK, exchange(HttpMethod.DELETE, "/api/campaigns/" + campaignId
                + "/members/" + player.id(), null, dm.accessToken()));
        assertThat(campaign.get("members")).hasSize(1);
        assertThat(jdbcTemplate.queryForObject("SELECT campaign_id FROM player_characters WHERE id = ?", UUID.class,
                characterId)).isNull();
    }

    @Test
    @DisplayName("Only the DM removes a player: another player gets 403; the DM can't remove themself (409)")
    void onlyTheDmRemoves() {
        var other = register("bram");
        expect(HttpStatus.OK, exchange(HttpMethod.POST, "/api/campaigns/join", Map.of("inviteCode", inviteCode),
                other.accessToken()));

        expect(HttpStatus.FORBIDDEN, exchange(HttpMethod.DELETE, "/api/campaigns/" + campaignId + "/members/"
                + player.id(), null, other.accessToken()));
        expectConflict(exchange(HttpMethod.DELETE, "/api/campaigns/" + campaignId + "/members/" + dm.id(), null,
                dm.accessToken()));
        expect(HttpStatus.NOT_FOUND, exchange(HttpMethod.DELETE, "/api/campaigns/" + campaignId + "/members/"
                + UUID.randomUUID(), null, dm.accessToken()));

        assertThat(count("campaign_members WHERE campaign_id = ?", campaignId)).isEqualTo(3);
    }

    // ── Closing ──────────────────────────────────────────────────

    @Test
    @DisplayName("A closed campaign refuses joins and new or started encounters with 409s, reads still work, and "
            + "reopening lifts it; only the DM closes it")
    void closeAndReopen() {
        UUID prepared = encounterWithAriaAndGoblin();
        expect(HttpStatus.FORBIDDEN, exchange(HttpMethod.POST, "/api/campaigns/" + campaignId + "/close", null,
                player.accessToken()));

        JsonNode closed = expect(HttpStatus.OK, exchange(HttpMethod.POST, "/api/campaigns/" + campaignId + "/close",
                null, dm.accessToken()));

        assertThat(closed.get("isActive").asBoolean()).isFalse();
        var newcomer = register("bram");
        assertThat(json(expectConflict(exchange(HttpMethod.POST, "/api/campaigns/join",
                Map.of("inviteCode", inviteCode), newcomer.accessToken()))).get("error").asString())
                .isEqualTo("This campaign is closed");
        expectConflict(exchange(HttpMethod.POST, "/api/encounters", Map.of("campaignId", campaignId, "name",
                "Another"), dm.accessToken()));
        expect(HttpStatus.OK, exchange(HttpMethod.POST, "/api/encounters/" + prepared + "/initiatives/roll", null,
                dm.accessToken()));
        expectConflict(exchange(HttpMethod.POST, "/api/encounters/" + prepared + "/start", null, dm.accessToken()));
        JsonNode read = expect(HttpStatus.OK, exchange(HttpMethod.GET, "/api/campaigns/" + campaignId, null,
                player.accessToken()));
        assertThat(read.get("isActive").asBoolean()).isFalse();

        JsonNode reopened = expect(HttpStatus.OK, exchange(HttpMethod.POST, "/api/campaigns/" + campaignId
                + "/reopen", null, dm.accessToken()));

        assertThat(reopened.get("isActive").asBoolean()).isTrue();
        expect(HttpStatus.OK, exchange(HttpMethod.POST, "/api/campaigns/join", Map.of("inviteCode", inviteCode),
                newcomer.accessToken()));
        expect(HttpStatus.OK, exchange(HttpMethod.POST, "/api/encounters/" + prepared + "/start", null,
                dm.accessToken()));
    }

    // ── Helpers ──────────────────────────────────────────────────

    /** A Preparing encounter named Goblin Ambush with Aria and a goblin. */
    private UUID encounterWithAriaAndGoblin() {
        UUID encounterId = createEncounter(dm.accessToken(), campaignId);
        addParticipant(dm.accessToken(), encounterId, Map.of("participantType", "PLAYER", "characterId", characterId,
                "displayName", "Aria"));
        addParticipant(dm.accessToken(), encounterId, Map.of("participantType", "MONSTER", "monsterId",
                goblin.getId(), "displayName", "Goblin"));
        return encounterId;
    }

    private JsonNode dm(UUID encounterId) {
        return expect(HttpStatus.OK, exchange(HttpMethod.GET, "/api/encounters/" + encounterId, null,
                dm.accessToken()));
    }

    private static JsonNode participant(JsonNode encounter, String name) {
        for (JsonNode participant : encounter.get("participants")) {
            if (name.equals(participant.get("displayName").asString())) {
                return participant;
            }
        }
        throw new AssertionError("No participant named " + name + " in " + encounter);
    }

    private static String participantId(JsonNode encounter, String name) {
        return participant(encounter, name).get("id").asString();
    }

    private static java.util.List<String> names(JsonNode encounter) {
        var names = new java.util.ArrayList<String>();
        encounter.get("participants").forEach(p -> names.add(p.get("displayName").asString()));
        return names;
    }

    private int count(String fromWhere, UUID id) {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM " + fromWhere, Integer.class, id);
    }

    private org.springframework.http.ResponseEntity<String> expectConflict(
            org.springframework.http.ResponseEntity<String> response) {
        expect(HttpStatus.CONFLICT, response);
        return response;
    }
}
