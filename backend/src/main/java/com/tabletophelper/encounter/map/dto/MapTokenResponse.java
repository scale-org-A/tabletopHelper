package com.tabletophelper.encounter.map.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.tabletophelper.encounter.map.MapToken;
import com.tabletophelper.rules.grid.CreatureSize;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.Locale;
import java.util.UUID;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

/**
 * A participant's token on the Battle Map (D246), with what it is drawn with: a player character's token image, or else
 * its main class's icon on that class's colour; a creature with a stat block's picture the DM set for that monster in
 * the campaign, or else its creature-type icon. Its name is the participant's, from the encounter's state.
 *
 * @param x             the column of its anchor cell in offset coordinates: the top-left square of its block, or on a
 *                      hex grid its anchor hex, which a Medium or Huge creature is centred on and a Large or Gargantuan
 *                      one is centred on a corner of ({@link com.tabletophelper.rules.grid.Footprints})
 * @param y             the row, likewise
 * @param quarter       for a Tiny creature, which quarter of its square it takes, 0 to 3 from the top left, clockwise
 * @param version       the DM's view only: the map's version at the token's last change. The players' view has none,
 *                      since the map's count includes changes to hidden tokens and its gaps would show them (D245)
 * @param imageUrl      a player character's token image, or a bestiary monster's picture in the campaign (unless a
 *                      spell has turned it into another creature); null for the default token
 * @param characterClass a player character's main class, the one it has most levels in, for its default token's icon
 *                      and colour; null for a creature that isn't a player character
 * @param creatureType  the creature type of a creature that isn't a player character, as its form, summoning or stat
 *                      block gives it, for its icon; null for a player character, or a creature whose type is none of
 *                      the fourteen, which shows a plain icon
 */
@Schema(description = "A participant's token on the Battle Map (D246)")
public record MapTokenResponse(@Schema(requiredMode = REQUIRED) UUID participantId,
                               @Schema(requiredMode = REQUIRED) int x,
                               @Schema(requiredMode = REQUIRED) int y,
                               @Schema(requiredMode = REQUIRED) CreatureSize size,
                               Integer quarter,
                               @JsonInclude(JsonInclude.Include.NON_NULL) Long version,
                               String imageUrl,
                               String characterClass,
                               CreatureType creatureType) {

    /** The 2014 Monster Manual's fourteen creature types (MM p.6), each with its own token icon. */
    public enum CreatureType {
        ABERRATION, BEAST, CELESTIAL, CONSTRUCT, DRAGON, ELEMENTAL, FEY, FIEND, GIANT, HUMANOID, MONSTROSITY, OOZE,
        PLANT, UNDEAD;

        /**
         * The type a stat block's text names, such as "humanoid" or "Celestial or Fiend" (the first named), or null for
         * none of the fourteen. A swarm's type is its creatures'.
         */
        public static CreatureType of(String type) {
            if (type == null) {
                return null;
            }
            String lower = type.toLowerCase(Locale.ROOT);
            CreatureType first = null;
            int firstAt = Integer.MAX_VALUE;
            for (CreatureType candidate : values()) {
                int at = lower.indexOf(candidate.name().toLowerCase(Locale.ROOT));
                if (at >= 0 && at < firstAt) {
                    first = candidate;
                    firstAt = at;
                }
            }
            return first;
        }
    }

    /** What a token is drawn with besides its place: none of it for a token drawn plainly. */
    public record Look(String imageUrl, String characterClass, CreatureType creatureType) {
    }

    public static MapTokenResponse of(MapToken token, Look look) {
        return new MapTokenResponse(token.getParticipantId(), token.getCellX(), token.getCellY(), token.getSize(),
                token.getQuarter(), token.getVersion(), look.imageUrl(), look.characterClass(), look.creatureType());
    }

    /** The token as the players' view shows it, without the map's count. */
    public MapTokenResponse withoutVersion() {
        return new MapTokenResponse(participantId, x, y, size, quarter, null, imageUrl, characterClass, creatureType);
    }
}
