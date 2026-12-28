package com.tabletophelper.encounter.map.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.UUID;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

/**
 * A bestiary monster's picture in one campaign (D246): every token of that monster in the campaign's encounters shows
 * it. The DM's only.
 *
 * @param monsterName  the monster's name in the bestiary
 * @param source       the book it is from, which tells apart monsters of the same name
 * @param creatureType its type, whose icon its tokens show without a picture; null for none of the fourteen
 * @param imageUrl     its picture, or null for none
 */
@Schema(description = "A bestiary monster's picture in one campaign (D246)")
public record MonsterImageResponse(@Schema(requiredMode = REQUIRED) UUID monsterId,
                                   @Schema(requiredMode = REQUIRED) String monsterName,
                                   String source,
                                   MapTokenResponse.CreatureType creatureType,
                                   String imageUrl) {
}
