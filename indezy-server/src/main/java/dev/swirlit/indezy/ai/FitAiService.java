package dev.swirlit.indezy.ai;

import com.anthropic.models.messages.OutputConfig;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import dev.swirlit.indezy.service.Transactions;
import dev.swirlit.indezy.dto.CommuteInfoDto;
import dev.swirlit.indezy.dto.CompanyHealthDto;
import dev.swirlit.indezy.dto.NonSolicitationDto;
import dev.swirlit.indezy.dto.OfferRateMarketDto;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.SkillDetail;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.OfferPricingKind;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.service.CommuteService;
import dev.swirlit.indezy.service.CompanyHealthService;
import dev.swirlit.indezy.service.CompanyScorecardService;
import dev.swirlit.indezy.service.NonSolicitationService;
import dev.swirlit.indezy.service.OfferRateBenchmarkService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Weighs an opportunity against the freelancer's profile: how well it fits, its pros and cons, the soft criteria to check
 * (management, team, pace), the questions to ask in the interview, and what to think of its rate against the profile's
 * target and the feed's market median for its main skill.
 */
@Service
@RequiredArgsConstructor
public class FitAiService {

    static final int PRIORITIES_MAX = 1_000;
    private static final int DESCRIPTION_MAX = 6_000;
    private static final int BIO_MAX = 1_500;
    private static final int LIST_MAX = 5;
    private static final int SCORE_MAX = 100;
    private static final long MAX_TOKENS = 6_000;
    private static final String SYSTEM = """
        You advise a French freelance IT consultant on whether a mission suits them. Compare the mission with their profile
        and priorities, honestly and concretely: say what fits, what does not, and what cannot be known from the posting.
        Base every point on the context given, never on assumptions about the client. Write in the language asked, in short
        sentences.""";

    private final AiService ai;
    private final Transactions transactions;
    private final ProjectRepository projects;
    private final UserRepository users;
    private final OfferRateBenchmarkService market;
    private CompanyHealthService companyHealth;
    private CompanyScorecardService companyScorecard;
    private NonSolicitationService nonSolicitation;
    private CommuteService commuteService;

    @Autowired(required = false)
    void setWorkspaceSignals(CompanyHealthService health, CompanyScorecardService scorecard,
                             NonSolicitationService nonSolicit, CommuteService commute) {
        this.companyHealth = health;
        this.companyScorecard = scorecard;
        this.nonSolicitation = nonSolicit;
        this.commuteService = commute;
    }

    /** The analysis of an opportunity. */
    public record Fit(
        @JsonPropertyDescription("How well the mission fits the profile and priorities, from 0 to 100") int score,
        @JsonPropertyDescription("One sentence summing up whether to go for it") String verdict,
        @JsonPropertyDescription("Up to five reasons it fits") List<String> pros,
        @JsonPropertyDescription("Up to five reasons it may not fit, or risks") List<String> cons,
        @JsonPropertyDescription("Up to five soft criteria to check: management style, team spirit, pace, remote culture...")
        List<String> softCriteria,
        @JsonPropertyDescription("Up to five questions to ask the recruiter or the client in the interview") List<String> questions,
        @JsonPropertyDescription("Two sentences on the daily rate against the profile's target and the market median given") String rateAdvice,
        @JsonPropertyDescription("The daily rate to ask in euros, or 0 when the context does not allow a figure") int suggestedRate) {

        /** Each list as given, a null item left out rather than failing the whole analysis. */
        public Fit {
            pros = pros == null ? List.of() : List.copyOf(pros.stream().filter(Objects::nonNull).toList());
            cons = cons == null ? List.of() : List.copyOf(cons.stream().filter(Objects::nonNull).toList());
            softCriteria = softCriteria == null ? List.of() : List.copyOf(softCriteria.stream().filter(Objects::nonNull).toList());
            questions = questions == null ? List.of() : List.copyOf(questions.stream().filter(Objects::nonNull).toList());
        }
    }

    private record ExternalCompanyRef(String label, String name, String siren) {
        @Override
        public String toString() {
            return "ExternalCompanyRef[label=" + label + "]";
        }
    }

    private record FitRead(String context, Long projectId, List<ExternalCompanyRef> companies) {
    }

    public Fit weigh(Long userId, Long projectId, DocumentLanguage language, String priorities) {
        FitRead read = transactions.read(() -> fitContext(projectId, language, priorities));
        String context = appendExternalSignals(read.context(), read.projectId(), read.companies());
        Fit fit = ai.structured(userId, AiFeature.FIT, SYSTEM, context, Fit.class, MAX_TOKENS, OutputConfig.Effort.MEDIUM);
        return new Fit(Math.max(0, Math.min(SCORE_MAX, fit.score())), Objects.toString(fit.verdict(), "").strip(), first(fit.pros()),
            first(fit.cons()), first(fit.softCriteria()), first(fit.questions()), Objects.toString(fit.rateAdvice(), "").strip(),
            Math.max(0, fit.suggestedRate()));
    }

    private FitRead fitContext(Long projectId, DocumentLanguage language, String priorities) {
        Project project = projects.findById(projectId).orElseThrow(() -> new ResourceNotFoundException("Project not found"));
        Freelance freelance = project.getFreelance();
        User user = freelance == null ? null : users.findByEmail(freelance.getEmail()).orElse(null);
        String description = Objects.toString(project.getDescription(), "");
        String stack = Objects.toString(project.getTechStack(), "");
        String mainSkill = stack.split("[,;/]")[0].strip();
        boolean hasDailyRate = project.getPricingKind() != OfferPricingKind.FORFAIT &&
            project.getDailyRate() != null && project.getDailyRate() > 0;
        OfferRateMarketDto median = !hasDailyRate || mainSkill.isEmpty() ? null :
            market.compare(project.getDailyRate(), project.getDailyRate(), null, mainSkill);

        StringBuilder context = new StringBuilder("Answer in ").append(language == DocumentLanguage.EN ? "English" : "French").append(".\n<mission>\n")
            .append("Role: ").append(Objects.toString(project.getRole(), "")).append('\n')
            .append("Stack: ").append(stack).append('\n');
        if (project.getPricingKind() == OfferPricingKind.FORFAIT) {
            context.append("Pricing: fixed price (forfait), budget: ")
                .append(project.getFixedBudget() == null ? "unknown" : project.getFixedBudget() + " EUR").append('\n');
        } else {
            context.append("Daily rate: ").append(!hasDailyRate ? "unknown" : project.getDailyRate() + " EUR").append('\n');
        }
        context.append("Work mode: ").append(Objects.toString(project.getWorkMode(), "unknown"))
            .append(project.getRemoteDaysPerMonth() == null ? "" : ", " + project.getRemoteDaysPerMonth() + " remote days a month").append('\n')
            .append("Place: ").append(Objects.toString(project.getWorkAddress(), project.getClient() == null ? "" :
                Objects.toString(project.getClient().getCity(), ""))).append('\n')
            .append("Start: ").append(Objects.toString(project.getStartDate(), "unknown")).append(", duration: ")
            .append(project.getDurationInMonths() == null ? "unknown" : project.getDurationInMonths() + " months").append('\n')
            .append("Description: ").append(description, 0, Math.min(description.length(), DESCRIPTION_MAX)).append("\n</mission>\n");
        appendDbWorkspaceSignals(context, project, freelance);
        context.append("<profile>\n");
        if (user != null) {
            Map<String, SkillDetail> details = user.getSkillDetails();
            context.append("Skills: ").append(user.getSkills().stream().map(skill -> details.containsKey(skill) && details.get(skill).getYears() != null ?
                skill + " (" + details.get(skill).getYears() + " years)" : skill).collect(Collectors.joining(", "))).append('\n')
                .append("Target daily rate: ").append(user.getTargetDailyRate() == null ? "not set" : user.getTargetDailyRate() + " EUR").append('\n')
                .append("Lives in: ").append(Objects.toString(user.getCity(), "")).append('\n');
            String bio = Objects.toString(user.getBio(), "");
            context.append("About: ").append(bio, 0, Math.min(bio.length(), BIO_MAX)).append('\n');
        }
        context.append("</profile>\n");
        if (median != null) {
            context.append("Market: the median daily rate of open offers naming ").append(median.skill()).append(" first is ")
                .append(median.median()).append(" EUR over ").append(median.offers()).append(" offers.\n");
        }
        if (priorities != null && !priorities.isBlank()) {
            String kept = priorities.strip();
            context.append("<priorities>\n").append(kept, 0, Math.min(kept.length(), PRIORITIES_MAX)).append("\n</priorities>\n");
        }
        List<ExternalCompanyRef> refs = new java.util.ArrayList<>();
        addCompanyRef(refs, "Client", project.getClient());
        addCompanyRef(refs, "ESN", project.getMiddleman());
        return new FitRead(context.toString(), project.getId(), List.copyOf(refs));
    }

    private static void addCompanyRef(List<ExternalCompanyRef> refs, String label, Client company) {
        if (company != null && company.getSiren() != null && !company.getSiren().isBlank()) {
            refs.add(new ExternalCompanyRef(label, company.getCompanyName(), company.getSiren()));
        }
    }

    private java.time.Clock clock = java.time.Clock.systemUTC();

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setClock(java.time.Clock clock) {
        if (clock != null) {
            this.clock = clock;
        }
    }

    private void appendDbWorkspaceSignals(StringBuilder context, Project project, Freelance freelance) {
        StringBuilder signals = new StringBuilder();
        appendCompanyDbSignal(signals, "Client", project.getClient());
        appendCompanyDbSignal(signals, "ESN", project.getMiddleman());
        if (nonSolicitation != null && freelance != null) {
            try {
                List<NonSolicitationDto> clauses = nonSolicitation.forFreelance(freelance.getId(),
                    LocalDate.now(clock.withZone(dev.swirlit.indezy.scraping.FrenchDates.PARIS)));
                for (NonSolicitationDto clause : clauses) {
                    if (project.getId() != null && project.getId().equals(clause.projectId())) {
                        signals.append("Active non-solicitation clause with ").append(clause.middlemanName())
                            .append(" for ").append(clause.clientName()).append(" (").append(clause.months()).append(" months")
                            .append(clause.endsOn() != null ? ", until " + clause.endsOn() : "").append(")\n");
                    }
                }
            } catch (RuntimeException ignored) {
                // Non-solicitation lookup is best-effort enrichment.
            }
        }
        if (!signals.isEmpty()) {
            context.append("<signals>\n").append(signals).append("</signals>\n");
        }
    }

    private String appendExternalSignals(String baseContext, Long projectId, List<ExternalCompanyRef> companies) {
        StringBuilder external = new StringBuilder();
        if (companyHealth != null) {
            for (ExternalCompanyRef ref : companies) {
                try {
                    CompanyHealthDto health = companyHealth.check(ref.siren());
                    if (health != null && health.checked()) {
                        if (health.closed()) {
                            external.append(ref.label()).append(" legal health (").append(ref.name()).append("): CLOSED\n");
                        } else if (health.procedure() != null) {
                            external.append(ref.label()).append(" legal health (").append(ref.name()).append("): ")
                                .append(health.procedure()).append('\n');
                        }
                    }
                } catch (RuntimeException ignored) {
                    // External directory lookup is best-effort enrichment.
                }
            }
        }
        if (commuteService != null && projectId != null) {
            try {
                for (CommuteInfoDto info : commuteService.getProjectCommute(projectId)) {
                    if (info.getDurationInSeconds() != null && info.getDurationInSeconds() > 0) {
                        external.append("Commute (").append(info.getTravelMode()).append("): ")
                            .append(Math.round(info.getDurationInSeconds() / 60.0)).append(" min");
                        if (info.getRushDurationInSeconds() != null) {
                            external.append(" (rush: ").append(Math.round(info.getRushDurationInSeconds() / 60.0)).append(" min)");
                        }
                        external.append('\n');
                    }
                }
            } catch (RuntimeException ignored) {
                // Commute lookup is best-effort enrichment.
            }
        }
        if (external.isEmpty()) {
            return baseContext;
        }
        return baseContext + "<external_signals>\n" + external + "</external_signals>\n";
    }

    private void appendCompanyDbSignal(StringBuilder signals, String label, Client company) {
        if (company == null) {
            return;
        }
        if (Boolean.TRUE.equals(company.getIsBlacklisted())) {
            signals.append(label).append(" (").append(company.getCompanyName()).append(") is blacklisted")
                .append(company.getBlacklistReason() != null ? ": " + company.getBlacklistReason() : "").append('\n');
        }
        if (companyScorecard != null && company.getId() != null) {
            try {
                CompanyScorecardService.Scorecard sc = companyScorecard.scorecard(company.getId());
                if (sc.opportunities() > 0) {
                    signals.append(label).append(" history (").append(company.getCompanyName()).append("): ")
                        .append(sc.opportunities()).append(" opportunities, ").append(sc.won()).append(" won");
                    if (sc.processDays() != null) {
                        signals.append(", avg process ").append(sc.processDays()).append(" days");
                    }
                    signals.append('\n');
                }
            } catch (RuntimeException ignored) {
                // Scorecard lookup is best-effort enrichment.
            }
        }
    }

    private static List<String> first(List<String> items) {
        return items.stream().filter(item -> !item.isBlank()).map(String::strip).limit(LIST_MAX).toList();
    }
}
