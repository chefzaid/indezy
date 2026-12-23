package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.TestimonialDtos;
import dev.swirlit.indezy.mail.MailException;
import dev.swirlit.indezy.mail.ResendMailer;
import dev.swirlit.indezy.mail.TestimonialRequestEmailComposer;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Emails a testimonial's link to the person asked, once it is saved and outside its transaction: an email that cannot go
 * leaves the request and its link as they are, for the freelancer to give by hand.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class TestimonialRequestEmails {

    private final ResendMailer mailer;
    private final TestimonialRequestEmailComposer composer;
    private final FreelanceRepository freelances;
    private final UserRepository users;

    /** The link, saying whether it went by email. */
    public TestimonialDtos.Link send(Long freelanceId, TestimonialDtos.Link link) {
        return send(freelanceId, link, "");
    }

    /** The link, with an optional idempotency key suffix (e.g. for renewed requests), saying whether it went by email. */
    public TestimonialDtos.Link send(Long freelanceId, TestimonialDtos.Link link, String keySuffix) {
        TestimonialDtos.Testimonial testimonial = link.testimonial();
        if (testimonial.recipientEmail() == null || !mailer.configured()) {
            return link;
        }
        Freelance freelance = freelances.findById(freelanceId).orElse(null);
        if (freelance == null) {
            return link;
        }
        String name = Stream.of(freelance.getFirstName(), freelance.getLastName()).filter(Objects::nonNull).map(String::strip)
            .filter(part -> !part.isEmpty()).collect(Collectors.joining(" "));
        DocumentLanguage language = languageOf(freelance.getEmail());
        try {
            mailer.send(composer.compose(testimonial.recipientName(), testimonial.recipientEmail(), name, language, link.token(),
                testimonial.expiresAt(), "testimonial-request-" + testimonial.id() + (keySuffix == null ? "" : keySuffix)));
            log.info("Emailed testimonial {} to its recipient", testimonial.id());
            return link.emailed(true);
        } catch (MailException e) {
            log.warn("The email of testimonial {} was not sent: {}", testimonial.id(), e.getMessage());
            return link;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return link;
        }
    }

    /** Emails the freelancer when a contact submits a testimonial; never fails the submission. */
    public void notifyReceived(TestimonialService.ReceivedNotice notice) {
        if (notice == null || !mailer.configured()) {
            return;
        }
        Freelance freelance = freelances.findById(notice.freelanceId()).orElse(null);
        if (freelance == null || freelance.getEmail() == null || freelance.getEmail().isBlank()) {
            return;
        }
        DocumentLanguage language = languageOf(freelance.getEmail());
        try {
            mailer.send(composer.received(freelance.getEmail(), notice.authorName(), notice.authorTitle(), notice.text(), language,
                "testimonial-received-" + notice.testimonialId()));
            log.info("Notified freelancer of received testimonial {}", notice.testimonialId());
        } catch (MailException e) {
            log.warn("Could not notify freelancer of testimonial {}: {}", notice.testimonialId(), e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private DocumentLanguage languageOf(String email) {
        return email == null ? DocumentLanguage.FR : users.findByEmail(email)
            .filter(user -> "en".equalsIgnoreCase(user.getLanguagePreference())).map(user -> DocumentLanguage.EN).orElse(DocumentLanguage.FR);
    }
}
