package dev.swirlit.indezy.service;

import dev.swirlit.indezy.admin.AdminProperties;
import dev.swirlit.indezy.dto.NetworkModerationDtos;
import dev.swirlit.indezy.dto.NetworkReviewDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.NetworkReview;
import dev.swirlit.indezy.model.NetworkReviewVote;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.AccountEventType;
import dev.swirlit.indezy.model.enums.NetworkNotificationType;
import dev.swirlit.indezy.model.enums.NetworkReviewKind;
import dev.swirlit.indezy.model.enums.NetworkReviewStatus;
import dev.swirlit.indezy.model.enums.NetworkReviewTrack;
import dev.swirlit.indezy.model.enums.OfferPricingKind;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.model.enums.ReviewProcessTag;
import dev.swirlit.indezy.model.enums.ReviewTrend;
import dev.swirlit.indezy.model.enums.WorkMode;
import dev.swirlit.indezy.repository.ActivityReportRepository;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.InvoiceRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.NetworkReviewRepository;
import dev.swirlit.indezy.repository.NetworkReviewVoteRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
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
        when(reviews.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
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
        NetworkReview existing2 = new NetworkReview();
        existing2.setAuthorId(2L);
        when(reviews.findByCompanyKey("name:acme corp")).thenReturn(List.of(legacy1, legacy2));
        when(reviews.findByCompanyKey("siren:552100554")).thenReturn(List.of(existing2));
        service.migrateNameKeyToSiren(client);
        assertThat(legacy1.getCompanyKey()).isEqualTo("siren:552100554");
        verify(reviews).saveAllAndFlush(List.of(legacy1));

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

    @Test
    void coversDualTracksVerificationHelpfulVotesTrendTjmKAnonymityAndNudges() {
        NetworkReviewVoteRepository votes = mock(NetworkReviewVoteRepository.class);
        NetworkMemberRepository members = mock(NetworkMemberRepository.class);
        InvoiceRepository invoices = mock(InvoiceRepository.class);
        ActivityReportRepository reports = mock(ActivityReportRepository.class);
        service.setReviewVotes(votes);
        service.setNetworkMembers(members);
        service.setInvoices(invoices);
        service.setActivityReports(reports);

        // Missing payment rating on MISSION or missing comm/tech ratings on INTERVIEW rejected
        when(projects.wonWith(10L, 20L)).thenReturn(true);
        assertThatThrownBy(() -> service.write(7L, 10L, 20L, new NetworkReviewDtos.Draft(null, 4, 4,
            "Clear mission overall with good engineering practices.")))
            .isInstanceOf(InvalidStateException.class);
        when(projects.interviewedWith(10L, 20L)).thenReturn(false);
        NetworkReviewDtos.Draft interviewDraft = new NetworkReviewDtos.Draft(
            NetworkReviewTrack.INTERVIEW, null, 4, 5,
            "Three transparent interviews with timely technical feedback.",
            null, null, null, null, null, null, null, null, null,
            5, 4, List.of(ReviewProcessTag.FAST_AND_RESPECTFUL, ReviewProcessTag.CLEAR_TECHNICAL_FIT),
            "Great tech panel", "Slightly long scheduling", "Prepare system design",
            2026, 2, OfferPricingKind.REGIE, WorkMode.HYBRID, "650-750", null);
        assertThatThrownBy(() -> service.write(7L, 10L, 20L, interviewDraft))
            .isInstanceOf(InvalidStateException.class);

        when(projects.interviewedWith(10L, 20L)).thenReturn(true);
        NetworkReviewDtos.Draft incompleteInterview = new NetworkReviewDtos.Draft(
            NetworkReviewTrack.INTERVIEW, null, 4, 5,
            "Three transparent interviews with timely technical feedback.",
            null, null, null, null, null, null, null, null, null,
            null, 4, List.of(), null, null, null, null, null, null, null, null, null);
        assertThatThrownBy(() -> service.write(7L, 10L, 20L, incompleteInterview))
            .isInstanceOf(InvalidStateException.class);

        // Screening catches accusations hidden in cons!
        NetworkMember member = new NetworkMember();
        member.setUserId(7L);
        member.setVerifiedSiret("55210055400013");
        when(members.findByUserId(7L)).thenReturn(Optional.of(member));
        when(invoices.existsPaidWithClient(10L, 20L)).thenReturn(true);
        NetworkReviewDtos.Draft heldInCons = new NetworkReviewDtos.Draft(
            NetworkReviewTrack.MISSION, 4, 4, 4,
            "Long mission with standard enterprise process and decent tooling.",
            true, 4, 5, 4, 4, null, null, null, null, null, null, List.of(),
            "Good team", "Total scam and fraud on expenses", "Keep written emails",
            2026, 1, OfferPricingKind.REGIE, WorkMode.REMOTE, "650-750", null);
        when(reviews.findByCompanyKeyAndStatusOrderByUpdatedAtDescIdDesc(any(), eq(NetworkReviewStatus.PUBLISHED)))
            .thenReturn(List.of());
        service.write(7L, 10L, 20L, heldInCons);
        verify(notices).moderation(7L, NetworkNotificationType.REVIEW_HELD);
    }

    @Test
    void coversTrendTjmKAnonymityHelpfulVotesAndNudges() {
        NetworkReviewVoteRepository votes = mock(NetworkReviewVoteRepository.class);
        InvoiceRepository invoices = mock(InvoiceRepository.class);
        service.setReviewVotes(votes);
        service.setInvoices(invoices);

        // Trend (improving), k-anonymous TJM brackets (>= 5), helpful sorting & track filtering
        LocalDateTime now = LocalDateTime.now();
        List<NetworkReview> fiveMissions = new java.util.ArrayList<>();
        for (int i = 1; i <= 5; i++) {
            NetworkReview r = new NetworkReview();
            r.setId((long) i);
            r.setAuthorId(100L + i);
            r.setKind(NetworkReviewKind.CLIENT);
            r.setTrack(NetworkReviewTrack.MISSION);
            boolean recent = i <= 3;
            int score = recent ? 5 : 2;
            r.setPaymentRating(score);
            r.setProcessRating(score);
            r.setRateRating(score);
            r.setWouldWorkAgain(recent);
            r.setEngineeringCultureRating(score);
            r.setTjmBracket(i <= 3 ? "650-750" : "550-650");
            r.setVerifiedBilling(i == 1);
            r.setVerifiedSiret(true);
            r.setText("Mission review number " + i + " with concrete details.");
            r.setStatus(NetworkReviewStatus.PUBLISHED);
            r.setUpdatedAt(recent ? now.minusMonths(2) : now.minusMonths(18));
            fiveMissions.add(r);
        }
        NetworkReview iv = new NetworkReview();
        iv.setId(99L);
        iv.setAuthorId(200L);
        iv.setKind(NetworkReviewKind.CLIENT);
        iv.setTrack(NetworkReviewTrack.INTERVIEW);
        iv.setProcessRating(4);
        iv.setRateRating(5);
        iv.setCommunicationRating(5);
        iv.setTechnicalRelevanceRating(4);
        iv.setProcessTags("FAST_AND_RESPECTFUL,UNKNOWN_TAG");
        iv.setText("Crisp interview loop with transparent rate upfront.");
        iv.setStatus(NetworkReviewStatus.PUBLISHED);
        iv.setUpdatedAt(now.minusDays(5));
        List<NetworkReview> all = new java.util.ArrayList<>(fiveMissions);
        all.add(iv);

        when(reviews.findByCompanyKeyAndStatusOrderByUpdatedAtDescIdDesc("name:acme corp", NetworkReviewStatus.PUBLISHED))
            .thenReturn(all);
        NetworkReviewVote vote = new NetworkReviewVote();
        vote.setReviewId(4L);
        vote.setUserId(7L);
        when(votes.findByReviewIdIn(any())).thenReturn(List.of(vote));

        NetworkReviewDtos.Company full = service.company(7L, 10L, 20L, null, false, "HELPFUL");
        assertThat(full.missionCount()).isEqualTo(5);
        assertThat(full.interviewCount()).isEqualTo(1);
        assertThat(full.verifiedBillingCount()).isEqualTo(1);
        assertThat(full.missionAverages().wouldWorkAgainPercent()).isEqualTo(60.0);
        assertThat(full.interviewAverages().tagCounts()).containsEntry(ReviewProcessTag.FAST_AND_RESPECTFUL, 1L);
        assertThat(full.trend()).isNotNull();
        assertThat(full.trend().direction()).isEqualTo(ReviewTrend.IMPROVING);
        assertThat(full.tjmBrackets()).hasSize(2);
        assertThat(full.reviews().getFirst().id()).isEqualTo(4L);
        assertThat(full.reviews().getFirst().helpfulVotedByMe()).isTrue();

        // Filter verifiedOnly + track + HIGHEST/LOWEST sort
        assertThat(service.company(7L, 10L, 20L, NetworkReviewTrack.MISSION, true, "HIGHEST").reviews()).hasSize(1);
        assertThat(service.company(7L, 10L, 20L, NetworkReviewTrack.INTERVIEW, false, "LOWEST").reviews()).hasSize(1);
    }

    @Test
    void coversHelpfulVotesToggleAndContextualNudges() {
        NetworkReviewVoteRepository votes = mock(NetworkReviewVoteRepository.class);
        InvoiceRepository invoices = mock(InvoiceRepository.class);
        service.setReviewVotes(votes);
        service.setInvoices(invoices);

        NetworkReview target = new NetworkReview();
        target.setId(1L);
        target.setAuthorId(101L);
        target.setStatus(NetworkReviewStatus.PUBLISHED);
        NetworkReviewVote vote = new NetworkReviewVote();
        vote.setReviewId(1L);
        vote.setUserId(7L);

        // Toggle helpful vote on & off + forbid voting on own review
        when(reviews.findById(1L)).thenReturn(Optional.of(target));
        when(votes.findByReviewIdAndUserId(1L, 7L)).thenReturn(Optional.empty());
        when(votes.countByReviewId(1L)).thenReturn(1L);
        assertThat(service.toggleHelpful(7L, 1L).votedByMe()).isTrue();
        when(votes.findByReviewIdAndUserId(1L, 7L)).thenReturn(Optional.of(vote));
        when(votes.countByReviewId(1L)).thenReturn(0L);
        assertThat(service.toggleHelpful(7L, 1L).votedByMe()).isFalse();
        assertThatThrownBy(() -> service.toggleHelpful(101L, 1L)).isInstanceOf(InvalidStateException.class);

        // Contextual nudges (won with paid invoice + lost post-interview)
        LocalDateTime now = LocalDateTime.now();
        when(invoices.findPaidClientAndProjectIds(10L)).thenReturn(List.<Object[]>of(new Object[] {20L, null}));
        Project wonProj = new Project();
        wonProj.setId(301L);
        wonProj.setRole("Lead Java");
        wonProj.setStatus(ProjectStatus.WON);
        wonProj.setClient(client);
        wonProj.setStartDate(LocalDate.now().minusMonths(4));

        Client esn = new Client();
        esn.setId(21L);
        esn.setCompanyName("Beta ESN");
        esn.setIsFinal(false);
        Project lostProj = new Project();
        lostProj.setId(302L);
        lostProj.setRole("Architect");
        lostProj.setStatus(ProjectStatus.LOST);
        lostProj.setMiddleman(esn);
        lostProj.setUpdatedAt(now.minusDays(10));

        when(reviews.findByAuthorId(7L)).thenReturn(List.of());
        when(projects.findByFreelanceId(10L)).thenReturn(List.of(wonProj, lostProj));
        when(projects.findInterviewedClientAndMiddlemanIds(10L)).thenReturn(List.<Object[]>of(new Object[] {null, 21L}));
        List<NetworkReviewDtos.ReviewNudge> nudges = service.nudges(7L, 10L);
        assertThat(nudges).hasSize(2);
        assertThat(nudges).extracting(NetworkReviewDtos.ReviewNudge::track)
            .containsExactly(NetworkReviewTrack.MISSION, NetworkReviewTrack.INTERVIEW);
    }

    @Test
    void coversNudgeEdgeCasesDecliningStableTrendValidatedCraAndWatchNotify() {
        // toggleHelpful when reviewVotes is null returns 0 / false
        NetworkReview pub = new NetworkReview();
        pub.setId(88L);
        pub.setAuthorId(99L);
        pub.setStatus(NetworkReviewStatus.PUBLISHED);
        when(reviews.findById(88L)).thenReturn(Optional.of(pub));
        assertThat(service.toggleHelpful(7L, 88L).helpfulCount()).isZero();

        // Declining & Stable trends + null updatedAt/createdAt + invalid TJM bracket + null sort
        LocalDateTime now = LocalDateTime.now();
        NetworkReview r1 = new NetworkReview();
        r1.setId(1L);
        r1.setAuthorId(1L);
        r1.setTrack(NetworkReviewTrack.MISSION);
        r1.setPaymentRating(2);
        r1.setProcessRating(2);
        r1.setRateRating(2);
        r1.setTjmBracket("invalid-range");
        r1.setUpdatedAt(null);
        r1.setCreatedAt(now.minusMonths(1));
        NetworkReview r2 = new NetworkReview();
        r2.setId(2L);
        r2.setAuthorId(2L);
        r2.setTrack(NetworkReviewTrack.MISSION);
        r2.setPaymentRating(2);
        r2.setProcessRating(2);
        r2.setRateRating(2);
        r2.setUpdatedAt(null);
        r2.setCreatedAt(null);
        NetworkReview o1 = new NetworkReview();
        o1.setId(3L);
        o1.setAuthorId(3L);
        o1.setTrack(NetworkReviewTrack.MISSION);
        o1.setPaymentRating(5);
        o1.setProcessRating(5);
        o1.setRateRating(5);
        o1.setUpdatedAt(now.minusMonths(18));
        NetworkReview o2 = new NetworkReview();
        o2.setId(4L);
        o2.setAuthorId(4L);
        o2.setTrack(NetworkReviewTrack.MISSION);
        o2.setPaymentRating(5);
        o2.setProcessRating(5);
        o2.setRateRating(5);
        o2.setUpdatedAt(now.minusMonths(20));
        when(reviews.findByCompanyKeyAndStatusOrderByUpdatedAtDescIdDesc("name:acme corp", NetworkReviewStatus.PUBLISHED))
            .thenReturn(List.of(r1, r2, o1, o2));
        assertThat(service.company(7L, 10L, 20L, null, false, null).trend().direction()).isEqualTo(ReviewTrend.DECLINING);

        r1.setPaymentRating(5);
        r1.setProcessRating(5);
        r1.setRateRating(5);
        r2.setPaymentRating(5);
        r2.setProcessRating(5);
        r2.setRateRating(5);
        assertThat(service.company(7L, 10L, 20L, null, false, "NEWEST").trend().direction()).isEqualTo(ReviewTrend.STABLE);
    }

    @Test
    void coversNudgeCapThreeMonthsValidatedCraAndWatchNotify() {
        // Nudge edge cases: THREE_MONTHS_ON_MISSION, alreadyReviewed skip, same client/middleman dedup, MAX_NUDGES cap
        List<Project> many = new java.util.ArrayList<>();
        for (int i = 0; i < 6; i++) {
            Client c = new Client();
            c.setId(200L + i);
            c.setCompanyName("Client " + i);
            Project p = new Project();
            p.setId(400L + i);
            p.setRole("Role " + i);
            p.setStatus(ProjectStatus.WON);
            p.setClient(c);
            p.setMiddleman(c);
            p.setStartDate(LocalDate.now().minusMonths(6));
            many.add(p);
        }
        NetworkReview already = new NetworkReview();
        already.setCompanyKey("name:client 0");
        already.setTrack(NetworkReviewTrack.MISSION);
        when(reviews.findByAuthorId(7L)).thenReturn(List.of(already));
        when(projects.findByFreelanceId(10L)).thenReturn(many);
        List<NetworkReviewDtos.ReviewNudge> capped = service.nudges(7L, 10L);
        assertThat(capped).hasSize(NetworkReviewService.MAX_NUDGES);
        assertThat(capped.getFirst().reasonCode()).isEqualTo("THREE_MONTHS_ON_MISSION");

        // Validated CRA billing verification + watcher notification on write & release
        ActivityReportRepository cra = mock(ActivityReportRepository.class);
        CompanyWatchService watchService = mock(CompanyWatchService.class);
        service.setActivityReports(cra);
        service.setCompanyWatches(watchService);
        when(projects.wonWith(10L, 20L)).thenReturn(true);
        when(cra.existsValidatedWithClient(10L, 20L)).thenReturn(true);
        when(reviews.findByCompanyKeyAndStatusOrderByUpdatedAtDescIdDesc("name:acme corp", NetworkReviewStatus.PUBLISHED))
            .thenReturn(List.of());
        service.write(7L, 10L, 20L, new NetworkReviewDtos.Draft(5, 5, 5, "Great validated CRA mission experience."));
        verify(watchService).notifyWatchersOfNewReview(eq(7L), any());
    }

    @Test
    void coversAdditionalNullGuardAndNudgeFilterBranches() {
        // delete(null track) defaults to MISSION; toggleHelpful on missing/HELD review throws 404
        NetworkReview existing = new NetworkReview();
        existing.setId(70L);
        existing.setAuthorId(7L);
        existing.setStatus(NetworkReviewStatus.PUBLISHED);
        NetworkReviewVoteRepository votes = mock(NetworkReviewVoteRepository.class);
        service.setReviewVotes(votes);
        when(reviews.findByAuthorIdAndCompanyKeyAndTrack(7L, "name:acme corp", NetworkReviewTrack.MISSION))
            .thenReturn(Optional.of(existing));
        service.delete(7L, 10L, 20L, null);
        verify(votes).deleteByReviewId(70L);

        NetworkReview held = new NetworkReview();
        held.setId(71L);
        held.setStatus(NetworkReviewStatus.HELD);
        when(reviews.findById(71L)).thenReturn(Optional.of(held));
        assertThatThrownBy(() -> service.toggleHelpful(7L, 71L)).isInstanceOf(ResourceNotFoundException.class);
        when(reviews.findById(72L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.toggleHelpful(7L, 72L)).isInstanceOf(ResourceNotFoundException.class);

        // migrateNameKeyToSiren when client has no SIREN returns immediately
        client.setSiren(null);
        client.setSiret(null);
        service.migrateNameKeyToSiren(client);

        // nudges: WITHDRAWN recent (not interviewed -> skipped), LOST stale (>60d -> skipped), WON <3m without paid invoice (-> skipped), CONTACT status (-> skipped)
        Project withdrawnUninterviewed = new Project();
        withdrawnUninterviewed.setId(501L);
        withdrawnUninterviewed.setStatus(ProjectStatus.WITHDRAWN);
        withdrawnUninterviewed.setClient(client);
        withdrawnUninterviewed.setUpdatedAt(LocalDateTime.now().minusDays(5));

        Project staleLost = new Project();
        staleLost.setId(502L);
        staleLost.setStatus(ProjectStatus.LOST);
        staleLost.setClient(client);
        staleLost.setUpdatedAt(LocalDateTime.now().minusDays(90));

        Project nullDateLost = new Project();
        nullDateLost.setId(503L);
        nullDateLost.setStatus(ProjectStatus.LOST);
        nullDateLost.setClient(client);
        nullDateLost.setUpdatedAt(null);

        Project youngWon = new Project();
        youngWon.setId(504L);
        youngWon.setStatus(ProjectStatus.WON);
        youngWon.setClient(client);
        youngWon.setStartDate(LocalDate.now().minusDays(10));

        Project contactStatus = new Project();
        contactStatus.setId(505L);
        contactStatus.setStatus(ProjectStatus.CONTACT);
        contactStatus.setClient(client);

        when(reviews.findByAuthorId(7L)).thenReturn(List.of());
        when(projects.findByFreelanceId(10L)).thenReturn(List.of(withdrawnUninterviewed, staleLost, nullDateLost, youngWon, contactStatus));
        when(projects.interviewedWith(10L, 20L)).thenReturn(false);
        assertThat(service.nudges(7L, 10L)).isEmpty();
    }

    @Test
    void coversRemainingTrackVoteScoreNudgeCapAndExportNullBranches() {
        NetworkReviewVoteRepository votes = mock(NetworkReviewVoteRepository.class);
        NetworkMemberRepository members = mock(NetworkMemberRepository.class);
        InvoiceRepository invoices = mock(InvoiceRepository.class);
        ActivityReportRepository cra = mock(ActivityReportRepository.class);
        service.setReviewVotes(votes);
        service.setNetworkMembers(members);
        service.setInvoices(invoices);
        service.setActivityReports(cra);

        // delete review with null id skips deleteByReviewId; INTERVIEW missing technicalRelevanceRating throws
        NetworkReview noId = new NetworkReview();
        noId.setId(null);
        noId.setAuthorId(7L);
        noId.setProcessRating(4);
        noId.setRateRating(4);
        noId.setStatus(NetworkReviewStatus.PUBLISHED);
        when(reviews.findByAuthorIdAndCompanyKeyAndTrack(7L, "name:acme corp", NetworkReviewTrack.MISSION))
            .thenReturn(Optional.of(noId));
        service.delete(7L, 10L, 20L, NetworkReviewTrack.MISSION);
        verify(votes, never()).deleteByReviewId(any());

        when(projects.interviewedWith(10L, 20L)).thenReturn(true);
        NetworkReviewDtos.Draft missingTech = new NetworkReviewDtos.Draft(
            NetworkReviewTrack.INTERVIEW, null, 4, 5, "Clear interview process with transparent rate.",
            null, null, null, null, null, null, null, null, null,
            5, null, List.of(),
            "   ", "   ", "   ", null, null, null, null, null, null);
        assertThatThrownBy(() -> service.write(7L, 10L, 20L, missingTech)).isInstanceOf(InvalidStateException.class);

        // Write valid INTERVIEW with blank pros/cons/advice, member with blank verifiedSiret, empty & non-empty tags
        NetworkMember blankSiret = new NetworkMember();
        blankSiret.setUserId(7L);
        blankSiret.setVerifiedSiret("   ");
        when(members.findByUserId(7L)).thenReturn(Optional.of(blankSiret));
        when(reviews.findByCompanyKeyAndStatusOrderByUpdatedAtDescIdDesc("name:acme corp", NetworkReviewStatus.PUBLISHED))
            .thenReturn(List.of());
        NetworkReviewDtos.Draft okIv = new NetworkReviewDtos.Draft(
            NetworkReviewTrack.INTERVIEW, null, 4, 5, "Clear interview process with transparent rate.",
            null, null, null, null, null, null, null, null, null,
            5, 4, List.of(ReviewProcessTag.FAST_AND_RESPECTFUL),
            "   ", "   ", "   ", null, null, null, null, null, null);
        service.write(7L, 10L, 20L, okIv);

        // company() with same author on MISSION & INTERVIEW, sparse/null ratings, null id review, foreign vote, blank processTags
        NetworkReview sparseM = new NetworkReview();
        sparseM.setId(null);
        sparseM.setAuthorId(7L);
        sparseM.setTrack(NetworkReviewTrack.MISSION);
        sparseM.setProcessRating(3);
        sparseM.setRateRating(3);
        sparseM.setStatus(NetworkReviewStatus.PUBLISHED);
        NetworkReview sparseIv = new NetworkReview();
        sparseIv.setId(95L);
        sparseIv.setAuthorId(7L);
        sparseIv.setTrack(NetworkReviewTrack.INTERVIEW);
        sparseIv.setProcessRating(3);
        sparseIv.setRateRating(3);
        sparseIv.setProcessTags("   ");
        sparseIv.setStatus(NetworkReviewStatus.PUBLISHED);
        NetworkReviewVote otherVote = new NetworkReviewVote();
        otherVote.setReviewId(95L);
        otherVote.setUserId(999L);
        when(votes.findByReviewIdIn(any())).thenReturn(List.of(otherVote));
        when(reviews.findByCompanyKeyAndStatusOrderByUpdatedAtDescIdDesc("name:acme corp", NetworkReviewStatus.PUBLISHED))
            .thenReturn(List.of(sparseM, sparseIv));
        NetworkReviewDtos.Company bothTracks = service.company(7L, 10L, 20L, null, false, "HIGHEST");
        assertThat(bothTracks.count()).isEqualTo(2);
        assertThat(bothTracks.reviews()).anyMatch(r -> r.id() == null && !r.helpfulVotedByMe());

        // migrateNameKeyToSiren skips when already migrated on track; Exported null processTags defaults to empty
        client.setSiren("552100554");
        NetworkReview legacy = new NetworkReview();
        legacy.setAuthorId(12L);
        legacy.setTrack(NetworkReviewTrack.INTERVIEW);
        NetworkReview alreadyMigrated = new NetworkReview();
        alreadyMigrated.setAuthorId(12L);
        alreadyMigrated.setTrack(NetworkReviewTrack.INTERVIEW);
        when(reviews.findByCompanyKey("name:acme corp")).thenReturn(List.of(legacy));
        when(reviews.findByCompanyKey("siren:552100554")).thenReturn(List.of(alreadyMigrated));
        service.migrateNameKeyToSiren(client);
        assertThat(new NetworkReviewService.Exported("name:acme", "Acme", NetworkReviewKind.CLIENT, NetworkReviewTrack.MISSION,
            5, 5, 5, true, null, null, null, null, null, null, null, null, null, null, null, "t", null, null, null,
            null, null, null, null, null, false, false, NetworkReviewStatus.PUBLISHED, null, null).processTags()).isEmpty();

        // Nudge inner-loop MAX_NUDGES cap with distinct client & middleman and interview nudges cap
        List<Project> mix = new java.util.ArrayList<>();
        List<Object[]> interviewedPairs = new java.util.ArrayList<>();
        for (int i = 0; i < 4; i++) {
            Client c1 = testClient(300L + i * 2, "MC " + i);
            Client c2 = testClient(301L + i * 2, "ME " + i);
            Project p = new Project();
            p.setId(600L + i);
            p.setRole("R " + i);
            p.setStatus(i < 2 ? ProjectStatus.WON : ProjectStatus.LOST);
            p.setClient(c1);
            p.setMiddleman(c2);
            p.setStartDate(i == 0 ? null : LocalDate.now().minusMonths(4));
            p.setUpdatedAt(LocalDateTime.now().minusDays(2));
            mix.add(p);
            interviewedPairs.add(new Object[] {c1.getId(), c2.getId()});
        }
        when(reviews.findByAuthorId(7L)).thenReturn(List.of());
        when(projects.findByFreelanceId(10L)).thenReturn(mix);
        when(projects.findInterviewedClientAndMiddlemanIds(10L)).thenReturn(interviewedPairs);
        assertThat(service.nudges(7L, 10L)).hasSize(NetworkReviewService.MAX_NUDGES);
    }

    private static Client testClient(long id, String name) {
        Client c = new Client();
        c.setId(id);
        c.setCompanyName(name);
        return c;
    }

    @Test
    void coversNudgeDedupLegacyTrackNullRatingsEmptyIdsTrendAndBlankNameKeys() {
        NetworkReviewVoteRepository votes = mock(NetworkReviewVoteRepository.class);
        service.setReviewVotes(votes);

        // 1. Nudge dedup (!seen.add) & alreadyReviewed on both MISSION and INTERVIEW + MAX_NUDGES cap in mission inner & outer loops
        Client dupC = new Client();
        dupC.setId(401L);
        dupC.setCompanyName("DupCo");
        Client revC = new Client();
        revC.setId(402L);
        revC.setCompanyName("RevCo");
        NetworkReview existingM = new NetworkReview();
        existingM.setCompanyKey("name:revco");
        existingM.setTrack(NetworkReviewTrack.MISSION);
        NetworkReview existingI = new NetworkReview();
        existingI.setCompanyKey("name:revco");
        existingI.setTrack(NetworkReviewTrack.INTERVIEW);

        List<Project> dedupProjects = new java.util.ArrayList<>();
        for (int i = 0; i < 2; i++) {
            Project wonDup = new Project();
            wonDup.setId(700L + i);
            wonDup.setRole("Won " + i);
            wonDup.setStatus(ProjectStatus.WON);
            wonDup.setClient(dupC);
            wonDup.setMiddleman(revC);
            wonDup.setStartDate(LocalDate.now().minusMonths(6));
            dedupProjects.add(wonDup);

            Project lostDup = new Project();
            lostDup.setId(710L + i);
            lostDup.setRole("Lost " + i);
            lostDup.setStatus(ProjectStatus.LOST);
            lostDup.setClient(dupC);
            lostDup.setMiddleman(revC);
            lostDup.setUpdatedAt(LocalDateTime.now().minusDays(2));
            dedupProjects.add(lostDup);
        }
        // Add 3 more WON projects with distinct client+middleman to exceed MAX_NUDGES inside addMissionNudgesForProject & outer loop
        for (int i = 0; i < 3; i++) {
            Client a = new Client();
            a.setId(410L + i * 2);
            a.setCompanyName("CapA " + i);
            Client b = new Client();
            b.setId(411L + i * 2);
            b.setCompanyName("CapB " + i);
            Project p = new Project();
            p.setId(720L + i);
            p.setRole("Cap " + i);
            p.setStatus(ProjectStatus.WON);
            p.setClient(a);
            p.setMiddleman(b);
            p.setStartDate(LocalDate.now().minusMonths(6));
            dedupProjects.add(p);
        }
        when(reviews.findByAuthorId(7L)).thenReturn(List.of(existingM, existingI));
        when(projects.findByFreelanceId(10L)).thenReturn(dedupProjects);
        when(projects.findInterviewedClientAndMiddlemanIds(10L)).thenReturn(List.<Object[]>of(new Object[] {401L, null}));
        assertThat(service.nudges(7L, 10L)).hasSize(NetworkReviewService.MAX_NUDGES);
    }

    @Test
    void coversLegacyTrackNullRatingsEmptyIdsTrendAndBlankNameKeys() {
        NetworkReviewVoteRepository votes = mock(NetworkReviewVoteRepository.class);
        service.setReviewVotes(votes);

        // 2. Legacy findMine fallback returning INTERVIEW review (filtered out); loadVotes with only null-id reviews;
        //    null track, null processRating/rateRating on MISSION & INTERVIEW; trend with >=2 recent and <2 older
        NetworkReview legacyIv = new NetworkReview();
        legacyIv.setTrack(NetworkReviewTrack.INTERVIEW);
        when(reviews.findByAuthorIdAndCompanyKeyAndTrack(7L, "name:acme corp", NetworkReviewTrack.MISSION)).thenReturn(Optional.empty());
        when(reviews.findByAuthorIdAndCompanyKey(7L, "name:acme corp")).thenReturn(Optional.of(legacyIv));

        NetworkReview mNullRatings1 = new NetworkReview();
        mNullRatings1.setId(null);
        mNullRatings1.setAuthorId(11L);
        mNullRatings1.setTrack(null);
        mNullRatings1.setPaymentRating(4);
        mNullRatings1.setProcessRating(null);
        mNullRatings1.setRateRating(null);
        mNullRatings1.setStatus(NetworkReviewStatus.PUBLISHED);
        mNullRatings1.setUpdatedAt(LocalDateTime.now().minusMonths(1));

        NetworkReview mNullRatings2 = new NetworkReview();
        mNullRatings2.setId(null);
        mNullRatings2.setAuthorId(12L);
        mNullRatings2.setTrack(NetworkReviewTrack.MISSION);
        mNullRatings2.setPaymentRating(5);
        mNullRatings2.setProcessRating(5);
        mNullRatings2.setRateRating(5);
        mNullRatings2.setVerifiedBilling(true);
        mNullRatings2.setStatus(NetworkReviewStatus.PUBLISHED);
        mNullRatings2.setUpdatedAt(LocalDateTime.now().minusMonths(2));

        NetworkReview mOlderOne = new NetworkReview();
        mOlderOne.setId(null);
        mOlderOne.setAuthorId(13L);
        mOlderOne.setTrack(NetworkReviewTrack.MISSION);
        mOlderOne.setPaymentRating(3);
        mOlderOne.setProcessRating(3);
        mOlderOne.setRateRating(3);
        mOlderOne.setStatus(NetworkReviewStatus.PUBLISHED);
        mOlderOne.setUpdatedAt(LocalDateTime.now().minusMonths(18));

        NetworkReview ivNullRatings = new NetworkReview();
        ivNullRatings.setId(null);
        ivNullRatings.setAuthorId(14L);
        ivNullRatings.setTrack(NetworkReviewTrack.INTERVIEW);
        ivNullRatings.setProcessRating(null);
        ivNullRatings.setRateRating(null);
        ivNullRatings.setCommunicationRating(4);
        ivNullRatings.setTechnicalRelevanceRating(4);
        ivNullRatings.setStatus(NetworkReviewStatus.PUBLISHED);

        when(reviews.findByCompanyKeyAndStatusOrderByUpdatedAtDescIdDesc("name:acme corp", NetworkReviewStatus.PUBLISHED))
            .thenReturn(List.of(mNullRatings1, mNullRatings2, mOlderOne, ivNullRatings));
        NetworkReviewDtos.Company comp = service.company(7L, 10L, 20L, null, true, "HIGHEST");
        assertThat(comp.mine()).isNull();
        assertThat(comp.trend()).isNull();
        assertThat(comp.reviews()).hasSize(1);

        // 3. Client with SIREN and null/blank companyName covers nameKey null/blank & lookupKeys fallback == null
        client.setSiren("552100554");
        client.setCompanyName(null);
        when(reviews.findByCompanyKeyAndStatusOrderByUpdatedAtDescIdDesc("siren:552100554", NetworkReviewStatus.PUBLISHED))
            .thenReturn(List.of());
        assertThat(service.company(7L, 10L, 20L).count()).isZero();
        client.setCompanyName("   ");
        assertThat(service.company(7L, 10L, 20L).count()).isZero();

        // 4. write() with null processTags exercises serializeTags(null)
        client.setCompanyName("Acme Corp");
        when(projects.interviewedWith(10L, 20L)).thenReturn(true);
        NetworkReviewDtos.Draft nullTagsDraft = new NetworkReviewDtos.Draft(
            NetworkReviewTrack.INTERVIEW, null, 4, 4, "Processus clair et transparent avec retour rapide.",
            null, null, null, null, null, null, null, null, null,
            4, 4, null, null, null, null, null, null, null, null, null, null);
        service.write(7L, 10L, 20L, nullTagsDraft);
    }
}
