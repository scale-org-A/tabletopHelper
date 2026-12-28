package com.tabletophelper.character;

import java.util.UUID;

/**
 * A character's token image was set or cleared (D246). The character module publishes it inside the command's
 * transaction, and the encounter module's Battle Map sends the new token to the maps the character is on once it
 * commits; the character module knows nothing of encounters (D151).
 */
public record CharacterTokenChanged(UUID characterId) {
}
