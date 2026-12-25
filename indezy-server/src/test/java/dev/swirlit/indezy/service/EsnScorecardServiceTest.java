package dev.swirlit.indezy.service;

import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.UserRepository;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EsnScorecardServiceTest {

    private static User member(long id) {
        User user = new User();
        user.setId(id);
        user.setEmail("member" + id + "@example.com");
        return user;
    }

    private static Freelance workspace(long id, String email) {
        Freelance freelance = new Freelance();
        freelance.setId(id);
        freelance.setEmail(email);
        return freelance;
    }

    private static Client esn(long id, Freelance freelance) {
        Client client = new Client();
        client.setId(id);
        client.setCompanyName("Conseil Lyon");
        client.setIsFinal(false);
        client.setFreelance(freelance);
        return client;
    }

    @Test
    void keepsTheMembersRecordsAWhileButLeavesOutAtOnceOneWhoStoppedSharing() {
        UserRepository users = mock(UserRepository.class);
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        ClientRepository clients = mock(ClientRepository.class);
        CompanyScorecardService scorecards = mock(CompanyScorecardService.class);
        InvoicePaymentDelays delays = mock(InvoicePaymentDelays.class);
        EsnScorecardService service = new EsnScorecardService(mock(NetworkService.class), users, freelances, clients, scorecards, delays,
            Clock.fixed(Instant.parse("2026-11-29T10:00:00Z"), ZoneOffset.UTC));
        Freelance alices = workspace(10, "member1@example.com");
        Freelance bobs = workspace(20, "member2@example.com");
        when(users.findByShareEsnRecordsIsNullOrShareEsnRecordsTrue()).thenReturn(List.of(member(1), member(2)));
        when(freelances.findByEmailIn(any())).thenReturn(List.of(alices, bobs));
        when(clients.findByFreelanceIdIn(any())).thenReturn(List.of(esn(100, alices), esn(200, bobs)));
        when(delays.byClient(anyLong())).thenReturn(List.of());
        when(scorecards.scorecard(anyLong())).thenReturn(new CompanyScorecardService.Scorecard(3, 1, 1, 50, 20, 2, 15, 25, 2, 3, null, 0));
        when(users.sharingEsnRecords()).thenReturn(List.of(1L, 2L));

        assertThat(service.points()).extracting(EsnScorecardService.Point::userId).containsExactlyInAnyOrder(1L, 2L);
        // Bob stops sharing: out at once, though the records are not read again.
        when(users.sharingEsnRecords()).thenReturn(List.of(1L));
        assertThat(service.points()).extracting(EsnScorecardService.Point::userId).containsExactly(1L);
        verify(clients, times(1)).findByFreelanceIdIn(any());
    }

    @Test
    void coversBoardThresholdCompanyLookupDuplicatesNullMarginsAndEmptyWorkspaces() {
        UserRepository users = mock(UserRepository.class);
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        ClientRepository clients = mock(ClientRepository.class);
        CompanyScorecardService scorecards = mock(CompanyScorecardService.class);
        InvoicePaymentDelays delays = mock(InvoicePaymentDelays.class);
        NetworkService network = mock(NetworkService.class);
        EsnScorecardService service = new EsnScorecardService(network, users, freelances, clients, scorecards, delays,
            Clock.fixed(Instant.parse("2026-11-29T10:00:00Z"), ZoneOffset.UTC));

        // 5 active sharing members + 1 deleted + 1 null-email
        User deleted = member(90);
        deleted.setDeletedAt(java.time.LocalDateTime.of(2026, 1, 1, 0, 0));
        User noEmail = new User();
        noEmail.setId(91L);
        List<User> allUsers = new java.util.ArrayList<>(List.of(member(1), member(2), member(3), member(4), member(5), deleted, noEmail));
        List<Freelance> wsList = List.of(
            workspace(10, "member1@example.com"), workspace(20, "member2@example.com"),
            workspace(30, "member3@example.com"), workspace(40, "member4@example.com"),
            workspace(50, "member5@example.com"), workspace(60, "orphan@example.com"));
        // Workspace 10 has duplicate ESN entries (one with fewer, one with more opps), a final client, a zero-opp ESN, and a punctuation-only ESN
        Client dupLow = esn(101, wsList.get(0));
        Client dupHigh = esn(102, wsList.get(0));
        Client dupLower = esn(103, wsList.get(0));
        Client finalClient = esn(104, wsList.get(0));
        finalClient.setIsFinal(true);
        Client zeroOpp = esn(105, wsList.get(0));
        zeroOpp.setCompanyName("Zero ESN");
        Client punct = esn(106, wsList.get(0));
        punct.setCompanyName(" --- ");

        List<Client> allClients = List.of(
            dupLow, dupHigh, dupLower, finalClient, zeroOpp, punct,
            esn(201, wsList.get(1)), esn(301, wsList.get(2)), esn(401, wsList.get(3)), esn(501, wsList.get(4)));

        when(users.findByShareEsnRecordsIsNullOrShareEsnRecordsTrue()).thenReturn(allUsers);
        when(freelances.findByEmailIn(any())).thenReturn(wsList);
        when(clients.findByFreelanceIdIn(any())).thenReturn(allClients);
        when(users.sharingEsnRecords()).thenReturn(List.of(1L, 2L, 3L, 4L, 5L));

        when(delays.byClient(anyLong())).thenReturn(List.of());
        when(delays.byClient(10L)).thenReturn(List.of(
            new dev.swirlit.indezy.dto.InvoiceDtos.PaymentDelay(102L, 2, 35L, 5L),
            new dev.swirlit.indezy.dto.InvoiceDtos.PaymentDelay(102L, 1, 40L, 0L)));

        when(scorecards.scorecard(101L)).thenReturn(new CompanyScorecardService.Scorecard(2, 1, 1, 50, 20, 2, 15, 25, 2, 3, null, 0));
        when(scorecards.scorecard(102L)).thenReturn(new CompanyScorecardService.Scorecard(5, 2, 1, 60, 18, 2, 14, 20, 2, 4, null, 0));
        when(scorecards.scorecard(103L)).thenReturn(new CompanyScorecardService.Scorecard(1, 0, 1, null, null, 0, null, null, 0, null, null, 0));
        when(scorecards.scorecard(105L)).thenReturn(new CompanyScorecardService.Scorecard(0, 0, 0, null, null, 0, null, null, 0, null, null, 0));
        when(scorecards.scorecard(201L)).thenReturn(new CompanyScorecardService.Scorecard(3, 1, 1, 55, 21, 2, 12, 22, 2, 5, null, 0));
        when(scorecards.scorecard(301L)).thenReturn(new CompanyScorecardService.Scorecard(3, 1, 1, 65, 15, 2, 16, 24, 2, 2, null, 0));
        when(scorecards.scorecard(401L)).thenReturn(new CompanyScorecardService.Scorecard(3, 1, 1, 70, 25, 2, 18, 26, 2, 6, null, 0));
        when(scorecards.scorecard(501L)).thenReturn(new CompanyScorecardService.Scorecard(3, 1, 1, 45, 30, 2, null, null, 0, 7, null, 0));

        User reader = member(1);
        reader.setShareEsnRecords(true);
        when(users.findById(1L)).thenReturn(java.util.Optional.of(reader));

        EsnScorecardService.Board board = service.board(1L);
        assertThat(board.companies()).hasSize(1);
        assertThat(board.companies().getFirst().freelancers()).isEqualTo(5);
        assertThat(board.companies().getFirst().offerRate()).isNotNull();
        // Only 4 of 5 have margins -> marginLow/High remain null
        assertThat(board.companies().getFirst().marginLow()).isNull();

        // company(): known ESN, unknown ESN (0 points), punctuation-only name, missing client 404
        when(clients.findById(102L)).thenReturn(java.util.Optional.of(dupHigh));
        assertThat(service.company(1L, 102L).freelancers()).isEqualTo(5);

        Client unknown = esn(777, wsList.get(0));
        unknown.setCompanyName("Unknown ESN");
        when(clients.findById(777L)).thenReturn(java.util.Optional.of(unknown));
        assertThat(service.company(1L, 777L).freelancers()).isZero();

        when(clients.findById(106L)).thenReturn(java.util.Optional.of(punct));
        assertThat(service.company(1L, 106L).freelancers()).isZero();

        when(clients.findById(404L)).thenReturn(java.util.Optional.empty());
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.company(1L, 404L))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);

        // Fresh service with no sharing users covers empty byEmail / empty workspaces branches
        EsnScorecardService emptySvc = new EsnScorecardService(network, users, freelances, clients, scorecards, delays,
            Clock.fixed(Instant.parse("2026-11-29T10:00:00Z"), ZoneOffset.UTC));
        when(users.findByShareEsnRecordsIsNullOrShareEsnRecordsTrue()).thenReturn(List.of());
        assertThat(emptySvc.points()).isEmpty();
    }
}
