package com.tabletophelper.encounter;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface CombatLogRepository extends JpaRepository<CombatLog, UUID> {

    /**
     * The encounter's log, oldest first. Entries one command writes can share a timestamp, so the order they were
     * inserted in settles theirs, the same on every read: the broadcast sends only new entries, and a reordered start
     * would send the whole log again, or leave a copy loaded over REST in another order (D246).
     */
    List<CombatLog> findByEncounterIdOrderByCreatedAtAscSeqAsc(UUID encounterId);

    /** How many entries each of the combat commands wrote (M14), as pairs of command ID and count. */
    @Query("select l.commandId, count(l) from CombatLog l where l.commandId in :commandIds group by l.commandId")
    List<Object[]> countByCommand(@Param("commandIds") Collection<UUID> commandIds);

    /** The entries a combat command wrote, oldest first (M14). */
    List<CombatLog> findByCommandIdOrderByCreatedAtAscSeqAsc(UUID commandId);
}
