package dev.swirlit.indezy.service;

import dev.swirlit.indezy.mail.Email;
import dev.swirlit.indezy.mail.MailException;
import dev.swirlit.indezy.mail.ResendMailer;
import dev.swirlit.indezy.model.Booking;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.push.PushEvent;
import dev.swirlit.indezy.push.PushService;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.UserRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Push notification dispatch, after-commit email delivery, and owner profile lookups extracted from
 * {@link BookingService}.
 */
@Slf4j
final class BookingNotificationHelper {

    private BookingNotificationHelper() {
    }

    static boolean ownerActive(FreelanceRepository freelances, UserRepository userRepo, Long freelanceId) {
        if (userRepo == null) {
            return true;
        }
        return freelances.findById(freelanceId)
            .flatMap(freelance -> userRepo.findByEmail(freelance.getEmail()))
            .map(User::isActive)
            .orElse(false);
    }

    static String freelancerName(FreelanceRepository freelances, Long freelanceId) {
        return freelances.findById(freelanceId).map(BookingNotificationHelper::name).orElse("");
    }

    static String name(Freelance freelance) {
        return Stream.of(freelance.getFirstName(), freelance.getLastName())
            .filter(part -> part != null && !part.isBlank())
            .collect(Collectors.joining(" "));
    }

    static String ownerEmail(FreelanceRepository freelances, Long freelanceId) {
        return freelances.findById(freelanceId).map(Freelance::getEmail).orElse(null);
    }

    static DocumentLanguage ownerLanguage(FreelanceRepository freelances, UserRepository userRepo, Long freelanceId) {
        if (userRepo == null) {
            return DocumentLanguage.FR;
        }
        return freelances.findById(freelanceId)
            .flatMap(f -> userRepo.findByEmail(f.getEmail()))
            .filter(u -> "en".equalsIgnoreCase(u.getLanguagePreference()))
            .map(u -> DocumentLanguage.EN)
            .orElse(DocumentLanguage.FR);
    }

    static void pushBooking(FreelanceRepository freelances, UserRepository userRepo, PushService push,
                            Long freelanceId, Booking booking, boolean cancelled) {
        if (push == null || userRepo == null) {
            return;
        }
        freelances.findById(freelanceId)
            .map(Freelance::getEmail)
            .flatMap(userRepo::findByEmail)
            .ifPresent(user -> {
                String who = booking.getCompany() != null ? booking.getName() + " (" + booking.getCompany() + ")" : booking.getName();
                Map<DocumentLanguage, String[]> texts = cancelled ?
                    Map.of(
                        DocumentLanguage.FR, new String[]{"Appel annulé", who + " a annulé l'appel réservé."},
                        DocumentLanguage.EN, new String[]{"Call cancelled", who + " cancelled the booked call."}) :
                    Map.of(
                        DocumentLanguage.FR, new String[]{"Nouvel appel réservé", who + " a réservé un appel."},
                        DocumentLanguage.EN, new String[]{"New call booked", who + " booked a call."});
                push.notify(PushEvent.BOOKINGS, List.of(user.getId()), texts, "/booking");
            });
    }

    /** Sends an email after the surrounding DB transaction commits so no DB lock is held across HTTP. */
    static void sendAfterCommit(ResendMailer mailSender, Email email) {
        if (email == null || mailSender == null || !mailSender.configured()) {
            return;
        }
        Runnable send = () -> {
            try {
                mailSender.send(email);
            } catch (MailException e) {
                log.warn("Booking email {} could not be sent: {}", email, e.getMessage());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    send.run();
                }
            });
        } else {
            send.run();
        }
    }
}
