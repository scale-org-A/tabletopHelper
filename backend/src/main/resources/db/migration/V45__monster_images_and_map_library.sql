-- D246, Milestone 27 phase 5: monster images and the map library. Both belong to one campaign and are its DM's alone.
--
-- monster_images: the DM's picture for a bestiary monster in one campaign. Every token of that monster in the
-- campaign's encounters shows it in place of its creature-type icon. It is a token image as V44 stores them: a square
-- of at most 256 px the browser cropped to a circle, kept as uploaded in image_assets and counted in the uploader's
-- quota. One image per campaign and monster.
--
-- saved_maps: the map library. A saved map is a map's setup under a name the DM chose, unique in the campaign whatever
-- its case: the grid, its size in cells, the Diagonal Rule and Coverage Rule, and a plain background or an uploaded
-- image with the grid's cell size and offset over it, the same columns and limits as battle_maps (V43). It holds no
-- tokens. An encounter's map set up from it takes a copy, so changing or deleting the saved map changes no encounter.
--
-- Deleting a campaign deletes both (V42's cascade from campaigns); a monster leaving the bestiary takes its images.
-- The image references have no delete rule, as battle_maps' and player_characters' have none: only the unused-image
-- cleanup deletes images, and it skips one these use. No DO blocks, so preview-migration can split it.
CREATE TABLE IF NOT EXISTS monster_images (
    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    campaign_id UUID        NOT NULL,
    monster_id  UUID        NOT NULL,
    image_id    UUID        NOT NULL,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_monster_images_campaign_monster UNIQUE (campaign_id, monster_id),
    CONSTRAINT fk_monster_images_campaign FOREIGN KEY (campaign_id) REFERENCES campaigns (id) ON DELETE CASCADE,
    CONSTRAINT fk_monster_images_monster FOREIGN KEY (monster_id) REFERENCES monsters (id) ON DELETE CASCADE,
    CONSTRAINT fk_monster_images_image FOREIGN KEY (image_id) REFERENCES image_assets (id)
);
CREATE INDEX IF NOT EXISTS idx_monster_images_monster ON monster_images (monster_id);
CREATE INDEX IF NOT EXISTS idx_monster_images_image ON monster_images (image_id);

CREATE TABLE IF NOT EXISTS saved_maps (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    campaign_id         UUID             NOT NULL,
    name                VARCHAR(80)      NOT NULL,
    grid_type           VARCHAR(12)      NOT NULL,
    width_cells         INT              NOT NULL,
    height_cells        INT              NOT NULL,
    diagonal_rule       VARCHAR(16)      NOT NULL,
    coverage_rule       VARCHAR(16)      NOT NULL,
    background_image_id UUID,
    cell_size_px        DOUBLE PRECISION NOT NULL,
    offset_x_px         DOUBLE PRECISION NOT NULL DEFAULT 0,
    offset_y_px         DOUBLE PRECISION NOT NULL DEFAULT 0,
    created_at          TIMESTAMPTZ      NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ      NOT NULL DEFAULT now(),
    CONSTRAINT fk_saved_maps_campaign FOREIGN KEY (campaign_id) REFERENCES campaigns (id) ON DELETE CASCADE,
    CONSTRAINT fk_saved_maps_background_image FOREIGN KEY (background_image_id) REFERENCES image_assets (id),
    CONSTRAINT chk_saved_maps_name CHECK (btrim(name) <> ''),
    CONSTRAINT chk_saved_maps_grid_type CHECK (grid_type IN ('SQUARE', 'HEX_POINTY', 'HEX_FLAT')),
    CONSTRAINT chk_saved_maps_diagonal_rule CHECK (diagonal_rule IN ('EVERY_FIVE', 'FIVE_TEN_FIVE')),
    CONSTRAINT chk_saved_maps_coverage_rule CHECK (coverage_rule IN ('CENTRE', 'HALF', 'ANY_PART')),
    CONSTRAINT chk_saved_maps_cells CHECK (width_cells BETWEEN 1 AND 200 AND height_cells BETWEEN 1 AND 200),
    CONSTRAINT chk_saved_maps_cell_size CHECK (cell_size_px >= 8 AND cell_size_px <= 1024)
);
CREATE UNIQUE INDEX IF NOT EXISTS uq_saved_maps_campaign_name ON saved_maps (campaign_id, lower(name));
CREATE INDEX IF NOT EXISTS idx_saved_maps_background_image ON saved_maps (background_image_id);
