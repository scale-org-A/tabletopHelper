package com.tabletophelper.encounter;

import com.tabletophelper.encounter.dto.RunningEncounterSummary;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface EncounterRepository extends JpaRepository<Encounter, UUID> {

    /**
     * The Participating Player condition on an encounter {@code e} (D245): one of {@code :userId}'s characters is a
     * player participant in it. Every query that decides who may see an encounter uses this one text.
     */
    String HAS_PLAYER_OF = "EXISTS (SELECT p.id FROM EncounterParticipant p WHERE p.encounter = e"
            + " AND p.participantType = com.tabletophelper.encounter.ParticipantType.PLAYER"
            + " AND p.character.user.id = :userId)";

    List<Encounter> findByCampaignIdOrderByCreatedAtDesc(UUID campaignId);

    /** The campaign's encounters one of the user's characters takes part in, newest first, in one query (D245). */
    @Query("SELECT e FROM Encounter e WHERE e.campaign.id = :campaignId AND " + HAS_PLAYER_OF
            + " ORDER BY e.createdAt DESC")
    List<Encounter> findByCampaignIdWithPlayerOf(@Param("campaignId") UUID campaignId, @Param("userId") UUID userId);

    /** Whether one of the user's characters is a player participant in the encounter (D245). */
    @Query("SELECT CASE WHEN COUNT(e) > 0 THEN true ELSE false END FROM Encounter e WHERE e.id = :encounterId AND "
            + HAS_PLAYER_OF)
    boolean hasPlayerOf(@Param("encounterId") UUID encounterId, @Param("userId") UUID userId);

    /**
     * Whether the user may see the encounter (D245): they are its campaign's DM, or one of their characters is a player
     * participant in it. Reads no entity, so the subscription check needs no transaction.
     */
    @Query("SELECT CASE WHEN COUNT(e) > 0 THEN true ELSE false END FROM Encounter e WHERE e.id = :encounterId AND "
            + "(e.campaign.dm.id = :userId OR " + HAS_PLAYER_OF + ")")
    boolean isVisibleTo(@Param("encounterId") UUID encounterId, @Param("userId") UUID userId);

    Optional<Encounter> findBySessionCode(String sessionCode);

    /**
     * The encounters with one of the statuses in the campaigns the user is the DM of, Active ones first and then the
     * most recently changed (D236). One query: the campaign is joined and the participants counted in a subquery.
     */
    @Query("""
            SELECT new com.tabletophelper.encounter.dto.RunningEncounterSummary(
                e.id, e.name, e.status, e.roundNumber, c.id, c.name,
                (SELECT COUNT(p) FROM EncounterParticipant p WHERE p.encounter = e), e.updatedAt)
            FROM Encounter e JOIN e.campaign c
            WHERE c.dm.id = :dmUserId AND e.status IN :statuses
            ORDER BY CASE WHEN e.status = com.tabletophelper.encounter.EncounterStatus.ACTIVE THEN 0 ELSE 1 END,
                e.updatedAt DESC NULLS LAST, e.id""")
    List<RunningEncounterSummary> findSummariesForDm(
            @Param("dmUserId") UUID dmUserId, @Param("statuses") Collection<EncounterStatus> statuses);

    /** The IDs of the campaign's encounters with one of the statuses, in ID order, the order they are locked in (D245). */
    @Query("SELECT e.id FROM Encounter e WHERE e.campaign.id = :campaignId AND e.status IN :statuses ORDER BY e.id")
    List<UUID> findIdsByCampaignIdAndStatusIn(
            @Param("campaignId") UUID campaignId, @Param("statuses") Collection<EncounterStatus> statuses);

    /** The campaign's encounters with one of the statuses, in ID order. */
    @Query("SELECT e FROM Encounter e WHERE e.campaign.id = :campaignId AND e.status IN :statuses ORDER BY e.id")
    List<Encounter> findByCampaignIdAndStatusIn(
            @Param("campaignId") UUID campaignId, @Param("statuses") Collection<EncounterStatus> statuses);

    // Reads only the foreign key, so the subscription check loads no entity and needs no transaction
    @Query("SELECT e.campaign.id FROM Encounter e WHERE e.id = :encounterId")
    Optional<UUID> findCampaignIdById(@Param("encounterId") UUID encounterId);

    /**
     * Loads the encounter under a pessimistic write lock held until the transaction ends, so commands on
     * one encounter run one after another and each starts from the last one's committed state (D160).
     * Check access first, so no row is locked for a caller who may not act; {@link EncounterCommands} does
     * both.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "5000"))
    @Query("SELECT e FROM Encounter e WHERE e.id = :encounterId")
    Optional<Encounter> lockById(@Param("encounterId") UUID encounterId);

    /**
     * Limits every lock wait in the current transaction to five seconds, after which the waiting statement
     * fails with a PessimisticLockingFailureException. lockById's hint can't do this on PostgreSQL:
     * Hibernate's dialect renders only NOWAIT and SKIP LOCKED, so it leaves a timeout out of the SQL and the
     * wait would never end.
     */
    @Query(value = "SELECT set_config('lock_timeout', '5000ms', true)", nativeQuery = true)
    String limitLockWaits();

    /**
     * Locks the encounter's Battle Map row, if it has one, until the transaction ends: deleting the encounter takes it
     * before cascading to its participants' tokens, the order a token move takes them in (the map, then its tokens),
     * so a move and a delete at once wait for each other instead of deadlocking (D246).
     */
    @Query(value = "SELECT CAST(id AS text) FROM battle_maps WHERE encounter_id = :encounterId FOR UPDATE",
            nativeQuery = true)
    List<String> lockBattleMap(@Param("encounterId") UUID encounterId);
}
