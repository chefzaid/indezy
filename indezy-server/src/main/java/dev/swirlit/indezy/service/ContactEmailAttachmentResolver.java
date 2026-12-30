package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.CvProfileDtos;
import dev.swirlit.indezy.mail.MailProperties;
import dev.swirlit.indezy.model.BookingPage;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.ProfileCv;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.DossierFormat;
import dev.swirlit.indezy.model.enums.DossierLayout;
import dev.swirlit.indezy.repository.BookingPageRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.util.SkillNames;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.stream.Stream;

/**
 * CV/dossier attachment selection, skill-matching lookup, and booking-link template substitution extracted from
 * {@link ContactEmailService}.
 */
final class ContactEmailAttachmentResolver {

    /** The dossier attached to an email, its MIME type, and the CV profile or CV version it was drawn from. */
    record Attached(ActivityReportService.PdfFile file, String contentType, Long profileId, Long versionId) {
    }

    /** Collaborators needed to pick and render a CV/dossier attachment. */
    record Services(
            ProjectRepository projects,
            DossierService dossiers,
            Transactions transactions,
            ProfileCvService profileCvs,
            CvProfileService cvProfiles,
            CvVersionService cvVersions) {
    }

    private ContactEmailAttachmentResolver() {
    }

    static String bookingLinkFor(BookingPageRepository pages, MailProperties mail, Long freelanceId) {
        if (pages == null || mail == null) {
            return null;
        }
        String appUrl = mail.appUrl();
        if (appUrl.isBlank()) {
            return null;
        }
        return pages.findByFreelanceId(freelanceId)
            .filter(BookingPage::isEnabled)
            .map(BookingPage::getSlug)
            .filter(slug -> slug != null && !slug.isBlank())
            .map(slug -> appUrl + "/book/" + slug)
            .orElse(null);
    }

    static String substituteBookingLink(String text, String bookingLink) {
        if (text == null || bookingLink == null || !text.contains("bookingLink")) {
            return text;
        }
        return text.replaceAll("\\{\\{\\s*bookingLink\\s*\\}\\}", Matcher.quoteReplacement(bookingLink));
    }

    static String mimeFor(DossierFormat format) {
        return format == DossierFormat.DOCX ?
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document" : "application/pdf";
    }

    static Attached attach(
            Services services,
            Function<Contact, Set<String>> companyAsked,
            Long userId,
            Long freelanceId,
            Contact contact,
            ContactEmailService.Message message,
            DocumentLanguage language) {
        DossierLayout layout = message.cvLayout() == null ? DossierLayout.NAMED : message.cvLayout();
        DossierFormat format = message.cvFormat() == null ? DossierFormat.PDF : message.cvFormat();
        String mime = mimeFor(format);
        if (message.useKeptCv() && services.profileCvs() != null && services.profileCvs().info(freelanceId).isPresent()) {
            ProfileCv kept = services.profileCvs().file(freelanceId);
            return new Attached(new ActivityReportService.PdfFile(kept.getFileName(), kept.getContent()),
                kept.getContentType() != null ? kept.getContentType() : "application/pdf", null, null);
        }
        Long projectId = message.projectId();
        Long cvProfileId = message.cvProfileId();
        if (message.cvVersionId() != null && projectId != null && services.cvVersions() != null &&
                services.cvVersions().exists(freelanceId, projectId, message.cvVersionId())) {
            return new Attached(services.cvVersions().file(userId, freelanceId, projectId, message.cvVersionId(), layout, format), mime, null,
                message.cvVersionId());
        }
        Set<String> asked = services.transactions().read(() -> askedFor(services.projects(), companyAsked, freelanceId, contact, projectId));
        Long chosen = cvProfileId != null && services.cvProfiles() != null && services.cvProfiles().exists(freelanceId, cvProfileId) ?
            cvProfileId : null;
        if (chosen == null && services.cvProfiles() != null) {
            chosen = services.cvProfiles().closest(userId, freelanceId, asked).map(CvProfileDtos.Profile::id).orElse(null);
        }
        if (chosen != null) {
            return new Attached(services.cvProfiles().fileWithin(userId, freelanceId, chosen, layout, language, format), mime, chosen, null);
        }
        return new Attached(services.dossiers().render(
            DossierService.focused(services.dossiers().dossier(userId, freelanceId, layout), asked), language, format), mime, null, null);
    }

    static Set<String> askedFor(
            ProjectRepository projects,
            Function<Contact, Set<String>> companyAsked,
            Long freelanceId,
            Contact contact,
            Long projectId) {
        Set<String> asked = new HashSet<>(companyAsked.apply(contact));
        if (projectId != null) {
            projects.findById(projectId)
                .filter(project -> project.getFreelance() != null && freelanceId.equals(project.getFreelance().getId()))
                .map(Project::getTechStack).ifPresent(stack -> Stream.of(stack.split("[,;/|]")).map(String::strip)
                    .filter(part -> !part.isEmpty()).map(part -> SkillNames.key(SkillNames.canonical(part))).forEach(asked::add));
        }
        asked.remove("");
        return asked;
    }

    static Map<Long, CvProfileDtos.Profile> cvProfilesFor(
            ContactRepository contacts,
            CvProfileService cvProfiles,
            Function<List<Contact>, Map<Long, Set<String>>> askedEachFn,
            Long userId,
            Long freelanceId,
            List<Long> contactIds) {
        List<Contact> found = contacts.findWithClientByIdInAndFreelanceId(contactIds, freelanceId);
        Map<Long, CvProfileDtos.Profile> byContact = new LinkedHashMap<>();
        if (cvProfiles == null || found.isEmpty()) {
            return byContact;
        }
        Map<Long, Set<String>> asked = askedEachFn.apply(found);
        List<Optional<CvProfileDtos.Profile>> closest = cvProfiles.closest(
            userId, freelanceId, found.stream().map(contact -> asked.get(contact.getId())).toList());
        for (int index = 0; index < found.size(); index++) {
            Long contactId = found.get(index).getId();
            closest.get(index).ifPresent(profile -> byContact.put(contactId, profile));
        }
        return byContact;
    }
}
