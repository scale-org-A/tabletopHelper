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
 * A map in a campaign's map library (D246, V45): a Battle Map's setup under a name, unique in the campaign whatever its
 * case, without tokens. An encounter's map set up from it takes a copy of these settings.
 */
@Entity
@Table(name = "saved_maps")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SavedMap {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "campaign_id", nullable = false, updatable = false)
    private UUID campaignId;

    @Column(length = 80, nullable = false)
    private String name;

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

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
