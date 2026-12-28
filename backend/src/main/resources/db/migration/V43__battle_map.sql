-- D246, Milestone 27 phase 1: the Battle Map. An encounter has at most one map (battle_maps), with its grid (square, or
-- pointy-top or flat-top hex), its size in cells, the Diagonal Rule and Coverage Rule the DM chose, and either a plain
-- background or an uploaded image (background_image_id) with the grid's cell size and offset in that image's pixels.
-- Each participant placed on the map has one token (map_tokens): its cell, in the grid's own columns and rows (hex grids
-- use offset coordinates, odd rows or columns shifted), the creature size it was placed with, and for a Tiny creature
-- which quarter of its square it takes. version counts each change to the map and to each token, so clients drop a
-- message older than what they hold, and the last move wins. A participant leaving the encounter takes its token, and the
-- encounter its map. Images (image_assets) are stored once per content (sha256 of the bytes as stored), already shrunk
-- to at most 4,096 px, and are kept when a map stops using them. No DO blocks, so preview-migration can split it.
CREATE TABLE IF NOT EXISTS image_assets (
    id           UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    sha256       CHAR(64)    NOT NULL,
    content_type VARCHAR(20) NOT NULL,
    width        INT         NOT NULL,
    height       INT         NOT NULL,
    byte_size    INT         NOT NULL,
    bytes        BYTEA       NOT NULL,
    uploaded_by  UUID,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_image_assets_sha256 UNIQUE (sha256),
    CONSTRAINT chk_image_assets_content_type CHECK (content_type IN ('image/png', 'image/jpeg')),
    CONSTRAINT chk_image_assets_size CHECK (width BETWEEN 1 AND 4096 AND height BETWEEN 1 AND 4096 AND byte_size > 0),
    CONSTRAINT fk_image_assets_uploaded_by FOREIGN KEY (uploaded_by) REFERENCES users (id) ON DELETE SET NULL
);
CREATE INDEX IF NOT EXISTS idx_image_assets_uploaded_by ON image_assets (uploaded_by);

CREATE TABLE IF NOT EXISTS battle_maps (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    encounter_id        UUID             NOT NULL,
    grid_type           VARCHAR(12)      NOT NULL,
    width_cells         INT              NOT NULL,
    height_cells        INT              NOT NULL,
    diagonal_rule       VARCHAR(16)      NOT NULL,
    coverage_rule       VARCHAR(16)      NOT NULL DEFAULT 'CENTRE',
    background_image_id UUID,
    cell_size_px        DOUBLE PRECISION NOT NULL,
    offset_x_px         DOUBLE PRECISION NOT NULL DEFAULT 0,
    offset_y_px         DOUBLE PRECISION NOT NULL DEFAULT 0,
    version             BIGINT           NOT NULL DEFAULT 0,
    created_at          TIMESTAMPTZ      NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ      NOT NULL DEFAULT now(),
    CONSTRAINT uq_battle_maps_encounter UNIQUE (encounter_id),
    CONSTRAINT fk_battle_maps_encounter FOREIGN KEY (encounter_id) REFERENCES encounters (id) ON DELETE CASCADE,
    CONSTRAINT fk_battle_maps_background_image FOREIGN KEY (background_image_id) REFERENCES image_assets (id),
    CONSTRAINT chk_battle_maps_grid_type CHECK (grid_type IN ('SQUARE', 'HEX_POINTY', 'HEX_FLAT')),
    CONSTRAINT chk_battle_maps_diagonal_rule CHECK (diagonal_rule IN ('EVERY_FIVE', 'FIVE_TEN_FIVE')),
    CONSTRAINT chk_battle_maps_coverage_rule CHECK (coverage_rule IN ('CENTRE', 'HALF', 'ANY_PART')),
    CONSTRAINT chk_battle_maps_cells CHECK (width_cells BETWEEN 1 AND 200 AND height_cells BETWEEN 1 AND 200),
    CONSTRAINT chk_battle_maps_cell_size CHECK (cell_size_px >= 8 AND cell_size_px <= 1024)
);
CREATE INDEX IF NOT EXISTS idx_battle_maps_background_image ON battle_maps (background_image_id);

CREATE TABLE IF NOT EXISTS map_tokens (
    id             UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    map_id         UUID        NOT NULL,
    participant_id UUID        NOT NULL,
    cell_x         INT         NOT NULL,
    cell_y         INT         NOT NULL,
    size           VARCHAR(12) NOT NULL,
    quarter        INT,
    version        BIGINT      NOT NULL DEFAULT 0,
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_map_tokens_participant UNIQUE (participant_id),
    CONSTRAINT fk_map_tokens_map FOREIGN KEY (map_id) REFERENCES battle_maps (id) ON DELETE CASCADE,
    CONSTRAINT fk_map_tokens_participant FOREIGN KEY (participant_id)
        REFERENCES encounter_participants (id) ON DELETE CASCADE,
    CONSTRAINT chk_map_tokens_size CHECK (size IN ('TINY', 'SMALL', 'MEDIUM', 'LARGE', 'HUGE', 'GARGANTUAN')),
    CONSTRAINT chk_map_tokens_quarter CHECK ((size = 'TINY' AND quarter IS NOT NULL AND quarter BETWEEN 0 AND 3)
        OR (size <> 'TINY' AND quarter IS NULL)),
    CONSTRAINT chk_map_tokens_cell CHECK (cell_x >= 0 AND cell_y >= 0)
);
CREATE INDEX IF NOT EXISTS idx_map_tokens_map ON map_tokens (map_id);

-- D246 phase 0: the entries one command writes are inserted in one flush and can share a timestamp to the microsecond,
-- so their order flipped between reads, which made the broadcast send whole logs and reshuffled clients' copies. seq
-- numbers rows in the order they were inserted; existing rows are numbered as the table holds them.
ALTER TABLE combat_logs ADD COLUMN IF NOT EXISTS seq BIGINT GENERATED BY DEFAULT AS IDENTITY;
CREATE INDEX IF NOT EXISTS idx_cl_encounter_created_seq ON combat_logs (encounter_id, created_at, seq);

-- D245, found while building D246 phase 0: removing a hidden participant deleted the row the players' log is filtered
-- by, so its entries reached players. The encounter keeps each removed participant's name and whether it was hidden
-- or seen as a monster, by ID.
ALTER TABLE encounters ADD COLUMN IF NOT EXISTS removed_participants JSONB NOT NULL DEFAULT '{}'::jsonb;
