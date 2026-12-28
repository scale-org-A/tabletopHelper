package com.tabletophelper.encounter.dto;

import com.tabletophelper.encounter.state.AreaPlacement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.List;
import java.util.UUID;

/**
 * Changes a lasting Spell Effect's area on the Battle Map (D246 phase 5): the DM puts it anywhere, as when it was cast
 * without a map or in the wrong place; the DM or the caster's player names the creatures it leaves alone, as Spirit
 * Guardians' caster designates (PHB p.278). What is left out stays as it is.
 */
@Data
public class SpellEffectAreaRequest {

    // The caster whose Spell Effect it is
    @NotNull
    private UUID participantId;

    @NotNull
    private UUID effectId;

    // Where the area now sits; the DM's only
    @Valid
    private AreaPlacement placement;

    // The creatures it leaves alone, all of them; left out to keep them
    private List<UUID> unaffectedIds;
}
