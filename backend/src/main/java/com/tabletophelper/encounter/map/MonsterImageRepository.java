package com.tabletophelper.encounter.map;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface MonsterImageRepository extends JpaRepository<MonsterImage, UUID> {

    Optional<MonsterImage> findByCampaignIdAndMonsterId(UUID campaignId, UUID monsterId);

    List<MonsterImage> findByCampaignIdAndMonsterIdIn(UUID campaignId, Collection<UUID> monsterIds);
}
