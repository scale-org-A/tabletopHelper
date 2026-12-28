package com.tabletophelper.encounter;

import java.util.UUID;
import java.util.stream.Stream;

/**
 * The locks an encounter's broadcasts hold from reading what they publish to their last message (D228, D246), so two
 * commits close together, or a commit and a join, publish in the order they read, and an older state never follows a
 * newer one. The encounter's state and log ({@link EncounterBroadcaster}) and its Battle Map share them. A broadcaster
 * never takes a second stripe while holding one.
 */
public final class PublishStripes {

    private static final int STRIPES = 64;
    private static final Object[] LOCKS = Stream.generate(Object::new).limit(STRIPES).toArray();

    private PublishStripes() {
    }

    /** The lock the encounter's broadcasts hold. */
    public static Object of(UUID encounterId) {
        return LOCKS[Math.floorMod(encounterId.hashCode(), STRIPES)];
    }
}
