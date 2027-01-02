package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.DocumentTemplateDto;
import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.dto.ProfileCvDto;
import dev.swirlit.indezy.mapper.ClientMapper;
import dev.swirlit.indezy.media.MalwareScanner;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.DocumentTemplate;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.NetworkConversation;
import dev.swirlit.indezy.model.NetworkConversationMember;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.ProfileCv;
import dev.swirlit.indezy.model.SavedOfferSearch;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.DocumentTemplateKind;
import dev.swirlit.indezy.model.enums.NetworkMessageRequestStatus;
import dev.swirlit.indezy.model.enums.SavedSearchEmails;
import dev.swirlit.indezy.realtime.NetworkPresence;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.DocumentTemplateRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.NetworkConversationMemberRepository;
import dev.swirlit.indezy.repository.NetworkFollowRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.NetworkMessageRepository;
import dev.swirlit.indezy.repository.NetworkRestrictionRepository;
import dev.swirlit.indezy.repository.PipelineTemplateRepository;
import dev.swirlit.indezy.repository.ProfileCvRepository;
import dev.swirlit.indezy.repository.SavedOfferSearchRepository;
import dev.swirlit.indezy.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Pass 23 branch-coverage unit tests covering {@link DocumentTemplateService}, {@link ProfileCvService},
 * {@link EmailUnsubscribeService}, {@link NetworkConversations}, and {@link ClientService}.
 */
class Pass23BranchCoverageTest {

    private static final byte[] MINIMAL_PDF = ("%PDF-1.4\n1 0 obj<<>>endobj\ntrailer<<>>\n%%EOF\n")
        .getBytes(StandardCharsets.US_ASCII);

    @Test
    void coversDocumentTemplateAndProfileCvOptimisticLockBranches() {
        DocumentTemplateRepository tplRepo = mock(DocumentTemplateRepository.class);
        MalwareScanner scanner = mock(MalwareScanner.class);
        Transactions tx = mock(Transactions.class);
        when(tx.write(any())).thenAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get());
        when(scanner.scan(any())).thenReturn(Optional.empty());
        DocumentTemplateService tplSvc = new DocumentTemplateService(tplRepo, scanner, tx);

        DocumentTemplate existing = new DocumentTemplate();
        existing.setId(5L);
        existing.setVersion(3L);
        existing.setKind(DocumentTemplateKind.INVOICE);
        when(tplRepo.findByFreelanceIdAndKind(1L, DocumentTemplateKind.INVOICE)).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> tplSvc.remove(1L, DocumentTemplateKind.INVOICE, 2L))
            .isInstanceOf(ObjectOptimisticLockingFailureException.class);
        tplSvc.remove(1L, DocumentTemplateKind.INVOICE, 3L);
        verify(tplRepo).delete(existing);
        assertThat(new DocumentTemplateDto(DocumentTemplateKind.INVOICE, "a.docx", null, List.of(), List.of(), List.of()).version()).isNull();

        ProfileCvRepository cvRepo = mock(ProfileCvRepository.class);
        ProfileCvService cvSvc = new ProfileCvService(cvRepo, scanner, tx);
        ProfileCv existingCv = new ProfileCv();
        existingCv.setId(9L);
        existingCv.setVersion(4L);
        existingCv.setFileName("old.pdf");
        existingCv.setContentType("application/pdf");
        existingCv.setSizeBytes(MINIMAL_PDF.length);
        when(cvRepo.findByFreelanceId(1L)).thenReturn(Optional.of(existingCv));

        assertThatThrownBy(() -> cvSvc.keep(1L, "new.pdf", MINIMAL_PDF, 1L))
            .isInstanceOf(ObjectOptimisticLockingFailureException.class);
        assertThatThrownBy(() -> cvSvc.remove(1L, 1L))
            .isInstanceOf(ObjectOptimisticLockingFailureException.class);
        when(cvRepo.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        ProfileCvDto kept = cvSvc.keep(1L, "new.pdf", MINIMAL_PDF, 4L);
        assertThat(kept.version()).isEqualTo(4L);
        cvSvc.remove(1L, 4L);
        verify(cvRepo).delete(existingCv);
    }

    @Test
    void coversEmailUnsubscribeAndNetworkConversationsBatchingBranches() {
        UserRepository userRepo = mock(UserRepository.class);
        FreelanceRepository freelanceRepo = mock(FreelanceRepository.class);
        NetworkMemberRepository memberRepo = mock(NetworkMemberRepository.class);
        SavedOfferSearchRepository searchRepo = mock(SavedOfferSearchRepository.class);
        EmailUnsubscribeService unsub = new EmailUnsubscribeService(userRepo, freelanceRepo, memberRepo, searchRepo);

        unsub.unsubscribeAllByEmail(null);
        unsub.unsubscribeAllByEmail("   ");
        verify(userRepo, never()).findFirstByEmailIgnoreCaseOrderByIdAsc(any());

        User user = new User();
        user.setId(7L);
        user.setEmail("u@ex.test");
        user.setVersion(2L);
        when(userRepo.findById(7L)).thenReturn(Optional.of(user));
        assertThatThrownBy(() -> unsub.unsubscribeAll(7L, 1L)).isInstanceOf(ObjectOptimisticLockingFailureException.class);

        Freelance fl = new Freelance();
        fl.setId(11L);
        SavedOfferSearch search = new SavedOfferSearch();
        search.setEmailFrequency(SavedSearchEmails.DAILY);
        when(freelanceRepo.findByEmail("u@ex.test")).thenReturn(Optional.of(fl));
        when(searchRepo.findByFreelanceIdOrderByNameAsc(11L)).thenReturn(List.of(search));
        when(memberRepo.findByUserId(7L)).thenReturn(Optional.empty());

        unsub.unsubscribeAll(7L, 2L);
        assertThat(search.getEmailFrequency()).isEqualTo(SavedSearchEmails.OFF);
        verify(searchRepo).saveAllAndFlush(List.of(search));

        // NetworkConversations.cards empty + batched pending outbound listing
        NetworkConversationMemberRepository partRepo = mock(NetworkConversationMemberRepository.class);
        NetworkMessageRepository msgRepo = mock(NetworkMessageRepository.class);
        NetworkMemberRepository netMemberRepo = mock(NetworkMemberRepository.class);
        NetworkFollowRepository followRepo = mock(NetworkFollowRepository.class);
        NetworkRestrictionRepository restrRepo = mock(NetworkRestrictionRepository.class);
        NetworkService netSvc = mock(NetworkService.class);
        NetworkPresence presence = mock(NetworkPresence.class);
        NetworkConversations shared = new NetworkConversations(
            netSvc, netMemberRepo, followRepo, restrRepo, partRepo, msgRepo,
            Clock.fixed(Instant.parse("2027-01-02T12:00:00Z"), ZoneOffset.UTC), presence);

        assertThat(shared.cards(null)).isEmpty();
        assertThat(shared.cards(List.of())).isEmpty();

        NetworkConversation pending = new NetworkConversation();
        pending.setId(50L);
        pending.setPairKey("1:2");
        pending.setCreatedBy(1L);
        pending.setRequestStatus(NetworkMessageRequestStatus.PENDING);

        NetworkConversationMember p1 = new NetworkConversationMember();
        p1.setConversationId(50L);
        p1.setUserId(1L);
        NetworkConversationMember p2 = new NetworkConversationMember();
        p2.setConversationId(50L);
        p2.setUserId(2L);
        when(partRepo.findByConversationIdIn(List.of(50L))).thenReturn(List.of(p1, p2));
        when(netMemberRepo.findByUserIdIn(anyCollection())).thenReturn(List.of());
        when(netSvc.liveCards(any())).thenReturn(Map.of());
        when(restrRepo.blockedEitherWay(1L)).thenReturn(List.of());
        when(msgRepo.unreadIn(eq(List.of(50L)), eq(1L), any())).thenReturn(List.of());
        when(msgRepo.conversationIdsSentBy(List.of(50L), 1L)).thenReturn(List.of(50L));

        NetworkConversations.Listing listing = shared.listing(1L, List.of(pending));
        assertThat(listing.sentInPendingRequests()).isEqualTo(Set.of(50L));

        NetworkMember m2 = new NetworkMember();
        m2.setUserId(2L);
        m2.setHandle("bob");
        when(netMemberRepo.findByUserIdIn(List.of(2L))).thenReturn(List.of(m2));
        NetworkDtos.MemberCard bobCard = mock(NetworkDtos.MemberCard.class);
        when(netSvc.liveCards(List.of(m2))).thenReturn(Map.of(2L, bobCard));
        assertThat(shared.cards(List.of(2L))).containsEntry(2L, bobCard);
    }

    @Test
    void coversClientServiceDeleteAllPartialAndFallbackBranches() {
        ClientRepository clientRepo = mock(ClientRepository.class);
        FreelanceRepository freelanceRepo = mock(FreelanceRepository.class);
        ClientMapper mapper = mock(ClientMapper.class);
        PipelineTemplateRepository tplRepo = mock(PipelineTemplateRepository.class);
        ContactRepository contactRepo = mock(ContactRepository.class);
        ClientService svc = new ClientService(clientRepo, freelanceRepo, mapper, tplRepo, contactRepo);

        assertThat(svc.deleteAll(List.of()).deleted()).isZero();

        Client c = new Client();
        c.setId(10L);
        when(clientRepo.findAllById(anyCollection())).thenReturn(List.of());
        when(clientRepo.findById(10L)).thenReturn(Optional.of(c));
        when(contactRepo.findIdsByClientIdIn(List.of(10L))).thenReturn(List.of());

        var result = svc.deleteAll(List.of(10L));
        assertThat(result.deleted()).isEqualTo(1);
        verify(tplRepo).detachClients(List.of(10L));
        verify(clientRepo).deleteAll(List.of(c));
    }
}
