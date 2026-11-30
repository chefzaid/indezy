package dev.swirlit.indezy.service;

import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.repository.UserRepository;

import java.util.Locale;
import java.util.Optional;

/** Finds the account an address typed (to sign in, to reset a password) is: the same address whatever its case. */
final class AccountLookup {

    private AccountLookup() {
    }

    /**
     * Its exact spelling first (the unique index), then in lower case as addresses are kept, else in any case, as an
     * account registered before addresses were kept in lower case may hold it; empty for a blank address.
     */
    static Optional<User> byTypedEmail(UserRepository users, String typed) {
        if (typed == null || typed.isBlank()) {
            return Optional.empty();
        }
        String email = typed.strip();
        return users.findByEmail(email).or(() -> users.findByEmail(email.toLowerCase(Locale.ROOT)))
            .or(() -> users.findFirstByEmailIgnoreCaseOrderByIdAsc(email));
    }
}
