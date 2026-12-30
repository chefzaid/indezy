package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.TestimonialDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Testimonial;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.TestimonialStatus;
import dev.swirlit.indezy.model.enums.WebhookEvent;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.TestimonialRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.util.Tokens;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestimonialServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-14T10:00:00Z");

    private final TestimonialRepository repository = mock(TestimonialRepository.class);
    private final ContactRepository contacts = mock(ContactRepository.class);
    private final FreelanceRepository freelances = mock(FreelanceRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final TestimonialService service = new TestimonialService(repository, contacts, freelances, users, Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void setUp() {
        when(repository.save(any(Testimonial.class))).thenAnswer(invocation -> invocation.getArgument(0));
        Freelance alice = new Freelance();
        alice.setFirstName("Alice");
        alice.setLastName(" ");
        alice.setEmail("alice@example.com");
        when(freelances.findById(1L)).thenReturn(Optional.of(alice));
        User user = new User();
        user.setEmail("alice@example.com");
        when(users.findByEmail("alice@example.com")).thenReturn(Optional.of(user));
    }

    private Testimonial stored(String token, TestimonialStatus status, Instant expiresAt) {
        Testimonial testimonial = new Testimonial();
        testimonial.setFreelanceId(1L);
        testimonial.setRecipientName("Léa");
        testimonial.setStatus(status);
        testimonial.setExpiresAt(expiresAt);
        when(repository.findByTokenHash(Tokens.sha256Hex(token))).thenReturn(Optional.of(testimonial));
        return testimonial;
    }

    @Test
    void asksThirtyDaysAndNoMoreThanFiftyAtOnce() {
        TestimonialDtos.Link link = service.request(1L, new TestimonialDtos.Request(null, " Paul "));
        assertThat(link.token()).isNotBlank();
        assertThat(link.testimonial().recipientName()).isEqualTo("Paul");
        assertThat(link.testimonial().expiresAt()).isEqualTo(NOW.plus(TestimonialService.LINK_VALIDITY));

        when(repository.countByFreelanceIdAndStatus(1L, TestimonialStatus.REQUESTED)).thenReturn((long) TestimonialService.MAX_OPEN_REQUESTS);
        assertThatThrownBy(() -> service.request(1L, new TestimonialDtos.Request(null, "Paul"))).isInstanceOf(InvalidStateException.class);
    }

    @Test
    void refusesAnUnknownContactAndAStatusOtherThanShownOrHidden() {
        when(contacts.findById(9L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.request(1L, new TestimonialDtos.Request(9L, null))).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.request(1L, new TestimonialDtos.Request(null, null))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.setStatus(1L, 3L, TestimonialStatus.RECEIVED)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void opensAnExpiredLinkOnlyOnceAnsweredAndRefusesAnOverlongOrBlankToken() {
        stored("expired", TestimonialStatus.REQUESTED, NOW.minusSeconds(1));
        assertThatThrownBy(() -> service.open("expired")).isInstanceOf(ResourceNotFoundException.class);
        stored("answered", TestimonialStatus.APPROVED, NOW.minusSeconds(1));
        assertThat(service.open("answered")).isEqualTo(new TestimonialDtos.PublicRequest("Alice", "Léa", true));
        assertThatThrownBy(() -> service.open(" ")).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.open(null)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.open("x".repeat(129))).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void keepsTheAnswerTrimmedAndNamesNoFreelancerWithoutAWorkspace() {
        Testimonial testimonial = stored("open", TestimonialStatus.REQUESTED, NOW.plusSeconds(60));
        service.answer("open", new TestimonialDtos.Answer(" Léa Martin ", " ", " Un consultant rigoureux et très fiable. ", true));
        assertThat(testimonial.getAuthorName()).isEqualTo("Léa Martin");
        assertThat(testimonial.getAuthorTitle()).isNull();
        assertThat(testimonial.getText()).isEqualTo("Un consultant rigoureux et très fiable.");
        assertThat(testimonial.getReceivedAt()).isEqualTo(NOW);

        testimonial.setFreelanceId(2L);
        when(freelances.findById(2L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.open("open")).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void refusesOpeningOrAnsweringWhenOwnerIsDisabledOrDeleted() {
        stored("disabled", TestimonialStatus.REQUESTED, NOW.plusSeconds(60));
        User disabled = new User();
        disabled.setEmail("alice@example.com");
        disabled.setDisabledAt(java.time.LocalDateTime.ofInstant(NOW, ZoneOffset.UTC));
        when(users.findByEmail("alice@example.com")).thenReturn(Optional.of(disabled));

        assertThatThrownBy(() -> service.open("disabled")).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.answer("disabled",
            new TestimonialDtos.Answer("Léa Martin", null, "Un consultant rigoureux et très fiable.", true)))
            .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void requestsForContactExternalAndEnforcesDailyEmailLimit() {
        Freelance owner = new Freelance();
        owner.setId(1L);
        Contact contact = new Contact();
        contact.setId(5L);
        contact.setFreelance(owner);
        contact.setFirstName("Claire");
        contact.setLastName("Dupont");
        contact.setEmail(" CLAIRE@ACME.FR ");
        when(contacts.findById(5L)).thenReturn(Optional.of(contact));
        TestimonialDtos.Link contactLink = service.request(1L, new TestimonialDtos.Request(5L, null));
        assertThat(contactLink.testimonial().recipientName()).isEqualTo("Claire Dupont");
        assertThat(contactLink.testimonial().recipientEmail()).isEqualTo("claire@acme.fr");

        // Blank contact name rejected
        Contact nameless = new Contact();
        nameless.setId(6L);
        nameless.setFreelance(owner);
        nameless.setFirstName(" ");
        nameless.setLastName(null);
        when(contacts.findById(6L)).thenReturn(Optional.of(nameless));
        assertThatThrownBy(() -> service.request(1L, new TestimonialDtos.Request(6L, null)))
            .isInstanceOf(IllegalArgumentException.class);

        // External request requires firstName, lastName, and email
        assertThatThrownBy(() -> service.request(1L, new TestimonialDtos.Request(null, null, "Marc", null, "m@x.fr")))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.request(1L, new TestimonialDtos.Request(null, null, null, "Roi", "m@x.fr")))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.request(1L, new TestimonialDtos.Request(null, null, "Marc", "Roi", " ")))
            .isInstanceOf(IllegalArgumentException.class);
        TestimonialDtos.Link ext = service.request(1L, new TestimonialDtos.Request(null, null, "Marc", "Roi", "Marc@X.FR"));
        assertThat(ext.testimonial().recipientName()).isEqualTo("Marc Roi");
        assertThat(ext.testimonial().recipientEmail()).isEqualTo("marc@x.fr");

        when(repository.countByFreelanceIdAndRecipientEmailIsNotNullAndCreatedAtAfter(eq(1L), any()))
            .thenReturn((long) TestimonialService.MAX_EMAILED_A_DAY);
        assertThatThrownBy(() -> service.request(1L, new TestimonialDtos.Request(null, null, "Marc", "Roi", "marc@x.fr")))
            .isInstanceOf(InvalidStateException.class);
    }

    @Test
    void importsIdempotentlyManagesStatusRenewsDeletesAndListsApproved() {
        Testimonial existing = new Testimonial();
        existing.setId(10L);
        existing.setFreelanceId(1L);
        existing.setAuthorName("Jean");
        existing.setText("Great partner on Kubernetes.");
        existing.setStatus(TestimonialStatus.HIDDEN);
        Testimonial partial = new Testimonial();
        partial.setId(11L);
        when(repository.findByFreelanceIdOrderByIdDesc(1L)).thenReturn(List.of(partial, existing));

        assertThat(service.list(1L)).hasSize(2);
        TestimonialDtos.Testimonial dup = service.importRecommendation(1L,
            new TestimonialDtos.ImportRequest(" jean ", "CTO", " Great partner on Kubernetes. "));
        assertThat(dup.id()).isEqualTo(10L);

        TestimonialDtos.Testimonial created = service.importRecommendation(1L,
            new TestimonialDtos.ImportRequest("Sofia", "VP Eng", "Delivered ahead of schedule on cloud migration."));
        assertThat(created.status()).isEqualTo(TestimonialStatus.HIDDEN);
        assertThat(created.authorTitle()).isEqualTo("VP Eng");

        // setStatus: missing, requested, optimistic lock, approved/hidden
        when(repository.findByIdAndFreelanceId(99L, 1L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.setStatus(1L, 99L, TestimonialStatus.APPROVED))
            .isInstanceOf(ResourceNotFoundException.class);

        Testimonial requested = new Testimonial();
        requested.setId(20L);
        requested.setFreelanceId(1L);
        requested.setStatus(TestimonialStatus.REQUESTED);
        requested.setVersion(2L);
        when(repository.findByIdAndFreelanceId(20L, 1L)).thenReturn(Optional.of(requested));
        assertThatThrownBy(() -> service.setStatus(1L, 20L, TestimonialStatus.APPROVED, 1L))
            .isInstanceOf(ObjectOptimisticLockingFailureException.class);
        assertThatThrownBy(() -> service.setStatus(1L, 20L, TestimonialStatus.APPROVED, 2L))
            .isInstanceOf(InvalidStateException.class);

        when(repository.saveAndFlush(any(Testimonial.class))).thenAnswer(inv -> inv.getArgument(0));
        when(repository.findByIdAndFreelanceId(10L, 1L)).thenReturn(Optional.of(existing));
        assertThat(service.setStatus(1L, 10L, TestimonialStatus.APPROVED).status()).isEqualTo(TestimonialStatus.APPROVED);

        // renew: non-requested rejected, email daily cap enforced, no-email succeeds
        assertThatThrownBy(() -> service.renew(1L, 10L)).isInstanceOf(InvalidStateException.class);
        requested.setRecipientEmail("a@b.fr");
        when(repository.countByFreelanceIdAndRecipientEmailIsNotNullAndCreatedAtAfter(eq(1L), any()))
            .thenReturn((long) TestimonialService.MAX_EMAILED_A_DAY);
        assertThatThrownBy(() -> service.renew(1L, 20L)).isInstanceOf(InvalidStateException.class);
        requested.setRecipientEmail(null);
        TestimonialDtos.Link renewed = service.renew(1L, 20L);
        assertThat(renewed.token()).isNotBlank();
        assertThat(renewed.testimonial().expiresAt()).isEqualTo(NOW.plus(TestimonialService.LINK_VALIDITY));

        // delete & approved
        service.delete(1L, 20L);
        verify(repository).delete(requested);
        when(repository.findByFreelanceIdAndStatusOrderByReceivedAtDesc(1L, TestimonialStatus.APPROVED))
            .thenReturn(List.of(existing));
        assertThat(service.approved(1L)).hasSize(1);
    }

    @Test
    void opensDefaultAuthorTitlePublishesWebhookAndBuildsReceivedNotice() {
        Client client = new Client();
        client.setCompanyName("Acme");
        Contact both = new Contact();
        both.setId(31L);
        both.setJobTitle("CTO");
        both.setClient(client);
        Contact jobOnly = new Contact();
        jobOnly.setId(32L);
        jobOnly.setJobTitle("Lead");
        Contact companyOnly = new Contact();
        companyOnly.setId(33L);
        companyOnly.setClient(client);
        when(contacts.findById(31L)).thenReturn(Optional.of(both));
        when(contacts.findById(32L)).thenReturn(Optional.of(jobOnly));
        when(contacts.findById(33L)).thenReturn(Optional.of(companyOnly));
        when(contacts.findById(34L)).thenReturn(Optional.empty());

        Testimonial testimonial = stored("t1", TestimonialStatus.REQUESTED, NOW.plusSeconds(60));
        testimonial.setContactId(31L);
        assertThat(service.open("t1").authorTitle()).isEqualTo("CTO, Acme");
        testimonial.setContactId(32L);
        assertThat(service.open("t1").authorTitle()).isEqualTo("Lead");
        testimonial.setContactId(33L);
        assertThat(service.open("t1").authorTitle()).isEqualTo("Acme");
        testimonial.setContactId(34L);
        assertThat(service.open("t1").authorTitle()).isNull();
        testimonial.setAuthorTitle("Saved Title");
        assertThat(service.open("t1").authorTitle()).isEqualTo("Saved Title");

        WebhookPublisher webhooks = mock(WebhookPublisher.class);
        service.setWebhooks(webhooks);
        service.answer("t1", new TestimonialDtos.Answer("Léa", "CTO", "Excellent engineering partner.", true));
        verify(webhooks).publish(eq(1L), eq(WebhookEvent.TESTIMONIAL_RECEIVED), any());
        assertThat(service.receivedNotice("t1")).isPresent();

        assertThatThrownBy(() -> service.answer("t1", new TestimonialDtos.Answer("Léa", "CTO", "Second try rejected.", true)))
            .isInstanceOf(InvalidStateException.class);
        testimonial.setStatus(TestimonialStatus.APPROVED);
        assertThat(service.receivedNotice("t1")).isEmpty();
    }

    @Test
    void coversBlankExternalRequestImportTextMismatchAndEmailedRenewUnderLimit() {
        // Request with null contactId and all external recipient fields null -> rejected
        assertThatThrownBy(() -> service.request(1L, new TestimonialDtos.Request(null, null, null, null, null)))
            .isInstanceOf(IllegalArgumentException.class);

        // Import check against existing rows with same author & null text, and same author & different text
        Testimonial nullText = new Testimonial();
        nullText.setId(40L);
        nullText.setFreelanceId(1L);
        nullText.setAuthorName("Jean");
        nullText.setText(null);
        Testimonial diffText = new Testimonial();
        diffText.setId(41L);
        diffText.setFreelanceId(1L);
        diffText.setAuthorName("Jean");
        diffText.setText("Different quote.");
        when(repository.findByFreelanceIdOrderByIdDesc(1L)).thenReturn(List.of(nullText, diffText));
        TestimonialDtos.Testimonial imported = service.importRecommendation(1L,
            new TestimonialDtos.ImportRequest("Jean", "CTO", "Brand new recommendation text."));
        assertThat(imported.authorName()).isEqualTo("Jean");

        // Renew an emailed REQUESTED testimonial while under the daily email cap -> succeeds
        Testimonial emailedReq = new Testimonial();
        emailedReq.setId(42L);
        emailedReq.setFreelanceId(1L);
        emailedReq.setStatus(TestimonialStatus.REQUESTED);
        emailedReq.setRecipientEmail("client@acme.fr");
        when(repository.findByIdAndFreelanceId(42L, 1L)).thenReturn(Optional.of(emailedReq));
        when(repository.countByFreelanceIdAndRecipientEmailIsNotNullAndCreatedAtAfter(eq(1L), any())).thenReturn(0L);
        when(repository.saveAndFlush(any(Testimonial.class))).thenAnswer(inv -> inv.getArgument(0));
        assertThat(service.renew(1L, 42L).token()).isNotBlank();
    }
}
