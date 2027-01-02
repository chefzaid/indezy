package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.model.JobOffer;
import dev.swirlit.indezy.model.NetworkCommunity;
import dev.swirlit.indezy.model.NetworkCommunityMember;
import dev.swirlit.indezy.model.OfferChange;
import dev.swirlit.indezy.model.enums.OfferChangeField;
import dev.swirlit.indezy.model.enums.OfferDatePrecision;
import dev.swirlit.indezy.model.enums.OfferSite;
import dev.swirlit.indezy.repository.JobOfferRepository;
import dev.swirlit.indezy.repository.NetworkCommunityMemberRepository;
import dev.swirlit.indezy.repository.NetworkCommunityRepository;
import dev.swirlit.indezy.repository.OfferChangeRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.service.NetworkDataExport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pass 19 HTTP & JPA integration suite verifying the {@link OfferChangeRepository} {@code @Modifying} fix,
 * Pass 19 {@code @Version} exposure and 409 conflicts (including {@code memberVersion} on conversations),
 * {@code @Validated}/{@code @Size}/{@code @Valid} controller bounds, and GDPR export of removed communities.
 */
class Pass19FlowsIntegrationTest extends TwoAccountsIntegrationTest {

    @Autowired
    private JobOfferRepository jobOffers;

    @Autowired
    private OfferChangeRepository offerChanges;

    @Autowired
    private NetworkCommunityRepository communities;

    @Autowired
    private NetworkCommunityMemberRepository communityMembers;

    @Autowired
    private NetworkDataExport networkDataExport;

    @Autowired
    private UserRepository users;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Test
    void offerChangeRepositoryReadsAndDeletesCleanlyAfterModifyingFix() {
        JobOffer offer = new JobOffer();
        offer.setSite(OfferSite.FREE_WORK);
        offer.setExternalId("p19-offer-" + System.nanoTime());
        offer.setUrl("https://www.free-work.com/fr/tech-it/jobs/p19-" + System.nanoTime());
        offer.setTitle("Pass 19 Architect");
        Instant now = Instant.now();
        offer.setPublishedAt(now);
        offer.setDatePrecision(OfferDatePrecision.EXACT);
        offer.setFirstSeenAt(now);
        offer.setLastSeenAt(now);
        JobOffer savedOffer = jobOffers.saveAndFlush(offer);

        OfferChange change = new OfferChange();
        change.setOffer(savedOffer);
        change.setField(OfferChangeField.RATE);
        change.setBefore("650|");
        change.setAfter("700|");
        change.setChangedAt(Instant.now());
        offerChanges.saveAndFlush(change);

        // SELECT query previously broken by misplaced @Modifying
        List<Long> changedIds = offerChanges.findChangedOfferIds();
        assertThat(changedIds).contains(savedOffer.getId());

        // JOIN FETCH query loads offer relation without N+1
        List<OfferChange> loaded = offerChanges.findByOfferIds(List.of(savedOffer.getId()));
        assertThat(loaded).hasSize(1);
        assertThat(loaded.getFirst().getOffer().getTitle()).isEqualTo("Pass 19 Architect");

        // DELETE query previously missing @Modifying
        Integer deleted = transactionTemplate.execute(status -> offerChanges.deleteByOfferIdIn(List.of(savedOffer.getId())));
        assertThat(deleted).isEqualTo(1);
        assertThat(offerChanges.findByOfferIds(List.of(savedOffer.getId()))).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void pass19VersionedEndpointsExposeVersionsAndRejectStaleVersions() {
        Map<String, Object> fields = Map.of(
            "photo", true, "headline", true, "stack", true, "location", true,
            "availability", true, "languages", true, "remote", true);
        ResponseEntity<Map> aliceJoined = call(alice, HttpMethod.PUT, "/network/membership",
            Map.of("handle", "alicep19", "fields", fields), Map.class);
        assertThat(aliceJoined.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(aliceJoined.getBody().get("version")).isNotNull();

        ResponseEntity<Map> bobJoined = call(bob, HttpMethod.PUT, "/network/membership",
            Map.of("handle", "bobp19", "fields", fields), Map.class);
        assertThat(bobJoined.getStatusCode()).isEqualTo(HttpStatus.OK);

        // Stale Join version returns 409
        ResponseEntity<Map> staleJoin = call(alice, HttpMethod.PUT, "/network/membership",
            Map.of("handle", "alicep19", "fields", fields, "version", 999), Map.class);
        assertThat(staleJoin.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // Stale membership toggles return 409
        assertThat(call(alice, HttpMethod.PUT, "/network/membership/open-to-work?on=true&version=999", null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.PUT, "/network/membership/contact-suggestions?on=false&version=999", null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.PUT, "/network/membership/esn-suggestions?on=true&version=999", null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // PageViews version exposure and stale 409
        ResponseEntity<Map> pageViews = call(alice, HttpMethod.GET, "/network/page-views", null, Map.class);
        assertThat(pageViews.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(pageViews.getBody().get("version")).isNotNull();
        assertThat(call(alice, HttpMethod.PUT, "/network/page-views/private?on=true&version=999", null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // Messaging settings version exposure and stale 409
        ResponseEntity<Map> messaging = call(alice, HttpMethod.GET, "/network/messages/settings", null, Map.class);
        assertThat(messaging.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(messaging.getBody().get("version")).isNotNull();
        assertThat(call(alice, HttpMethod.PUT, "/network/messages/settings",
            Map.of("readReceipts", false, "version", 999), Map.class).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // NotificationSettings version exposure and stale 409
        ResponseEntity<Map> notifSettings = call(alice, HttpMethod.GET, "/network/notifications/settings", null, Map.class);
        assertThat(notifSettings.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(notifSettings.getBody().get("version")).isNotNull();
        assertThat(call(alice, HttpMethod.PUT, "/network/notifications/settings",
            Map.of("off", List.of(), "version", 999), Map.class).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // Refresh preview stale 409
        ResponseEntity<Map> postRes = call(alice, HttpMethod.POST, "/network/posts",
            Map.of("text", "Pass 19 preview lock check"), Map.class);
        assertThat(postRes.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        long postId = idOf(postRes);
        assertThat(call(alice, HttpMethod.POST, "/network/posts/" + postId + "/preview/refresh?version=999", null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // Conversation exposes memberVersion for ConversationMember settings lock
        call(bob, HttpMethod.PUT, "/network/members/alicep19/follow", null, Map.class);
        ResponseEntity<Map> conv = call(alice, HttpMethod.POST, "/network/conversations",
            Map.of("handle", "bobp19"), Map.class);
        assertThat(conv.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(conv.getBody().get("memberVersion")).isNotNull();
    }

    @Test
    void pass19ValidationBoundsAndRemovedCommunityGdprExport() {
        // @Validated now enforces @Min/@Max/@Size/@Valid on newly annotated controllers
        assertThat(call(alice, HttpMethod.GET, "/expenses/summary/1999", null, Map.class).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(alice, HttpMethod.GET, "/network/benchmark?skill=" + "s".repeat(70), null, Map.class).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(alice, HttpMethod.GET, "/network/members/" + "h".repeat(70) + "/page", null, Map.class).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(alice, HttpMethod.GET, "/network/communities/" + "c".repeat(90), null, Map.class).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(alice, HttpMethod.GET, "/network/feed/missions?skill=" + "k".repeat(110), null, Map.class).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(alice, HttpMethod.POST, "/public/weekly-digest/unsubscribe/" + "t".repeat(210), null, Map.class).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);

        // GDPR NetworkDataExport includes removed = true community membership rows
        Long aliceUserId = users.findByEmail(aliceEmail).orElseThrow().getId();
        Long bobUserId = users.findByEmail(bobEmail).orElseThrow().getId();
        NetworkCommunity comm = new NetworkCommunity();
        comm.setSlug("p19-gdpr-" + System.nanoTime());
        comm.setName("Pass 19 GDPR Community");
        comm.setCreatorId(bobUserId);
        NetworkCommunity savedComm = communities.saveAndFlush(comm);

        NetworkCommunityMember removedRow = new NetworkCommunityMember();
        removedRow.setCommunityId(savedComm.getId());
        removedRow.setUserId(aliceUserId);
        removedRow.setRemoved(true);
        communityMembers.saveAndFlush(removedRow);

        NetworkDataExport.Export exported = networkDataExport.export(aliceUserId);
        assertThat(exported.communities())
            .anyMatch(c -> savedComm.getId().equals(c.communityId()) && c.removed());
    }
}
