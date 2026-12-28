package com.tabletophelper.encounter.map;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface MapTokenRepository extends JpaRepository<MapToken, UUID> {

    List<MapToken> findByMapId(UUID mapId);

    Optional<MapToken> findByParticipantId(UUID participantId);
}
