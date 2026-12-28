-- D246, Milestone 27 phase 2: token images. A player character may have a token image (token_image_id), a square of at
-- most 256 px the browser crops to a circle and encodes as WebP, or PNG where it can't encode WebP, stored as uploaded
-- in image_assets (V43) beside the maps' backgrounds and counted in the same per-user quota. NULL means the default
-- token: the character's main class's icon on its colour. The foreign key has no delete rule, as battle_maps'
-- background_image_id has none: only the unused-image cleanup deletes images, and it skips one a character uses.
-- image_assets' content types gain image/webp for these. No DO blocks, so preview-migration can split it.
ALTER TABLE image_assets DROP CONSTRAINT IF EXISTS chk_image_assets_content_type;
ALTER TABLE image_assets ADD CONSTRAINT chk_image_assets_content_type
    CHECK (content_type IN ('image/png', 'image/jpeg', 'image/webp'));

ALTER TABLE player_characters ADD COLUMN IF NOT EXISTS token_image_id UUID;
ALTER TABLE player_characters ADD CONSTRAINT fk_player_characters_token_image
    FOREIGN KEY (token_image_id) REFERENCES image_assets (id);
CREATE INDEX IF NOT EXISTS idx_player_characters_token_image ON player_characters (token_image_id);
