package com.tabletophelper.campaign;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface CampaignRepository extends JpaRepository<Campaign, UUID> {

    Optional<Campaign> findByInviteCode(String inviteCode);

    boolean existsByDmId(UUID dmId);

    /**
     * Deletes the campaign's row alone, leaving the rest to the database (V42, D245): its memberships, encounters,
     * participants, combat logs and commands go by ON DELETE CASCADE, and its characters are kept, their campaign set
     * to null. A bulk delete, so Hibernate cascades nothing and nulls no foreign key itself; the persistence context
     * is flushed first and cleared after, as it would hold rows the database removed.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM Campaign c WHERE c.id = :campaignId")
    int deleteCampaignById(@Param("campaignId") UUID campaignId);
}
