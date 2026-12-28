package com.tabletophelper.encounter;

import com.tabletophelper.encounter.dto.EncounterResponse;
import com.tabletophelper.shared.JacksonDefaults;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * What each Player View destination was last sent, so a change that players can't see sends them nothing (D245, D246).
 * A change to a hidden creature alone, as its hit points or a hidden monster added mid-fight, leaves the Player View as
 * it was; sending it again anyway would tell players that something hidden happened.
 *
 * <p>A state is remembered by the SHA-256 of its JSON rather than kept, 32 bytes a destination instead of the whole
 * encounter. The JSON is written with the application's Jackson settings and map entries ordered by key, so two equal
 * views always hash alike; properties left out of the JSON, as {@code @JsonIgnore}'s, are never sent, so they don't
 * count. A state that can't be written counts as changed and is sent, as before. The memory is bounded as
 * {@code SentCombatLogs}' is: destinations least recently sent fall out, and their next state is sent whatever it is.
 *
 * <p>Callers hold the encounter's publish stripe ({@link EncounterBroadcaster}), so one destination's states are
 * compared in the order they are sent. The map is synchronized as well because encounters on different stripes share
 * it.
 */
final class SentPlayerStates {

    /** One destination an encounter. */
    static final int REMEMBERED_DESTINATIONS = 512;

    private static final JsonMapper JSON = JacksonDefaults.builder()
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .build();

    // In access order, so the destination dropped when full is the one least recently sent
    private final Map<String, byte[]> sent = Collections.synchronizedMap(
            new LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, byte[]> eldest) {
                    return size() > REMEMBERED_DESTINATIONS;
                }
            });

    /**
     * Whether the destination needs {@code state}: false when it is the state last sent there, true otherwise. Either
     * way it is remembered as sent.
     */
    boolean changed(String destination, EncounterResponse state) {
        byte[] now = digest(state);
        if (now == null) {
            sent.remove(destination);
            return true;
        }
        byte[] before = sent.put(destination, now);
        return before == null || !Arrays.equals(before, now);
    }

    /**
     * Remembers {@code state} as sent to the destination, for a state that goes whatever was sent before, as a join's
     * does, so the next change is compared with what clients now hold.
     */
    void sent(String destination, EncounterResponse state) {
        byte[] digest = digest(state);
        if (digest == null) {
            sent.remove(destination);
        } else {
            sent.put(destination, digest);
        }
    }

    /** Forgets what the destination was sent, after a send that may not have arrived, or once its encounter is gone. */
    void forget(String destination) {
        sent.remove(destination);
    }

    // Null when the state can't be written, which then always counts as changed
    private static byte[] digest(EncounterResponse state) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(JSON.writeValueAsBytes(state));
        } catch (JacksonException e) {
            return null;
        } catch (NoSuchAlgorithmException e) {
            // Every Java platform has SHA-256
            throw new IllegalStateException(e);
        }
    }
}
