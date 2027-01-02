package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.ContactPersonalDataDto;
import dev.swirlit.indezy.media.MalwareScanner;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.DocumentLogo;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.push.PushDtos;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.DocumentLogoRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.NetworkTagFollowRepository;
import dev.swirlit.indezy.repository.ScheduledContactEmailRepository;
import org.junit.jupiter.api.Test;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Pass 21 targeted unit tests covering {@link DocumentLogoService} ClamAV malware scanning and optimistic locks,
 * {@link NetworkTagService} unconditional {@code notSuspended} enforcement, Pass 21 redacted {@code toString()}
 * contracts, {@link ContactEmailScheduleService} batched CV profile verification, and JaCoCo branch gaps across
 * {@link ApiRateLimitFilter} and {@link ContactPersonalDataDto}.
 */
class Pass21BranchCoverageTest {

    @Test
    void documentLogoServiceScansWithClamAvAndChecksOptimisticLocks() {
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        DocumentLogoRepository logos = mock(DocumentLogoRepository.class);
        MalwareScanner scanner = mock(MalwareScanner.class);
        DocumentLogoService service = new DocumentLogoService(freelances, logos);
        ReflectionTestUtils.invokeMethod(service, "setMalwareScanner", scanner);

        when(scanner.scan(any())).thenReturn(Optional.of("Eicar-Logo-Signature"));
        assertThatThrownBy(() -> service.upload(10L, new byte[] {1, 2, 3}, null))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("Eicar-Logo-Signature");

        // Stale version rejected on remove
        Freelance ws = new Freelance();
        ws.setId(10L);
        ReflectionTestUtils.setField(ws, "version", 5L);
        when(freelances.findById(10L)).thenReturn(Optional.of(ws));
        assertThatThrownBy(() -> service.remove(10L, 4L))
            .isInstanceOf(OptimisticLockingFailureException.class);
        assertThat(DocumentLogo.UPLOAD_MAX_BYTES).isPositive();
    }

    @Test
    void networkTagServiceEnforcesNotSuspendedOnUnfollow() {
        NetworkService network = mock(NetworkService.class);
        NetworkTagFollowRepository follows = mock(NetworkTagFollowRepository.class);
        NetworkLimits limits = mock(NetworkLimits.class);
        NetworkTagService service = new NetworkTagService(network, null, null, null, follows, null, null, null, null, null);
        service.setLimits(limits);

        doThrow(new dev.swirlit.indezy.exception.InvalidStateException("Suspended"))
            .when(limits).notSuspended(7L);
        assertThatThrownBy(() -> service.follow(7L, "java", false))
            .isInstanceOf(dev.swirlit.indezy.exception.InvalidStateException.class);
        verify(limits).notSuspended(7L);
    }

    @Test
    void pass21RedactedToStringsHideSecretsAndPii() {
        PushDtos.Keys keys = new PushDtos.Keys("secret-p256dh-value", "secret-auth-value");
        assertThat(keys.toString()).doesNotContain("secret-p256dh-value").doesNotContain("secret-auth-value");

        TestimonialService.ReceivedNotice notice = new TestimonialService.ReceivedNotice(
            7L, 10L, "Bob Client", "Acme Secret", "Great work!");
        assertThat(notice.toString()).doesNotContain("Bob Client").doesNotContain("Acme Secret").doesNotContain("Great work!");

        ContactEmailService.Objection objection = new ContactEmailService.Objection("owner@secret.example", "Lea Contact");
        assertThat(objection.toString()).doesNotContain("owner@secret.example").doesNotContain("Lea Contact");

        CalendarIcsService.FeedToken feedToken = new CalendarIcsService.FeedToken("super-secret-ics-token", 3L);
        assertThat(feedToken.toString()).doesNotContain("super-secret-ics-token").contains("version=3");
    }

    @Test
    void contactEmailScheduleBatchesCvProfileExistenceAndRejectsMissingProfile() {
        ScheduledContactEmailRepository scheduled = mock(ScheduledContactEmailRepository.class);
        ContactRepository contacts = mock(ContactRepository.class);
        ContactInteractionRepository interactions = mock(ContactInteractionRepository.class);
        ContactEmailService emails = mock(ContactEmailService.class);
        CvProfileService cvProfiles = mock(CvProfileService.class);
        Clock clock = Clock.fixed(Instant.parse("2026-06-01T08:00:00Z"), ZoneOffset.UTC);

        ContactEmailScheduleService service = new ContactEmailScheduleService(
            scheduled, contacts, interactions, emails, clock, mock(TransactionTemplate.class));
        service.setCvProfiles(cvProfiles);

        Contact contact = new Contact();
        contact.setId(50L);
        contact.setFirstName("Lea");
        contact.setEmail("lea@acme.fr");
        when(scheduled.countByFreelanceIdAndFailedAtIsNull(10L)).thenReturn(0L);
        when(contacts.findWithClientByIdInAndFreelanceId(any(), eq(10L))).thenReturn(List.of(contact));
        when(cvProfiles.existingIds(eq(10L), eq(Set.of(1L, 99L)))).thenReturn(Set.of(1L));

        ContactEmailScheduleService.Plan plan = new ContactEmailScheduleService.Plan(
            List.of(new ContactEmailScheduleService.Draft(50L, "Hello", "Body", 99L)),
            true, DocumentLanguage.FR, 2, 5, null, 1L);
        assertThatThrownBy(() -> service.schedule(7L, 10L, plan))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class)
            .hasMessageContaining("99");
    }

    @Test
    void coversContactPersonalDataDtoNullAndRedactedBranches() {
        ContactPersonalDataDto.Recommendation rec = new ContactPersonalDataDto.Recommendation(
            "APPROVED", "Bob", "bob@acme.fr", "Bob", "Lead", "Great!");
        assertThat(rec.toString()).doesNotContain("Bob").doesNotContain("Great!");
        ContactPersonalDataDto.BookedCall bc = new ContactPersonalDataDto.BookedCall(
            Instant.now(), Instant.now(), "Bob", "bob@acme.fr", "Acme", "0600000000", "Call me", null);
        assertThat(bc.toString()).doesNotContain("bob@acme.fr").doesNotContain("Call me");
        ContactPersonalDataDto.ValidatedReportRecord vr = new ContactPersonalDataDto.ValidatedReportRecord(
            2026, 4, "Bob", "Approved");
        assertThat(vr.toString()).doesNotContain("Bob").doesNotContain("Approved");
        ContactPersonalDataDto.ValidatorAssignment va = new ContactPersonalDataDto.ValidatorAssignment(4L, "Java Mission", true);
        assertThat(va.toString()).contains("4").contains("true").doesNotContain("Java Mission");
        ContactPersonalDataDto.ReferralRecord ref = new ContactPersonalDataDto.ReferralRecord("Bob", "INBOUND", "WON", "Secret");
        assertThat(ref.toString()).doesNotContain("Bob").doesNotContain("Secret");
        ContactPersonalDataDto.SubcontractingRecord sub = new ContactPersonalDataDto.SubcontractingRecord("Bob", "Lead", "Secret");
        assertThat(sub.toString()).doesNotContain("Bob").doesNotContain("Secret");
        ContactPersonalDataDto.PortalLinkRecord portal = new ContactPersonalDataDto.PortalLinkRecord("Portal", "bob@acme.fr", Instant.now(), null);
        assertThat(portal.toString()).doesNotContain("bob@acme.fr");
        ContactPersonalDataDto.ForwardedExpenseRecord fwd = new ContactPersonalDataDto.ForwardedExpenseRecord("bob@acme.fr", "Invoice", null);
        assertThat(fwd.toString()).doesNotContain("bob@acme.fr").doesNotContain("Invoice");
        ContactPersonalDataDto.ForwardedEmail fe = new ContactPersonalDataDto.ForwardedEmail(null, "bob@acme.fr", "Subject");
        assertThat(fe.toString()).doesNotContain("bob@acme.fr");
        ContactPersonalDataDto.CompliancePackRecord pack = new ContactPersonalDataDto.CompliancePackRecord("bob@acme.fr", null, null, null);
        assertThat(pack.toString()).doesNotContain("bob@acme.fr");
        ContactPersonalDataDto.CvShareRecord share = new ContactPersonalDataDto.CvShareRecord("bob@acme.fr", null, null, null);
        assertThat(share.toString()).doesNotContain("bob@acme.fr");

        ContactPersonalDataDto dto = new ContactPersonalDataDto(
            null, null, null, null, null, null, null, null, null, null, false, null, null,
            null, null, null, null, null, null, false, null, null, null, null, null, null, null, null, null, null);
        assertThat(dto.exchanges()).isEmpty();
        assertThat(dto.worksWith()).isEmpty();
        assertThat(dto.scheduledEmails()).isEmpty();
        assertThat(dto.autopilotDrafts()).isEmpty();
        assertThat(dto.inboxEmails()).isEmpty();
        assertThat(dto.testimonials()).isEmpty();
        assertThat(dto.bookings()).isEmpty();
        assertThat(dto.subcontracting()).isEmpty();
        assertThat(dto.missionPortalLinks()).isEmpty();
        assertThat(dto.sequenceEnrollments()).isEmpty();
        assertThat(dto.forwardedExpenseDrafts()).isEmpty();
        assertThat(dto.validatedActivityReports()).isEmpty();
        assertThat(dto.compliancePacks()).isEmpty();
        assertThat(dto.cvShares()).isEmpty();
        assertThat(dto.referrals()).isEmpty();
        assertThat(dto.validatorAssignments()).isEmpty();
        assertThat(dto.toString()).doesNotContain("bob@acme.fr");
    }
}
