package com.tabletophelper.encounter.map;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.Instant;
import java.util.UUID;

/**
 * The DM's picture for a bestiary monster in one campaign (D246, V45): every token of that monster in the campaign's
 * encounters shows it in place of its creature-type icon. A token image, stored as uploaded in the image module.
 */
@Entity
@Table(name = "monster_images")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MonsterImage {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "campaign_id", nullable = false, updatable = false)
    private UUID campaignId;

    @Column(name = "monster_id", nullable = false, updatable = false)
    private UUID monsterId;

    @Column(name = "image_id", nullable = false)
    private UUID imageId;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
