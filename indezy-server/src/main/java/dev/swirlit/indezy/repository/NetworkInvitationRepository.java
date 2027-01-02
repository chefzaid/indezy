package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.NetworkInvitation;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface NetworkInvitationRepository extends JpaRepository<NetworkInvitation, Long> {

    Optional<NetworkInvitation> findByToken(String token);

    Optional<NetworkInvitation> findFirstByInviterIdAndEmailHash(Long inviterId, String emailHash);

    List<NetworkInvitation> findByEmailHashAndJoinedAtIsNull(String emailHash);

    long countByInviterIdAndCreatedAtAfter(Long inviterId, LocalDateTime since);

    long countByInviterIdAndResentAtAfter(Long inviterId, LocalDateTime since);

    /** For the account's data export. */
    List<NetworkInvitation> findByInviterIdOrderByCreatedAtAsc(Long inviterId);

    /** For the member's sent-invitations overview, newest first. */
    List<NetworkInvitation> findByInviterIdOrderByCreatedAtDescIdDesc(Long inviterId);

    Optional<NetworkInvitation> findByIdAndInviterId(Long id, Long inviterId);

    boolean existsByContactId(Long contactId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE NetworkInvitation i SET i.contactId = NULL WHERE i.contactId IN :contactIds")
    int clearContact(@Param("contactIds") Collection<Long> contactIds);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM NetworkInvitation i WHERE i.contactId IN :contactIds")
    int deleteByContactIdIn(@Param("contactIds") Collection<Long> contactIds);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM NetworkInvitation i WHERE i.inviterId = :inviterId AND i.emailHash IN :emailHashes")
    int deleteByInviterIdAndEmailHashIn(@Param("inviterId") Long inviterId, @Param("emailHashes") Collection<String> emailHashes);
}
