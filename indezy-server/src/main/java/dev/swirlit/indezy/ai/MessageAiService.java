package dev.swirlit.indezy.ai;

import com.anthropic.models.messages.OutputConfig;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import dev.swirlit.indezy.service.Transactions;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.ContactInteraction;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.InterviewStep;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.OfferPricingKind;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Drafts a message about an opportunity, for the freelancer to read, change and send themselves: an application, a
 * follow-up, a thank-you after an interview or a polite decline. Built from the opportunity alone: the role, the company,
 * the stack, its stage and the freelancer's notes on what to say.
 */
@Service
@RequiredArgsConstructor
public class MessageAiService {

    static final int NOTES_MAX = 1_000;
    private static final int DESCRIPTION_MAX = 4_000;
    private static final long MAX_TOKENS = 2_000;
    private static final String SYSTEM = """
        You help a French freelance IT consultant write short professional messages about a mission: to an ESN recruiter,
        an account manager or a client. Write plainly and warmly, without flattery, in the language asked, in the
        freelancer's name, with no placeholder to fill in except where a fact is missing. Never invent experience, rates,
        dates or names the context does not give. Keep it under 150 words.""";

    static final int POLISH_SUBJECT_MAX = 200;
    static final int POLISH_BODY_MAX = 5_000;
    private static final Pattern VARIABLE = Pattern.compile("\\{\\{\\s*\\w+\\s*\\}\\}");
    private static final String POLISH_SYSTEM = """
        You polish a message a French freelance IT consultant is about to send: fix spelling, grammar and punctuation, and
        adjust the tone as asked, in the message's own language. Keep its meaning, facts, names, figures, dates and links,
        add nothing it does not say, and keep every {{variable}} exactly as written. Keep its greeting and sign-off.""";

    /** How to polish a message. */
    public enum Tone {
        /** Spelling and grammar only. */
        KEEP,
        /** More formal, as to a client's management. */
        FORMAL,
        /** Warmer, as to a recruiter one knows. */
        FRIENDLY,
        /** Shorter, the same points. */
        SHORTER
    }

    private static String tone(Tone tone) {
        return switch (tone) {
            case KEEP -> "Fix spelling, grammar and punctuation only; keep the wording otherwise.";
            case FORMAL -> "Make it more formal and polished, as to a client's management.";
            case FRIENDLY -> "Make it warmer and more natural, as to a recruiter one knows, still professional.";
            case SHORTER -> "Make it shorter and more direct, keeping every point.";
        };
    }

    /** {@code subject} and {@code body} polished, their variables kept; refused when the AI dropped or added one. */
    public Draft polish(Long userId, String subject, String body, Tone tone) {
        String context = tone(tone) + "\n<subject>\n" + Objects.toString(subject, "").strip() + "\n</subject>\n<message>\n" + body.strip() +
            "\n</message>\n";
        Draft draft = ai.structured(userId, AiFeature.MESSAGE, POLISH_SYSTEM, context, Draft.class, MAX_TOKENS, OutputConfig.Effort.LOW);
        Draft polished = new Draft(Objects.toString(draft.subject(), "").strip(), Objects.toString(draft.body(), "").strip());
        if (!variables(Objects.toString(subject, "") + " " + body).equals(variables(polished.subject() + " " + polished.body())) ||
            polished.body().isEmpty()) {
            throw new InvalidStateException("The AI changed the message's variables: polish it again or edit it by hand");
        }
        return polished;
    }

    /** The {@code {{variables}}} of a text, as written without spaces, sorted. */
    static List<String> variables(String text) {
        return VARIABLE.matcher(text).results().map(match -> match.group().replaceAll("\\s", "")).sorted().toList();
    }

    /** What the message is for. */
    public enum Kind {
        APPLICATION, FOLLOW_UP, THANK_YOU, DECLINE
    }

    private final AiService ai;
    private final Transactions transactions;
    private final ProjectRepository projects;
    private UserRepository users;
    private ContactRepository contacts;
    private ContactInteractionRepository interactions;

    @Autowired(required = false)
    void setContextRepositories(UserRepository userRepo, ContactRepository contactRepo,
                                ContactInteractionRepository interactionRepo) {
        this.users = userRepo;
        this.contacts = contactRepo;
        this.interactions = interactionRepo;
    }

    /** A message drafted: its subject line, for an email, and its text. */
    public record Draft(
        @JsonPropertyDescription("A short email subject line") String subject,
        @JsonPropertyDescription("The message, with its greeting and sign-off, paragraphs separated by blank lines") String body) {
    }

    private static String ask(Kind kind) {
        return switch (kind) {
            case APPLICATION -> "an application for this mission";
            case FOLLOW_UP -> "a follow-up asking where the process stands";
            case THANK_YOU -> "a thank-you after the latest interview, saying the freelancer is still interested";
            case DECLINE -> "a polite message declining this mission, keeping the relationship";
        };
    }

    public Draft draft(Long userId, Long projectId, Kind kind, DocumentLanguage language, String notes) {
        String context = transactions.read(() -> draftContext(userId, projectId, kind, language, notes));
        Draft draft = ai.structured(userId, AiFeature.MESSAGE, SYSTEM, context, Draft.class, MAX_TOKENS, OutputConfig.Effort.LOW);
        return new Draft(Objects.toString(draft.subject(), "").strip(), Objects.toString(draft.body(), "").strip());
    }

    /** Drafts a follow-up for a contact reminder not tied to a specific opportunity. */
    public Draft draftContactFollowUp(Long userId, Long contactId, DocumentLanguage language) {
        String context = transactions.read(() -> contactFollowUpContext(userId, contactId, language));
        Draft draft = ai.structured(userId, AiFeature.MESSAGE, SYSTEM, context, Draft.class, MAX_TOKENS, OutputConfig.Effort.LOW);
        return new Draft(Objects.toString(draft.subject(), "").strip(), Objects.toString(draft.body(), "").strip());
    }

    private String contactFollowUpContext(Long userId, Long contactId, DocumentLanguage language) {
        ContactRepository contactRepo = this.contacts;
        if (contactRepo == null) {
            throw new ResourceNotFoundException("Contact not found");
        }
        Contact contact = contactRepo.findById(contactId).orElseThrow(() -> new ResourceNotFoundException("Contact not found"));
        Freelance freelance = contact.getFreelance();
        User user = resolveUser(userId, freelance);
        StringBuilder context = new StringBuilder()
            .append("Write a short professional follow-up message to this contact, in ")
            .append(language == DocumentLanguage.EN ? "English" : "French").append(".\n<contact>\n")
            .append("Name: ").append(Objects.toString(contact.getFullName(), "")).append('\n')
            .append("Company: ").append(contact.getClient() == null ? "" : Objects.toString(contact.getClient().getCompanyName(), "")).append('\n')
            .append("Role: ").append(Objects.toString(contact.getJobTitle(), "")).append("\n</contact>\n");
        if (interactions != null) {
            List<ContactInteraction> recent = interactions.findByContactIdOrderByOccurredOnDescIdDesc(contactId).stream().limit(5).toList();
            if (!recent.isEmpty()) {
                context.append("<recent exchanges>\n");
                for (ContactInteraction exchange : recent) {
                    context.append(exchange.getOccurredOn()).append(" (").append(exchange.getDirection()).append(' ')
                        .append(exchange.getChannel()).append("): ").append(Objects.toString(exchange.getSummary(), "")).append('\n');
                }
                context.append("</recent exchanges>\n");
            }
        }
        appendProfile(context, freelance, user);
        return context.toString();
    }

    private String draftContext(Long userId, Long projectId, Kind kind, DocumentLanguage language, String notes) {
        Project project = projects.findById(projectId).orElseThrow(() -> new ResourceNotFoundException("Project not found"));
        Freelance freelance = project.getFreelance();
        User user = resolveUser(userId, freelance);
        String description = Objects.toString(project.getDescription(), "");
        StringBuilder context = new StringBuilder()
            .append("Write ").append(ask(kind))
            .append(", in ").append(language == DocumentLanguage.EN ? "English" : "French").append(".\n<mission>\n")
            .append("Role: ").append(Objects.toString(project.getRole(), "")).append('\n')
            .append("Company: ").append(project.getMiddleman() != null ? project.getMiddleman().getCompanyName() :
                project.getClient() != null ? project.getClient().getCompanyName() : "").append('\n')
            .append("Stack: ").append(Objects.toString(project.getTechStack(), "")).append('\n')
            .append("Stage: ").append(project.getStatus()).append('\n');
        if (project.getPricingKind() == OfferPricingKind.FORFAIT && project.getFixedBudget() != null) {
            context.append("Fixed budget: ").append(project.getFixedBudget()).append(" EUR\n");
        } else if (project.getDailyRate() != null && project.getDailyRate() > 0) {
            context.append("Daily rate: ").append(project.getDailyRate()).append(" EUR\n");
        }
        context.append("Description: ").append(description, 0, Math.min(description.length(), DESCRIPTION_MAX)).append('\n');
        if (project.getSteps() != null && !project.getSteps().isEmpty()) {
            List<InterviewStep> recentSteps = project.getSteps().stream()
                .skip(Math.max(0, project.getSteps().size() - 5)).toList();
            for (InterviewStep step : recentSteps) {
                context.append("Step: ").append(step.getTitle()).append(" (").append(step.getStatus())
                    .append(step.getDate() == null ? "" : ", " + step.getDate().toLocalDate()).append(")\n");
            }
        }
        context.append("</mission>\n");
        if (interactions != null) {
            List<ContactInteraction> recent = interactions.findByProjectIdOrderByOccurredOnDescIdDesc(projectId).stream().limit(5).toList();
            if (!recent.isEmpty()) {
                context.append("<recent exchanges>\n");
                for (ContactInteraction exchange : recent) {
                    context.append(exchange.getOccurredOn()).append(" (").append(exchange.getDirection()).append(' ')
                        .append(exchange.getChannel()).append("): ").append(Objects.toString(exchange.getSummary(), "")).append('\n');
                }
                context.append("</recent exchanges>\n");
            }
        }
        appendProfile(context, freelance, user);
        if (notes != null && !notes.isBlank()) {
            context.append("<what to say>\n").append(notes.strip(), 0, Math.min(notes.strip().length(), NOTES_MAX)).append("\n</what to say>\n");
        }
        return context.toString();
    }

    private User resolveUser(Long userId, Freelance freelance) {
        if (users == null) {
            return null;
        }
        if (userId != null) {
            return users.findById(userId).orElse(null);
        }
        return freelance == null || freelance.getEmail() == null ? null : users.findByEmail(freelance.getEmail()).orElse(null);
    }

    private static void appendProfile(StringBuilder context, Freelance freelance, User user) {
        context.append("Freelancer: ").append(freelance == null ? "" : freelance.getFirstName() + " " + freelance.getLastName()).append('\n');
        if (freelance != null && freelance.getAvailabilityDate() != null) {
            context.append("Available from: ").append(freelance.getAvailabilityDate()).append('\n');
        }
        if (user != null) {
            if (user.getTargetDailyRate() != null) {
                context.append("Target daily rate: ").append(user.getTargetDailyRate()).append(" EUR\n");
            }
            if (!user.getSkills().isEmpty()) {
                context.append("Skills: ").append(String.join(", ", user.getSkills())).append('\n');
            }
        }
    }
}
