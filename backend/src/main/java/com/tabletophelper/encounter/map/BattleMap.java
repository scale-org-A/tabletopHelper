package com.tabletophelper.encounter.map;

import com.tabletophelper.rules.grid.CoverageRule;
import com.tabletophelper.rules.grid.DiagonalRule;
import com.tabletophelper.rules.grid.GridType;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.Instant;
import java.util.UUID;

/**
 * An encounter's Battle Map (D246, V43): its grid, its size in cells, the rules it measures by, and a plain background
 * or an uploaded image with the grid's cell size and offset in that image's pixels. {@code version} counts every change
 * to the map and its tokens, each token taking the count its own change reached, so a client drops a message older than
 * what it holds. It isn't an optimistic lock: the last move wins.
 */
@Entity
@Table(name = "battle_maps")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BattleMap {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "encounter_id", nullable = false, unique = true, updatable = false)
    private UUID encounterId;

    @Enumerated(EnumType.STRING)
    @Column(name = "grid_type", length = 12, nullable = false)
    private GridType gridType;

    @Column(name = "width_cells", nullable = false)
    private int widthCells;

    @Column(name = "height_cells", nullable = false)
    private int heightCells;

    @Enumerated(EnumType.STRING)
    @Column(name = "diagonal_rule", length = 16, nullable = false)
    private DiagonalRule diagonalRule;

    @Enumerated(EnumType.STRING)
    @Column(name = "coverage_rule", length = 16, nullable = false)
    private CoverageRule coverageRule;

    @Column(name = "background_image_id")
    private UUID backgroundImageId;

    @Column(name = "cell_size_px", nullable = false)
    private double cellSizePx;

    @Column(name = "offset_x_px", nullable = false)
    private double offsetXPx;

    @Column(name = "offset_y_px", nullable = false)
    private double offsetYPx;

    @Column(nullable = false)
    private long version;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** Counts a change to the map or one of its tokens, and returns the count reached. */
    public long nextVersion() {
        version += 1;
        return version;
    }
}
