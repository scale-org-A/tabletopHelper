package com.tabletophelper.encounter.map;

import com.tabletophelper.IntegrationTest;
import com.tabletophelper.character.state.KnownSpell;
import com.tabletophelper.character.state.SpellSlot;
import com.tabletophelper.encounter.EncounterParticipant;
import com.tabletophelper.encounter.EncounterParticipantRepository;
import com.tabletophelper.monster.Monster;
import com.tabletophelper.monster.MonsterRepository;
import com.tabletophelper.monster.MonsterTemplates;
import com.tabletophelper.reference.Spell;
import com.tabletophelper.reference.SpellRepository;
import com.tabletophelper.reference.SpellTemplate;
import com.tabletophelper.shared.JacksonDefaults;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Lasting areas and the DM's Battle Map prompts through the real endpoints (D246 phase 5). Aria, a player's wizard,
 * goes first with Moonbeam (PHB p.261), then an ogre, then a ghast whose Stench (MM p.148) reaches a creature starting
 * its turn within 5 feet. The map is square, 5 ft a square.
 */
class AreaPromptsIT extends IntegrationTest {

    @Autowired private MonsterRepository monsterRepository;
    @Autowired private SpellRepository spellRepository;
    @Autowired private EncounterParticipantRepository participantRepository;

    private RegisteredUser dm;
    private RegisteredUser player;
    private UUID encounterId;
    private String ariaId;
    private String ogreId;
    private String ghastId;

    @BeforeEach
    void setUpTable() throws IOException {
        dm = register("dungeonmaster");
        player = register("aria");
        JsonNode campaign = createCampaign(dm.accessToken());
        UUID campaignId = UUID.fromString(campaign.get("id").asString());
        expect(HttpStatus.OK, exchange(HttpMethod.POST, "/api/campaigns/join",
                Map.of("inviteCode", campaign.get("inviteCode").asString()), player.accessToken()));
        UUID character = createCharacter(player.accessToken(), insertRace("Human"),
                insertCaster("Wizard", 6, "INT", false));
        spellRepository.save(Spell.builder().name("Moonbeam").level(2).source("PHB").rangeDistance("120 feet")
                .effectTemplate(SpellTemplate.parse(shipped("/data/spell-effects/spell-effect-definitions.json",
                        "spellName", "Moonbeam").toString()))
                .build());

        encounterId = createEncounter(dm.accessToken(), campaignId);
        ariaId = idOf(addParticipant(dm.accessToken(), encounterId,
                Map.of("participantType", "PLAYER", "characterId", character, "displayName", "Aria")), "Aria");
        Monster ogre = monsterRepository.save(Monster.builder().name("Ogre").type("Giant").size("Large")
                .challengeRating("2").source("MM").hitPoints(59).armourClass(11).dexterity(8).constitution(19)
                .build());
        ogreId = idOf(addParticipant(dm.accessToken(), encounterId,
                Map.of("participantType", "MONSTER", "monsterId", ogre.getId(), "displayName", "Ogre")), "Ogre");
        Monster ghast = monsterRepository.save(Monster.builder().name("Ghast").type("Undead").size("Medium")
                .challengeRating("2").source("MM").hitPoints(36).armourClass(13)
                .actionTemplates(MonsterTemplates.of(shipped(
                        "/data/monster-actions/monster-action-definitions.json", "monsterName", "Ghast")))
                .build());
        ghastId = idOf(addParticipant(dm.accessToken(), encounterId,
                Map.of("participantType", "MONSTER", "monsterId", ghast.getId(), "displayName", "Ghast")), "Ghast");
        expect(HttpStatus.OK, exchange(HttpMethod.POST, "/api/encounters/" + encounterId + "/initiatives",
                Map.of("initiatives", List.of(
                        Map.of("participantId", ariaId, "initiative", 20),
                        Map.of("participantId", ogreId, "initiative", 10),
                        Map.of("participantId", ghastId, "initiative", 5))),
                dm.accessToken()));
        expect(HttpStatus.OK, exchange(HttpMethod.POST, "/api/encounters/" + encounterId + "/start", null,
                dm.accessToken()));
        // Set after the start, which copies each player character's sheet into its participant again (D166)
        EncounterParticipant aria = participantRepository.findById(UUID.fromString(ariaId)).orElseThrow();
        aria.setSpellSaveDc(13);
        aria.setSpellSlotsCurrent(Map.of("2", new SpellSlot(3, 0)));
        aria.setSpellsKnown(List.of(
                new KnownSpell(null, "Moonbeam", 2, "class:Wizard", true, null, null, null, null, null)));
        participantRepository.save(aria);
        expect(HttpStatus.OK, exchange(HttpMethod.PUT, "/api/encounters/" + encounterId + "/map",
                Map.of("gridType", "SQUARE", "widthCells", 30, "heightCells", 20), dm.accessToken()));
        place(ariaId, 1, 1);
        place(ogreId, 20, 10);
        place(ghastId, 28, 18);
    }

    @Test
    @DisplayName("Cast with a placement, a token moved into the beam, a DM-only prompt, Apply through the trigger: "
            + "damage, a log line, the prompt gone; undo puts the prompt and the hit points back")
    void enterThenApply() {
        JsonNode cast = expect(HttpStatus.OK, moonbeam(Map.of("x", 52.5, "y", 27.5, "direction", 0)));
        JsonNode effect = effectOf(cast.get("encounterState"), ariaId, "Moonbeam");
        assertThat(effect.get("area").get("placement").get("x").asDouble()).isEqualTo(52.5);
        assertThat(effect.get("area").get("shape").asString()).isEqualTo("CYLINDER");
        String effectId = effect.get("id").asString();

        // A move that misses the beam prompts nothing; one into it does
        place(ogreId, 15, 10);
        assertThat(dmState().get("areaPrompts")).isEmpty();
        place(ogreId, 10, 5);
        JsonNode prompts = dmState().get("areaPrompts");
        assertThat(prompts).hasSize(1);
        JsonNode prompt = prompts.get(0);
        assertThat(prompt.get("kind").asString()).isEqualTo("SPELL_AREA");
        assertThat(prompt.get("moment").asString()).isEqualTo("ENTER");
        assertThat(prompt.get("creatureIds").get(0).asString()).isEqualTo(ogreId);
        // Players see nothing of it
        assertThat(playerState().get("areaPrompts")).isEmpty();

        Map<String, Object> apply = new HashMap<>(Map.of("effectId", effectId, "targetIds", List.of(ogreId),
                "trigger", "ENTER", "promptId", prompt.get("id").asString()));
        JsonNode applied = expect(HttpStatus.OK, exchange(HttpMethod.POST, "/api/encounters/" + encounterId
                + "/combat/repeat-spell-effect?actorId=" + ariaId, apply, dm.accessToken()));
        JsonNode state = applied.get("encounterState");
        assertThat(participant(state, ogreId).get("hpCurrent").asInt()).isLessThan(59);
        assertThat(state.get("areaPrompts")).isEmpty();
        assertThat(descriptions(log(dm.accessToken()))).anyMatch(line -> line.contains("Moonbeam"));

        String commandId = state.get("undo").get("commandId").asString();
        JsonNode undone = expect(HttpStatus.OK, exchange(HttpMethod.POST, "/api/encounters/" + encounterId
                + "/combat/undo", Map.of("expectedCommandId", commandId), dm.accessToken()));
        assertThat(participant(undone, ogreId).get("hpCurrent").asInt()).isEqualTo(59);
        assertThat(undone.get("areaPrompts")).hasSize(1);
    }

    @Test
    @DisplayName("A creature starting its turn in the beam prompts; the DM moves the beam, undo puts it back, and a "
            + "player may not move it outside the spell's use")
    void startOfTurnAndMovingTheArea() {
        JsonNode cast = expect(HttpStatus.OK, moonbeam(Map.of("x", 102.5, "y", 52.5, "direction", 0)));
        String effectId = effectOf(cast.get("encounterState"), ariaId, "Moonbeam").get("id").asString();

        JsonNode advanced = expect(HttpStatus.OK, exchange(HttpMethod.POST, "/api/encounters/" + encounterId
                + "/combat/turn/next", null, dm.accessToken()));
        assertThat(advanced.get("areaPrompts")).anyMatch(p -> p.get("moment").asString().equals("START_OF_TURN")
                && p.get("creatureIds").get(0).asString().equals(ogreId));

        Map<String, Object> moved = Map.of("participantId", ariaId, "effectId", effectId,
                "placement", Map.of("x", 7.5, "y", 92.5, "direction", 0));
        assertThat(exchange(HttpMethod.PUT, "/api/encounters/" + encounterId + "/combat/spell-effect-area", moved,
                player.accessToken()).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        JsonNode after = expect(HttpStatus.OK, exchange(HttpMethod.PUT, "/api/encounters/" + encounterId
                + "/combat/spell-effect-area", moved, dm.accessToken()));
        assertThat(effectOf(after, ariaId, "Moonbeam").get("area").get("placement").get("y").asDouble())
                .isEqualTo(92.5);

        JsonNode undone = expect(HttpStatus.OK, exchange(HttpMethod.POST, "/api/encounters/" + encounterId
                + "/combat/undo", Map.of("expectedCommandId", after.get("undo").get("commandId").asString()),
                dm.accessToken()));
        assertThat(effectOf(undone, ariaId, "Moonbeam").get("area").get("placement").get("y").asDouble())
                .isEqualTo(52.5);
    }

    @Test
    @DisplayName("A ghast's Stench prompts the DM when Aria starts her turn beside it, and Apply rolls her save")
    void auraApply() {
        place(ghastId, 2, 1);
        // Aria's turn, the ogre's, the ghast's, then Aria's again in round 2
        for (int i = 0; i < 3; i++) {
            expect(HttpStatus.OK, exchange(HttpMethod.POST, "/api/encounters/" + encounterId + "/combat/turn/next",
                    null, dm.accessToken()));
        }
        JsonNode prompts = dmState().get("areaPrompts");
        JsonNode stench = null;
        for (JsonNode prompt : prompts) {
            if (prompt.get("name").asString().equals("Stench")) {
                stench = prompt;
            }
        }
        assertThat(stench).as(prompts.toString()).isNotNull();
        assertThat(stench.get("kind").asString()).isEqualTo("AURA");
        assertThat(stench.get("effect").get("saveDc").asInt()).isEqualTo(10);

        String promptId = stench.get("id").asString();
        assertThat(exchange(HttpMethod.POST, "/api/encounters/" + encounterId + "/combat/area-prompts/" + promptId
                + "/apply", Map.of(), player.accessToken()).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        JsonNode applied = expect(HttpStatus.OK, exchange(HttpMethod.POST, "/api/encounters/" + encounterId
                + "/combat/area-prompts/" + promptId + "/apply", Map.of(), dm.accessToken()));
        assertThat(applied.get("areaPrompts")).noneMatch(p -> p.get("id").asString().equals(promptId));
        assertThat(descriptions(log(dm.accessToken()))).anyMatch(line -> line.contains("Stench"));

        // Dismiss all clears the rest
        JsonNode dismissed = expect(HttpStatus.OK, exchange(HttpMethod.POST, "/api/encounters/" + encounterId
                + "/combat/area-prompts/dismiss", Map.of(), dm.accessToken()));
        assertThat(dismissed.get("areaPrompts")).isEmpty();
    }

    // ── Helpers ──────────────────────────────────────────────────

    private static JsonNode shipped(String resource, String key, String name) throws IOException {
        try (InputStream in = AreaPromptsIT.class.getResourceAsStream(resource)) {
            for (JsonNode definition : JacksonDefaults.mapper().readTree(in)) {
                if (name.equals(definition.path(key).asString())) {
                    return definition;
                }
            }
        }
        throw new AssertionError(name + " is not in " + resource);
    }

    private ResponseEntity<String> moonbeam(Map<String, Object> area) {
        Map<String, Object> request = new HashMap<>(Map.of("spellName", "Moonbeam", "slotLevel", 2,
                "targetIds", List.of(), "area", area));
        return exchange(HttpMethod.POST, "/api/encounters/" + encounterId + "/combat/cast-spell?actorId=" + ariaId,
                request, player.accessToken());
    }

    private void place(String participantId, int x, int y) {
        expect(HttpStatus.OK, exchange(HttpMethod.PUT, "/api/encounters/" + encounterId + "/map/tokens/"
                + participantId, Map.of("x", x, "y", y), dm.accessToken()));
    }

    private JsonNode dmState() {
        return expect(HttpStatus.OK, exchange(HttpMethod.GET, "/api/encounters/" + encounterId, null,
                dm.accessToken()));
    }

    private JsonNode playerState() {
        return expect(HttpStatus.OK, exchange(HttpMethod.GET, "/api/encounters/" + encounterId, null,
                player.accessToken()));
    }

    private JsonNode log(String token) {
        return expect(HttpStatus.OK, exchange(HttpMethod.GET, "/api/encounters/" + encounterId + "/combat/log", null,
                token));
    }

    private static JsonNode participant(JsonNode encounter, String id) {
        for (JsonNode participant : encounter.get("participants")) {
            if (participant.get("id").asString().equals(id)) {
                return participant;
            }
        }
        throw new AssertionError(id + " is not in the encounter");
    }

    private static JsonNode effectOf(JsonNode encounter, String casterId, String spell) {
        for (JsonNode effect : participant(encounter, casterId).get("activeEffects")) {
            if (effect.get("spell").asString().equals(spell)) {
                return effect;
            }
        }
        throw new AssertionError(spell + " is not on " + casterId);
    }

    private static String idOf(JsonNode encounter, String displayName) {
        for (JsonNode participant : encounter.get("participants")) {
            if (participant.get("displayName").asString().equals(displayName)) {
                return participant.get("id").asString();
            }
        }
        throw new AssertionError(displayName + " is not in the encounter");
    }

    private static List<String> descriptions(JsonNode log) {
        List<String> descriptions = new ArrayList<>();
        log.forEach(entry -> descriptions.add(entry.get("description").asString()));
        return descriptions;
    }
}
