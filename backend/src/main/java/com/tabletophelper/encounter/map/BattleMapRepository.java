package com.tabletophelper.encounter.map;

import com.tabletophelper.encounter.EncounterStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface BattleMapRepository extends JpaRepository<BattleMap, UUID> {

    Optional<BattleMap> findByEncounterId(UUID encounterId);

    /** The encounter's map, locked until the transaction ends, so its changes count its version one at a time. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT m FROM BattleMap m WHERE m.encounterId = :encounterId")
    Optional<BattleMap> lockByEncounterId(@Param("encounterId") UUID encounterId);

    /** The encounters not yet completed that have a map and the character among their participants (D246). */
    @Query("""
            SELECT m.encounterId FROM BattleMap m WHERE m.encounterId IN (
                SELECT p.encounter.id FROM EncounterParticipant p
                WHERE p.character.id = :characterId AND p.encounter.status <> :completed)""")
    List<UUID> findEncounterIdsWithCharacter(@Param("characterId") UUID characterId,
                                             @Param("completed") EncounterStatus completed);

    /** The campaign's encounters not yet completed that have a map and the monster among their participants. */
    @Query("""
            SELECT m.encounterId FROM BattleMap m WHERE m.encounterId IN (
                SELECT p.encounter.id FROM EncounterParticipant p
                WHERE p.monster.id = :monsterId AND p.encounter.campaign.id = :campaignId
                  AND p.encounter.status <> :completed)""")
    List<UUID> findEncounterIdsWithMonster(@Param("campaignId") UUID campaignId, @Param("monsterId") UUID monsterId,
                                           @Param("completed") EncounterStatus completed);
}
