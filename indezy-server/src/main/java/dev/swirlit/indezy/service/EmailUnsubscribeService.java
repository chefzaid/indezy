package dev.swirlit.indezy.service;

import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.SavedSearchEmails;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.SavedOfferSearchRepository;
import dev.swirlit.indezy.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Turns off every non-transactional email for an account at once: weekly digest, network unread-message emails,
 * network notification emails, saved-search alerts, and general reminder emails.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class EmailUnsubscribeService {

    private final UserRepository users;
    private final FreelanceRepository freelances;
    private final NetworkMemberRepository members;
    private final SavedOfferSearchRepository savedSearches;

    @Transactional
    public void unsubscribeAll(Long userId) {
        unsubscribeAll(userId, null);
    }

    @Transactional
    public void unsubscribeAll(Long userId, Long version) {
        users.findById(userId).ifPresent(user -> {
            OptimisticLocks.check(User.class, user.getId(), version, user.getVersion());
            turnAllOff(user);
        });
    }

    @Transactional
    public void unsubscribeAllByEmail(String email) {
        if (email == null || email.isBlank()) {
            return;
        }
        users.findFirstByEmailIgnoreCaseOrderByIdAsc(email.strip()).ifPresent(this::turnAllOff);
    }

    private void turnAllOff(User user) {
        user.setWeeklyReports(false);
        user.setMessageEmails(false);
        user.setBookingEmails(false);
        users.saveAndFlush(user);
        members.findByUserId(user.getId()).ifPresent(member -> {
            member.setNotificationsEmailed(null);
            members.saveAndFlush(member);
        });
        freelances.findByEmail(user.getEmail()).ifPresent(freelance -> {
            var list = savedSearches.findByFreelanceIdOrderByNameAsc(freelance.getId());
            if (!list.isEmpty()) {
                list.forEach(search -> search.setEmailFrequency(SavedSearchEmails.OFF));
                savedSearches.saveAllAndFlush(list);
            }
        });
        log.info("Account {} unsubscribed from all non-transactional emails", user.getId());
    }
}
