package dev.swirlit.indezy.service;

import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.SavedOfferSearch;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.SavedSearchEmails;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.SavedOfferSearchRepository;
import dev.swirlit.indezy.repository.UserRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class EmailUnsubscribeServiceTest {

    @Test
    void turnsOffAllNonTransactionalEmailsByIdAndByEmailIgnoringNullOrBlank() {
        UserRepository users = mock(UserRepository.class);
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        NetworkMemberRepository members = mock(NetworkMemberRepository.class);
        SavedOfferSearchRepository savedSearches = mock(SavedOfferSearchRepository.class);
        EmailUnsubscribeService service = new EmailUnsubscribeService(users, freelances, members, savedSearches);

        service.unsubscribeAllByEmail(null);
        service.unsubscribeAllByEmail("   ");
        verifyNoInteractions(users);

        User user = new User();
        user.setId(5L);
        user.setEmail("alice@example.com");
        user.setWeeklyReports(true);
        user.setMessageEmails(true);
        user.setBookingEmails(true);

        NetworkMember member = new NetworkMember();
        member.setUserId(5L);
        Freelance freelance = new Freelance();
        freelance.setId(10L);
        SavedOfferSearch search = new SavedOfferSearch();
        search.setEmailFrequency(SavedSearchEmails.DAILY);

        when(users.findFirstByEmailIgnoreCaseOrderByIdAsc("alice@example.com")).thenReturn(Optional.of(user));
        when(members.findByUserId(5L)).thenReturn(Optional.of(member));
        when(freelances.findByEmail("alice@example.com")).thenReturn(Optional.of(freelance));
        when(savedSearches.findByFreelanceIdOrderByNameAsc(10L)).thenReturn(List.of(search));

        service.unsubscribeAllByEmail("  alice@example.com ");
        assertThat(user.getWeeklyReports()).isFalse();
        assertThat(user.getMessageEmails()).isFalse();
        assertThat(user.getBookingEmails()).isFalse();
        assertThat(search.getEmailFrequency()).isEqualTo(SavedSearchEmails.OFF);
        verify(users).saveAndFlush(user);
        verify(members).saveAndFlush(member);

        when(users.findById(5L)).thenReturn(Optional.of(user));
        service.unsubscribeAll(5L);
        when(users.findById(99L)).thenReturn(Optional.empty());
        service.unsubscribeAll(99L);
    }
}
