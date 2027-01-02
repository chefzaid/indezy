package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.BookingDtos;
import dev.swirlit.indezy.dto.ProjectDto;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Booking;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.ContactInteraction;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.InterviewStep;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.InteractionChannel;
import dev.swirlit.indezy.model.enums.InteractionDirection;
import dev.swirlit.indezy.model.enums.OfferPricingKind;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.model.enums.StepStatus;
import dev.swirlit.indezy.repository.BookingRepository;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.InterviewStepRepository;
import dev.swirlit.indezy.repository.ProjectRepository;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Optional;

/**
 * CRM conversion and linked interview-step cancellation logic extracted from {@link BookingService}.
 */
final class BookingCrmConversionHelper {

    private BookingCrmConversionHelper() {
    }

    record Dependencies(
        BookingRepository bookings,
        FreelanceRepository freelances,
        InterviewStepRepository steps,
        ClientRepository clients,
        ContactRepository contacts,
        ProjectService projectService,
        ProjectRepository projectRepository,
        ContactInteractionRepository interactions) {
    }

    static void cancelLinkedStep(InterviewStepRepository steps, Booking booking) {
        if (booking.getProjectId() == null) {
            return;
        }
        LocalDateTime scheduled = LocalDateTime.ofInstant(booking.getStartsAt(), BookingSlots.PARIS);
        steps.findByProjectId(booking.getProjectId()).stream()
            .filter(step -> step.getStatus() == StepStatus.PLANNED && scheduled.equals(step.getDate()))
            .forEach(step -> {
                step.setStatus(StepStatus.CANCELED);
                steps.saveAndFlush(step);
            });
    }

    static BookingDtos.ConvertResult convertToCrm(Dependencies deps, Long freelanceId, Long bookingId,
                                                  BookingDtos.ConvertRequest request, DocumentLanguage lang) {
        Booking booking = deps.bookings().lockByIdAndFreelanceId(bookingId, freelanceId)
            .or(() -> deps.bookings().findByIdAndFreelanceId(bookingId, freelanceId))
            .orElseThrow(() -> new ResourceNotFoundException("Booking not found"));
        OptimisticLocks.check(Booking.class, bookingId, request == null ? null : request.version(), booking.getVersion());
        if (deps.clients() == null || deps.contacts() == null || deps.projectService() == null) {
            throw new IllegalStateException("CRM repositories not configured");
        }
        Freelance freelance = deps.freelances().findById(freelanceId)
            .orElseThrow(() -> new ResourceNotFoundException("Workspace not found"));

        String companyName = booking.getCompany() != null && !booking.getCompany().isBlank() ?
            booking.getCompany().strip() : (booking.getName() != null && !booking.getName().isBlank() ? booking.getName().strip() : "Contact");
        Optional<Contact> existingContact = findContactByEmail(deps.contacts(), freelanceId, booking.getEmail());
        Client client = existingContact.map(Contact::getClient).orElseGet(() ->
            deps.clients().findFirstByFreelanceIdAndCompanyNameIgnoreCase(freelanceId, companyName).orElseGet(() -> {
                Client created = new Client();
                created.setCompanyName(companyName);
                created.setCity("France");
                created.setIsFinal(false);
                created.setFreelance(freelance);
                return deps.clients().save(created);
            }));

        Contact contact = existingContact.orElseGet(() -> {
            String[] parts = splitName(booking.getName());
            Contact created = new Contact();
            created.setFirstName(parts[0]);
            created.setLastName(parts[1]);
            created.setEmail(booking.getEmail());
            created.setPhone(blankToNull(booking.getPhone()));
            created.setNotes(booking.getMessage());
            created.setClient(client);
            created.setFreelance(freelance);
            return deps.contacts().save(created);
        });
        if (existingContact.isPresent() && (contact.getPhone() == null || contact.getPhone().isBlank()) &&
            booking.getPhone() != null && !booking.getPhone().isBlank()) {
            contact.setPhone(booking.getPhone().strip());
            deps.contacts().saveAndFlush(contact);
        }
        boolean contactWasLinked = booking.getContactId() != null;
        booking.setContactId(contact.getId());

        Long projectId = booking.getProjectId();
        boolean createdProject = false;
        if (request != null && request.createProject() && projectId == null) {
            ProjectDto dto = new ProjectDto();
            String prefix = lang == DocumentLanguage.EN ? "Call — " : "Appel — ";
            String role = request.projectRole() != null && !request.projectRole().isBlank() ?
                request.projectRole().strip() : prefix + companyName;
            dto.setRole(role);
            dto.setPricingKind(OfferPricingKind.REGIE);
            dto.setStatus(ProjectStatus.CONTACT);
            dto.setDailyRate(deps.freelances().findTargetDailyRate(freelanceId).filter(rate -> rate > 0).orElse(0));
            dto.setDescription(booking.getMessage());
            dto.setClientId(client.getId());
            dto.setFreelanceId(freelanceId);
            projectId = deps.projectService().create(dto).getId();
            booking.setProjectId(projectId);
            createdProject = true;
        }
        Project linkedProject = projectId != null && deps.projectRepository() != null ?
            deps.projectRepository().findById(projectId).orElse(null) : null;
        if (createdProject && linkedProject != null) {
            InterviewStep step = new InterviewStep();
            step.setTitle(lang == DocumentLanguage.EN ? "Discovery call" : "Appel de découverte");
            step.setDate(LocalDateTime.ofInstant(booking.getStartsAt(), BookingSlots.PARIS));
            step.setStatus(booking.getCancelledAt() != null ? StepStatus.CANCELED : StepStatus.PLANNED);
            step.setNotes(booking.getMessage());
            step.setPosition(0);
            step.setProject(linkedProject);
            deps.steps().save(step);
        }
        if (!contactWasLinked && deps.interactions() != null && booking.getMessage() != null && !booking.getMessage().isBlank()) {
            String summary = booking.getMessage().strip();
            if (summary.length() > ContactInteraction.SUMMARY_MAX) {
                summary = summary.substring(0, ContactInteraction.SUMMARY_MAX);
            }
            ContactInteraction interaction = new ContactInteraction();
            interaction.setContact(contact);
            interaction.setOccurredOn(LocalDate.ofInstant(booking.getStartsAt(), BookingSlots.PARIS));
            interaction.setChannel(InteractionChannel.PHONE);
            interaction.setDirection(InteractionDirection.INCOMING);
            interaction.setSummary(summary);
            interaction.setProject(linkedProject);
            deps.interactions().save(interaction);
        }
        deps.bookings().saveAndFlush(booking);
        return new BookingDtos.ConvertResult(client.getId(), contact.getId(), projectId);
    }

    private static Optional<Contact> findContactByEmail(ContactRepository contactRepo, Long freelanceId, String email) {
        if (email == null || email.isBlank()) {
            return Optional.empty();
        }
        return contactRepo.findByFreelanceId(freelanceId).stream()
            .filter(c -> c.getEmail() != null && c.getEmail().equalsIgnoreCase(email.strip()))
            .findFirst();
    }

    private static String[] splitName(String fullName) {
        String trimmed = fullName == null ? "" : fullName.strip();
        int space = trimmed.lastIndexOf(' ');
        if (space < 0) {
            return new String[] {trimmed.isEmpty() ? "Contact" : trimmed, null};
        }
        return new String[] {trimmed.substring(0, space).strip(), trimmed.substring(space + 1).strip()};
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
