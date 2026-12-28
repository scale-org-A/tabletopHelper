package com.tabletophelper.encounter.map;

import com.tabletophelper.rules.grid.CreatureSize;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.Instant;
import java.util.UUID;

/**
 * A participant's token on its encounter's Battle Map (D246, V43): the cell of its top-left square, or of its centre
 * hex on a hex grid, in the grid's offset coordinates; the size it was placed with; for a Tiny creature the quarter of
 * its square it takes, 0 to 3 from the top left, clockwise; and the map's version at its last change.
 */
@Entity
@Table(name = "map_tokens")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MapToken {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "map_id", nullable = false, updatable = false)
    private UUID mapId;

    @Column(name = "participant_id", nullable = false, unique = true, updatable = false)
    private UUID participantId;

    @Column(name = "cell_x", nullable = false)
    private int cellX;

    @Column(name = "cell_y", nullable = false)
    private int cellY;

    @Enumerated(EnumType.STRING)
    @Column(length = 12, nullable = false)
    private CreatureSize size;

    private Integer quarter;

    @Column(nullable = false)
    private long version;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
