package dev.swirlit.indezy.model;

import dev.swirlit.indezy.model.enums.OfferPricingKind;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * Precomputed aggregate for a cross-ESN duplicate-mission cluster (same underlying end-client mission
 * reposted by multiple distinct intermediaries). Read in O(1) by cluster key during offer search.
 */
@Entity
@Table(name = "offer_clusters", indexes = {
    @Index(name = "idx_offer_clusters_updated_at", columnList = "updated_at")
})
@Getter
@Setter
public class OfferCluster {

    @Id
    @Column(name = "cluster_key", nullable = false, length = 64)
    private String clusterKey;

    @Column(name = "canonical_title", nullable = false, length = 300)
    private String canonicalTitle;

    @Column(name = "city_key", length = 120)
    private String cityKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "pricing_kind", nullable = false, length = 20)
    private OfferPricingKind pricingKind = OfferPricingKind.REGIE;

    @Column(name = "offer_count", nullable = false)
    private int offerCount;

    @Column(name = "publisher_count", nullable = false)
    private int publisherCount;

    @Column(name = "min_rate")
    private Integer minRate;

    @Column(name = "max_rate")
    private Integer maxRate;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
