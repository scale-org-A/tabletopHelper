package com.tabletophelper.encounter.map;

import com.tabletophelper.IntegrationTest;
import com.tabletophelper.character.state.KnownSpell;
import com.tabletophelper.character.state.SpellSlot;
import com.tabletophelper.encounter.EncounterParticipant;
import com.tabletophelper.encounter.EncounterParticipantRepository;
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
import org.springframework.http.ResponseEntity;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The server's check of a player's Area Template on a Battle Map, through the real cast-spell endpoint (D246). Aria, a
 * player's wizard with Burning Hands (a 15-foot cone from its caster, PHB p.220), goes first against a Large ogre; the
 * map is square, 5 ft a square, and covers a square whose middle is in the area.
 */
class MapAreaIT extends IntegrationTest {

    private static final String BURNING_HANDS = """
            {"spellName": "Burning Hands", "spellLevel": 1, "deliveryMethod": "SAVING_THROW", "saveAbility": "DEX",
             "halfOnSave": true, "components": {"verbal": true, "somatic": true},
             "area": {"shape": "CONE", "origin": "SELF", "sizeFeet": 15},
             "effects": [{"effectType": "DAMAGE", "damageDice": "3d6", "damageType": "fire"}]}""";

    @Autowired private MonsterRepository monsterRepository;
    @Autowired private SpellRepository spellRepository;
    @Autowired private EncounterParticipantRepository participantRepository;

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
        UUID character = createCharacter(player.accessToken(), insertRace("Human"),
                insertCaster("Wizard", 6, "INT", false));
        spellRepository.save(Spell.builder().name("Burning Hands").level(1).source("PHB")
                .rangeDistance("Self (15-foot cone)").effectTemplate(SpellTemplate.parse(BURNING_HANDS)).build());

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
        // Set after the start, which copies each player character's sheet into its participant again (D166)
        EncounterParticipant aria = participantRepository.findById(UUID.fromString(ariaId)).orElseThrow();
        aria.setSpellSaveDc(13);
        aria.setSpellAttackBonus(5);
        aria.setSpellSlotsCurrent(Map.of("1", new SpellSlot(3, 0)));
        aria.setSpellsKnown(List.of(
                new KnownSpell(null, "Burning Hands", 1, "class:Wizard", true, null, null, null, null, null)));
        participantRepository.save(aria);
        expect(HttpStatus.OK, exchange(HttpMethod.PUT, "/api/encounters/" + encounterId + "/map",
                Map.of("gridType", "SQUARE", "widthCells", 20, "heightCells", 12), dm.accessToken()));
        place(ariaId, 5, 5);
        // Large: squares (7, 5) to (8, 6), in the cone pointing right from Aria
        place(ogreId, 7, 5);
    }

    @Test
    @DisplayName("A player's cone pointing away from the ogre is a 409 that spends nothing; pointing at it, the spell "
            + "is cast")
    void outsideTheCone() {
        // From Aria's top left corner, pointing left (her square is (25, 25) to (30, 30))
        ResponseEntity<String> refused = burningHands(player, Map.of("x", 25, "y", 25, "direction", 180));

        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(refused.getBody()).contains("Ogre is outside Burning Hands's area");
        assertThat(descriptions(dmLog())).noneMatch(line -> line.contains("Burning Hands"));
        assertThat(slotsUsed()).isZero();

        ResponseEntity<String> missing = burningHands(player, null);
        assertThat(missing.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(missing.getBody()).contains("Place Burning Hands's area on the Battle Map first");

        // From her top right corner, pointing right
        expect(HttpStatus.OK, burningHands(player, Map.of("x", 30, "y", 25, "direction", 0)));
        assertThat(descriptions(dmLog())).anyMatch(line -> line.contains("Burning Hands"));
        assertThat(slotsUsed()).isEqualTo(1);
    }

    @Test
    @DisplayName("A player's Self cone must start at the edge of the caster's space and extend away from it (DMG p.251, "
            + "XGE p.86): off the edge, or back over the caster, is a 409 that spends nothing")
    void offTheEdge() {
        ResponseEntity<String> away = burningHands(player, Map.of("x", 0, "y", 0, "direction", 0));
        assertThat(away.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(away.getBody()).contains("Burning Hands's area must start at the edge of Aria's space");

        // From her top left corner, pointing right across her own square
        ResponseEntity<String> back = burningHands(player, Map.of("x", 25, "y", 25, "direction", 0));
        assertThat(back.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(back.getBody()).contains("must start at the edge of Aria's space");
        assertThat(slotsUsed()).isZero();

        // The middle of her right side is on her edge too: any point there may be chosen
        expect(HttpStatus.OK, burningHands(player, Map.of("x", 30, "y", 27.5, "direction", 0)));
        assertThat(slotsUsed()).isEqualTo(1);
    }

    @Test
    @DisplayName("A placement with a spell that has no area is a 400; the DM's cast is never refused for its area")
    void noAreaAndTheDm() {
        spellRepository.save(Spell.builder().name("Fire Bolt").level(0).source("PHB").rangeDistance("120 feet")
                .effectTemplate(SpellTemplate.parse("""
                        {"spellName": "Fire Bolt", "spellLevel": 0, "deliveryMethod": "SPELL_ATTACK",
                         "spellAttackType": "RANGED",
                         "effects": [{"effectType": "DAMAGE", "damageDice": "1d10", "damageType": "fire"}]}"""))
                .build());
        EncounterParticipant aria = participantRepository.findById(UUID.fromString(ariaId)).orElseThrow();
        List<KnownSpell> known = new ArrayList<>(aria.getSpellsKnown());
        known.add(new KnownSpell(null, "Fire Bolt", 0, "class:Wizard", true, null, null, null, null, null));
        aria.setSpellsKnown(known);
        participantRepository.save(aria);

        ResponseEntity<String> placed = cast(player, Map.of("spellName", "Fire Bolt", "slotLevel", 0,
                "targetIds", List.of(ogreId), "area", Map.of("x", 37.5, "y", 27.5, "direction", 0)));

        assertThat(placed.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(placed.getBody()).contains("Fire Bolt has no area to place");
        expect(HttpStatus.OK, burningHands(dm, Map.of("x", 0, "y", 0, "direction", 180)));
        assertThat(slotsUsed()).isEqualTo(1);
    }

    // ── Helpers ──────────────────────────────────────────────────

    private ResponseEntity<String> burningHands(RegisteredUser user, Map<String, Object> area) {
        Map<String, Object> request = new HashMap<>(Map.of("spellName", "Burning Hands", "slotLevel", 1,
                "targetIds", List.of(ogreId)));
        if (area != null) {
            request.put("area", area);
        }
        return cast(user, request);
    }

    private ResponseEntity<String> cast(RegisteredUser user, Map<String, Object> request) {
        return exchange(HttpMethod.POST, "/api/encounters/" + encounterId + "/combat/cast-spell?actorId=" + ariaId,
                new HashMap<>(request), user.accessToken());
    }

    private int slotsUsed() {
        return participantRepository.findById(UUID.fromString(ariaId)).orElseThrow().getSpellSlotsCurrent().get("1")
                .used();
    }

    private void place(String participantId, int x, int y) {
        expect(HttpStatus.OK, exchange(HttpMethod.PUT, "/api/encounters/" + encounterId + "/map/tokens/"
                + participantId, Map.of("x", x, "y", y), dm.accessToken()));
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

    private static List<String> descriptions(JsonNode log) {
        List<String> descriptions = new ArrayList<>();
        log.forEach(entry -> descriptions.add(entry.get("description").asString()));
        return descriptions;
    }
}
