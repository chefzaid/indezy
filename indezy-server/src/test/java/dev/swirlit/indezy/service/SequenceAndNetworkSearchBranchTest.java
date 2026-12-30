package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.ProspectionSequenceDtos;
import dev.swirlit.indezy.model.CampaignRecipient;
import dev.swirlit.indezy.model.CampaignSequenceStep;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.NetworkCommunity;
import dev.swirlit.indezy.model.NetworkIdea;
import dev.swirlit.indezy.model.NetworkMeetup;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.ProspectionCampaign;
import dev.swirlit.indezy.model.enums.CampaignRecipientStatus;
import dev.swirlit.indezy.model.enums.FeatureFlag;
import dev.swirlit.indezy.model.enums.NetworkIdeaStatus;
import dev.swirlit.indezy.repository.CampaignRecipientRepository;
import dev.swirlit.indezy.repository.CampaignSequenceStepRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.NetworkCommunityRepository;
import dev.swirlit.indezy.repository.NetworkIdeaRepository;
import dev.swirlit.indezy.repository.NetworkMeetupRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.NetworkPostRepository;
import dev.swirlit.indezy.repository.NetworkRestrictionRepository;
import dev.swirlit.indezy.repository.ProspectionCampaignRepository;
import dev.swirlit.indezy.repository.ScheduledContactEmailRepository;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SequenceAndNetworkSearchBranchTest {

    @Test
    void prospectionSequenceCoversCreateListGetPauseResumeStopAndBusinessSlots() {
        ProspectionCampaignRepository campaigns = mock(ProspectionCampaignRepository.class);
        CampaignSequenceStepRepository steps = mock(CampaignSequenceStepRepository.class);
        CampaignRecipientRepository recipients = mock(CampaignRecipientRepository.class);
        ContactRepository contacts = mock(ContactRepository.class);
        ScheduledContactEmailRepository scheduled = mock(ScheduledContactEmailRepository.class);
        ProspectionCampaignService campaignService = mock(ProspectionCampaignService.class);
        Clock clock = Clock.fixed(Instant.parse("2026-10-16T17:00:00Z"), ZoneOffset.UTC);

        ProspectionSequenceService service = new ProspectionSequenceService(
            campaigns, steps, recipients, contacts, scheduled, campaignService, clock);

        when(campaignService.start(1L, "Wave 1")).thenReturn(
            new ProspectionCampaignService.Campaign(10L, "Wave 1", LocalDateTime.now(), 0, 0, 0, 0, 0, 0, 0, List.of()));
        when(steps.saveAll(any())).thenAnswer(inv -> inv.getArgument(0));
        when(recipients.saveAll(any())).thenAnswer(inv -> inv.getArgument(0));
        when(recipients.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        Client client = new Client();
        client.setCompanyName("Acme");
        Contact active = new Contact();
        active.setId(1L);
        active.setFirstName("Alice");
        active.setLastName("A");
        active.setEmail("alice@acme.test");
        active.setClient(client);
        Contact dnc = new Contact();
        dnc.setId(2L);
        dnc.setFirstName("Bob");
        dnc.setDoNotContact(true);

        when(contacts.findWithClientByIdInAndFreelanceId(List.of(1L, 2L), 1L)).thenReturn(List.of(active, dnc));
        ProspectionSequenceDtos.CreateSequenceRequest req = new ProspectionSequenceDtos.CreateSequenceRequest(
            "Wave 1", List.of(
                new ProspectionSequenceDtos.StepWrite(1, 0, "Sub 1", "Body 1", false),
                new ProspectionSequenceDtos.StepWrite(2, 0, "Sub 2", "Body 2", true)),
            List.of(1L, 2L));
        ProspectionSequenceDtos.SequenceView created = service.create(1L, req);
        assertThat(created.steps()).hasSize(2);
        assertThat(created.recipients()).hasSize(2);

        when(steps.findByFreelanceIdOrderByCampaignIdDescStepOrderAsc(1L)).thenReturn(List.of());
        assertThat(service.list(1L)).isEmpty();

        CampaignSequenceStep st = new CampaignSequenceStep();
        st.setCampaignId(10L);
        st.setStepOrder(1);
        CampaignRecipient r1 = new CampaignRecipient();
        r1.setId(5L);
        r1.setFreelanceId(1L);
        r1.setCampaignId(10L);
        r1.setContactId(1L);
        r1.setStatus(CampaignRecipientStatus.ACTIVE);
        when(steps.findByFreelanceIdOrderByCampaignIdDescStepOrderAsc(1L)).thenReturn(List.of(st));
        ProspectionCampaign camp = new ProspectionCampaign();
        camp.setId(10L);
        camp.setName("Wave 1");
        when(campaigns.findAllById(Set.of(10L))).thenReturn(List.of(camp));
        when(campaigns.findByIdAndFreelanceId(10L, 1L)).thenReturn(Optional.of(camp));
        when(recipients.findByFreelanceIdOrderByCampaignIdDescIdAsc(1L)).thenReturn(List.of(r1));
        when(steps.findByCampaignIdOrderByStepOrderAsc(10L)).thenReturn(List.of(st));
        when(recipients.findByCampaignIdOrderByIdAsc(10L)).thenReturn(List.of(r1));
        when(contacts.findWithClientByIdInAndFreelanceId(List.of(1L), 1L)).thenReturn(List.of(active));
        assertThat(service.list(1L)).hasSize(1);
        assertThat(service.get(1L, 10L).recipients()).hasSize(1);

        when(recipients.findById(5L)).thenReturn(Optional.of(r1));
        when(contacts.findById(1L)).thenReturn(Optional.of(active));
        assertThat(service.pauseRecipient(1L, 10L, 5L).status()).isEqualTo(CampaignRecipientStatus.PAUSED);
        org.mockito.Mockito.verify(scheduled).deleteByFreelanceIdAndCampaignIdAndContactId(1L, 10L, 1L);
        assertThat(service.resumeRecipient(1L, 10L, 5L).status()).isEqualTo(CampaignRecipientStatus.ACTIVE);

        when(contacts.findById(1L)).thenReturn(Optional.of(dnc));
        assertThat(service.resumeRecipient(1L, 10L, 5L).status()).isEqualTo(CampaignRecipientStatus.STOPPED_DNC);

        // Hard-bounced or spam-complained contacts cannot be enrolled as ACTIVE or resumed
        Contact bounced = new Contact();
        bounced.setId(3L);
        bounced.setFirstName("Bounced");
        bounced.setEmailBouncedAt(LocalDateTime.of(2026, 10, 15, 8, 0));
        when(contacts.findWithClientByIdInAndFreelanceId(List.of(3L), 1L)).thenReturn(List.of(bounced));
        ProspectionSequenceDtos.SequenceView bouncedSeq = service.create(1L, new ProspectionSequenceDtos.CreateSequenceRequest(
            "Wave 1", List.of(new ProspectionSequenceDtos.StepWrite(1, 0, "Sub", "Body", false)), List.of(3L)));
        assertThat(bouncedSeq.recipients()).singleElement()
            .satisfies(rec -> {
                assertThat(rec.status()).isEqualTo(CampaignRecipientStatus.STOPPED_DNC);
                assertThat(rec.nextSendAt()).isNull();
            });
        r1.setStatus(CampaignRecipientStatus.PAUSED);
        when(contacts.findById(1L)).thenReturn(Optional.of(bounced));
        assertThat(service.resumeRecipient(1L, 10L, 5L).status()).isEqualTo(CampaignRecipientStatus.STOPPED_DNC);

        assertThat(service.stopForContact(null, CampaignRecipientStatus.REPLIED)).isZero();
        when(recipients.findByContactIdAndStatusIn(eq(1L), any())).thenReturn(List.of(), List.of(r1));
        assertThat(service.stopForContact(1L, CampaignRecipientStatus.REPLIED)).isZero();
        assertThat(service.stopForContact(1L, CampaignRecipientStatus.REPLIED)).isEqualTo(1);

        // Saturday + public holiday (Nov 1 / Nov 11) + after 17:30 Paris
        assertThat(ProspectionSequenceService.nextBusinessSlot(Instant.parse("2026-10-17T08:00:00Z"), 0)).isNotNull();
        assertThat(ProspectionSequenceService.nextBusinessSlot(Instant.parse("2026-11-10T18:00:00Z"), 0)).isNotNull();
    }

    @Test
    void networkSearchAndServedRecordCoverExtendedEntitiesAndEquals() {
        FeatureFlagService flags = mock(FeatureFlagService.class);
        NetworkService network = mock(NetworkService.class);
        NetworkPostService posts = mock(NetworkPostService.class);
        NetworkMemberRepository members = mock(NetworkMemberRepository.class);
        NetworkPostRepository postRepo = mock(NetworkPostRepository.class);
        NetworkRestrictionRepository restrictions = mock(NetworkRestrictionRepository.class);
        NetworkFollowService follows = mock(NetworkFollowService.class);
        NetworkMessageService messages = mock(NetworkMessageService.class);
        NetworkCommunityRepository communities = mock(NetworkCommunityRepository.class);
        NetworkMeetupRepository meetups = mock(NetworkMeetupRepository.class);
        NetworkIdeaRepository ideas = mock(NetworkIdeaRepository.class);

        NetworkSearchService search = new NetworkSearchService(flags, network, posts, members, postRepo, restrictions, follows, messages);
        search.setExtendedRepositories(communities, meetups, ideas);

        NetworkMember me = new NetworkMember();
        me.setUserId(1L);
        me.setActive(true);
        when(flags.isEnabled(FeatureFlag.SOCIAL_NETWORK)).thenReturn(true);
        when(members.findByUserId(1L)).thenReturn(Optional.of(me));
        when(restrictions.blockedEitherWay(1L)).thenReturn(List.of());
        when(members.findByActiveTrue()).thenReturn(List.of(me));
        when(network.liveCards(any())).thenReturn(Map.of());
        when(follows.locked(1L)).thenReturn(Set.of());
        when(posts.closedCommunities(1L)).thenReturn(Set.of(99L));
        when(postRepo.findAllByOrderByCreatedAtDescIdDesc(any())).thenReturn(List.of());
        when(messages.searchAll(eq(1L), any(), anyInt())).thenReturn(List.of());

        NetworkCommunity c1 = new NetworkCommunity();
        c1.setId(1L);
        c1.setName("Java Paris");
        c1.setSlug("java-paris");
        NetworkCommunity closed = new NetworkCommunity();
        closed.setId(99L);
        closed.setName("Java Secret");
        when(communities.findAllByOrderByNameAsc()).thenReturn(List.of(c1, closed));

        NetworkMeetup m1 = new NetworkMeetup();
        m1.setId(1L);
        m1.setTitle("Java Meetup");
        m1.setStartsAt(LocalDateTime.now().plusDays(5));
        NetworkMeetup cancelled = new NetworkMeetup();
        cancelled.setId(2L);
        cancelled.setTitle("Java Cancelled");
        cancelled.setCancelled(true);
        when(meetups.findTop1000ByStartsAtAfterOrderByStartsAtAscIdAsc(any())).thenReturn(List.of(m1, cancelled));

        NetworkIdea i1 = new NetworkIdea();
        i1.setId(1L);
        i1.setTitle("Java Export");
        i1.setStatus(NetworkIdeaStatus.PLANNED);
        when(ideas.findTop2000ByStatusNotOrderByCreatedAtDescIdDesc(NetworkIdeaStatus.MERGED)).thenReturn(List.of(i1));

        NetworkSearchService.Found found = search.search(1L, List.of("java"), 8);
        assertThat(found.communities()).hasSize(1);
        assertThat(found.events()).hasSize(1);
        assertThat(found.ideas()).hasSize(1);
        assertThat(new NetworkSearchService.Found(List.of(), List.of(), List.of(), null, null, null).ideas()).isEmpty();
        assertThat(new NetworkSearchService.Found(List.of(), List.of(), List.of()).events()).isEmpty();

        // NetworkFileService.Served equals / hashCode / toString / clone
        NetworkFileService.Served s1 = new NetworkFileService.Served("a.png", "image/png", new byte[] {1, 2}, true, 60);
        NetworkFileService.Served s2 = new NetworkFileService.Served("a.png", "image/png", new byte[] {1, 2}, true, 60);
        NetworkFileService.Served s3 = new NetworkFileService.Served("b.png", "image/png", new byte[] {3}, false, 30);
        assertThat(s1).isEqualTo(s2).hasSameHashCodeAs(s2).isNotEqualTo(s3).isNotEqualTo("other");
        assertThat(s1.content()).containsExactly(1, 2);
        assertThat(s1.toString()).contains("a.png");
    }
}
