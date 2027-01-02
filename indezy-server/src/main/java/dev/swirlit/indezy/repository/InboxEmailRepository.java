package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.InboxEmail;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface InboxEmailRepository extends JpaRepository<InboxEmail, Long> {

    boolean existsByEmailId(String emailId);

    /** The workspace's latest forwarded emails, newest first. */
    List<InboxEmail> findTop20ByFreelanceIdOrderByCreatedAtDescIdDesc(Long freelanceId);

    /** For the account's data export. */
    java.util.List<dev.swirlit.indezy.model.InboxEmail> findByFreelanceIdOrderByCreatedAtAsc(Long freelanceId);

    List<InboxEmail> findByContactIdOrderByCreatedAtDesc(Long contactId);

    List<InboxEmail> findByFreelanceIdAndSenderIgnoreCaseOrderByCreatedAtDesc(Long freelanceId, String sender);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE InboxEmail e SET e.contactId = NULL, e.sender = NULL, e.subject = NULL WHERE e.contactId IN :contactIds")
    int anonymizeContacts(@Param("contactIds") Collection<Long> contactIds);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE InboxEmail e SET e.contactId = NULL, e.sender = NULL, e.subject = NULL " +
        "WHERE e.freelanceId = :freelanceId AND LOWER(e.sender) IN :emails")
    int anonymizeBySenders(@Param("freelanceId") Long freelanceId, @Param("emails") Collection<String> emails);

    @Modifying(flushAutomatically = true)
    @Query("UPDATE InboxEmail e SET e.projectId = NULL WHERE e.projectId = :projectId")
    int clearProject(@Param("projectId") Long projectId);
}
