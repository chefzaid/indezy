package dev.swirlit.indezy.service;

import dev.swirlit.indezy.admin.AdminProperties;
import dev.swirlit.indezy.dto.NetworkModerationDtos;
import dev.swirlit.indezy.dto.NetworkReviewDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.NetworkReview;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.AccountEventType;
import dev.swirlit.indezy.model.enums.NetworkNotificationType;
import dev.swirlit.indezy.model.enums.NetworkReviewKind;
import dev.swirlit.indezy.model.enums.NetworkReviewStatus;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.NetworkReviewRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NetworkReviewServiceTest {

    private final NetworkService network = mock(NetworkService.class);
    private final NetworkNotificationService notices = mock(NetworkNotificationService.class);
    private final NetworkReviewRepository reviews = mock(NetworkReviewRepository.class);
    private final ClientRepository clients = mock(ClientRepository.class);
    private final ContactRepository contacts = mock(ContactRepository.class);
    private final ProjectRepository projects = mock(ProjectRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final AccountEventService events = mock(AccountEventService.class);
    private final NetworkReviewService service = new NetworkReviewService(network, notices, reviews, clients, contacts,
        projects, users, new AdminProperties(List.of("admin@indezy.test")), events);

    private Freelance fl;
    private Client client;

    @BeforeEach
    void setUp() {
        fl = new Freelance();
        fl.setId(10L);
        client = new Client();
        client.setId(20L);
        client.setFreelance(fl);
        client.setCompanyName("Acme Corp");
        client.setIsFinal(true);
        when(clients.findById(20L)).thenReturn(Optional.of(client));
        when(reviews.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void loadsCompanyDeduplicatesAuthorsWritesPublishedAndHeldAndDeletes() {
        client.setSiren("552100554");
        NetworkReview r1 = new NetworkReview();
        r1.setId(1L);
        r1.setAuthorId(7L);
        r1.setPaymentRating(4);
        r1.setProcessRating(5);
        r1.setRateRating(4);
        r1.setText("Fast payment and clear process.");
        r1.setStatus(NetworkReviewStatus.PUBLISHED);
        NetworkReview r1Dup = new NetworkReview();
        r1Dup.setId(2L);
        r1Dup.setAuthorId(7L);
        r1Dup.setPaymentRating(1);
        r1Dup.setProcessRating(1);
        r1Dup.setRateRating(1);
        r1Dup.setText("Older dup");
        when(reviews.findByCompanyKeyInAndStatusOrderByUpdatedAtDescIdDesc(List.of("siren:552100554", "name:acme corp"),
            NetworkReviewStatus.PUBLISHED)).thenReturn(List.of(r1, r1Dup));
        when(reviews.findFirstByAuthorIdAndCompanyKeyIn(7L, List.of("siren:552100554", "name:acme corp")))
            .thenReturn(Optional.of(r1));
        when(projects.wonWith(10L, 20L)).thenReturn(true);

        NetworkReviewDtos.Company view = service.company(7L, 10L, 20L);
        assertThat(view.count()).isEqualTo(1);
        assertThat(view.paymentAverage()).isEqualTo(4.0);
        assertThat(view.mine().id()).isEqualTo(1L);

        // Cannot write without won mission
        when(projects.wonWith(10L, 20L)).thenReturn(false);
        assertThatThrownBy(() -> service.write(7L, 10L, 20L, new NetworkReviewDtos.Draft(4, 4, 4, "Good client overall.")))
            .isInstanceOf(InvalidStateException.class);

        // Cannot rewrite or delete a REMOVED review
        when(projects.wonWith(10L, 20L)).thenReturn(true);
        r1.setStatus(NetworkReviewStatus.REMOVED);
        assertThatThrownBy(() -> service.write(7L, 10L, 20L, new NetworkReviewDtos.Draft(4, 4, 4, "Good client overall.")))
            .isInstanceOf(InvalidStateException.class);
        assertThatThrownBy(() -> service.delete(7L, 10L, 20L)).isInstanceOf(InvalidStateException.class);

        // Write a held review (contains contact name) notifying author & active admin
        client.setSiren(null);
        client.setIsFinal(false);
        Contact c = new Contact();
        c.setFirstName("Jean");
        c.setLastName("Dupont");
        when(contacts.findByClientId(20L)).thenReturn(List.of(c));
        when(reviews.findByAuthorIdAndCompanyKey(7L, "name:acme corp")).thenReturn(Optional.empty());
        User admin = new User();
        admin.setId(99L);
        User deletedAdmin = new User();
        deletedAdmin.setId(98L);
        deletedAdmin.setDeletedAt(java.time.LocalDateTime.now());
        when(users.findByEmailsIgnoringCase(List.of("admin@indezy.test"))).thenReturn(List.of(admin, deletedAdmin));

        service.write(7L, 10L, 20L, new NetworkReviewDtos.Draft(3, 3, 3, "Worked with Jean Dupont on the project."));
        verify(notices).moderation(7L, NetworkNotificationType.REVIEW_HELD);
        verify(notices).moderation(99L, NetworkNotificationType.REVIEW_PENDING);
        verify(notices, never()).moderation(98L, NetworkNotificationType.REVIEW_PENDING);

        // Delete missing & existing review
        assertThatThrownBy(() -> service.delete(7L, 10L, 20L)).isInstanceOf(ResourceNotFoundException.class);
        r1.setStatus(NetworkReviewStatus.PUBLISHED);
        when(reviews.findByAuthorIdAndCompanyKey(7L, "name:acme corp")).thenReturn(Optional.of(r1));
        service.delete(7L, 10L, 20L);
        verify(reviews).delete(r1);
    }

    @Test
    void migratesLegacyKeysModeratesHeldReviewsAndExports() {
        // migrateNameKeyToSiren skips no-siren, blank name, and already-migrated author
        service.migrateNameKeyToSiren(client);
        client.setSiren("552100554");
        client.setCompanyName("   ");
        service.migrateNameKeyToSiren(client);

        client.setCompanyName("Acme Corp");
        NetworkReview legacy1 = new NetworkReview();
        legacy1.setAuthorId(1L);
        NetworkReview legacy2 = new NetworkReview();
        legacy2.setAuthorId(2L);
        when(reviews.findByCompanyKey("name:acme corp")).thenReturn(List.of(legacy1, legacy2));
        when(reviews.findByAuthorIdAndCompanyKey(1L, "siren:552100554")).thenReturn(Optional.empty());
        when(reviews.findByAuthorIdAndCompanyKey(2L, "siren:552100554")).thenReturn(Optional.of(new NetworkReview()));
        service.migrateNameKeyToSiren(client);
        assertThat(legacy1.getCompanyKey()).isEqualTo("siren:552100554");
        verify(reviews).save(legacy1);

        // readable, held, release (publish with edited text & reject), companyName, remove, export
        NetworkReview held = new NetworkReview();
        held.setId(5L);
        held.setAuthorId(7L);
        held.setCompanyName("Acme Corp");
        held.setKind(NetworkReviewKind.CLIENT);
        held.setPaymentRating(4);
        held.setProcessRating(4);
        held.setRateRating(4);
        held.setText("Original");
        held.setStatus(NetworkReviewStatus.HELD);
        held.setHeldReasons("PHONE,LINK");
        when(reviews.findById(5L)).thenReturn(Optional.of(held));
        assertThatThrownBy(() -> service.readable(7L, 5L)).isInstanceOf(ResourceNotFoundException.class);

        when(reviews.findByStatusOrderByUpdatedAtAscIdAsc(eq(NetworkReviewStatus.HELD), any())).thenReturn(List.of(held));
        List<NetworkReviewDtos.Held> heldList = service.held(id -> new NetworkModerationDtos.Party(id, "h", "N"));
        assertThat(heldList).hasSize(1);
        assertThat(heldList.get(0).reasons()).containsExactly("PHONE", "LINK");

        service.release(99L, 5L, new NetworkReviewDtos.Release(true, " Cleaned text "));
        assertThat(held.getStatus()).isEqualTo(NetworkReviewStatus.PUBLISHED);
        assertThat(held.getText()).isEqualTo("Cleaned text");
        assertThat(service.readable(7L, 5L)).isSameAs(held);

        held.setStatus(NetworkReviewStatus.HELD);
        service.release(99L, 5L, new NetworkReviewDtos.Release(false, null));
        assertThat(held.getStatus()).isEqualTo(NetworkReviewStatus.REJECTED);
        verify(events).record(eq(7L), eq(AccountEventType.NETWORK_SANCTIONED), any());

        assertThat(service.companyName(5L)).contains("Acme Corp");
        service.remove(5L);
        assertThat(held.getStatus()).isEqualTo(NetworkReviewStatus.REMOVED);

        when(reviews.findByAuthorId(7L)).thenReturn(List.of(held));
        assertThat(service.export(7L)).hasSize(1);

        // Wrong freelance owner rejected
        Freelance other = new Freelance();
        other.setId(99L);
        client.setFreelance(other);
        assertThatThrownBy(() -> service.company(7L, 10L, 20L)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void coversSingleKeyEmptyAdminsNullFieldsAndReleaseBranches() {
        NetworkReviewService noAdmins = new NetworkReviewService(network, notices, reviews, clients, contacts,
            projects, users, new AdminProperties(List.of()), events);

        // Missing client & null freelance on client -> 404
        when(clients.findById(999L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> noAdmins.company(7L, 10L, 999L)).isInstanceOf(ResourceNotFoundException.class);
        client.setFreelance(null);
        assertThatThrownBy(() -> noAdmins.company(7L, 10L, 20L)).isInstanceOf(ResourceNotFoundException.class);
        client.setFreelance(fl);

        // Single-key company with empty reviews -> null averages; non-null heldReasons in mine
        NetworkReview heldMine = new NetworkReview();
        heldMine.setId(30L);
        heldMine.setAuthorId(7L);
        heldMine.setStatus(NetworkReviewStatus.HELD);
        heldMine.setPaymentRating(4);
        heldMine.setProcessRating(4);
        heldMine.setRateRating(4);
        heldMine.setText("Pending review");
        heldMine.setHeldReasons("PHONE");
        when(reviews.findByCompanyKeyAndStatusOrderByUpdatedAtDescIdDesc("name:acme corp", NetworkReviewStatus.PUBLISHED))
            .thenReturn(List.of());
        when(reviews.findByAuthorIdAndCompanyKey(7L, "name:acme corp")).thenReturn(Optional.of(heldMine));
        NetworkReviewDtos.Company emptyView = noAdmins.company(7L, 10L, 20L);
        assertThat(emptyView.paymentAverage()).isNull();
        assertThat(emptyView.mine().heldReasons()).containsExactly("PHONE");

        // lookupKeys with siren + blank companyName -> single key; write clean published review + contacts with blank names + existing other review
        client.setSiren("552100554");
        client.setCompanyName("   ");
        when(projects.wonWith(10L, 20L)).thenReturn(true);
        Contact blankContact = new Contact();
        blankContact.setFirstName(" ");
        blankContact.setLastName(" ");
        Contact firstOnly = new Contact();
        firstOnly.setFirstName("Paul");
        firstOnly.setLastName(null);
        when(contacts.findByClientId(20L)).thenReturn(List.of(blankContact, firstOnly));
        NetworkReview ownExisting = new NetworkReview();
        ownExisting.setId(40L);
        ownExisting.setAuthorId(7L);
        ownExisting.setText("Previous text");
        ownExisting.setStatus(NetworkReviewStatus.PUBLISHED);
        NetworkReview otherCompanyReview = new NetworkReview();
        otherCompanyReview.setId(41L);
        otherCompanyReview.setAuthorId(7L);
        otherCompanyReview.setText("Different company review text");
        when(reviews.findByAuthorIdAndCompanyKey(7L, "siren:552100554")).thenReturn(Optional.of(ownExisting));
        when(reviews.findByAuthorId(7L)).thenReturn(List.of(ownExisting, otherCompanyReview));
        NetworkReview foreign = new NetworkReview();
        foreign.setId(42L);
        foreign.setAuthorId(88L);
        foreign.setPaymentRating(5);
        foreign.setProcessRating(5);
        foreign.setRateRating(5);
        foreign.setText("Great client");
        foreign.setStatus(NetworkReviewStatus.PUBLISHED);
        when(reviews.findByCompanyKeyAndStatusOrderByUpdatedAtDescIdDesc("siren:552100554", NetworkReviewStatus.PUBLISHED))
            .thenReturn(List.of(foreign));

        NetworkReviewDtos.Company pub = noAdmins.write(7L, 10L, 20L, new NetworkReviewDtos.Draft(5, 4, 5, "Smooth payments and clear feedback."));
        assertThat(pub.reviews().getFirst().mine()).isFalse();
        assertThat(ownExisting.getStatus()).isEqualTo(NetworkReviewStatus.PUBLISHED);

        // Held review with empty admins list (no admin notification)
        client.setCompanyName("Acme Corp");
        when(reviews.findFirstByAuthorIdAndCompanyKeyIn(7L, List.of("siren:552100554", "name:acme corp")))
            .thenReturn(Optional.of(ownExisting));
        when(reviews.findByCompanyKeyInAndStatusOrderByUpdatedAtDescIdDesc(List.of("siren:552100554", "name:acme corp"),
            NetworkReviewStatus.PUBLISHED)).thenReturn(List.of());
        noAdmins.write(7L, 10L, 20L, new NetworkReviewDtos.Draft(3, 3, 3, "Call 06 12 34 56 78 for info"));
        assertThat(ownExisting.getStatus()).isEqualTo(NetworkReviewStatus.HELD);

        // Dual-key delete succeeds, then missing throws
        noAdmins.delete(7L, 10L, 20L);
        verify(reviews).delete(ownExisting);
        when(reviews.findFirstByAuthorIdAndCompanyKeyIn(7L, List.of("siren:552100554", "name:acme corp")))
            .thenReturn(Optional.empty());
        assertThatThrownBy(() -> noAdmins.delete(7L, 10L, 20L)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void coversHeldWithoutReasonsAndReleaseBlankOrMissing() {
        NetworkReview noReasons = new NetworkReview();
        noReasons.setId(50L);
        noReasons.setAuthorId(7L);
        noReasons.setPaymentRating(4);
        noReasons.setProcessRating(4);
        noReasons.setRateRating(4);
        noReasons.setText("Keep me");
        noReasons.setStatus(NetworkReviewStatus.HELD);
        noReasons.setHeldReasons(null);
        when(reviews.findByStatusOrderByUpdatedAtAscIdAsc(eq(NetworkReviewStatus.HELD), any())).thenReturn(List.of(noReasons));
        assertThat(service.held(id -> new NetworkModerationDtos.Party(id, "h", "N")).getFirst().reasons()).isEmpty();

        when(reviews.findById(50L)).thenReturn(Optional.of(noReasons));
        service.release(99L, 50L, new NetworkReviewDtos.Release(true, "   "));
        assertThat(noReasons.getText()).isEqualTo("Keep me");
        noReasons.setStatus(NetworkReviewStatus.HELD);
        service.release(99L, 50L, new NetworkReviewDtos.Release(true, null));
        assertThat(noReasons.getText()).isEqualTo("Keep me");
        // Already published -> release throws 404
        assertThatThrownBy(() -> service.release(99L, 50L, new NetworkReviewDtos.Release(true, null)))
            .isInstanceOf(ResourceNotFoundException.class);
        when(reviews.findById(999L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.release(99L, 999L, new NetworkReviewDtos.Release(true, null)))
            .isInstanceOf(ResourceNotFoundException.class);
    }
}
