package com.tabletophelper;

import com.tabletophelper.monster.Monster;
import com.tabletophelper.monster.MonsterRepository;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class FlywayMigrationIT extends IntegrationTest {

    // The foreign-key indexes D170 settles, created by V12
    private static final Map<String, String> D170_INDEXES = Map.of(
            "idx_pc_user_id", "player_characters.user_id",
            "idx_pc_campaign_id", "player_characters.campaign_id",
            "idx_ep_encounter_id", "encounter_participants.encounter_id",
            "idx_ep_character_id", "encounter_participants.character_id",
            "idx_cl_encounter_id", "combat_logs.encounter_id",
            "idx_enc_campaign_id", "encounters.campaign_id",
            "idx_cm_user_id", "campaign_members.user_id");

    // Foreign keys left without an index (D170): nothing filters on them, or they sit on small
    // reference tables. A new foreign key needs an index or an entry here. V26's natural keys index
    // subclasses.character_class_id and class_feature_pools.class_id, their first columns (R7).
    private static final Set<String> UNINDEXED_FOREIGN_KEYS = Set.of(
            "campaigns.dm_user_id",
            "encounter_participants.monster_id",
            "player_characters.race_id",
            "player_characters.class_id",
            "player_characters.subclass_id",
            "player_characters.background_id",
            "class_feature_pools.subclass_id",
            "class_feature_pools.pool_id",
            "race_feature_pools.pool_id",
            "monster_pool_triggers.pool_id");

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private MonsterRepository monsterRepository;

    @Test
    @DisplayName("Flyway applied V0–V6 and V8–V46 to the empty database; V7 was never used")
    void appliedVersionsMatchMigrationFiles() {
        List<String> versions = jdbcTemplate.queryForList(
                "SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank", String.class);

        assertThat(versions).containsExactly("0", "1", "2", "3", "4", "5", "6", "8", "9", "10", "11", "12", "13", "14", "15",
                "16", "17", "18", "19", "20", "21", "22", "23", "24", "25", "26", "27", "28", "29", "30", "31", "32", "33",
                "34", "35", "36", "37", "38", "39", "40", "41", "42", "43", "44", "45", "46");
    }

    @Test
    @DisplayName("V42: a campaign's memberships and encounters, and an encounter's participants and combat logs, "
            + "are deleted with it; a character's campaign is set to null; no other foreign key to them is left "
            + "without a delete rule (D245). V43: an encounter's map and a participant's token go with them, and V45: "
            + "a campaign's monster images and saved maps (D246)")
    void campaignDeleteForeignKeys() {
        List<Map<String, Object>> rules = jdbcTemplate.queryForList("""
                SELECT con.conname::text AS name, src.relname::text AS source, att.attname::text AS column,
                       con.confdeltype::text AS rule
                FROM pg_constraint con
                JOIN pg_class src ON src.oid = con.conrelid
                JOIN pg_class dst ON dst.oid = con.confrelid
                JOIN pg_attribute att ON att.attrelid = con.conrelid AND att.attnum = con.conkey[1]
                WHERE con.contype = 'f' AND dst.relname IN ('campaigns', 'encounters', 'encounter_participants',
                                                            'combat_commands')
                ORDER BY src.relname, att.attname""");

        // c: cascade, n: set null
        assertThat(rules).containsExactlyInAnyOrder(
                Map.of("name", "fk_campaign_members_campaign", "source", "campaign_members", "column", "campaign_id",
                        "rule", "c"),
                Map.of("name", "fk_encounters_campaign", "source", "encounters", "column", "campaign_id", "rule", "c"),
                Map.of("name", "fk_player_characters_campaign", "source", "player_characters", "column",
                        "campaign_id", "rule", "n"),
                Map.of("name", "fk_encounter_participants_encounter", "source", "encounter_participants", "column",
                        "encounter_id", "rule", "c"),
                Map.of("name", "fk_combat_logs_encounter", "source", "combat_logs", "column", "encounter_id",
                        "rule", "c"),
                Map.of("name", "fk_combat_commands_encounter", "source", "combat_commands", "column", "encounter_id",
                        "rule", "c"),
                Map.of("name", "fk_encounters_current_turn_participant", "source", "encounters", "column",
                        "current_turn_participant_id", "rule", "n"),
                Map.of("name", "fk_encounter_participants_summoned_by", "source", "encounter_participants", "column",
                        "summoned_by_participant_id", "rule", "n"),
                Map.of("name", "fk_combat_logs_command", "source", "combat_logs", "column", "command_id", "rule", "n"),
                Map.of("name", "fk_combat_logs_undoes_command", "source", "combat_logs", "column",
                        "undoes_command_id", "rule", "n"),
                Map.of("name", "fk_battle_maps_encounter", "source", "battle_maps", "column", "encounter_id",
                        "rule", "c"),
                Map.of("name", "fk_map_tokens_participant", "source", "map_tokens", "column", "participant_id",
                        "rule", "c"),
                Map.of("name", "fk_monster_images_campaign", "source", "monster_images", "column", "campaign_id",
                        "rule", "c"),
                Map.of("name", "fk_saved_maps_campaign", "source", "saved_maps", "column", "campaign_id",
                        "rule", "c"));
    }

    @Test
    @DisplayName("V43 adds the Battle Map's tables: one map an encounter, one token a participant, a Tiny token's "
            + "quarter and no other's, images stored once per content, and combat logs numbered as inserted (D246)")
    void battleMapTables() {
        var dm = register("v43dm");
        UUID encounterId = createEncounter(dm.accessToken(),
                UUID.fromString(createCampaign(dm.accessToken()).get("id").asString()));
        Monster goblin = monsterRepository.save(Monster.builder().name("Goblin").type("Humanoid")
                .challengeRating("1/4").source("MM").hitPoints(7).armourClass(15).dexterity(14).build());
        JsonNode state = addParticipant(dm.accessToken(), encounterId,
                Map.of("participantType", "MONSTER", "monsterId", goblin.getId(), "displayName", "Goblin"));
        UUID participantId = UUID.fromString(state.get("participants").get(0).get("id").asString());
        UUID mapId = UUID.fromString(jdbcTemplate.queryForObject(
                "INSERT INTO battle_maps (encounter_id, grid_type, width_cells, height_cells, diagonal_rule, "
                        + "cell_size_px) VALUES (?, 'SQUARE', 20, 15, 'EVERY_FIVE', 70) RETURNING id::text",
                String.class, encounterId));

        assertThat(jdbcTemplate.queryForObject("SELECT coverage_rule FROM battle_maps WHERE id = ?", String.class,
                mapId)).isEqualTo("CENTRE");
        assertThatCode(() -> jdbcTemplate.update("INSERT INTO battle_maps (encounter_id, grid_type, width_cells, "
                + "height_cells, diagonal_rule, cell_size_px) VALUES (?, 'HEX_FLAT', 5, 5, 'EVERY_FIVE', 70)",
                encounterId)).hasMessageContaining("uq_battle_maps_encounter");
        assertThatCode(() -> jdbcTemplate.update("INSERT INTO map_tokens (map_id, participant_id, cell_x, cell_y, size) "
                + "VALUES (?, ?, 0, 0, 'TINY')", mapId, participantId)).hasMessageContaining("chk_map_tokens_quarter");
        assertThatCode(() -> jdbcTemplate.update("INSERT INTO map_tokens (map_id, participant_id, cell_x, cell_y, size, "
                + "quarter) VALUES (?, ?, 0, 0, 'MEDIUM', 1)", mapId, participantId))
                .hasMessageContaining("chk_map_tokens_quarter");
        jdbcTemplate.update("INSERT INTO map_tokens (map_id, participant_id, cell_x, cell_y, size, quarter) "
                + "VALUES (?, ?, 3, 4, 'TINY', 2)", mapId, participantId);
        jdbcTemplate.update("INSERT INTO image_assets (sha256, content_type, width, height, byte_size, bytes) "
                + "VALUES (repeat('a', 64), 'image/png', 1, 1, 1, decode('00', 'hex'))");
        assertThatCode(() -> jdbcTemplate.update("INSERT INTO image_assets (sha256, content_type, width, height, "
                + "byte_size, bytes) VALUES (repeat('a', 64), 'image/png', 1, 1, 1, decode('00', 'hex'))"))
                .hasMessageContaining("uq_image_assets_sha256");

        // Entries written at the same instant keep the order they were inserted in
        for (String description : List.of("DM deals 1 damage to Goblin", "Goblin is killed")) {
            jdbcTemplate.update("INSERT INTO combat_logs (id, encounter_id, round_number, action_type, description, "
                    + "created_at) VALUES (gen_random_uuid(), ?, 1, 'DAMAGE', ?, '2026-12-09T22:33:34.277051Z')",
                    encounterId, description);
        }
        assertThat(jdbcTemplate.queryForList("SELECT description FROM combat_logs WHERE encounter_id = ? "
                + "ORDER BY created_at, seq", String.class, encounterId))
                .containsExactly("DM deals 1 damage to Goblin", "Goblin is killed");

        jdbcTemplate.update("DELETE FROM encounters WHERE id = ?", encounterId);

        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM battle_maps WHERE id = ?", Integer.class, mapId))
                .isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM map_tokens WHERE map_id = ?", Integer.class,
                mapId)).isZero();
        jdbcTemplate.update("DELETE FROM image_assets WHERE sha256 = repeat('a', 64)");
    }

    @Test
    @DisplayName("V45 adds monster images, one a campaign and monster, gone with their monster, and saved maps, named "
            + "once a campaign whatever the case, not blank, with battle_maps' limits (D246)")
    void monsterImageAndSavedMapTables() {
        var dm = register("v45dm");
        UUID campaignId = UUID.fromString(createCampaign(dm.accessToken()).get("id").asString());
        UUID goblinId = monsterRepository.save(Monster.builder().name("Goblin").type("Humanoid")
                .challengeRating("1/4").source("MM").hitPoints(7).armourClass(15).dexterity(14).build()).getId();
        UUID imageId = UUID.fromString(jdbcTemplate.queryForObject("INSERT INTO image_assets (sha256, content_type, "
                + "width, height, byte_size, bytes) VALUES (repeat('b', 64), 'image/webp', 1, 1, 1, "
                + "decode('00', 'hex')) RETURNING id::text", String.class));
        String insertImage = "INSERT INTO monster_images (campaign_id, monster_id, image_id) VALUES (?, ?, ?)";
        String insertMap = "INSERT INTO saved_maps (campaign_id, name, grid_type, width_cells, height_cells, "
                + "diagonal_rule, coverage_rule, cell_size_px) "
                + "VALUES (?, ?, 'SQUARE', ?, 8, 'EVERY_FIVE', 'CENTRE', 70)";

        jdbcTemplate.update(insertImage, campaignId, goblinId, imageId);
        assertThatCode(() -> jdbcTemplate.update(insertImage, campaignId, goblinId, imageId))
                .hasMessageContaining("uq_monster_images_campaign_monster");
        jdbcTemplate.update(insertMap, campaignId, "Goblin Cave", 10);
        assertThatCode(() -> jdbcTemplate.update(insertMap, campaignId, "GOBLIN CAVE", 10))
                .hasMessageContaining("uq_saved_maps_campaign_name");
        assertThatCode(() -> jdbcTemplate.update(insertMap, campaignId, "  ", 10))
                .hasMessageContaining("chk_saved_maps_name");
        assertThatCode(() -> jdbcTemplate.update(insertMap, campaignId, "Too wide", 201))
                .hasMessageContaining("chk_saved_maps_cells");

        monsterRepository.deleteById(goblinId);

        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM monster_images", Integer.class)).isZero();
        jdbcTemplate.update("DELETE FROM saved_maps WHERE campaign_id = ?", campaignId);
        jdbcTemplate.update("DELETE FROM image_assets WHERE id = ?", imageId);
    }

    @Test
    @DisplayName("V41 adds subclasses.granted_spells, JSONB, null when the subclass grants none (D231)")
    void subclassGrantedSpellsColumn() {
        assertThat(jdbcTemplate.queryForMap("SELECT data_type, is_nullable FROM information_schema.columns "
                + "WHERE table_name = 'subclasses' AND column_name = 'granted_spells'"))
                .containsEntry("data_type", "jsonb").containsEntry("is_nullable", "YES");
    }

    @Test
    @DisplayName("V40 adds player_characters.level_down_uses, JSONB, not null, empty by default (D222)")
    void levelDownUsesColumn() {
        assertThat(jdbcTemplate.queryForMap("SELECT data_type, is_nullable, column_default FROM information_schema.columns "
                + "WHERE table_name = 'player_characters' AND column_name = 'level_down_uses'"))
                .containsEntry("data_type", "jsonb").containsEntry("is_nullable", "NO")
                .hasEntrySatisfying("column_default", value -> assertThat(value.toString()).startsWith("'[]'"));
    }

    @Test
    @DisplayName("V39 adds encounters.reaction_offers, JSONB, not null, empty by default (D216)")
    void reactionOffersColumn() {
        assertThat(jdbcTemplate.queryForMap("SELECT data_type, is_nullable, column_default FROM information_schema.columns "
                + "WHERE table_name = 'encounters' AND column_name = 'reaction_offers'"))
                .containsEntry("data_type", "jsonb").containsEntry("is_nullable", "NO")
                .hasEntrySatisfying("column_default", value -> assertThat(value.toString()).startsWith("'[]'"));
    }

    @Test
    @DisplayName("V38 adds the items' charges, recharge, attached spells, scroll level and own spell numbers, and a participant's items_used (D210)")
    void itemUseColumns() {
        assertThat(jdbcTemplate.queryForList("SELECT column_name::text FROM information_schema.columns "
                + "WHERE table_name = 'items' AND column_name IN ('charges', 'recharge', 'recharge_amount', "
                + "'attached_spells', 'spell_scroll_level', 'spell_save_dc', 'spell_attack_bonus')", String.class))
                .hasSize(7);
        assertThat(jdbcTemplate.queryForMap("SELECT data_type, is_nullable, column_default FROM information_schema.columns "
                + "WHERE table_name = 'encounter_participants' AND column_name = 'items_used'"))
                .containsEntry("data_type", "jsonb").containsEntry("is_nullable", "NO");
    }

    @Test
    @DisplayName("V37 adds race_feature_pools, a race row's pools by race and pool, removed with their race (D208)")
    void raceFeaturePools() {
        assertThat(jdbcTemplate.queryForList("SELECT column_name::text FROM information_schema.columns "
                + "WHERE table_name = 'race_feature_pools' ORDER BY ordinal_position", String.class))
                .containsExactly("id", "race_id", "min_level", "pool_id", "created_at");
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM pg_indexes "
                + "WHERE indexname = 'uq_race_feature_pools_race_pool'", Integer.class)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT pg_get_constraintdef(oid) FROM pg_constraint "
                + "WHERE conrelid = 'race_feature_pools'::regclass AND contype = 'f' "
                + "AND pg_get_constraintdef(oid) LIKE '%races%'", String.class)).contains("ON DELETE CASCADE");
    }

    @Test
    @DisplayName("V27 adds resource_pool_definitions.level_table, a nullable JSONB column")
    void levelTableColumn() {
        assertThat(jdbcTemplate.queryForMap("SELECT data_type, is_nullable FROM information_schema.columns "
                + "WHERE table_name = 'resource_pool_definitions' AND column_name = 'level_table'"))
                .isEqualTo(Map.of("data_type", "jsonb", "is_nullable", "YES"));
    }

    @Test
    @DisplayName("V28 adds races.effects and subclasses.effects, nullable JSONB columns")
    void effectsColumns() {
        for (String table : List.of("races", "subclasses")) {
            assertThat(jdbcTemplate.queryForMap("SELECT data_type, is_nullable FROM information_schema.columns "
                    + "WHERE table_name = ? AND column_name = 'effects'", table))
                    .as(table).isEqualTo(Map.of("data_type", "jsonb", "is_nullable", "YES"));
        }
    }

    @Test
    @DisplayName("V29 drops the seven deprecated player_characters columns")
    void deprecatedCharacterColumnsDropped() {
        assertThat(jdbcTemplate.queryForList("SELECT column_name::text FROM information_schema.columns "
                + "WHERE table_schema = 'public' AND table_name = 'player_characters' AND column_name IN "
                + "('hit_dice_total', 'hit_dice_remaining', 'hit_dice_map', 'feat_resources', 'prepared_spells', "
                + "'attuned_items', 'equipped_items')", String.class)).isEmpty();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM information_schema.columns WHERE "
                + "table_schema = 'public' AND table_name = 'player_characters' AND column_name = 'hit_dice'",
                Integer.class)).isEqualTo(1);
    }

    @Test
    @DisplayName("V30 replaces the three action flags with encounter_participants.turn_economy, NOT NULL with the fresh record as its default, and the combat log takes the action economy's types")
    void turnEconomyColumn() {
        assertThat(jdbcTemplate.queryForMap("SELECT data_type, is_nullable FROM information_schema.columns "
                + "WHERE table_name = 'encounter_participants' AND column_name = 'turn_economy'"))
                .isEqualTo(Map.of("data_type", "jsonb", "is_nullable", "NO"));
        assertThat(jdbcTemplate.queryForObject("SELECT column_default::text FROM information_schema.columns "
                + "WHERE table_name = 'encounter_participants' AND column_name = 'turn_economy'", String.class))
                .contains("\"actions\": 1").contains("\"actionsUsed\": 0").contains("\"reactionUsed\": false");
        assertThat(jdbcTemplate.queryForList("SELECT column_name::text FROM information_schema.columns "
                + "WHERE table_schema = 'public' AND table_name = 'encounter_participants' AND column_name IN "
                + "('action_used', 'bonus_action_used', 'reaction_used')", String.class)).isEmpty();
        assertThat(jdbcTemplate.queryForObject("SELECT pg_get_constraintdef(oid) FROM pg_constraint "
                + "WHERE conname = 'combat_logs_action_type_check'", String.class))
                .contains("'HP_SET'", "'REPEAT_SAVE'", "'POOL_USE'", "'STANDARD_ACTION'", "'OBJECT_INTERACTION'",
                        "'TURN_ECONOMY_SET'", "'REACTION_TAKEN'");
    }

    @Test
    @DisplayName("V31 adds the items' armour columns, stealth_disadvantage NOT NULL and false by default, and limits armour_category to the four categories")
    void armourColumns() {
        Map<String, String> expected = Map.of("armour_category", "character varying", "armour_class_base", "integer",
                "strength_requirement", "integer", "stealth_disadvantage", "boolean", "bonus_ac", "integer");
        expected.forEach((column, type) -> assertThat(jdbcTemplate.queryForMap("SELECT data_type, is_nullable "
                + "FROM information_schema.columns WHERE table_name = 'items' AND column_name = ?", column))
                .as(column).isEqualTo(Map.of("data_type", type,
                        "is_nullable", "stealth_disadvantage".equals(column) ? "NO" : "YES")));
        assertThat(jdbcTemplate.queryForObject("SELECT column_default::text FROM information_schema.columns "
                + "WHERE table_name = 'items' AND column_name = 'stealth_disadvantage'", String.class)).isEqualTo("false");
        assertThat(jdbcTemplate.queryForObject("SELECT pg_get_constraintdef(oid) FROM pg_constraint "
                + "WHERE conname = 'items_armour_category_check'", String.class))
                .contains("'LIGHT'", "'MEDIUM'", "'HEAVY'", "'SHIELD'");
    }

    @Test
    @DisplayName("V32 adds combat_commands, numbered per encounter, and the combat log's command_id, undoes_command_id and UNDO type")
    void combatCommands() {
        assertThat(jdbcTemplate.queryForMap("SELECT data_type, is_nullable FROM information_schema.columns "
                + "WHERE table_name = 'combat_commands' AND column_name = 'before_state'"))
                .isEqualTo(Map.of("data_type", "jsonb", "is_nullable", "YES"));
        assertThat(jdbcTemplate.queryForMap("SELECT data_type, is_nullable FROM information_schema.columns "
                + "WHERE table_name = 'combat_commands' AND column_name = 'barrier'"))
                .isEqualTo(Map.of("data_type", "boolean", "is_nullable", "NO"));
        for (String column : List.of("command_id", "undoes_command_id")) {
            assertThat(jdbcTemplate.queryForMap("SELECT data_type, is_nullable FROM information_schema.columns "
                    + "WHERE table_name = 'combat_logs' AND column_name = ?", column))
                    .as(column).isEqualTo(Map.of("data_type", "uuid", "is_nullable", "YES"));
        }
        assertThat(jdbcTemplate.queryForObject("SELECT pg_get_constraintdef(oid) FROM pg_constraint "
                + "WHERE conname = 'uq_combat_commands_encounter_sequence'", String.class))
                .isEqualTo("UNIQUE (encounter_id, sequence)");
        assertThat(jdbcTemplate.queryForObject("SELECT pg_get_constraintdef(oid) FROM pg_constraint "
                + "WHERE conname = 'combat_logs_action_type_check'", String.class))
                .contains("'REACTION_TAKEN'", "'UNDO'");
    }

    @Test
    @DisplayName("V33 replaces active_spell and active_spell_slot_level with encounter_participants.active_effects, NOT NULL and an empty list by default, and the combat log takes SPELL_EFFECT_END")
    void spellEffectsColumn() {
        assertThat(jdbcTemplate.queryForMap("SELECT data_type, is_nullable FROM information_schema.columns "
                + "WHERE table_name = 'encounter_participants' AND column_name = 'active_effects'"))
                .isEqualTo(Map.of("data_type", "jsonb", "is_nullable", "NO"));
        assertThat(jdbcTemplate.queryForObject("SELECT column_default::text FROM information_schema.columns "
                + "WHERE table_name = 'encounter_participants' AND column_name = 'active_effects'", String.class))
                .isEqualTo("'[]'::jsonb");
        assertThat(jdbcTemplate.queryForList("SELECT column_name::text FROM information_schema.columns "
                + "WHERE table_schema = 'public' AND table_name = 'encounter_participants' AND column_name IN "
                + "('active_spell', 'active_spell_slot_level')", String.class)).isEmpty();
        assertThat(jdbcTemplate.queryForObject("SELECT pg_get_constraintdef(oid) FROM pg_constraint "
                + "WHERE conname = 'combat_logs_action_type_check'", String.class))
                .contains("'SPELL_EFFECT_REPEAT'", "'SPELL_EFFECT_END'", "'UNDO'");
    }

    @Test
    @DisplayName("V34 adds the summoning columns to encounter_participants, the campaigns' setting, and SUMMON and SUMMON_END")
    void summoningColumns() {
        assertThat(jdbcTemplate.queryForList("SELECT column_name::text AS name, data_type::text AS type, "
                + "is_nullable::text AS nullable FROM information_schema.columns WHERE table_schema = 'public' "
                + "AND table_name = 'encounter_participants' AND column_name IN ('summoned_by_participant_id', "
                + "'summon', 'action_templates', 'dismissed') ORDER BY column_name"))
                .containsExactly(
                        Map.of("name", "action_templates", "type", "jsonb", "nullable", "YES"),
                        Map.of("name", "dismissed", "type", "boolean", "nullable", "NO"),
                        Map.of("name", "summon", "type", "jsonb", "nullable", "YES"),
                        Map.of("name", "summoned_by_participant_id", "type", "uuid", "nullable", "YES"));
        assertThat(jdbcTemplate.queryForObject("SELECT pg_get_constraintdef(oid) FROM pg_constraint "
                + "WHERE conname = 'fk_encounter_participants_summoned_by'", String.class))
                .contains("REFERENCES encounter_participants(id) ON DELETE SET NULL");
        assertThat(jdbcTemplate.queryForMap("SELECT data_type, is_nullable FROM information_schema.columns "
                + "WHERE table_schema = 'public' AND table_name = 'campaigns' "
                + "AND column_name = 'dm_chooses_conjured_creatures'"))
                .isEqualTo(Map.of("data_type", "boolean", "is_nullable", "NO"));
        assertThat(jdbcTemplate.queryForObject("SELECT pg_get_constraintdef(oid) FROM pg_constraint "
                + "WHERE conname = 'combat_logs_action_type_check'", String.class))
                .contains("'SUMMON'", "'SUMMON_END'", "'SPELL_EFFECT_END'");
    }

    @Test
    @DisplayName("V36 adds spell_consent to encounter_participants, NOT NULL, HELPFUL by default, and one of NEVER, "
            + "HELPFUL or ALWAYS")
    void spellConsentColumn() {
        assertThat(jdbcTemplate.queryForList("SELECT data_type::text AS type, is_nullable::text AS nullable, "
                + "column_default::text AS defaulted FROM information_schema.columns WHERE table_schema = 'public' "
                + "AND table_name = 'encounter_participants' AND column_name = 'spell_consent'"))
                .containsExactly(Map.of("type", "character varying", "nullable", "NO",
                        "defaulted", "'HELPFUL'::character varying"));
        assertThat(jdbcTemplate.queryForObject("SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conname = "
                + "'chk_encounter_participants_spell_consent'", String.class))
                .contains("NEVER").contains("HELPFUL").contains("ALWAYS");
    }

    @Test
    @DisplayName("V35 adds exhaustion_level to player_characters and encounter_participants, NOT NULL, 0 by default, "
            + "and 0 to 6")
    void exhaustionColumns() {
        assertThat(jdbcTemplate.queryForList("SELECT table_name::text AS table, data_type::text AS type, "
                + "is_nullable::text AS nullable, column_default::text AS defaulted FROM information_schema.columns "
                + "WHERE table_schema = 'public' AND column_name = 'exhaustion_level' ORDER BY table_name"))
                .containsExactly(
                        Map.of("table", "encounter_participants", "type", "integer", "nullable", "NO",
                                "defaulted", "0"),
                        Map.of("table", "player_characters", "type", "integer", "nullable", "NO",
                                "defaulted", "0"));
        assertThat(jdbcTemplate.queryForList("SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conname IN "
                + "('chk_player_characters_exhaustion_level', 'chk_encounter_participants_exhaustion_level')",
                String.class))
                .hasSize(2)
                .allSatisfy(definition -> assertThat(definition).contains("exhaustion_level >= 0")
                        .contains("exhaustion_level <= 6"));
    }

    @Test
    @DisplayName("Hibernate's schema validation passes against the migrated schema")
    void hibernateSchemaValidationPasses() {
        var schemaManager = entityManagerFactory.unwrap(SessionFactory.class).getSchemaManager();

        assertThatCode(schemaManager::validateMappedObjects).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("V12 creates the seven D170 foreign-key indexes on the right columns")
    void foreignKeyIndexesExist() {
        Map<String, String> indexes = jdbcTemplate.queryForList("""
                        SELECT i.relname::text AS index_name, t.relname::text || '.' || a.attname::text AS first_column
                        FROM pg_index x
                        JOIN pg_class i ON i.oid = x.indexrelid
                        JOIN pg_class t ON t.oid = x.indrelid
                        JOIN pg_attribute a ON a.attrelid = t.oid AND a.attnum = x.indkey[0]
                        WHERE t.relnamespace = 'public'::regnamespace
                        """).stream()
                .collect(Collectors.toMap(row -> (String) row.get("index_name"), row -> (String) row.get("first_column")));

        assertThat(indexes).containsAllEntriesOf(D170_INDEXES);
    }

    @Test
    @DisplayName("Every foreign key has an index, unless it is on the allow-list")
    void everyForeignKeyIsIndexedOrAllowListed() {
        // An index covers a foreign key when the key's columns are its leading columns
        Set<String> unindexed = Set.copyOf(jdbcTemplate.queryForList("""
                SELECT c.conrelid::regclass::text || '.' || a.attname::text
                FROM pg_constraint c
                JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = c.conkey[1]
                WHERE c.contype = 'f'
                  AND c.connamespace = 'public'::regnamespace
                  AND NOT EXISTS (
                      SELECT 1 FROM pg_index x
                      WHERE x.indrelid = c.conrelid
                        AND (x.indkey::int2[])[0:cardinality(c.conkey) - 1] = c.conkey)
                """, String.class));

        assertThat(unindexed).as("foreign keys without an index").isSubsetOf(UNINDEXED_FOREIGN_KEYS);
        assertThat(UNINDEXED_FOREIGN_KEYS).as("allow-listed foreign keys that now have an index").isSubsetOf(unindexed);
    }
}
