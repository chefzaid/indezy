package dev.swirlit.indezy.model;

import jakarta.persistence.Index;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.Setter;

/** A member in a community: a moderator or not; a member its moderators removed stays listed, kept from joining again. */
@Entity
@Table(name = "network_community_members",
    uniqueConstraints = @UniqueConstraint(name = "uk_network_community_members", columnNames = {"community_id", "user_id"}), indexes = {
    @Index(name = "idx_network_community_members_user", columnList = "user_id"),
    @Index(name = "idx_network_community_members_user_removed", columnList = "user_id, removed"),
    @Index(name = "idx_network_community_members_active", columnList = "removed, pending, community_id"),
    @Index(name = "idx_network_community_members_comm_removed_created", columnList = "community_id, removed, created_at"),
    @Index(name = "idx_network_community_members_comm_removed_updated", columnList = "community_id, removed, updated_at")
})
@Getter
@Setter
public class NetworkCommunityMember extends BaseEntity {

    @Column(name = "community_id", nullable = false)
    private Long communityId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "moderator", nullable = false)
    private boolean moderator;

    /** Asked to join a private community, waiting for its moderators: not in it yet. None reads as in. */
    @Column(name = "pending")
    private Boolean pending;

    /** Removed by its moderators: no longer in it, and cannot join again. */
    @Column(name = "removed", nullable = false)
    private boolean removed;

    public boolean isPending() {
        return Boolean.TRUE.equals(pending);
    }
}
