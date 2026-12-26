package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.NetworkFollow;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.NetworkFollowRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.NetworkRestrictionRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NetworkSuggestionServiceTest {

    private static final Long VIEWER = 1L;

    @Mock
    private NetworkService network;
    @Mock
    private NetworkMemberRepository members;
    @Mock
    private NetworkFollowRepository follows;
    @Mock
    private NetworkRestrictionRepository restrictions;
    @Mock
    private UserRepository users;
    @Mock
    private FreelanceRepository freelances;
    @Mock
    private ContactRepository contactRepository;
    @Mock
    private ProjectRepository projects;

    private NetworkSuggestionService service;

    @BeforeEach
    void setUp() {
        service = new NetworkSuggestionService(network, members, follows, restrictions, users, freelances,
            contactRepository, projects);
    }

    private static NetworkMember member(Long userId, String handle, boolean contactSug, boolean esnSug) {
        NetworkMember m = new NetworkMember();
        m.setUserId(userId);
        m.setHandle(handle);
        m.setContactSuggestions(contactSug);
        m.setEsnSuggestions(esnSug);
        return m;
    }

    private static NetworkDtos.MemberCard card(String handle, String first, String last, List<String> stack, String city) {
        return new NetworkDtos.MemberCard(handle, first, last, null, null, stack, city, false, null, null, List.of(), false);
    }

    private static User user(Long id, String email) {
        User u = new User();
        u.setId(id);
        u.setEmail(email);
        return u;
    }

    private static Freelance freelance(Long id, String email) {
        Freelance f = new Freelance();
        f.setId(id);
        f.setEmail(email);
        return f;
    }

    private static Contact contact(String email) {
        Contact c = new Contact();
        c.setEmail(email);
        return c;
    }

    private static Client client(String name, String siren, boolean isFinal) {
        Client c = new Client();
        c.setCompanyName(name);
        c.setSiren(siren);
        c.setIsFinal(isFinal);
        return c;
    }

    private static Project project(Freelance fl, Client client, Client middleman) {
        Project p = new Project();
        p.setFreelance(fl);
        p.setClient(client);
        p.setMiddleman(middleman);
        return p;
    }

    @Test
    void ranksSuggestionsAcrossAllFiveReasonsAndExcludesBlockedFollowedAndZeroScore() {
        NetworkMember viewer = member(VIEWER, "me", true, true);
        NetworkMember friend1 = member(2L, "friend1", true, true);
        NetworkMember friendNoCard = member(3L, "ghost_friend", true, true);
        NetworkMember blocked = member(4L, "blocked", true, true);

        NetworkMember cContact = member(10L, "c_contact", true, false);
        NetworkMember cContactOptOut = member(11L, "c_optout", false, false);
        NetworkMember cFollowed = member(12L, "c_followed", true, false);
        NetworkMember cEsn = member(13L, "c_esn", true, true);
        NetworkMember cStack = member(14L, "c_stack", true, false);
        NetworkMember cCity = member(15L, "c_city", true, false);
        NetworkMember cZero = member(16L, "c_zero", true, false);
        NetworkMember cNoCard = member(17L, "c_nocard", true, false);

        when(network.requireMember(VIEWER)).thenReturn(viewer);
        when(network.card(viewer)).thenReturn(card("me", "Zaid", "Dev", List.of("Java", "Kubernetes"), "Lyon"));
        when(restrictions.blockedEitherWay(VIEWER)).thenReturn(List.of(4L));
        when(follows.following(VIEWER)).thenReturn(List.of(friend1, friendNoCard));

        NetworkFollow f1 = new NetworkFollow();
        f1.setFollowerId(2L);
        f1.setFollowedId(12L);
        NetworkFollow f2 = new NetworkFollow();
        f2.setFollowerId(3L);
        f2.setFollowedId(12L);
        when(follows.activeFollowsBy(List.of(2L, 3L))).thenReturn(List.of(f1, f2));

        // Contacts of viewer -> 10L & 11L
        User uViewer = user(VIEWER, "me@test.fr");
        User uContact10 = user(10L, "ten@test.fr");
        User uContact11 = user(11L, "eleven@test.fr");
        User uEsn13 = user(13L, "esn13@test.fr");

        Freelance flViewer = freelance(100L, "me@test.fr");
        Freelance fl13 = freelance(113L, "esn13@test.fr");

        when(users.findById(VIEWER)).thenReturn(Optional.of(uViewer));
        when(freelances.findByEmail("me@test.fr")).thenReturn(Optional.of(flViewer));
        when(contactRepository.findByFreelanceId(100L)).thenReturn(List.of(
            contact(" TEN@test.fr "), contact("   "), contact(null), contact("eleven@test.fr")));
        when(users.findByEmailsIgnoringCase(Set.of("ten@test.fr", "eleven@test.fr"))).thenReturn(List.of(uContact10, uContact11));

        // ESNs: viewer has ESN by SIREN (middleman) & by name (non-final client); 13L shares SIREN ESN
        Client esnSiren = client("Alpha ESN", "552100554", false);
        Client esnName = client("Beta Conseil", null, false);
        Client finalCo = client("Big Bank", null, true);
        Client unnamedEsn = client(null, null, false);

        List<Project> viewerProjects = List.of(
            project(flViewer, null, esnSiren),
            project(flViewer, esnName, null),
            project(flViewer, finalCo, null),
            project(flViewer, unnamedEsn, null),
            project(null, null, esnSiren));
        Project p13 = project(fl13, null, esnSiren);

        when(users.findAllById(anyCollection())).thenAnswer(inv -> {
            Collection<Long> ids = inv.getArgument(0);
            return ids.contains(VIEWER) ? List.of(uViewer) : List.of(uEsn13);
        });
        when(freelances.findByEmailIn(anyCollection())).thenAnswer(inv -> {
            Collection<String> emails = inv.getArgument(0);
            return emails.contains("me@test.fr") ? List.of(flViewer) : List.of(fl13);
        });
        when(projects.findByFreelanceIdIn(anyCollection())).thenAnswer(inv -> {
            Collection<Long> ids = inv.getArgument(0);
            return ids.contains(100L) ? viewerProjects : List.of(p13);
        });

        when(members.findByActiveTrue()).thenReturn(List.of(
            viewer, friend1, friendNoCard, blocked, cContact, cContactOptOut, cFollowed, cEsn, cStack, cCity, cZero, cNoCard));
        when(network.liveCards(any())).thenAnswer(inv -> {
            List<NetworkMember> req = inv.getArgument(0);
            Map<Long, NetworkDtos.MemberCard> map = new LinkedHashMap<>();
            for (NetworkMember m : req) {
                switch (m.getUserId().intValue()) {
                    case 2 -> map.put(2L, card("friend1", "Alice", "F", List.of(), "Paris"));
                    case 10 -> map.put(10L, card("c_contact", "C", "A", List.of(), "Paris"));
                    case 11 -> map.put(11L, card("c_optout", "Opt", "Out", List.of(), "Paris"));
                    case 12 -> map.put(12L, card("c_followed", "F", "B", List.of(), "Paris"));
                    case 13 -> map.put(13L, card("c_esn", "E", "C", List.of(), "Paris"));
                    case 14 -> map.put(14L, card("c_stack", "S", "D", List.of("k8s"), "Paris"));
                    case 15 -> map.put(15L, card("c_city", "Ci", "E", List.of("Rust"), "Lyon"));
                    case 16 -> map.put(16L, card("c_zero", "Z", "Z", List.of("Rust"), "Paris"));
                    default -> { /* 3L and 17L have no live card */ }
                }
            }
            return map;
        });

        List<NetworkDtos.Suggestion> res = service.suggestions(VIEWER);
        assertThat(res).extracting(s -> s.card().handle() + ":" + s.reason())
            .containsExactly(
                "c_contact:CONTACT",
                "c_followed:FOLLOWED_BY",
                "c_esn:SAME_ESN",
                "c_stack:SAME_STACK",
                "c_city:SAME_CITY");
        assertThat(res.get(1).followedByName()).isEqualTo("Alice");
        assertThat(res.get(2).esn()).isEqualTo("Alpha ESN");
    }

    @Test
    void handlesOptedOutViewerEmptyFollowsEmptyContactsEmptyWorkspacesAndNullCity() {
        NetworkMember viewer = member(VIEWER, "me", false, false);
        NetworkMember c1 = member(20L, "c1", true, true);
        when(network.requireMember(VIEWER)).thenReturn(viewer);
        when(network.card(viewer)).thenReturn(card("me", "Zaid", "Dev", List.of("Java"), null));
        when(restrictions.blockedEitherWay(VIEWER)).thenReturn(List.of());
        when(follows.following(VIEWER)).thenReturn(List.of());
        when(members.findByActiveTrue()).thenReturn(List.of(viewer, c1));
        when(network.liveCards(any())).thenReturn(Map.of(20L, card("c1", "Bob", "M", List.of("Java"), "Paris")));

        assertThat(service.suggestions(VIEWER)).singleElement()
            .satisfies(s -> assertThat(s.reason()).isEqualTo(NetworkDtos.SuggestionReason.SAME_STACK));

        // Viewer with contact & ESN suggestions on, but empty contacts & missing freelance workspace & no ESN-opted candidates
        viewer.setContactSuggestions(true);
        viewer.setEsnSuggestions(true);
        c1.setEsnSuggestions(false);
        User uViewer = new User();
        uViewer.setId(VIEWER);
        uViewer.setEmail("none@test.fr");
        when(users.findById(VIEWER)).thenReturn(Optional.of(uViewer));
        when(freelances.findByEmail("none@test.fr")).thenReturn(Optional.empty());
        when(users.findAllById(anyCollection())).thenReturn(List.of(uViewer));
        when(freelances.findByEmailIn(anyCollection())).thenReturn(List.of());
        assertThat(service.suggestions(VIEWER)).hasSize(1);
    }
}
