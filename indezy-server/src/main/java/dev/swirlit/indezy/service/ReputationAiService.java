package dev.swirlit.indezy.service;

import com.anthropic.models.messages.OutputConfig;
import dev.swirlit.indezy.ai.AiFeature;
import dev.swirlit.indezy.ai.AiService;
import dev.swirlit.indezy.dto.CompanyReputationDtos;
import dev.swirlit.indezy.dto.NetworkReviewDtos;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.ExternalCompanySnapshot;
import dev.swirlit.indezy.model.enums.NetworkReviewKind;
import dev.swirlit.indezy.model.enums.ReviewProcessTag;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.ExternalCompanySnapshotRepository;
import dev.swirlit.indezy.util.ExpiringCache;
import dev.swirlit.indezy.util.TextEmails;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * AI Reputation Copilot (Phase 4):
 * <ol>
 *   <li>Structured consensus brief over &gt;= 3 Indezy freelancer reviews (cached per company state, with deterministic
 *       non-AI fallback).</li>
 *   <li>Defamation-safe, PII-free factual polish for draft reviews triggering {@link NetworkReviewFilter}.</li>
 * </ol>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReputationAiService {

    static final int MIN_REVIEWS_FOR_BRIEF = 3;
    private static final int MAX_AI_TOKENS = 700;
    private static final int MAX_CACHE_ENTRIES = 200;
    private static final Duration BRIEF_TTL = Duration.ofHours(6);
    private static final Pattern URL_PATTERN = Pattern.compile("(?i)\\b(?:https?://|www\\.)\\S+|\\b[\\w-]+\\.(?:com|fr|io|net|org)\\b");
    private static final Pattern PHONE_PATTERN = Pattern.compile("(?:\\+\\d{1,3}[\\s.-]?)?(?:\\(?0\\)?[\\s.-]?)?[1-9](?:[\\s.-]?\\d{2}){4}|\\d{9,}");
    private static final Pattern ACCUSATION_WORDS = Pattern.compile(
        "(?i)\\b(escrocs?|escroquerie|arnaques?|arnaqueurs?|voleurs?|voleuse|fraudes?|fraudeurs?|" +
            "ill[eé]gale?s?|scammers?|scams?|thieves?|thief|crooks?|connards?|connasses?|abrutis?|idiots?|d[eé]biles?|salauds?|fdp|ntm)\\b");

    private static final String BRIEF_PROMPT = """
        You summarize anonymous B2B freelance reviews of a French company or ESN for fellow freelancers.
        Return strictly concise French bullet points:
        - strengths: 2 to 4 concrete strengths backed by the reviews.
        - watchOuts: 1 to 4 recurring watch-outs or risks backed by the reviews.
        - cdiVsFreelanceTakeaway: 1 short sentence contrasting external employee Glassdoor score (if given) with Indezy
          B2B freelancer feedback, or summarizing the B2B freelance consensus. Never average Glassdoor and Indezy scores.
        - interviewQuestions: exactly 3 sharp, factual questions a freelancer should ask during an interview with this company.
        Stay strictly factual, never invent ratings or claims not present in the input.""";

    private static final String POLISH_PROMPT = """
        You help a French freelancer rewrite a company review so it stays 100% honest and factual while removing personal data
        (emails, phone numbers, URLs, personal names of contacts) and French defamation risk (loi du 29 juillet 1881):
        replace insults or criminal accusations like 'escroc'/'arnaque'/'voleur' with factual descriptions of the experienced
        facts, e.g. payment delays or scope changes. Preserve the original language and meaning of text, pros, cons, and advice.""";

    private final NetworkService network;
    private final CompanyReputationService reputation;
    private final ClientRepository clients;
    private final ContactRepository contacts;
    private ExternalCompanySnapshotRepository snapshots;
    private AiService ai;
    private Transactions transactions = Transactions.inline();
    private Clock clock = Clock.systemUTC();

    private final ExpiringCache<String, CompanyReputationDtos.ReputationBrief> briefCache =
        new ExpiringCache<>(BRIEF_TTL, MAX_CACHE_ENTRIES);

    @Autowired(required = false)
    void setAi(AiService ai) {
        this.ai = ai;
    }

    @Autowired(required = false)
    void setSnapshots(ExternalCompanySnapshotRepository snapshots) {
        this.snapshots = snapshots;
    }

    @Autowired(required = false)
    void setTransactions(Transactions transactions) {
        this.transactions = transactions != null ? transactions : Transactions.inline();
    }

    @Autowired(required = false)
    void setClock(Clock clock) {
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    /** Generates (or serves cached) structured consensus brief for a company with >= 3 Indezy reviews. */
    public CompanyReputationDtos.ReputationBrief summarize(Long userId, Long freelanceId, String companyKey) {
        record BriefData(CompanyReputationDtos.CompanyProfile profile, Optional<ExternalCompanySnapshot> glassdoor) {
        }
        BriefData data = transactions.read(() -> {
            CompanyReputationDtos.CompanyProfile profile = reputation.profile(userId, freelanceId, companyKey);
            Optional<ExternalCompanySnapshot> glassdoor = loadPrivateSnapshot(freelanceId, profile.summary().myClientId());
            return new BriefData(profile, glassdoor);
        });
        CompanyReputationDtos.CompanyProfile profile = data.profile();
        int reviewCount = profile.summary().reviewCount();
        if (reviewCount < MIN_REVIEWS_FOR_BRIEF) {
            return new CompanyReputationDtos.ReputationBrief(false, false, reviewCount, List.of(), List.of(), null, List.of());
        }

        Optional<ExternalCompanySnapshot> glassdoor = data.glassdoor();
        String cacheKey = buildCacheKey(profile, glassdoor.orElse(null));
        CompanyReputationDtos.ReputationBrief cached = briefCache.peek(cacheKey, clock.instant());
        if (cached != null) {
            return cached;
        }

        CompanyReputationDtos.ReputationBrief result = null;
        if (ai != null && userId != null && ai.status(userId).available()) {
            try {
                AiBrief raw = ai.structured(userId, AiFeature.COMPANY_REPUTATION_SUMMARY, BRIEF_PROMPT,
                    buildBriefInput(profile, glassdoor.orElse(null)), AiBrief.class, MAX_AI_TOKENS, OutputConfig.Effort.LOW);
                if (raw != null && raw.strengths() != null && !raw.strengths().isEmpty()) {
                    result = new CompanyReputationDtos.ReputationBrief(
                        true,
                        true,
                        reviewCount,
                        cleanList(raw.strengths(), 4),
                        cleanList(raw.watchOuts(), 4),
                        cleanText(raw.cdiVsFreelanceTakeaway()),
                        cleanList(raw.interviewQuestions(), 3));
                }
            } catch (RuntimeException ex) {
                if (ex instanceof IllegalStateException ise && TransactionSynchronizationManager.isActualTransactionActive()) {
                    throw ise;
                }
                log.warn("Reputation AI brief failed for {}, falling back deterministically: {}", companyKey, ex.getMessage());
            }
        }
        if (result != null) {
            briefCache.put(cacheKey, clock.instant(), result);
            return result;
        }
        return deterministicBrief(profile, glassdoor.orElse(null));
    }

    /** Rewrites a draft company review factually so it avoids PII, contact names, insults, and defamation risk. */
    public NetworkReviewDtos.PolishResponse polish(Long userId, Long freelanceId, Long clientId,
                                                   NetworkReviewDtos.PolishRequest request) {
        record PolishContext(String companyName, List<String> contactNames) {
        }
        PolishContext ctx = transactions.read(() -> {
            network.requireMember(userId);
            Client client = clients.findById(clientId)
                .filter(c -> c.getFreelance() != null && java.util.Objects.equals(c.getFreelance().getId(), freelanceId))
                .orElseThrow(() -> new ResourceNotFoundException("Client not found"));
            List<String> contactNames = contacts.findByClientId(clientId).stream()
                .flatMap(c -> contactNameTokens(c).stream())
                .toList();
            return new PolishContext(client.getCompanyName(), contactNames);
        });
        List<String> contactNames = ctx.contactNames();

        String combined = joinNonBlank(request.text(), request.pros(), request.cons(), request.advice());
        Set<NetworkReviewFilter.Reason> reasons = NetworkReviewFilter.reasons(combined, contactNames, List.of());
        List<String> reasonNames = reasons.stream().map(Enum::name).sorted().toList();

        if (ai != null && userId != null && ai.status(userId).available()) {
            try {
                String payload = "<draft>\n" +
                    "Company: " + ctx.companyName() + "\n" +
                    "Detected filter reasons: " + String.join(", ", reasonNames) + "\n" +
                    "Summary: " + safe(request.text()) + "\n" +
                    "Pros: " + safe(request.pros()) + "\n" +
                    "Cons: " + safe(request.cons()) + "\n" +
                    "Advice: " + safe(request.advice()) + "\n" +
                    "</draft>";
                AiPolished raw = ai.structured(userId, AiFeature.REVIEW_POLISH, POLISH_PROMPT,
                    payload, AiPolished.class, MAX_AI_TOKENS, OutputConfig.Effort.LOW);
                if (raw != null && raw.text() != null && !raw.text().isBlank()) {
                    return new NetworkReviewDtos.PolishResponse(
                        true,
                        reasonNames,
                        sanitizeDeterministic(raw.text(), contactNames),
                        sanitizeOptional(raw.pros(), contactNames),
                        sanitizeOptional(raw.cons(), contactNames),
                        sanitizeOptional(raw.advice(), contactNames));
                }
            } catch (RuntimeException ex) {
                if (ex instanceof IllegalStateException ise && TransactionSynchronizationManager.isActualTransactionActive()) {
                    throw ise;
                }
                log.warn("AI review polish failed, applying deterministic factual polish: {}", ex.getMessage());
            }
        }
        return new NetworkReviewDtos.PolishResponse(
            false,
            reasonNames,
            sanitizeDeterministic(request.text(), contactNames),
            sanitizeOptional(request.pros(), contactNames),
            sanitizeOptional(request.cons(), contactNames),
            sanitizeOptional(request.advice(), contactNames));
    }

    static CompanyReputationDtos.ReputationBrief deterministicBrief(CompanyReputationDtos.CompanyProfile profile,
                                                                    ExternalCompanySnapshot glassdoor) {
        CompanyReputationDtos.CompanySummary s = profile.summary();
        List<String> strengths = new ArrayList<>();
        List<String> watchOuts = new ArrayList<>();
        List<String> questions = new ArrayList<>();

        if (s.paymentAverage() != null && s.paymentAverage() >= 4.0) {
            strengths.add("Fiabilité de paiement saluée (" + s.paymentAverage() + "/5)");
        } else if (s.paymentAverage() != null && s.paymentAverage() < 3.5) {
            watchOuts.add("Retards ou tensions de paiement signalés (" + s.paymentAverage() + "/5)");
        }
        if (s.paymentDays() != null && s.paymentDays() <= 35) {
            strengths.add("Paiement vérifié rapide (" + s.paymentDays() + " jours en médiane)");
        } else if (s.paymentDays() != null && s.paymentDays() > 55) {
            watchOuts.add("Délai de paiement vérifié long (" + s.paymentDays() + " jours en médiane)");
        }
        if (s.wouldWorkAgainPercent() != null && s.wouldWorkAgainPercent() >= 75.0) {
            strengths.add(Math.round(s.wouldWorkAgainPercent()) + " % des freelances retravailleraient avec cette entreprise");
        } else if (s.wouldWorkAgainPercent() != null && s.wouldWorkAgainPercent() < 50.0) {
            watchOuts.add("Faible taux de recommandation freelance (" + Math.round(s.wouldWorkAgainPercent()) + " %)");
        }
        if (s.rateAverage() != null && s.rateAverage() >= 4.0) {
            strengths.add("Transparence TJM et périmètre appréciée (" + s.rateAverage() + "/5)");
        } else if (s.rateAverage() != null && s.rateAverage() < 3.5) {
            watchOuts.add("Transparence TJM ou périmètre jugée perfectible (" + s.rateAverage() + "/5)");
        }
        for (NetworkReviewDtos.Review r : profile.reviews()) {
            if (strengths.size() < 4 && r.pros() != null && !r.pros().isBlank()) {
                strengths.add(truncate(r.pros().strip(), 120));
            }
            if (watchOuts.size() < 4 && r.cons() != null && !r.cons().isBlank()) {
                watchOuts.add(truncate(r.cons().strip(), 120));
            }
        }
        for (ReviewProcessTag tag : s.topRedFlags()) {
            if (watchOuts.size() < 4) {
                watchOuts.add("Signal process récurrent : " + tagLabel(tag));
            }
        }
        if (strengths.isEmpty()) {
            strengths.add(s.reviewCount() + " retours freelances publiés sur " + s.companyName());
        }

        String takeaway = buildTakeaway(s, glassdoor);
        if (s.kind() == NetworkReviewKind.ESN) {
            questions.add("Quel est le TJM facturé au client final et la marge exacte appliquée sur cette mission ?");
            questions.add("Quels sont les délais contractuels de règlement après validation du CRA (30 j, 45 j ou 60 j) ?");
            questions.add("La clause de non-sollicitation est-elle strictement limitée au périmètre du client final ?");
        } else {
            questions.add("Quel est le circuit exact de validation des CRA et le délai réel de règlement des factures ?");
            questions.add("Comment est organisé le télétravail au quotidien dans l'équipe (jours imposés vs flexibilité) ?");
            questions.add("Quels sont les critères concrets de renouvellement de la mission à l'issue du premier bon de commande ?");
        }

        return new CompanyReputationDtos.ReputationBrief(
            true,
            false,
            s.reviewCount(),
            dedupe(strengths, 4),
            dedupe(watchOuts, 4),
            takeaway,
            questions);
    }

    static String sanitizeDeterministic(String raw, List<String> contactNames) {
        if (raw == null) {
            return "";
        }
        String out = TextEmails.strip(raw);
        out = URL_PATTERN.matcher(out).replaceAll("[lien retiré]");
        out = PHONE_PATTERN.matcher(out).replaceAll("[numéro retiré]");
        for (String name : contactNames) {
            if (name != null && name.strip().length() >= 3) {
                out = Pattern.compile("(?iu)\\b" + Pattern.quote(name.strip()) + "\\b")
                    .matcher(out).replaceAll("un interlocuteur");
            }
        }
        out = ACCUSATION_WORDS.matcher(out).replaceAll("pratique problématique");
        long letters = out.codePoints().filter(Character::isLetter).count();
        long capitals = out.codePoints().filter(Character::isUpperCase).count();
        if (letters >= NetworkReviewFilter.SHOUTING_LETTERS && capitals * 10 >= letters * 7) {
            String lower = out.toLowerCase(Locale.FRENCH);
            out = Character.toUpperCase(lower.charAt(0)) + lower.substring(1);
        }
        return out.replaceAll("\\s{2,}", " ").strip();
    }

    private static String sanitizeOptional(String value, List<String> contactNames) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String cleaned = sanitizeDeterministic(value, contactNames);
        return cleaned.isBlank() ? null : cleaned;
    }

    private Optional<ExternalCompanySnapshot> loadPrivateSnapshot(Long freelanceId, Long clientId) {
        if (snapshots == null || freelanceId == null || clientId == null) {
            return Optional.empty();
        }
        return snapshots.findByFreelanceIdAndClientIdAndSource(freelanceId, clientId, "GLASSDOOR");
    }

    private static String buildCacheKey(CompanyReputationDtos.CompanyProfile profile, ExternalCompanySnapshot glassdoor) {
        String latest = profile.reviews().stream()
            .map(NetworkReviewDtos.Review::updatedAt)
            .filter(java.util.Objects::nonNull)
            .max(Comparator.naturalOrder())
            .map(Object::toString)
            .orElse("none");
        String gd = glassdoor == null || glassdoor.getOverallRating() == null ? "no-gd" : glassdoor.getOverallRating().toString();
        return profile.summary().companyKey() + "|" + profile.summary().reviewCount() + "|" + latest + "|" + gd;
    }

    private static String buildBriefInput(CompanyReputationDtos.CompanyProfile profile, ExternalCompanySnapshot glassdoor) {
        StringBuilder sb = new StringBuilder();
        CompanyReputationDtos.CompanySummary s = profile.summary();
        sb.append("<company>\n");
        sb.append("Name: ").append(s.companyName()).append(" (").append(s.kind()).append(")\n");
        sb.append("Indezy reviews: ").append(s.reviewCount()).append(", Mission avg: ").append(s.missionOverall())
            .append(", Interview avg: ").append(s.interviewOverall()).append(", Payment days: ").append(s.paymentDays()).append('\n');
        if (glassdoor != null && glassdoor.getOverallRating() != null) {
            sb.append("External Glassdoor (CDI employees): ").append(glassdoor.getOverallRating()).append("/5\n");
        }
        for (NetworkReviewDtos.Review r : profile.reviews().stream().limit(15).toList()) {
            sb.append("- [").append(r.track()).append("] ").append(r.text().replace("</company>", "")).append('\n');
            if (r.pros() != null) {
                sb.append("  Pros: ").append(r.pros().replace("</company>", "")).append('\n');
            }
            if (r.cons() != null) {
                sb.append("  Cons: ").append(r.cons().replace("</company>", "")).append('\n');
            }
            if (r.advice() != null) {
                sb.append("  Advice: ").append(r.advice().replace("</company>", "")).append('\n');
            }
        }
        sb.append("</company>");
        return sb.toString();
    }

    private static String buildTakeaway(CompanyReputationDtos.CompanySummary s, ExternalCompanySnapshot glassdoor) {
        Double indezy = s.missionOverall() != null ? s.missionOverall() : s.interviewOverall();
        if (glassdoor != null && glassdoor.getOverallRating() != null && indezy != null) {
            double gd = glassdoor.getOverallRating().doubleValue();
            if (indezy - gd >= 0.7) {
                return "CDI Glassdoor (" + gd + "/5) inférieur au vécu freelance Indezy (" + indezy + "/5) : expérience B2B plus favorable que le ressenti salarié.";
            }
            if (gd - indezy >= 0.7) {
                return "Note CDI Glassdoor élevée (" + gd + "/5) mais retours freelances Indezy plus nuancés (" + indezy + "/5) : vérifiez les conditions B2B et délais de paiement.";
            }
            return "Ressenti cohérent entre salariés Glassdoor (" + gd + "/5) et freelances Indezy (" + indezy + "/5).";
        }
        if (indezy != null) {
            return "Consensus freelance Indezy : " + indezy + "/5 sur " + s.reviewCount() + " avis publiés.";
        }
        return s.reviewCount() + " avis freelances publiés sur " + s.companyName() + ".";
    }

    private static String tagLabel(ReviewProcessTag tag) {
        return switch (tag) {
            case GHOSTING -> "Ghosting / absence de retour";
            case RATE_BAIT_AND_SWITCH -> "TJM revu à la baisse";
            case PHANTOM_MISSION -> "Mission fantôme / collecte de CV";
            case EXCESSIVE_STEPS -> "Process d'entretiens excessif";
            case FAST_AND_RESPECTFUL -> "Process rapide et respectueux";
            case CLEAR_TECHNICAL_FIT -> "Besoin technique clair";
        };
    }

    private static List<String> contactNameTokens(Contact c) {
        List<String> tokens = new ArrayList<>();
        if (c.getFirstName() != null && !c.getFirstName().isBlank()) {
            tokens.add(c.getFirstName().strip());
        }
        if (c.getLastName() != null && !c.getLastName().isBlank()) {
            tokens.add(c.getLastName().strip());
        }
        if (c.getFirstName() != null && c.getLastName() != null) {
            tokens.add((c.getFirstName().strip() + " " + c.getLastName().strip()).strip());
        }
        return tokens;
    }

    private static String joinNonBlank(String... parts) {
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p != null && !p.isBlank()) {
                if (!sb.isEmpty()) {
                    sb.append('\n');
                }
                sb.append(p.strip());
            }
        }
        return sb.toString();
    }

    private static List<String> cleanList(List<String> raw, int limit) {
        if (raw == null) {
            return List.of();
        }
        return raw.stream().filter(s -> s != null && !s.isBlank()).map(String::strip).distinct().limit(limit).toList();
    }

    private static List<String> dedupe(List<String> raw, int limit) {
        return new ArrayList<>(new LinkedHashSet<>(raw)).stream().limit(limit).toList();
    }

    private static String cleanText(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static String safe(String value) {
        return value == null ? "" : value.replace("</draft>", "[/draft]");
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 1).strip() + "…";
    }

    record AiBrief(List<String> strengths, List<String> watchOuts, String cdiVsFreelanceTakeaway, List<String> interviewQuestions) {
    }

    record AiPolished(String text, String pros, String cons, String advice) {
    }
}
