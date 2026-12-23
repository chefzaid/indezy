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
}
