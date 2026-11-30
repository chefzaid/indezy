package dev.swirlit.indezy.service;

import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.repository.UserRepository;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AccountLookupTest {

    private final UserRepository users = mock(UserRepository.class);

    @Test
    void findsTheAccountOfAnAddressWhateverTheCaseItIsTypedOrKeptIn() {
        User kept = new User();
        when(users.findByEmail(anyString())).thenReturn(Optional.empty());
        // An account registered before addresses were kept in lower case, typed in another case.
        when(users.findFirstByEmailIgnoreCaseOrderByIdAsc("jane.case@mail.example")).thenReturn(Optional.of(kept));

        assertThat(AccountLookup.byTypedEmail(users, "  jane.case@mail.example ")).containsSame(kept);
        assertThat(AccountLookup.byTypedEmail(users, " ")).isEmpty();
        assertThat(AccountLookup.byTypedEmail(users, null)).isEmpty();
    }
}
