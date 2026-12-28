package com.tabletophelper.character;

import com.tabletophelper.character.dto.CharacterResponse;
import com.tabletophelper.image.ImageService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * A character's token image on the Battle Map (D246). Only its owner sets, replaces or clears it, as for every other
 * change to the sheet (D158), at any time, during an encounter too. The image arrives cropped to a circle and shrunk to
 * 256 px by the browser and is stored as uploaded in the image module, counted in the owner's quota, in the same
 * transaction that takes it, so the unused-image cleanup can't delete it in between. An image replaced or cleared is
 * left for that cleanup. The maps the character is on show the change once it commits ({@link CharacterTokenChanged}).
 */
@Service
@RequiredArgsConstructor
public class TokenImageService {

    private final CharacterCommands characterCommands;
    private final ImageService images;
    private final ApplicationEventPublisher events;

    /** Sets or replaces the token image: a WebP or PNG of at most 256 px square, or a 400. */
    @Transactional
    public CharacterResponse set(UUID characterId, byte[] image, UUID userId) {
        CharacterResponse response = characterCommands.run(characterId, userId,
                character -> character.setTokenImageId(images.storeTokenImage(image, userId).id()));
        events.publishEvent(new CharacterTokenChanged(characterId));
        return response;
    }

    /** Clears the token image, so the token is its main class's icon again. */
    @Transactional
    public CharacterResponse clear(UUID characterId, UUID userId) {
        CharacterResponse response = characterCommands.run(characterId, userId,
                character -> character.setTokenImageId(null));
        events.publishEvent(new CharacterTokenChanged(characterId));
        return response;
    }
}
