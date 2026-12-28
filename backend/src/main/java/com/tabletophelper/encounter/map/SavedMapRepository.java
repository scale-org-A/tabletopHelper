package com.tabletophelper.encounter.map;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SavedMapRepository extends JpaRepository<SavedMap, UUID> {

    /** The campaign's map library, by name whatever its case. */
    @Query("SELECT s FROM SavedMap s WHERE s.campaignId = :campaignId ORDER BY lower(s.name), s.id")
    List<SavedMap> findLibrary(@Param("campaignId") UUID campaignId);

    Optional<SavedMap> findByIdAndCampaignId(UUID id, UUID campaignId);

    long countByCampaignId(UUID campaignId);

    /** Whether one of the campaign's saved maps has the name, whatever its case. */
    @Query("SELECT count(s) > 0 FROM SavedMap s WHERE s.campaignId = :campaignId AND lower(s.name) = lower(:name)")
    boolean nameTaken(@Param("campaignId") UUID campaignId, @Param("name") String name);

    /** Whether another of the campaign's saved maps than this one has the name, whatever its case. */
    @Query("""
            SELECT count(s) > 0 FROM SavedMap s
            WHERE s.campaignId = :campaignId AND lower(s.name) = lower(:name) AND s.id <> :savedMapId""")
    boolean nameTakenByAnother(@Param("campaignId") UUID campaignId, @Param("name") String name,
                               @Param("savedMapId") UUID savedMapId);

    /**
     * Holds a lock on the campaign's map library until the transaction ends, so two saves at once are checked against
     * the library's size and names one after the other. The key is the campaign's ID folded to 64 bits; two campaigns
     * that share one only wait for each other.
     */
    @Query(value = "SELECT 1 FROM pg_advisory_xact_lock(:key)", nativeQuery = true)
    Integer lockLibrary(@Param("key") long key);
}
