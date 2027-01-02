package dev.swirlit.indezy.dto;

import java.time.LocalDateTime;

/** Invitations to the member network, as the API reads them. */
public final class NetworkInvitationDtos {

    private NetworkInvitationDtos() {
    }

    /** Where a contact stands toward the network. */
    public enum Standing {
        /** The contact has no email address. */
        NO_EMAIL,
        /** Never invited by the reader, and invitable. */
        INVITABLE,
        /** Invited by the reader, not yet a member. */
        INVITED,
        /** Already a member: their page's handle given. */
        MEMBER,
        /** Declined every invitation to the network. */
        DECLINED,
        /** Contact is flagged Do Not Contact or anonymized. */
        DO_NOT_CONTACT
    }

    /** A contact's standing, when the reader invited them, their handle once a member, and the invitation id and version if invited. */
    public record ContactStanding(Standing standing, LocalDateTime invitedAt, String handle, Long invitationId, Long invitationVersion) {

        public ContactStanding(Standing standing, LocalDateTime invitedAt, String handle) {
            this(standing, invitedAt, handle, null, null);
        }

        public ContactStanding(Standing standing, LocalDateTime invitedAt, String handle, Long invitationId) {
            this(standing, invitedAt, handle, invitationId, null);
        }

        @Override
        public String toString() {
            return "ContactStanding[standing=" + standing + ", invitationId=" + invitationId + "]";
        }
    }

    /** An invitation sent by the current member, shown in their sent-invitations overview. */
    public record SentInvitation(Long id, Long contactId, String contactName, String companyName,
                                 LocalDateTime invitedAt, LocalDateTime resentAt, LocalDateTime joinedAt,
                                 boolean declined, boolean canResend, Long version) {
        @Override
        public String toString() {
            return "SentInvitation[id=" + id + ", contactId=" + contactId + ", declined=" + declined + ", canResend=" + canResend + "]";
        }
    }

    /** An invitation as the person invited reads it from its link: who invites, and whether they declined. */
    public record PublicInvitation(String inviter, boolean declined) {
        @Override
        public String toString() {
            return "PublicInvitation[declined=" + declined + "]";
        }
    }
}
