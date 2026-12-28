-- D245: deleting a campaign takes its encounters and memberships with it, and keeps its characters. The foreign keys
-- V0 created without a delete rule, under PostgreSQL's default names, are replaced by named ones that cascade:
-- campaign -> encounters and memberships, encounter -> participants and combat logs. combat_commands already cascades
-- from encounters (V32); the participant references inside an encounter (encounters.current_turn_participant_id, V17;
-- encounter_participants.summoned_by_participant_id, V34) and combat_logs' command references (V32) already set null.
-- A character outlives its campaign: player_characters.campaign_id is set to null. The migration deletes nothing, and
-- the indexes on these columns (V12) stay. No DO blocks, so preview-migration can split it.

ALTER TABLE campaign_members DROP CONSTRAINT campaign_members_campaign_id_fkey;
ALTER TABLE campaign_members ADD CONSTRAINT fk_campaign_members_campaign
    FOREIGN KEY (campaign_id) REFERENCES campaigns (id) ON DELETE CASCADE;

ALTER TABLE encounters DROP CONSTRAINT encounters_campaign_id_fkey;
ALTER TABLE encounters ADD CONSTRAINT fk_encounters_campaign
    FOREIGN KEY (campaign_id) REFERENCES campaigns (id) ON DELETE CASCADE;

ALTER TABLE encounter_participants DROP CONSTRAINT encounter_participants_encounter_id_fkey;
ALTER TABLE encounter_participants ADD CONSTRAINT fk_encounter_participants_encounter
    FOREIGN KEY (encounter_id) REFERENCES encounters (id) ON DELETE CASCADE;

ALTER TABLE combat_logs DROP CONSTRAINT combat_logs_encounter_id_fkey;
ALTER TABLE combat_logs ADD CONSTRAINT fk_combat_logs_encounter
    FOREIGN KEY (encounter_id) REFERENCES encounters (id) ON DELETE CASCADE;

ALTER TABLE player_characters DROP CONSTRAINT player_characters_campaign_id_fkey;
ALTER TABLE player_characters ADD CONSTRAINT fk_player_characters_campaign
    FOREIGN KEY (campaign_id) REFERENCES campaigns (id) ON DELETE SET NULL;
