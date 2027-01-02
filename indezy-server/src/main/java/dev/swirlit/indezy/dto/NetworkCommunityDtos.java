package dev.swirlit.indezy.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

/** The member network's communities, as the API reads and writes them. */
public final class NetworkCommunityDtos {

    private NetworkCommunityDtos() {
    }

    /**
     * A community as a member reads it: how many are in it, whether they are, whether they moderate it, whether it is private
     * (joined on request, read by its members) and whether they asked to join it.
     */
    public record Community(String slug, String name, String description, int members, boolean joined, boolean moderator,
                            boolean privateCommunity, boolean requested, Long version) {
    }

    /** A community's page: the community, its moderators, whether the reader created it or administers the network, and optional pinned post ID. */
    public record Page(Community community, List<NetworkDtos.MemberCard> moderators, boolean creator, Long pinnedPostId) {

        public Page {
            moderators = List.copyOf(moderators);
        }

        public Page(Community community, List<NetworkDtos.MemberCard> moderators, boolean creator) {
            this(community, moderators, creator, null);
        }
    }

    /** A community to create, or its name and description changed. */
    public record NewCommunity(@NotBlank @Size(max = 60) String name, @Size(max = 500) String description, Boolean privateCommunity, Long version) {

        public NewCommunity(String name, String description) {
            this(name, description, null, null);
        }

        public NewCommunity(String name, String description, Boolean privateCommunity) {
            this(name, description, privateCommunity, null);
        }
    }

    /** A post in a community. */
    public record NewCommunityPost(@NotBlank @Size(max = 3000) String text) {
    }

    /** A member of a community, for its moderators: their card and whether they moderate it. */
    public record CommunityMember(NetworkDtos.MemberCard card, boolean moderator, Long version) {
        public CommunityMember(NetworkDtos.MemberCard card, boolean moderator) {
            this(card, moderator, null);
        }
    }
}
