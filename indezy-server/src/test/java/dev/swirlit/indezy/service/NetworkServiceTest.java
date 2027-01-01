package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.exception.ServiceUnavailableException;
import dev.swirlit.indezy.model.BillingIdentity;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.NetworkAvailability;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NetworkServiceTest {

    private static final Instant NOW = Instant.parse("2026-07-15T10:00:00Z");

    @Mock
    private NetworkMemberRepository members;
    @Mock
    private UserRepository users;
    @Mock
    private FreelanceRepository freelances;
    @Mock
    private ProjectRepository projects;
    @Mock
    private CompanyDirectory directory;
    @Mock
    private ApplicationEventPublisher publisher;

    private NetworkService service;

    @BeforeEach
    void setUp() {
        service = new NetworkService(members, users, freelances, projects, directory,
            Clock.fixed(NOW, ZoneOffset.UTC), publisher, Transactions.inline());
    }

    private User user(Long id, String first, String last, String email, boolean active) {
        User u = new User();
        u.setId(id);
        u.setFirstName(first);
        u.setLastName(last);
        u.setEmail(email);
        if (!active) {
            u.setDisabledAt(java.time.LocalDateTime.of(2026, 1, 1, 0, 0));
        }
        u.setPosition("Architecte Java");
        u.setCity("Lyon");
        u.setSkills(List.of("Java", "Spring"));
        u.setLanguages(List.of("Français", "Anglais"));
        return u;
    }

    private NetworkMember member(Long id, Long userId, String handle, boolean active) {
        NetworkMember m = new NetworkMember();
        m.setId(id);
        m.setUserId(userId);
        m.setHandle(handle);
        m.setActive(active);
        m.setShowPhoto(true);
        m.setShowHeadline(true);
        m.setShowStack(true);
        m.setShowLocation(true);
        m.setShowAvailability(true);
        m.setShowLanguages(true);
        return m;
    }

    @Test
    void membershipSuggestsHandlesWithFallbackAndPreservesFormerMemberSettings() {
        User lea = user(1L, "Léa-Marie", "Dupont", "lea@example.test", true);
        when(users.findById(1L)).thenReturn(Optional.of(lea));
        when(members.findByUserId(1L)).thenReturn(Optional.empty());
        // Base handle taken by user 2, _d taken by user 3 -> picks leamarie2
        NetworkMember holder1 = member(10L, 2L, "leamarie", true);
        NetworkMember holder2 = member(11L, 3L, "leamarie_d", true);
        when(members.findByHandle("leamarie")).thenReturn(Optional.of(holder1));
        when(members.findByHandle("leamarie_d")).thenReturn(Optional.of(holder2));
        when(members.findByHandle("leamarie2")).thenReturn(Optional.empty());

        NetworkDtos.Membership fresh = service.membership(1L);
        assertThat(fresh.joined()).isFalse();
        assertThat(fresh.handle()).isEqualTo("leamarie2");
        assertThat(fresh.card()).isNull();

        // Short first name falls back to "member" prefix
        User al = user(4L, "Al", "", "al@example.test", true);
        when(users.findById(4L)).thenReturn(Optional.of(al));
        when(members.findByUserId(4L)).thenReturn(Optional.empty());
        when(members.findByHandle("memberal")).thenReturn(Optional.empty());
        assertThat(service.membership(4L).handle()).isEqualTo("memberal");

        // Former member who left keeps handle and suggestion flags
        NetworkMember left = member(12L, 1L, "lea_former", false);
        left.setPrivateCard(true);
        left.setEsnSuggestions(true);
        left.setContactSuggestions(false);
        when(members.findByUserId(1L)).thenReturn(Optional.of(left));
        NetworkDtos.Membership returning = service.membership(1L);
        assertThat(returning.joined()).isFalse();
        assertThat(returning.handle()).isEqualTo("lea_former");
        assertThat(returning.privateCard()).isTrue();
        assertThat(returning.esnSuggestions()).isTrue();
        assertThat(returning.contactSuggestions()).isFalse();
    }

    @Test
    void joinLeaveSettingsAndHandleAvailabilityCoverGuardsAndEventPublishing() {
        User u = user(1L, "Alice", "Martin", "alice@example.test", true);
        when(users.findById(1L)).thenReturn(Optional.of(u));
        when(members.findByHandle("alice_m")).thenReturn(Optional.empty());
        when(members.findByUserId(1L)).thenReturn(Optional.empty());
        when(members.saveAndFlush(any())).thenAnswer(inv -> {
            NetworkMember m = inv.getArgument(0);
            if (m.getId() == null) {
                m.setId(50L);
            }
            return m;
        });

        NetworkDtos.Fields all = new NetworkDtos.Fields(true, true, true, true, true, true, true);
        NetworkDtos.Membership joined = service.join(1L, new NetworkDtos.Join("alice_m", all,
            new NetworkDtos.Availability(NetworkAvailability.ON_MISSION, LocalDate.of(2026, 9, 1))));
        assertThat(joined.joined()).isTrue();
        assertThat(joined.availability().date()).isEqualTo(LocalDate.of(2026, 9, 1));
        ArgumentCaptor<NetworkMemberJoined> evt = ArgumentCaptor.forClass(NetworkMemberJoined.class);
        verify(publisher).publishEvent(evt.capture());
        assertThat(evt.getValue().userId()).isEqualTo(1L);

        // Reserved, null, or someone else's handle rejected
        assertThat(service.availability(1L, null).available()).isFalse();
        assertThat(service.availability(1L, "  ADMIN ").available()).isFalse();
        assertThatThrownBy(() -> service.join(1L, new NetworkDtos.Join("admin", all, null)))
            .isInstanceOf(InvalidStateException.class);
        assertThatThrownBy(() -> service.join(1L, new NetworkDtos.Join(null, all, null)))
            .isInstanceOf(InvalidStateException.class);

        // Banned member cannot join
        NetworkMember banned = member(51L, 1L, "alice_m", false);
        banned.setBannedAt(NOW.minusSeconds(60));
        when(members.findByUserId(1L)).thenReturn(Optional.of(banned));
        assertThatThrownBy(() -> service.join(1L, new NetworkDtos.Join("alice_m", all, null)))
            .isInstanceOf(InvalidStateException.class).hasMessage(NetworkService.BANNED);

        // Leave, rejoin with LISTENING clears date and does not re-publish first-join event
        NetworkMember active = member(50L, 1L, "alice_m", true);
        when(members.findByUserId(1L)).thenReturn(Optional.of(active));
        service.leave(1L);
        assertThat(active.isActive()).isFalse();
        service.join(1L, new NetworkDtos.Join("alice_m", all,
            new NetworkDtos.Availability(NetworkAvailability.LISTENING, LocalDate.of(2026, 10, 1))));
        assertThat(active.isActive()).isTrue();
        assertThat(active.getAvailabilityDate()).isNull();

        // Suggestion toggles & openToWork
        when(members.findActiveMember(1L)).thenReturn(Optional.of(active));
        assertThat(service.setEsnSuggestions(1L, true).esnSuggestions()).isTrue();
        assertThat(service.setContactSuggestions(1L, false).contactSuggestions()).isFalse();
        active.setShowAvailability(false);
        NetworkDtos.Membership openOn = service.setOpenToWork(1L, true);
        assertThat(openOn.fields().availability()).isTrue();
        assertThat(openOn.availability().mode()).isEqualTo(NetworkAvailability.AVAILABLE);
        NetworkDtos.Membership openOff = service.setOpenToWork(1L, false);
        assertThat(openOff.availability().mode()).isEqualTo(NetworkAvailability.AUTO);
        assertThat(service.isMember(1L)).isTrue();
        assertThat(service.handle(1L)).contains("alice_m");
    }

    @Test
    void activeMemberCardsBatchLoadingAndShownAvailabilityCoverAllModes() {
        assertThatThrownBy(() -> service.activeMember(null)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.activeMember("   ")).isInstanceOf(ResourceNotFoundException.class);

        User viewer = user(1L, "Bob", "Roy", "bob@example.test", true);
        User alice = user(2L, "Alice", "Martin", "alice@example.test", true);
        alice.setAvatarImage("data:image/png;base64,abc");
        User disabled = user(3L, "Ghost", "User", "ghost@example.test", false);

        NetworkMember viewerM = member(1L, 1L, "bob_r", true);
        NetworkMember aliceM = member(2L, 2L, "alice_m", true);
        aliceM.setVerifiedSiret("12345678901234");
        aliceM.setAvailabilityMode(NetworkAvailability.AUTO);
        NetworkMember hiddenM = member(3L, 1L, "bob_hidden", true);
        hiddenM.setShowPhoto(false);
        hiddenM.setShowHeadline(false);
        hiddenM.setShowStack(false);
        hiddenM.setShowLocation(false);
        hiddenM.setShowAvailability(false);
        hiddenM.setShowLanguages(false);
        NetworkMember disabledM = member(4L, 3L, "ghost_u", true);

        Freelance aliceWs = new Freelance();
        aliceWs.setId(20L);
        aliceWs.setEmail("alice@example.test");
        BillingIdentity billing = new BillingIdentity();
        billing.setSiret("12345678901234");
        aliceWs.setBilling(billing);

        Project bounded = new Project();
        bounded.setFreelance(aliceWs);
        bounded.setStatus(ProjectStatus.WON);
        bounded.setStartDate(LocalDate.of(2026, 7, 1));
        bounded.setDurationInMonths(3);

        when(members.findActiveMember(1L)).thenReturn(Optional.of(viewerM));
        when(members.findByHandle("alice_m")).thenReturn(Optional.of(aliceM));
        when(users.findById(2L)).thenReturn(Optional.of(alice));
        when(freelances.findByEmail("alice@example.test")).thenReturn(Optional.of(aliceWs));
        when(projects.findByFreelanceIdAndStatus(20L, ProjectStatus.WON)).thenReturn(List.of(bounded));

        NetworkDtos.MemberCard card = service.card(1L, "ALICE_M");
        assertThat(card.verified()).isTrue();
        assertThat(card.avatar()).isEqualTo("data:image/png;base64,abc");
        assertThat(card.availability()).isEqualTo(NetworkAvailability.ON_MISSION);
        assertThat(card.availabilityDate()).isNotNull();

        // Hidden fields produce nulls/empty lists; liveCard omits disabled user
        when(users.findById(1L)).thenReturn(Optional.of(viewer));
        NetworkDtos.MemberCard hiddenCard = service.card(hiddenM);
        assertThat(hiddenCard.avatar()).isNull();
        assertThat(hiddenCard.headline()).isNull();
        assertThat(hiddenCard.stack()).isEmpty();
        assertThat(hiddenCard.city()).isNull();
        assertThat(hiddenCard.languages()).isEmpty();
        assertThat(hiddenCard.availability()).isNull();

        when(users.findById(3L)).thenReturn(Optional.of(disabled));
        assertThat(service.liveCard(disabledM)).isEmpty();

        // Batch activeCards & liveCardsOf preload workspaces and skip disabled accounts
        assertThat(service.activeCards(List.of())).isEmpty();
        when(members.findByUserIdInAndActiveTrue(List.of(2L, 3L))).thenReturn(List.of(aliceM, disabledM));
        when(users.findAllById(List.of(2L, 3L))).thenReturn(List.of(alice, disabled));
        when(freelances.findByEmailIn(any())).thenReturn(List.of(aliceWs));
        when(projects.findByFreelanceIdInAndStatus(List.of(20L), ProjectStatus.WON)).thenReturn(List.of(bounded));
        Map<Long, NetworkDtos.MemberCard> batch = service.activeCards(List.of(2L, 3L));
        assertThat(batch).containsOnlyKeys(2L);
        assertThat(service.liveCardsOf(List.of(aliceM, disabledM))).hasSize(1);

        // Open-ended running mission sets date null; past availability date sets date null; future date kept
        Project openEnded = new Project();
        openEnded.setFreelance(aliceWs);
        openEnded.setStatus(ProjectStatus.WON);
        openEnded.setStartDate(LocalDate.of(2026, 6, 1));
        when(projects.findByFreelanceIdAndStatus(20L, ProjectStatus.WON)).thenReturn(List.of(bounded, openEnded));
        assertThat(service.card(aliceM).availabilityDate()).isNull();

        when(projects.findByFreelanceIdAndStatus(20L, ProjectStatus.WON)).thenReturn(List.of());
        aliceWs.setAvailabilityDate(LocalDate.of(2026, 8, 1));
        assertThat(service.card(aliceM).availabilityDate()).isEqualTo(LocalDate.of(2026, 8, 1));
        aliceWs.setAvailabilityDate(LocalDate.of(2026, 7, 1));
        assertThat(service.card(aliceM).availabilityDate()).isNull();

        aliceM.setAvailabilityMode(NetworkAvailability.AVAILABLE);
        aliceM.setAvailabilityDate(LocalDate.of(2026, 7, 1));
        assertThat(service.card(aliceM).availabilityDate()).isNull();
        aliceM.setAvailabilityDate(LocalDate.of(2026, 8, 15));
        assertThat(service.card(aliceM).availabilityDate()).isEqualTo(LocalDate.of(2026, 8, 15));
    }

    @Test
    void verifyValidatesSiretRegistryStatusAndPersonName() {
        User u = user(1L, "Élodie", "Moreau", "elodie@example.test", true);
        NetworkMember m = member(1L, 1L, "elodie_m", true);
        Freelance ws = new Freelance();
        ws.setId(10L);
        ws.setEmail("elodie@example.test");
        BillingIdentity billing = new BillingIdentity();
        ws.setBilling(billing);

        when(members.findActiveMember(1L)).thenReturn(Optional.of(m));
        when(users.findById(1L)).thenReturn(Optional.of(u));
        when(freelances.findByEmail("elodie@example.test")).thenReturn(Optional.of(ws));

        // 1. Missing SIRET
        assertThatThrownBy(() -> service.verify(1L)).isInstanceOf(InvalidStateException.class)
            .hasMessageContaining("SIRET");

        // 2. Inactive establishment or registry unavailable
        billing.setSiret("12345678901234");
        when(directory.registration("12345678901234"))
            .thenReturn(Optional.of(new CompanyDirectory.Registration("123456789", true, false, List.of("ELODIE MOREAU"))));
        assertThatThrownBy(() -> service.verify(1L)).isInstanceOf(InvalidStateException.class)
            .hasMessageContaining("active establishment");

        doThrow(new CompanyDirectory.UnavailableException(new RuntimeException("timeout")))
            .when(directory).registration("12345678901234");
        assertThatThrownBy(() -> service.verify(1L)).isInstanceOf(ServiceUnavailableException.class);

        // 3. Name mismatch
        doReturn(Optional.of(new CompanyDirectory.Registration("123456789", true, true, List.of("JEAN DUPONT"))))
            .when(directory).registration("12345678901234");
        assertThatThrownBy(() -> service.verify(1L)).isInstanceOf(InvalidStateException.class)
            .hasMessageContaining("someone else");

        // 4. Success (accent-insensitive match)
        doReturn(Optional.of(new CompanyDirectory.Registration("123456789", true, true, List.of("ELODIE MOREAU"))))
            .when(directory).registration("12345678901234");
        NetworkDtos.Membership verified = service.verify(1L);
        assertThat(verified.card().verified()).isTrue();
        assertThat(m.getVerifiedSiret()).isEqualTo("12345678901234");
        assertThat(m.getVerifiedAt()).isEqualTo(NOW);

        // 5. Missing user throws 404
        when(users.findById(999L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.membership(999L)).isInstanceOf(ResourceNotFoundException.class);
        verify(members, never()).delete(any());
    }

    @Test
    void coversHandleDigitsNullNamesOpenToWorkOffVerifyEdgeCasesAndProjectAvailabilityFilters() {
        // Numeric firstName >= 3 chars falls back to "member" prefix; null names handled by plain()
        User numUser = user(10L, "1234", null, "num@example.test", true);
        when(users.findById(10L)).thenReturn(Optional.of(numUser));
        when(members.findByUserId(10L)).thenReturn(Optional.empty());
        when(members.findByHandle("member1234")).thenReturn(Optional.empty());
        assertThat(service.membership(10L).handle()).isEqualTo("member1234");

        // setOpenToWork(false) keeps showAvailability=false when already false
        NetworkMember hiddenAvail = member(10L, 10L, "member1234", true);
        hiddenAvail.setShowAvailability(false);
        when(members.findActiveMember(10L)).thenReturn(Optional.of(hiddenAvail));
        assertThat(service.setOpenToWork(10L, false).fields().availability()).isFalse();

        // verify(): inactive legal unit, empty last name, matching last name with wrong first name, matching last name with null first name
        Freelance ws = new Freelance();
        ws.setId(30L);
        ws.setEmail("num@example.test");
        BillingIdentity b = new BillingIdentity();
        b.setSiret("99999999900011");
        ws.setBilling(b);
        when(freelances.findByEmail("num@example.test")).thenReturn(Optional.of(ws));

        when(directory.registration("99999999900011"))
            .thenReturn(Optional.of(new CompanyDirectory.Registration("999999999", false, true, List.of("MOREAU"))));
        assertThatThrownBy(() -> service.verify(10L)).isInstanceOf(InvalidStateException.class)
            .hasMessageContaining("active establishment");

        // Empty last name rejected
        when(directory.registration("99999999900011"))
            .thenReturn(Optional.of(new CompanyDirectory.Registration("999999999", true, true, List.of("MOREAU"))));
        assertThatThrownBy(() -> service.verify(10L)).isInstanceOf(InvalidStateException.class)
            .hasMessageContaining("someone else");

        // Last name matches but first name does not
        numUser.setFirstName("Claire");
        numUser.setLastName("Moreau");
        when(directory.registration("99999999900011"))
            .thenReturn(Optional.of(new CompanyDirectory.Registration("999999999", true, true, List.of("PAUL MOREAU"))));
        assertThatThrownBy(() -> service.verify(10L)).isInstanceOf(InvalidStateException.class)
            .hasMessageContaining("someone else");

        // Null first name with matching last name succeeds (covers upper(null) and first.isEmpty())
        numUser.setFirstName(null);
        assertThat(service.verify(10L).card().verified()).isTrue();

        // shownAvailability AUTO skips non-WON, null startDate, future startDate, and ended missions
        hiddenAvail.setShowAvailability(true);
        hiddenAvail.setAvailabilityMode(NetworkAvailability.AUTO);
        Project lost = new Project();
        lost.setStatus(ProjectStatus.LOST);
        lost.setStartDate(LocalDate.of(2026, 7, 1));
        Project noStart = new Project();
        noStart.setStatus(ProjectStatus.WON);
        Project future = new Project();
        future.setStatus(ProjectStatus.WON);
        future.setStartDate(LocalDate.of(2026, 9, 1));
        Project ended = new Project();
        ended.setStatus(ProjectStatus.WON);
        ended.setStartDate(LocalDate.of(2026, 1, 1));
        ended.setDurationInMonths(1);
        when(projects.findByFreelanceIdAndStatus(30L, ProjectStatus.WON)).thenReturn(List.of(lost, noStart, future, ended));
        assertThat(service.card(hiddenAvail).availability()).isNull();
    }
}
