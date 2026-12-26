package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.model.NetworkFollow;
import dev.swirlit.indezy.model.NetworkFollowRequest;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.enums.NetworkAvailability;
import dev.swirlit.indezy.repository.NetworkFollowRepository;
import dev.swirlit.indezy.repository.NetworkFollowRequestRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.NetworkRestrictionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NetworkDirectoryServiceTest {

    private static final Long VIEWER = 1L;

    @Mock
    private NetworkService network;
    @Mock
    private NetworkMemberRepository members;
    @Mock
    private NetworkRestrictionRepository restrictions;
    @Mock
    private NetworkFollowRepository follows;
    @Mock
    private NetworkFollowRequestRepository requests;

    private NetworkDirectoryService service;

    @BeforeEach
    void setUp() {
        service = new NetworkDirectoryService(network, members, restrictions, follows, requests);
    }

    private static NetworkMember member(Long userId, String handle, boolean privateCard) {
        NetworkMember m = new NetworkMember();
        m.setUserId(userId);
        m.setHandle(handle);
        m.setPrivateCard(privateCard);
        return m;
    }

    private static NetworkDtos.MemberCard card(String handle, String first, String last, String headline, String city,
                                               List<String> stack, NetworkAvailability avail) {
        return new NetworkDtos.MemberCard(handle, first, last, null, headline, stack, city, true, avail, null,
            List.of(), false);
    }

    private static NetworkDtos.MemberCard cardRemoteDate(String handle, String first, String last, String city,
                                                         List<String> stack, boolean remote, LocalDate availDate) {
        return new NetworkDtos.MemberCard(handle, first, last, null, "Lead", stack, city, remote,
            NetworkAvailability.AVAILABLE, availDate, List.of(), false);
    }

    private static NetworkFollow follow(Long followerId, Long followedId) {
        NetworkFollow f = new NetworkFollow();
        f.setFollowerId(followerId);
        f.setFollowedId(followedId);
        return f;
    }

    private static NetworkFollowRequest followReq(Long requesterId, Long memberId) {
        NetworkFollowRequest r = new NetworkFollowRequest();
        r.setRequesterId(requesterId);
        r.setMemberId(memberId);
        return r;
    }

    @Test
    void searchFiltersBySkillAliasCityAvailabilityRemoteAndTracksFollowState() {
        NetworkMember self = member(VIEWER, "me", false);
        NetworkMember blocked = member(2L, "blocked", false);
        NetworkMember ghost = member(3L, "ghost", false);
        NetworkMember alice = member(4L, "alice_d", true);
        NetworkMember bob = member(5L, "bob_m", false);
        NetworkMember clara = member(6L, "clara_z", false);

        NetworkDtos.MemberCard aliceCard = card("alice_d", "Alice", "Dupont", "Cloud", "Lyon",
            List.of("Kubernetes"), NetworkAvailability.AVAILABLE);
        NetworkDtos.MemberCard bobCard = cardRemoteDate("bob_m", "Bob", "Martin", null,
            List.of("Java"), false, LocalDate.of(2026, 9, 1));
        NetworkDtos.MemberCard claraCard = card("clara_z", "Clara", "Zola", "Data", "Paris",
            List.of("Python"), NetworkAvailability.ON_MISSION);

        when(restrictions.blockedEitherWay(VIEWER)).thenReturn(List.of(2L));
        when(members.findByActiveTrue()).thenReturn(List.of(self, blocked, ghost, alice, bob, clara));
        when(network.liveCards(any())).thenAnswer(inv -> {
            Map<Long, NetworkDtos.MemberCard> map = new LinkedHashMap<>();
            map.put(4L, aliceCard);
            map.put(5L, bobCard);
            map.put(6L, claraCard);
            return map;
        });
        when(follows.findByFollowerId(VIEWER)).thenReturn(List.of(follow(VIEWER, 4L)));
        when(requests.findByRequesterIdOrderByCreatedAtDescIdDesc(VIEWER)).thenReturn(List.of(followReq(VIEWER, 5L)));

        // Unfiltered search with negative page clamped to 0
        NetworkDtos.Directory all = service.search(VIEWER, new NetworkDirectoryService.Search(null, null, null, null, -2));
        assertThat(all.members()).extracting(NetworkDtos.MemberCard::handle)
            .containsExactly("alice_d", "bob_m", "clara_z");
        assertThat(all.followed()).containsExactly("alice_d");
        assertThat(all.requested()).containsExactly("bob_m");
        assertThat(all.privateCards()).containsExactly("alice_d");
        assertThat(all.page()).isZero();

        // Skill alias (k8s -> Kubernetes), city, availability, availableNow, remote
        NetworkDtos.Directory filtered = service.search(VIEWER,
            new NetworkDirectoryService.Search("k8s", "lyon", NetworkAvailability.AVAILABLE, true, 0, true));
        assertThat(filtered.members()).extracting(NetworkDtos.MemberCard::handle).containsExactly("alice_d");

        // Exact skill match + city non-match & null city filtered out
        NetworkDtos.Directory byCity = service.search(VIEWER,
            new NetworkDirectoryService.Search("java", "paris", null, null, 0, false));
        assertThat(byCity.members()).isEmpty();

        // availableNow excludes bob (has availabilityDate) and clara (ON_MISSION)
        NetworkDtos.Directory openNow = service.search(VIEWER,
            new NetworkDirectoryService.Search(null, null, null, null, 0, true));
        assertThat(openNow.members()).extracting(NetworkDtos.MemberCard::handle).containsExactly("alice_d");
    }

    @Test
    void mentionsRanksFollowedThenLastNameThenHandleAndHandlesCompoundNames() {
        NetworkMember m1 = member(10L, "jp_dupont", false);
        NetworkMember m2 = member(11L, "jean_dup", false);
        NetworkMember m3 = member(12L, "zoe_dup", false);
        when(restrictions.blockedEitherWay(VIEWER)).thenReturn(List.of());
        when(members.findByActiveTrue()).thenReturn(List.of(m1, m2, m3));
        when(network.liveCards(any())).thenReturn(Map.of(
            10L, card("jp_dupont", "Jean-Paul", "Dupont", null, null, List.of(), null),
            11L, card("jean_dup", "Jean Marc", "Dupont", null, null, List.of(), null),
            12L, card("zoe_dup", "Zoe", "Dupuis", null, null, List.of(), null)));
        when(follows.findByFollowerId(VIEWER)).thenReturn(List.of(follow(VIEWER, 12L)));

        assertThat(service.mentions(VIEWER, "  @  ")).isEmpty();
        assertThat(service.mentions(VIEWER, null)).isEmpty();

        // "@dup" matches all 3; followed (zoe_dup) first, then Dupont tie broken by handle
        List<NetworkDtos.MemberCard> hits = service.mentions(VIEWER, "@dup");
        assertThat(hits).extracting(NetworkDtos.MemberCard::handle)
            .containsExactly("zoe_dup", "jean_dup", "jp_dupont");

        // Compound hyphen and space words ("paul dup" matches Jean-Paul Dupont, "marc dup" matches Jean Marc Dupont)
        assertThat(service.mentions(VIEWER, "paul dup")).extracting(NetworkDtos.MemberCard::handle)
            .containsExactly("jp_dupont");
        assertThat(service.mentions(VIEWER, "marc dup")).extracting(NetworkDtos.MemberCard::handle)
            .containsExactly("jean_dup");
    }

    @Test
    void findRanksWholeNameThenPartialNameThenCardAndComputesMutualFollows() {
        NetworkMember wholeName = member(20L, "luc_b", false);
        NetworkMember reversedName = member(21L, "rev_b", false);
        NetworkMember handleHit = member(22L, "javadev", false);
        NetworkMember wordNameHit = member(23L, "j_p_d", true);
        NetworkMember cardHit = member(24L, "skill_guy", false);
        NetworkMember headlineHit = member(25L, "head_guy", false);
        NetworkMember cityHit = member(26L, "city_guy", false);
        NetworkMember noCity = member(27L, "nocity", false);

        when(restrictions.blockedEitherWay(VIEWER)).thenReturn(List.of(99L));
        when(members.findByActiveTrue()).thenReturn(List.of(
            wholeName, reversedName, handleHit, wordNameHit, cardHit, headlineHit, cityHit, noCity));
        when(network.liveCards(any())).thenReturn(Map.of(
            20L, card("luc_b", "Luc", "Bernard", "Architect", "Paris", List.of("Go"), NetworkAvailability.AVAILABLE),
            21L, card("rev_b", "Bernard", "Luc", "Dev", "Paris", List.of("Go"), NetworkAvailability.AVAILABLE),
            22L, cardRemoteDate("javadev", "Anne", "Morel", "Lyon", List.of("Rust"), false, LocalDate.of(2026, 8, 1)),
            23L, card("j_p_d", "Jean-Luc", "Dupont-Bernard", "Lead", "Paris", List.of("Go"), NetworkAvailability.ON_MISSION),
            24L, card("skill_guy", "Paul", "Roux", "SRE", "Lille", List.of("Kubernetes"), NetworkAvailability.AVAILABLE),
            25L, card("head_guy", "Eva", "Blanc", "Cloud FinOps", "Paris", List.of("SQL"), NetworkAvailability.AVAILABLE),
            26L, card("city_guy", "Tom", "Noir", "QA", "Saint-Malo", List.of("QA"), NetworkAvailability.AVAILABLE),
            27L, card("nocity", "Max", "Gris", "FinOps", null, List.of("Go"), NetworkAvailability.AVAILABLE)));
        when(follows.findByFollowerId(VIEWER)).thenReturn(List.of(follow(VIEWER, 20L), follow(VIEWER, 99L)));
        when(requests.findByRequesterIdOrderByCreatedAtDescIdDesc(VIEWER)).thenReturn(List.of(followReq(VIEWER, 23L)));
        when(follows.activeFollows(anyCollection(), anyCollection())).thenReturn(List.of(
            follow(20L, 21L),
            follow(99L, 21L))); // blocked follower ignored

        NetworkDirectoryService.Search noFilters = new NetworkDirectoryService.Search(null, null, null, null, 0);
        // Empty typed returns empty directory
        assertThat(service.find(VIEWER, "  ", -1, noFilters).members()).isEmpty();

        // "luc bernard" -> wholeName (rank 0, followed), reversedName (rank 0, mutual=1), wordNameHit (rank 1)
        NetworkDtos.Directory nameRes = service.find(VIEWER, "luc bernard", 0, noFilters);
        assertThat(nameRes.members()).extracting(NetworkDtos.MemberCard::handle)
            .containsExactly("luc_b", "rev_b", "j_p_d");
        assertThat(nameRes.mutual()).containsEntry("rev_b", 1).doesNotContainKey("luc_b");
        assertThat(nameRes.followed()).containsExactly("luc_b");
        assertThat(nameRes.requested()).containsExactly("j_p_d");
        assertThat(nameRes.privateCards()).containsExactly("j_p_d");
        // Single-letter word dropped when multiple words typed
        assertThat(service.find(VIEWER, "a luc bernard", 0, noFilters).members()).hasSize(3);

        // Handle startsWith -> rank 0; skill alias "k8s" -> rank 2; headline "finops" -> rank 2; city "malo" -> rank 2
        assertThat(service.find(VIEWER, "@javadev", 0, noFilters).members()).extracting(NetworkDtos.MemberCard::handle)
            .containsExactly("javadev");
        assertThat(service.find(VIEWER, "#k8s", 0, noFilters).members()).extracting(NetworkDtos.MemberCard::handle)
            .containsExactly("skill_guy");
        assertThat(service.find(VIEWER, "malo", 0, noFilters).members()).extracting(NetworkDtos.MemberCard::handle)
            .containsExactly("city_guy");

        // Filters in find(): city + availability + availableNow + remote (excludes noCity, ON_MISSION, non-remote)
        NetworkDtos.Directory filtered = service.find(VIEWER, "finops", 0,
            new NetworkDirectoryService.Search(null, "paris", NetworkAvailability.AVAILABLE, true, 0, true));
        assertThat(filtered.members()).extracting(NetworkDtos.MemberCard::handle).containsExactly("head_guy");

        // Lone single-letter word is kept; no matches -> shown.isEmpty() skips activeFollows; no followed skips activeFollows
        assertThat(service.find(VIEWER, "z", 0,
            new NetworkDirectoryService.Search(null, "nowhere", NetworkAvailability.ON_MISSION, false, 0, true)).members()).isEmpty();
        when(follows.findByFollowerId(VIEWER)).thenReturn(List.of());
        assertThat(service.find(VIEWER, "finops", 0, noFilters).mutual()).isEmpty();
    }
}
