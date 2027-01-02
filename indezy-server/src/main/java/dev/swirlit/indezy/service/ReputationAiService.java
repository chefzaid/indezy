package dev.swirlit.indezy.service;

import com.anthropic.models.messages.OutputConfig;
import dev.swirlit.indezy.ai.AiFeature;
import dev.swirlit.indezy.ai.AiService;
import dev.swirlit.indezy.dto.CompanyReputationDtos;
import dev.swirlit.indezy.dto.NetworkReviewDtos;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.ExternalCompanySnapshot;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.ExternalCompanySnapshotRepository;
import dev.swirlit.indezy.util.ExpiringCache;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.time.Duration;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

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
        // profile() manages its own short DB read + external INSEE lookup outside any DB transaction.
        CompanyReputationDtos.CompanyProfile profile = reputation.profile(userId, freelanceId, companyKey);
        int reviewCount = profile.summary().reviewCount();
        if (reviewCount < MIN_REVIEWS_FOR_BRIEF) {
            return new CompanyReputationDtos.ReputationBrief(false, false, reviewCount, List.of(), List.of(), null, List.of());
        }
        Optional<ExternalCompanySnapshot> glassdoor = transactions.read(() ->
            loadPrivateSnapshot(freelanceId, profile.summary().myClientId()));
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
                        ReputationDeterministicHelper.cleanList(raw.strengths(), 4),
                        ReputationDeterministicHelper.cleanList(raw.watchOuts(), 4),
                        ReputationDeterministicHelper.cleanText(raw.cdiVsFreelanceTakeaway()),
                        ReputationDeterministicHelper.cleanList(raw.interviewQuestions(), 3));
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

    record PolishContext(String companyName, List<String> contactNames) {
        @Override
        public String toString() {
            return "PolishContext[contacts=" + (contactNames == null ? 0 : contactNames.size()) + "]";
        }
    }

    /** Rewrites a draft company review factually so it avoids PII, contact names, insults, and defamation risk. */
    public NetworkReviewDtos.PolishResponse polish(Long userId, Long freelanceId, Long clientId,
                                                   NetworkReviewDtos.PolishRequest request) {
        PolishContext ctx = transactions.read(() -> {
            network.requireMember(userId);
            Client client = clients.findById(clientId)
                .filter(c -> c.getFreelance() != null && java.util.Objects.equals(c.getFreelance().getId(), freelanceId))
                .orElseThrow(() -> new ResourceNotFoundException("Client not found"));
            List<String> contactNames = contacts.findByClientId(clientId).stream()
                .flatMap(c -> ReputationDeterministicHelper.contactNameTokens(c).stream())
                .toList();
            return new PolishContext(client.getCompanyName(), contactNames);
        });
        List<String> contactNames = ctx.contactNames();

        Set<NetworkReviewFilter.Reason> reasons = new LinkedHashSet<>();
        for (String section : List.of(
            ReputationDeterministicHelper.safe(request.text()),
            ReputationDeterministicHelper.safe(request.pros()),
            ReputationDeterministicHelper.safe(request.cons()),
            ReputationDeterministicHelper.safe(request.advice())
        )) {
            if (!section.isBlank()) {
                reasons.addAll(NetworkReviewFilter.reasons(section, contactNames, List.of()));
            }
        }
        List<String> reasonNames = reasons.stream().map(Enum::name).sorted().toList();

        if (ai != null && userId != null && ai.status(userId).available()) {
            try {
                String payload = "<draft>\n" +
                    "Company: " + ctx.companyName() + "\n" +
                    "Detected filter reasons: " + String.join(", ", reasonNames) + "\n" +
                    "Summary: " + ReputationDeterministicHelper.safe(request.text()) + "\n" +
                    "Pros: " + ReputationDeterministicHelper.safe(request.pros()) + "\n" +
                    "Cons: " + ReputationDeterministicHelper.safe(request.cons()) + "\n" +
                    "Advice: " + ReputationDeterministicHelper.safe(request.advice()) + "\n" +
                    "</draft>";
                AiPolished raw = ai.structured(userId, AiFeature.REVIEW_POLISH, POLISH_PROMPT,
                    payload, AiPolished.class, MAX_AI_TOKENS, OutputConfig.Effort.LOW);
                if (raw != null && raw.text() != null && !raw.text().isBlank()) {
                    return new NetworkReviewDtos.PolishResponse(
                        true,
                        reasonNames,
                        sanitizeDeterministic(raw.text(), contactNames),
                        ReputationDeterministicHelper.sanitizeOptional(raw.pros(), contactNames),
                        ReputationDeterministicHelper.sanitizeOptional(raw.cons(), contactNames),
                        ReputationDeterministicHelper.sanitizeOptional(raw.advice(), contactNames));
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
            ReputationDeterministicHelper.sanitizeOptional(request.pros(), contactNames),
            ReputationDeterministicHelper.sanitizeOptional(request.cons(), contactNames),
            ReputationDeterministicHelper.sanitizeOptional(request.advice(), contactNames));
    }

    static CompanyReputationDtos.ReputationBrief deterministicBrief(CompanyReputationDtos.CompanyProfile profile,
                                                                    ExternalCompanySnapshot glassdoor) {
        return ReputationDeterministicHelper.deterministicBrief(profile, glassdoor);
    }

    static String sanitizeDeterministic(String raw, List<String> contactNames) {
        return ReputationDeterministicHelper.sanitizeDeterministic(raw, contactNames);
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

    record AiBrief(List<String> strengths, List<String> watchOuts, String cdiVsFreelanceTakeaway, List<String> interviewQuestions) {
    }

    record AiPolished(String text, String pros, String cons, String advice) {
    }
}
