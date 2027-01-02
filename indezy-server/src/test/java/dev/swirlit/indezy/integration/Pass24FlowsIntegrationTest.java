package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.NetworkCommunity;
import dev.swirlit.indezy.model.NetworkCommunityMember;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.NetworkCommunityMemberRepository;
import dev.swirlit.indezy.repository.NetworkCommunityRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.service.OfferPublisherBlockService;
import dev.swirlit.indezy.service.OfferWordSuggestionService;
import dev.swirlit.indezy.service.account.AccountPurge;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pass 24 HTTP & JPA integration suite verifying:
 * - P1 GDPR export with escaped word/publisher suggestion dismissals (backslash, quotes, newlines),
 * - P1 {@code AccountPurge} nullifying {@code network_communities.creator_id} and promoting earliest active member to moderator,
 * - Pass 24 optional {@code ?version=} optimistic-locking 409 contracts on invoice, quote, and network draft deletes/publishes,
 * - Controller {@code @Validated} parameter bounds ({@code meal-allowance}, {@code page}, {@code size}, {@code before}).
 */
class Pass24FlowsIntegrationTest extends TwoAccountsIntegrationTest {

    @Autowired
    private UserRepository users;

    @Autowired
    private FreelanceRepository freelances;

    @Autowired
    private ClientRepository clients;

    @Autowired
    private OfferWordSuggestionService wordSuggestions;

    @Autowired
    private OfferPublisherBlockService publisherBlocks;

    @Autowired
    private NetworkMemberRepository networkMembers;

    @Autowired
    private NetworkCommunityRepository communities;

    @Autowired
    private NetworkCommunityMemberRepository communityMembers;

    @Autowired
    private AccountPurge accountPurge;

    @Test
    @SuppressWarnings("unchecked")
    void gdprExportHandlesEscapedWordAndPublisherDismissalsWithoutCrashing() {
        Freelance workspace = freelances.findByEmail(aliceEmail).orElseThrow();
        wordSuggestions.dismissSuggestion(workspace.getId(), "banque\\test\"line\n2");
        publisherBlocks.dismissSuggestion(workspace.getId(), "ESN\\Acme \"Corp\"\nParis");

        ResponseEntity<String> exported = call(alice, HttpMethod.GET, "/users/export", null, String.class);
        assertThat(exported.getStatusCode()).isEqualTo(HttpStatus.OK);
        Map<String, Object> body = JsonMapper.builder().build().readValue(exported.getBody(), Map.class);
        List<Map<String, Object>> dismissed = (List<Map<String, Object>>) body.get("dismissedOfferSearchSuggestions");
        assertThat(dismissed).anySatisfy(entry -> {
            assertThat(entry.get("kind")).isEqualTo("word");
            assertThat(entry.get("target")).isEqualTo("banque\\test\"line\n2");
        });
        assertThat(dismissed).anySatisfy(entry -> {
            assertThat(entry.get("kind")).isEqualTo("blockPublisher");
            assertThat(entry.get("target")).isEqualTo("ESN\\Acme \"Corp\"\nParis");
        });
    }

    @Test
    void accountPurgeClearsCommunityCreatorAndPromotesEarliestActiveModerator() {
        User tempCreator = new User();
        tempCreator.setEmail("temp.creator.p24@example.com");
        tempCreator.setPasswordHash("encoded");
        tempCreator.setFirstName("Temp");
        tempCreator.setLastName("Creator");
        tempCreator = users.saveAndFlush(tempCreator);

        User bobUser = users.findByEmail(bobEmail).orElseThrow();

        NetworkMember creatorMember = new NetworkMember();
        creatorMember.setUserId(tempCreator.getId());
        creatorMember.setHandle("temp_creator_p24");
        creatorMember.setActive(true);
        creatorMember.setJoinedAt(Instant.now());
        networkMembers.saveAndFlush(creatorMember);

        NetworkCommunity community = new NetworkCommunity();
        community.setSlug("pass24-orphan-mod");
        community.setName("Pass24 Orphan Mod");
        community.setCreatorId(tempCreator.getId());
        community = communities.saveAndFlush(community);

        NetworkCommunityMember creatorMembership = new NetworkCommunityMember();
        creatorMembership.setCommunityId(community.getId());
        creatorMembership.setUserId(tempCreator.getId());
        creatorMembership.setModerator(true);
        creatorMembership.setRemoved(false);
        communityMembers.saveAndFlush(creatorMembership);

        NetworkCommunityMember bobMembership = new NetworkCommunityMember();
        bobMembership.setCommunityId(community.getId());
        bobMembership.setUserId(bobUser.getId());
        bobMembership.setModerator(false);
        bobMembership.setRemoved(false);
        bobMembership = communityMembers.saveAndFlush(bobMembership);

        accountPurge.purge(tempCreator.getId());

        NetworkCommunity afterCommunity = communities.findById(community.getId()).orElseThrow();
        assertThat(afterCommunity.getCreatorId()).isNull();
        NetworkCommunityMember afterBob = communityMembers.findById(bobMembership.getId()).orElseThrow();
        assertThat(afterBob.isModerator()).isTrue();
    }

    @Test
    @SuppressWarnings("unchecked")
    void enforcesOptimisticLockVersionOnInvoiceQuoteAndDraftDeletesAndPublishes() {
        Freelance workspace = freelances.findByEmail(aliceEmail).orElseThrow();
        Client client = new Client();
        client.setCompanyName("Pass24 Billing Client");
        client.setCity("Paris");
        client.setAddress("10 rue de la Paix, 75002 Paris");
        client.setIsFinal(true);
        client.setFreelance(workspace);
        client = clients.saveAndFlush(client);

        Map<String, Object> line = Map.of("description", "Consulting", "quantity", 1, "unitPrice", BigDecimal.valueOf(700), "vatRate", BigDecimal.ZERO);

        ResponseEntity<Map> createdInvoice = call(alice, HttpMethod.POST, "/invoices",
            Map.of("clientId", client.getId(), "lines", List.of(line)), Map.class);
        assertThat(createdInvoice.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        long invoiceId = ((Number) createdInvoice.getBody().get("id")).longValue();
        long invoiceVersion = ((Number) createdInvoice.getBody().get("version")).longValue();

        assertThat(call(alice, HttpMethod.DELETE, "/invoices/" + invoiceId + "?version=999", null, Map.class).getStatusCode())
            .isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.DELETE, "/invoices/" + invoiceId + "?version=" + invoiceVersion, null, Void.class).getStatusCode())
            .isEqualTo(HttpStatus.NO_CONTENT);

        ResponseEntity<Map> createdQuote = call(alice, HttpMethod.POST, "/quotes",
            Map.of("clientId", client.getId(), "lines", List.of(line)), Map.class);
        assertThat(createdQuote.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        long quoteId = ((Number) createdQuote.getBody().get("id")).longValue();
        long quoteVersion = ((Number) createdQuote.getBody().get("version")).longValue();

        assertThat(call(alice, HttpMethod.DELETE, "/quotes/" + quoteId + "?version=999", null, Map.class).getStatusCode())
            .isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.DELETE, "/quotes/" + quoteId + "?version=" + quoteVersion, null, Void.class).getStatusCode())
            .isEqualTo(HttpStatus.NO_CONTENT);

        User aliceUser = users.findByEmail(aliceEmail).orElseThrow();
        if (networkMembers.findByUserId(aliceUser.getId()).isEmpty()) {
            NetworkMember member = new NetworkMember();
            member.setUserId(aliceUser.getId());
            member.setHandle("alice_p24_draft");
            member.setActive(true);
            member.setJoinedAt(Instant.now());
            networkMembers.saveAndFlush(member);
        }

        ResponseEntity<Map> createdDraft = call(alice, HttpMethod.POST, "/network/drafts",
            Map.of("text", "Pass 24 draft text"), Map.class);
        assertThat(createdDraft.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        long draftId = ((Number) createdDraft.getBody().get("id")).longValue();
        long draftVersion = ((Number) createdDraft.getBody().get("version")).longValue();

        assertThat(call(alice, HttpMethod.POST, "/network/drafts/" + draftId + "/publish?version=999", null, Map.class).getStatusCode())
            .isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.DELETE, "/network/drafts/" + draftId + "?version=999", null, Map.class).getStatusCode())
            .isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.DELETE, "/network/drafts/" + draftId + "?version=" + draftVersion, null, Void.class).getStatusCode())
            .isEqualTo(HttpStatus.NO_CONTENT);
    }

    @Test
    void enforcesValidationBoundsOnPass24Controllers() {
        Freelance workspace = freelances.findByEmail(aliceEmail).orElseThrow();
        assertThat(call(alice, HttpMethod.GET, "/expenses/meal-allowance?amount=-1", null, Map.class).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(alice, HttpMethod.GET, "/expenses/meal-allowance?amount=100001", null, Map.class).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(alice, HttpMethod.GET, "/clients/by-freelance/" + workspace.getId() + "?page=-1", null, Map.class).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(alice, HttpMethod.GET, "/contacts/by-freelance/" + workspace.getId() + "?size=201", null, Map.class).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(alice, HttpMethod.GET, "/network/conversations/1?before=0", null, Map.class).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);
    }
}
