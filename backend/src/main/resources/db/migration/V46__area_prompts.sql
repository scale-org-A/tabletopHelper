-- D246 phase 5: areas that stay on the Battle Map and auras. The DM's prompts that a lasting Spell Effect's area or a
-- creature's aura has reached a creature (entering it, starting or ending a turn in it, a death's burst, a touch's
-- heat), each an encounter.state.AreaPrompt, and the creatures each area has reached this turn, so an area that acts
-- "the first time on a turn" prompts once. Nothing is applied until the DM answers. A lasting area's placement is kept
-- on its Spell Effect in encounter_participants.active_effects, which needs no change. Existing encounters start with
-- none.
ALTER TABLE encounters ADD COLUMN IF NOT EXISTS area_prompts JSONB NOT NULL DEFAULT '{"prompts":[],"marks":[]}'::jsonb;
