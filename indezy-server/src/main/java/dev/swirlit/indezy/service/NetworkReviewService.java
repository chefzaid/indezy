package dev.swirlit.indezy.service;

import dev.swirlit.indezy.admin.AdminProperties;
import dev.swirlit.indezy.config.RetriedOnRace;
import dev.swirlit.indezy.dto.NetworkModerationDtos;
import dev.swirlit.indezy.dto.NetworkReviewDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.NetworkReview;
import dev.swirlit.indezy.model.NetworkReviewVote;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.AccountEventType;
import dev.swirlit.indezy.model.enums.NetworkNotificationType;
import dev.swirlit.indezy.model.enums.NetworkReportOutcome;
import dev.swirlit.indezy.model.enums.NetworkReviewKind;
import dev.swirlit.indezy.model.enums.NetworkReviewStatus;
import dev.swirlit.indezy.model.enums.NetworkReviewTrack;
import dev.swirlit.indezy.model.enums.OfferPricingKind;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.model.enums.ReviewProcessTag;
import dev.swirlit.indezy.model.enums.ReviewTrend;
import dev.swirlit.indezy.model.enums.WorkMode;
import dev.swirlit.indezy.repository.ActivityReportRepository;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.InvoiceRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.NetworkReviewRepository;
import dev.swirlit.indezy.repository.NetworkReviewVoteRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Members' anonymous reviews of clients and ESNs across two separate tracks ({@link NetworkReviewTrack#MISSION}
 * and {@link NetworkReviewTrack#INTERVIEW}): written from the author's workspace client, screened by
 * {@link NetworkReviewFilter} across summary/pros/cons/advice, enriched with zero-identity verification badges
 * (validated CRA/paid invoice and INSEE SIRET), helpful votes, 12-month reputation trend, k-anonymous TJM brackets,
 * and contextual lifecycle nudges.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NetworkReviewService {

    static final int SHOWN = 100;
    static final int TJM_K_ANONYMITY = 5;
    static final int MAX_NUDGES = 5;
    private static final double TENTHS = 10.0;
    private static final double TREND_DELTA_THRESHOLD = 0.3;
    private static final Set<String> ALLOWED_TJM_BRACKETS = Set.of(
        "<450", "450-550", "550-650", "650-750", "750-850", "850-1000", "1000+"
    );

    private final NetworkService network;
    private final NetworkNotificationService notices;
    private final NetworkReviewRepository reviews;
    private final ClientRepository clients;
    private final ContactRepository contacts;
    private final ProjectRepository projects;
    private final UserRepository users;
    private final AdminProperties admins;
    private final AccountEventService events;

    private NetworkReviewVoteRepository reviewVotes;
    private NetworkMemberRepository networkMembers;
    private InvoiceRepository invoices;
    private ActivityReportRepository activityReports;
    private CompanyWatchService companyWatches;

    @Autowired(required = false)
    void setCompanyWatches(CompanyWatchService companyWatches) {
        this.companyWatches = companyWatches;
    }

    @Autowired(required = false)
    void setReviewVotes(NetworkReviewVoteRepository reviewVotes) {
        this.reviewVotes = reviewVotes;
    }

    @Autowired(required = false)
    void setNetworkMembers(NetworkMemberRepository networkMembers) {
        this.networkMembers = networkMembers;
    }

    @Autowired(required = false)
    void setInvoices(InvoiceRepository invoices) {
        this.invoices = invoices;
    }

    @Autowired(required = false)
    void setActivityReports(ActivityReportRepository activityReports) {
        this.activityReports = activityReports;
    }

    /** What the network says of one of the workspace's clients, for a member (default view). */
    @Transactional(readOnly = true)
    public NetworkReviewDtos.Company company(Long userId, Long freelanceId, Long clientId) {
        return company(userId, freelanceId, clientId, null, false, "NEWEST");
    }

    /** What the network says of one of the workspace's clients, filtered and sorted by track/verification/order. */
    @Transactional(readOnly = true)
    public NetworkReviewDtos.Company company(Long userId, Long freelanceId, Long clientId,
                                             NetworkReviewTrack trackFilter, boolean verifiedOnly, String sort) {
        network.requireMember(userId);
        Client client = client(freelanceId, clientId);
        List<String> keys = lookupKeys(client);
        List<NetworkReview> rawShown = keys.size() == 1 ?
            reviews.findByCompanyKeyAndStatusOrderByUpdatedAtDescIdDesc(keys.getFirst(), NetworkReviewStatus.PUBLISHED) :
            reviews.findByCompanyKeyInAndStatusOrderByUpdatedAtDescIdDesc(keys, NetworkReviewStatus.PUBLISHED);
        List<NetworkReview> allUnique = deduplicateByAuthorAndTrack(rawShown);

        List<NetworkReview> missionReviews = allUnique.stream().filter(r -> safeTrack(r) == NetworkReviewTrack.MISSION).toList();
        List<NetworkReview> interviewReviews = allUnique.stream().filter(r -> safeTrack(r) == NetworkReviewTrack.INTERVIEW).toList();

        VoteIndex votes = loadVotes(allUnique, userId);
        List<NetworkReview> visible = allUnique.stream()
            .filter(r -> trackFilter == null || safeTrack(r) == trackFilter)
            .filter(r -> !verifiedOnly || r.isVerifiedBilling())
            .sorted(comparator(sort, votes.counts()))
            .toList();

        Optional<NetworkReview> mineMission = findMine(userId, keys, NetworkReviewTrack.MISSION);
        Optional<NetworkReview> mineInterview = findMine(userId, keys, NetworkReviewTrack.INTERVIEW);

        NetworkReviewDtos.MissionAverages missionAvg = computeMissionAverages(missionReviews);
        NetworkReviewDtos.InterviewAverages interviewAvg = computeInterviewAverages(interviewReviews);
        NetworkReviewDtos.TrendSummary trend = computeTrend(missionReviews);
        List<NetworkReviewDtos.BracketCount> brackets = computeTjmBrackets(missionReviews);
        int verifiedCount = (int) allUnique.stream().filter(NetworkReview::isVerifiedBilling).count();

        return new NetworkReviewDtos.Company(
            client.getCompanyName(),
            kind(client),
            allUnique.size(),
            missionAvg.payment(),
            missionAvg.process(),
            missionAvg.rate(),
            visible.stream().map(r -> toDto(r, userId, votes)).toList(),
            mineMission.map(NetworkReviewService::mine).orElse(null),
            worked(freelanceId, clientId),
            interviewed(freelanceId, clientId),
            mineInterview.map(NetworkReviewService::mine).orElse(null),
            missionReviews.size(),
            interviewReviews.size(),
            verifiedCount,
            missionAvg,
            interviewAvg,
            trend,
            brackets);
    }

    /**
     * Writes or rewrites the member's review of one of their clients on either track ({@code MISSION} requires a won
     * mission; {@code INTERVIEW} requires an interview/offer/post-interview opportunity). Screened across summary,
     * pros, cons and advice, and tagged with auto-derived verification badges.
     */
    @RetriedOnRace
    @Transactional
    public NetworkReviewDtos.Company write(Long userId, Long freelanceId, Long clientId, NetworkReviewDtos.Draft draft) {
        network.requireMember(userId);
        Client client = client(freelanceId, clientId);
        NetworkReviewTrack track = draft.resolvedTrack();
        validateTrackEligibilityAndRatings(freelanceId, clientId, track, draft);

        List<String> keys = lookupKeys(client);
        NetworkReview review = findMine(userId, keys, track).orElseGet(NetworkReview::new);
        if (review.getStatus() == NetworkReviewStatus.REMOVED) {
            throw new InvalidStateException("The moderators removed your review of this company");
        }

        ScreenedContent screened = screenContent(userId, clientId, review.getId(), draft);
        populateReview(review, userId, freelanceId, client, draft, screened);
        reviews.save(review);
        if (!screened.reasons().isEmpty()) {
            notices.moderation(userId, NetworkNotificationType.REVIEW_HELD);
            administrators().forEach(admin -> notices.moderation(admin, NetworkNotificationType.REVIEW_PENDING));
            log.info("Held {} review {} of member {}: {}", track, review.getId(), userId, review.getHeldReasons());
        } else if (companyWatches != null) {
            companyWatches.notifyWatchersOfNewReview(userId, keys);
        }
        return company(userId, freelanceId, clientId);
    }

    /** Deletes the member's Mission review of the client (backward-compatible default). */
    @Transactional
    public void delete(Long userId, Long freelanceId, Long clientId) {
        delete(userId, freelanceId, clientId, NetworkReviewTrack.MISSION);
    }

    /** Deletes the member's review on the specified track ({@code MISSION} or {@code INTERVIEW}). */
    @Transactional
    public void delete(Long userId, Long freelanceId, Long clientId, NetworkReviewTrack track) {
        network.requireMember(userId);
        Client client = client(freelanceId, clientId);
        NetworkReviewTrack resolved = track == null ? NetworkReviewTrack.MISSION : track;
        List<String> keys = lookupKeys(client);
        NetworkReview review = findMine(userId, keys, resolved)
            .orElseThrow(() -> new ResourceNotFoundException("You have not reviewed this company"));
        if (review.getStatus() == NetworkReviewStatus.REMOVED) {
            // Kept, so a removed review cannot be written again under the same company.
            throw new InvalidStateException("The moderators removed your review of this company");
        }
        if (reviewVotes != null && review.getId() != null) {
            reviewVotes.deleteByReviewId(review.getId());
        }
        reviews.delete(review);
    }

    /** Toggles the current member's "helpful" vote on a published review (cannot vote on own review). */
    @Transactional
    public NetworkReviewDtos.HelpfulVoteResult toggleHelpful(Long userId, Long reviewId) {
        network.requireMember(userId);
        NetworkReview review = reviews.findById(reviewId)
            .filter(r -> r.getStatus() == NetworkReviewStatus.PUBLISHED)
            .orElseThrow(() -> new ResourceNotFoundException("Review not found"));
        if (userId.equals(review.getAuthorId())) {
            throw new InvalidStateException("You cannot mark your own review as helpful");
        }
        if (reviewVotes == null) {
            return new NetworkReviewDtos.HelpfulVoteResult(reviewId, 0, false);
        }
        Optional<NetworkReviewVote> existing = reviewVotes.findByReviewIdAndUserId(reviewId, userId);
        boolean votedByMe;
        if (existing.isPresent()) {
            reviewVotes.delete(existing.get());
            votedByMe = false;
        } else {
            NetworkReviewVote vote = new NetworkReviewVote();
            vote.setReviewId(reviewId);
            vote.setUserId(userId);
            reviewVotes.save(vote);
            votedByMe = true;
        }
        return new NetworkReviewDtos.HelpfulVoteResult(reviewId, reviewVotes.countByReviewId(reviewId), votedByMe);
    }

    /** Contextual review nudges: eligible clients/ESNs after paid billing, 3+ months on mission, or post-interview close. */
    @Transactional(readOnly = true)
    public List<NetworkReviewDtos.ReviewNudge> nudges(Long userId, Long freelanceId) {
        network.requireMember(userId);
        Set<String> alreadyReviewed = reviews.findByAuthorId(userId).stream()
            .map(r -> r.getCompanyKey() + "|" + safeTrack(r).name())
            .collect(Collectors.toSet());
        LocalDate threeMonthsAgo = LocalDate.now().minusMonths(3);
        LocalDateTime sixtyDaysAgo = LocalDateTime.now().minusDays(60);

        List<NetworkReviewDtos.ReviewNudge> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Project p : projects.findByFreelanceId(freelanceId)) {
            if (out.size() >= MAX_NUDGES) {
                break;
            }
            if (p.getStatus() == ProjectStatus.WON) {
                addMissionNudgesForProject(freelanceId, p, threeMonthsAgo, alreadyReviewed, seen, out);
            } else if ((p.getStatus() == ProjectStatus.LOST || p.getStatus() == ProjectStatus.WITHDRAWN) &&
                p.getUpdatedAt() != null && p.getUpdatedAt().isAfter(sixtyDaysAgo)) {
                addInterviewNudgesForProject(freelanceId, p, alreadyReviewed, seen, out);
            }
        }
        return out;
    }

    /** Migrates legacy {@code name:<folded>} reviews for {@code client} to {@code siren:<siren>} once a SIREN is added. */
    @Transactional
    public void migrateNameKeyToSiren(Client client) {
        String sirenKey = key(client);
        if (!sirenKey.startsWith("siren:")) {
            return;
        }
        String nameKey = nameKey(client);
        if (nameKey == null) {
            return;
        }
        for (NetworkReview legacy : reviews.findByCompanyKey(nameKey)) {
            NetworkReviewTrack track = safeTrack(legacy);
            if (reviews.findByAuthorIdAndCompanyKeyAndTrack(legacy.getAuthorId(), sirenKey, track).isEmpty()) {
                legacy.setCompanyKey(sirenKey);
                reviews.save(legacy);
            }
        }
    }

    /** A published review a member can read, to report it. */
    @Transactional(readOnly = true)
    public NetworkReview readable(Long userId, Long reviewId) {
        network.requireMember(userId);
        return reviews.findById(reviewId).filter(review -> review.getStatus() == NetworkReviewStatus.PUBLISHED)
            .orElseThrow(() -> new ResourceNotFoundException("Review not found"));
    }

    /** The reviews held, the oldest first, for an administrator. */
    @Transactional(readOnly = true)
    public List<NetworkReviewDtos.Held> held(Function<Long, NetworkModerationDtos.Party> party) {
        return reviews.findByStatusOrderByUpdatedAtAscIdAsc(NetworkReviewStatus.HELD, PageRequest.of(0, SHOWN)).stream()
            .map(review -> new NetworkReviewDtos.Held(review.getId(), party.apply(review.getAuthorId()), review.getCompanyName(),
                review.getKind(), safeTrack(review), review.getPaymentRating(), review.getProcessRating(), review.getRateRating(),
                review.getText(), review.getHeldReasons() == null ? List.of() : List.of(review.getHeldReasons().split(",")),
                review.getUpdatedAt()))
            .toList();
    }

    /** Publishes a held review, with its text edited when the administrator gives one, or rejects it; the author is told. */
    @Transactional
    public void release(Long adminId, Long reviewId, NetworkReviewDtos.Release release) {
        NetworkReview review = reviews.findById(reviewId).filter(found -> found.getStatus() == NetworkReviewStatus.HELD)
            .orElseThrow(() -> new ResourceNotFoundException("No held review with this id"));
        if (release.publish()) {
            if (release.text() != null && !release.text().isBlank()) {
                review.setText(release.text().strip());
            }
            review.setStatus(NetworkReviewStatus.PUBLISHED);
            notices.moderation(review.getAuthorId(), NetworkNotificationType.REVIEW_PUBLISHED);
            if (companyWatches != null) {
                companyWatches.notifyWatchersOfNewReview(review.getAuthorId(), List.of(review.getCompanyKey()));
            }
        } else {
            review.setStatus(NetworkReviewStatus.REJECTED);
            notices.moderation(review.getAuthorId(), NetworkNotificationType.REVIEW_REJECTED);
            events.record(review.getAuthorId(), AccountEventType.NETWORK_SANCTIONED, NetworkReportOutcome.REMOVED.name());
        }
        review.setHeldReasons(null);
        log.info("Administrator {} {} review {} of member {}", adminId, release.publish() ? "published" : "rejected", reviewId,
            review.getAuthorId());
    }

    /** The name of the company a review is about, for the reports dashboard. */
    @Transactional(readOnly = true)
    public Optional<String> companyName(Long reviewId) {
        return reviews.findById(reviewId).map(NetworkReview::getCompanyName);
    }

    /** Removes a published review after a report. */
    @Transactional
    public void remove(Long reviewId) {
        reviews.findById(reviewId).ifPresent(review -> review.setStatus(NetworkReviewStatus.REMOVED));
    }

    /** The company a client stands for across workspaces: its SIREN (or SIRET prefix), else its name folded. */
    static String key(Client client) {
        String siren = ClientService.resolveSiren(client.getSiren(), client.getSiret());
        return siren != null ? "siren:" + siren : "name:" + NetworkReviewFilter.fold(client.getCompanyName());
    }

    private void validateTrackEligibilityAndRatings(Long freelanceId, Long clientId, NetworkReviewTrack track,
                                                    NetworkReviewDtos.Draft draft) {
        if (track == NetworkReviewTrack.MISSION) {
            if (!worked(freelanceId, clientId)) {
                throw new InvalidStateException("Only a company you won a mission with can be reviewed");
            }
            if (draft.paymentRating() == null) {
                throw new InvalidStateException("Payment rating is required for a mission review");
            }
        } else {
            if (!interviewed(freelanceId, clientId)) {
                throw new InvalidStateException("Interview reviews require an interview, offer, or closed post-interview opportunity");
            }
            if (draft.communicationRating() == null || draft.technicalRelevanceRating() == null) {
                throw new InvalidStateException("Communication and technical relevance ratings are required for an interview review");
            }
        }
    }

    private record ScreenedContent(String text, String pros, String cons, String advice, Set<NetworkReviewFilter.Reason> reasons) {
    }

    private ScreenedContent screenContent(Long userId, Long clientId, Long currentId, NetworkReviewDtos.Draft draft) {
        String text = draft.text().strip();
        String pros = cleanOptional(draft.pros());
        String cons = cleanOptional(draft.cons());
        String advice = cleanOptional(draft.advice());
        List<String> names = contacts.findByClientId(clientId).stream().flatMap(contact -> names(contact).stream()).toList();
        List<String> others = reviews.findByAuthorId(userId).stream()
            .filter(other -> !Objects.equals(other.getId(), currentId))
            .map(NetworkReview::getText).toList();
        Set<NetworkReviewFilter.Reason> reasons = new HashSet<>(NetworkReviewFilter.reasons(text, names, others));
        for (String extra : List.of(Objects.toString(pros, ""), Objects.toString(cons, ""), Objects.toString(advice, ""))) {
            if (!extra.isBlank()) {
                reasons.addAll(NetworkReviewFilter.reasons(extra, names, List.of()));
            }
        }
        return new ScreenedContent(text, pros, cons, advice, reasons);
    }

    private void populateReview(NetworkReview review, Long userId, Long freelanceId, Client client,
                                NetworkReviewDtos.Draft draft, ScreenedContent screened) {
        NetworkReviewTrack track = draft.resolvedTrack();
        review.setAuthorId(userId);
        review.setCompanyKey(key(client));
        review.setCompanyName(client.getCompanyName());
        review.setClientId(client.getId());
        review.setKind(kind(client));
        review.setTrack(track);
        review.setPaymentRating(track == NetworkReviewTrack.MISSION ? draft.paymentRating() : null);
        review.setProcessRating(draft.processRating());
        review.setRateRating(draft.rateRating());
        review.setWouldWorkAgain(track == NetworkReviewTrack.MISSION ? draft.wouldWorkAgain() : null);
        review.setEngineeringCultureRating(track == NetworkReviewTrack.MISSION ? draft.engineeringCultureRating() : null);
        review.setTechStackAutonomyRating(track == NetworkReviewTrack.MISSION ? draft.techStackAutonomyRating() : null);
        review.setRemoteRealityRating(track == NetworkReviewTrack.MISSION ? draft.remoteRealityRating() : null);
        review.setRenewalFriendlinessRating(track == NetworkReviewTrack.MISSION ? draft.renewalFriendlinessRating() : null);
        review.setMarginTransparencyRating(track == NetworkReviewTrack.MISSION ? draft.marginTransparencyRating() : null);
        review.setAdminSmoothnessRating(track == NetworkReviewTrack.MISSION ? draft.adminSmoothnessRating() : null);
        review.setAccountManagerRating(track == NetworkReviewTrack.MISSION ? draft.accountManagerRating() : null);
        review.setContractFairnessRating(track == NetworkReviewTrack.MISSION ? draft.contractFairnessRating() : null);
        review.setCommunicationRating(track == NetworkReviewTrack.INTERVIEW ? draft.communicationRating() : null);
        review.setTechnicalRelevanceRating(track == NetworkReviewTrack.INTERVIEW ? draft.technicalRelevanceRating() : null);
        review.setProcessTags(track == NetworkReviewTrack.INTERVIEW ? serializeTags(draft.processTags()) : null);
        review.setText(screened.text());
        review.setPros(screened.pros());
        review.setCons(screened.cons());
        review.setAdvice(screened.advice());
        review.setMissionYear(draft.missionYear());
        review.setMissionQuarter(draft.missionQuarter());
        review.setPricingKind(draft.pricingKind());
        review.setWorkMode(draft.workMode());
        review.setTjmBracket(track == NetworkReviewTrack.MISSION ? sanitizeBracket(draft.tjmBracket()) : null);
        review.setVerifiedBilling(hasVerifiedBilling(freelanceId, client.getId()));
        review.setVerifiedSiret(hasVerifiedSiret(userId));
        review.setStatus(screened.reasons().isEmpty() ? NetworkReviewStatus.PUBLISHED : NetworkReviewStatus.HELD);
        review.setHeldReasons(screened.reasons().isEmpty() ? null :
            screened.reasons().stream().map(Enum::name).sorted().collect(Collectors.joining(",")));
    }

    private void addMissionNudgesForProject(Long freelanceId, Project project, LocalDate threeMonthsAgo,
                                            Set<String> alreadyReviewed, Set<String> seen,
                                            List<NetworkReviewDtos.ReviewNudge> out) {
        List<Client> targets = projectClients(project);
        for (Client target : targets) {
            if (out.size() >= MAX_NUDGES) {
                return;
            }
            String compKey = key(target);
            String dedup = compKey + "|MISSION";
            if (alreadyReviewed.contains(dedup) || !seen.add(dedup)) {
                continue;
            }
            boolean paid = invoices != null && invoices.existsPaidWithClient(freelanceId, target.getId());
            boolean threeMonths = project.getStartDate() != null && !project.getStartDate().isAfter(threeMonthsAgo);
            if (paid || threeMonths) {
                out.add(new NetworkReviewDtos.ReviewNudge(target.getId(), target.getCompanyName(), kind(target),
                    NetworkReviewTrack.MISSION, paid ? "PAID_INVOICE" : "THREE_MONTHS_ON_MISSION",
                    project.getId(), project.getRole()));
            }
        }
    }

    private void addInterviewNudgesForProject(Long freelanceId, Project project, Set<String> alreadyReviewed,
                                              Set<String> seen, List<NetworkReviewDtos.ReviewNudge> out) {
        for (Client target : projectClients(project)) {
            if (out.size() >= MAX_NUDGES) {
                return;
            }
            String compKey = key(target);
            String dedup = compKey + "|INTERVIEW";
            if (alreadyReviewed.contains(dedup) || !seen.add(dedup)) {
                continue;
            }
            if (interviewed(freelanceId, target.getId())) {
                out.add(new NetworkReviewDtos.ReviewNudge(target.getId(), target.getCompanyName(), kind(target),
                    NetworkReviewTrack.INTERVIEW, "POST_INTERVIEW_CLOSED", project.getId(), project.getRole()));
            }
        }
    }

    private static List<Client> projectClients(Project project) {
        List<Client> list = new ArrayList<>(2);
        if (project.getClient() != null) {
            list.add(project.getClient());
        }
        if (project.getMiddleman() != null && (project.getClient() == null || !Objects.equals(project.getMiddleman().getId(), project.getClient().getId()))) {
            list.add(project.getMiddleman());
        }
        return list;
    }

    private Optional<NetworkReview> findMine(Long userId, List<String> keys, NetworkReviewTrack track) {
        Optional<NetworkReview> found = keys.size() == 1 ?
            reviews.findByAuthorIdAndCompanyKeyAndTrack(userId, keys.getFirst(), track) :
            reviews.findFirstByAuthorIdAndCompanyKeyInAndTrack(userId, keys, track);
        if (found.isPresent() || track != NetworkReviewTrack.MISSION) {
            return found;
        }
        // Fallback for legacy unit-test mocks that only stubbed the pre-track findByAuthorIdAndCompanyKey* methods.
        return keys.size() == 1 ?
            reviews.findByAuthorIdAndCompanyKey(userId, keys.getFirst()).filter(r -> safeTrack(r) == NetworkReviewTrack.MISSION) :
            reviews.findFirstByAuthorIdAndCompanyKeyIn(userId, keys).filter(r -> safeTrack(r) == NetworkReviewTrack.MISSION);
    }

    private boolean hasVerifiedBilling(Long freelanceId, Long clientId) {
        boolean paidInvoice = invoices != null && invoices.existsPaidWithClient(freelanceId, clientId);
        boolean validatedCra = activityReports != null && activityReports.existsValidatedWithClient(freelanceId, clientId);
        return paidInvoice || validatedCra;
    }

    private boolean hasVerifiedSiret(Long userId) {
        return networkMembers != null && networkMembers.findByUserId(userId)
            .map(m -> m.getVerifiedSiret() != null && !m.getVerifiedSiret().isBlank())
            .orElse(false);
    }

    private record VoteIndex(Map<Long, Long> counts, Set<Long> votedByMe) {
    }

    private VoteIndex loadVotes(List<NetworkReview> shown, Long userId) {
        if (reviewVotes == null || shown.isEmpty()) {
            return new VoteIndex(Map.of(), Set.of());
        }
        List<Long> ids = shown.stream().map(NetworkReview::getId).filter(Objects::nonNull).toList();
        if (ids.isEmpty()) {
            return new VoteIndex(Map.of(), Set.of());
        }
        Map<Long, Long> counts = new HashMap<>();
        Set<Long> mine = new HashSet<>();
        for (NetworkReviewVote vote : reviewVotes.findByReviewIdIn(ids)) {
            counts.merge(vote.getReviewId(), 1L, Long::sum);
            if (userId.equals(vote.getUserId())) {
                mine.add(vote.getReviewId());
            }
        }
        return new VoteIndex(counts, mine);
    }

    private static Comparator<NetworkReview> comparator(String sort, Map<Long, Long> voteCounts) {
        String key = sort == null ? "NEWEST" : sort.toUpperCase(Locale.ROOT);
        Comparator<NetworkReview> newest = Comparator
            .comparing(NetworkReview::getUpdatedAt, Comparator.nullsLast(Comparator.reverseOrder()))
            .thenComparing(NetworkReview::getId, Comparator.nullsLast(Comparator.reverseOrder()));
        return switch (key) {
            case "HELPFUL" -> Comparator.<NetworkReview>comparingLong(r -> voteCounts.getOrDefault(r.getId(), 0L))
                .reversed().thenComparing(newest);
            case "HIGHEST" -> Comparator.comparingDouble(NetworkReviewService::overallScore).reversed().thenComparing(newest);
            case "LOWEST" -> Comparator.comparingDouble(NetworkReviewService::overallScore).thenComparing(newest);
            default -> newest;
        };
    }

    private static double overallScore(NetworkReview r) {
        List<Integer> scores = new ArrayList<>(4);
        if (safeTrack(r) == NetworkReviewTrack.MISSION) {
            if (r.getPaymentRating() != null) {
                scores.add(r.getPaymentRating());
            }
            if (r.getProcessRating() != null) {
                scores.add(r.getProcessRating());
            }
            if (r.getRateRating() != null) {
                scores.add(r.getRateRating());
            }
        } else {
            if (r.getProcessRating() != null) {
                scores.add(r.getProcessRating());
            }
            if (r.getCommunicationRating() != null) {
                scores.add(r.getCommunicationRating());
            }
            if (r.getRateRating() != null) {
                scores.add(r.getRateRating());
            }
            if (r.getTechnicalRelevanceRating() != null) {
                scores.add(r.getTechnicalRelevanceRating());
            }
        }
        return scores.stream().mapToInt(Integer::intValue).average().orElse(0.0);
    }

    private static NetworkReviewDtos.MissionAverages computeMissionAverages(List<NetworkReview> missionReviews) {
        Double payment = averageNullable(missionReviews, NetworkReview::getPaymentRating);
        Double process = averageNullable(missionReviews, NetworkReview::getProcessRating);
        Double rate = averageNullable(missionReviews, NetworkReview::getRateRating);
        Double overall = missionReviews.isEmpty() ? null :
            roundTenth(missionReviews.stream().mapToDouble(NetworkReviewService::overallScore).average().orElse(0.0));
        List<Boolean> recs = missionReviews.stream().map(NetworkReview::getWouldWorkAgain).filter(Objects::nonNull).toList();
        Double recPct = recs.isEmpty() ? null :
            roundTenth(recs.stream().filter(Boolean::booleanValue).count() * 100.0 / recs.size());
        return new NetworkReviewDtos.MissionAverages(
            payment, process, rate, overall, recPct,
            averageNullable(missionReviews, NetworkReview::getEngineeringCultureRating),
            averageNullable(missionReviews, NetworkReview::getTechStackAutonomyRating),
            averageNullable(missionReviews, NetworkReview::getRemoteRealityRating),
            averageNullable(missionReviews, NetworkReview::getRenewalFriendlinessRating),
            averageNullable(missionReviews, NetworkReview::getMarginTransparencyRating),
            averageNullable(missionReviews, NetworkReview::getAdminSmoothnessRating),
            averageNullable(missionReviews, NetworkReview::getAccountManagerRating),
            averageNullable(missionReviews, NetworkReview::getContractFairnessRating));
    }

    private static NetworkReviewDtos.InterviewAverages computeInterviewAverages(List<NetworkReview> interviewReviews) {
        Map<ReviewProcessTag, Long> tags = new EnumMap<>(ReviewProcessTag.class);
        for (NetworkReview r : interviewReviews) {
            for (ReviewProcessTag tag : parseTags(r.getProcessTags())) {
                tags.merge(tag, 1L, Long::sum);
            }
        }
        Double overall = interviewReviews.isEmpty() ? null :
            roundTenth(interviewReviews.stream().mapToDouble(NetworkReviewService::overallScore).average().orElse(0.0));
        return new NetworkReviewDtos.InterviewAverages(
            averageNullable(interviewReviews, NetworkReview::getProcessRating),
            averageNullable(interviewReviews, NetworkReview::getCommunicationRating),
            averageNullable(interviewReviews, NetworkReview::getRateRating),
            averageNullable(interviewReviews, NetworkReview::getTechnicalRelevanceRating),
            overall,
            tags);
    }

    private static NetworkReviewDtos.TrendSummary computeTrend(List<NetworkReview> missionReviews) {
        LocalDateTime cutoff = LocalDateTime.now().minusMonths(12);
        List<NetworkReview> recent = new ArrayList<>();
        List<NetworkReview> older = new ArrayList<>();
        for (NetworkReview r : missionReviews) {
            LocalDateTime ts = r.getUpdatedAt() != null ? r.getUpdatedAt() : r.getCreatedAt();
            if (ts == null || !ts.isBefore(cutoff)) {
                recent.add(r);
            } else {
                older.add(r);
            }
        }
        if (recent.size() < 2 || older.size() < 2) {
            return null;
        }
        double recentAvg = roundTenth(recent.stream().mapToDouble(NetworkReviewService::overallScore).average().orElse(0.0));
        double olderAvg = roundTenth(older.stream().mapToDouble(NetworkReviewService::overallScore).average().orElse(0.0));
        double diff = recentAvg - olderAvg;
        ReviewTrend direction = diff >= TREND_DELTA_THRESHOLD ? ReviewTrend.IMPROVING :
            diff <= -TREND_DELTA_THRESHOLD ? ReviewTrend.DECLINING : ReviewTrend.STABLE;
        return new NetworkReviewDtos.TrendSummary(direction, recentAvg, olderAvg, recent.size(), older.size());
    }

    private static List<NetworkReviewDtos.BracketCount> computeTjmBrackets(List<NetworkReview> missionReviews) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        int total = 0;
        for (NetworkReview r : missionReviews) {
            String bracket = sanitizeBracket(r.getTjmBracket());
            if (bracket != null) {
                counts.merge(bracket, 1, Integer::sum);
                total++;
            }
        }
        if (total < TJM_K_ANONYMITY) {
            return List.of();
        }
        return counts.entrySet().stream()
            .map(e -> new NetworkReviewDtos.BracketCount(e.getKey(), e.getValue()))
            .toList();
    }

    private static String nameKey(Client client) {
        String folded = NetworkReviewFilter.fold(client.getCompanyName());
        return folded == null || folded.isBlank() ? null : "name:" + folded;
    }

    private static List<String> lookupKeys(Client client) {
        String primary = key(client);
        String fallback = nameKey(client);
        if (primary.startsWith("siren:") && fallback != null && !fallback.equals(primary)) {
            return List.of(primary, fallback);
        }
        return List.of(primary);
    }

    private static List<NetworkReview> deduplicateByAuthorAndTrack(List<NetworkReview> listed) {
        Set<String> seen = new HashSet<>();
        List<NetworkReview> unique = new ArrayList<>();
        for (NetworkReview review : listed) {
            if (seen.add(review.getAuthorId() + "|" + safeTrack(review).name())) {
                unique.add(review);
            }
        }
        return unique;
    }

    private static NetworkReviewTrack safeTrack(NetworkReview review) {
        return review.getTrack() == null ? NetworkReviewTrack.MISSION : review.getTrack();
    }

    private static NetworkReviewKind kind(Client client) {
        return Boolean.FALSE.equals(client.getIsFinal()) ? NetworkReviewKind.ESN : NetworkReviewKind.CLIENT;
    }

    private Client client(Long freelanceId, Long clientId) {
        return clients.findById(clientId).filter(found -> found.getFreelance() != null && freelanceId.equals(found.getFreelance().getId()))
            .orElseThrow(() -> new ResourceNotFoundException("Client not found"));
    }

    /** Whether the workspace won a mission with the client, as its final client or as its ESN. */
    private boolean worked(Long freelanceId, Long clientId) {
        return projects.wonWith(freelanceId, clientId);
    }

    /** Whether the workspace interviewed with the client (or reached offer/won, or closed after interviews/exchanges). */
    private boolean interviewed(Long freelanceId, Long clientId) {
        return projects.interviewedWith(freelanceId, clientId);
    }

    /** The names a review must not give: the full name and the last name. */
    private static List<String> names(Contact contact) {
        List<String> names = new ArrayList<>();
        String full = (Objects.toString(contact.getFirstName(), "") + " " + Objects.toString(contact.getLastName(), "")).strip();
        if (!full.isEmpty()) {
            names.add(full);
        }
        if (contact.getLastName() != null && !contact.getLastName().isBlank()) {
            names.add(contact.getLastName().strip());
        }
        return names;
    }

    private List<Long> administrators() {
        return admins.emails().isEmpty() ? List.of() :
            users.findByEmailsIgnoringCase(admins.emails()).stream().filter(user -> user.getDeletedAt() == null).map(User::getId).toList();
    }

    private static Double averageNullable(List<NetworkReview> shown, Function<NetworkReview, Integer> getter) {
        List<Integer> values = shown.stream().map(getter).filter(Objects::nonNull).toList();
        return values.isEmpty() ? null : roundTenth(values.stream().mapToInt(Integer::intValue).average().orElse(0.0));
    }

    private static double roundTenth(double value) {
        return Math.round(value * TENTHS) / TENTHS;
    }

    private static String cleanOptional(String value) {
        if (value == null) {
            return null;
        }
        String stripped = value.strip();
        return stripped.isEmpty() ? null : stripped;
    }

    private static String sanitizeBracket(String bracket) {
        if (bracket == null) {
            return null;
        }
        String cleaned = bracket.strip();
        return ALLOWED_TJM_BRACKETS.contains(cleaned) ? cleaned : null;
    }

    private static String serializeTags(List<ReviewProcessTag> tags) {
        if (tags == null || tags.isEmpty()) {
            return null;
        }
        return tags.stream().filter(Objects::nonNull).distinct().map(Enum::name).collect(Collectors.joining(","));
    }

    private static List<ReviewProcessTag> parseTags(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<ReviewProcessTag> out = new ArrayList<>();
        for (String part : raw.split(",")) {
            try {
                out.add(ReviewProcessTag.valueOf(part.strip()));
            } catch (IllegalArgumentException ignored) {
                // Skip any unknown legacy token gracefully.
            }
        }
        return out;
    }

    private static NetworkReviewDtos.Review toDto(NetworkReview review, Long readerId, VoteIndex votes) {
        long helpful = review.getId() == null ? 0L : votes.counts().getOrDefault(review.getId(), 0L);
        boolean voted = review.getId() != null && votes.votedByMe().contains(review.getId());
        return new NetworkReviewDtos.Review(
            review.getId(), review.getKind(), safeTrack(review),
            review.getPaymentRating(), review.getProcessRating(), review.getRateRating(),
            review.getWouldWorkAgain(),
            review.getEngineeringCultureRating(), review.getTechStackAutonomyRating(),
            review.getRemoteRealityRating(), review.getRenewalFriendlinessRating(),
            review.getMarginTransparencyRating(), review.getAdminSmoothnessRating(),
            review.getAccountManagerRating(), review.getContractFairnessRating(),
            review.getCommunicationRating(), review.getTechnicalRelevanceRating(),
            parseTags(review.getProcessTags()),
            review.getText(), review.getPros(), review.getCons(), review.getAdvice(),
            review.getMissionYear(), review.getMissionQuarter(), review.getPricingKind(), review.getWorkMode(),
            review.isVerifiedBilling(), review.isVerifiedSiret(),
            helpful, voted, review.getUpdatedAt(), review.getAuthorId().equals(readerId));
    }

    private static NetworkReviewDtos.Mine mine(NetworkReview review) {
        return new NetworkReviewDtos.Mine(
            review.getId(), safeTrack(review), review.getStatus(),
            review.getPaymentRating(), review.getProcessRating(), review.getRateRating(),
            review.getWouldWorkAgain(),
            review.getEngineeringCultureRating(), review.getTechStackAutonomyRating(),
            review.getRemoteRealityRating(), review.getRenewalFriendlinessRating(),
            review.getMarginTransparencyRating(), review.getAdminSmoothnessRating(),
            review.getAccountManagerRating(), review.getContractFairnessRating(),
            review.getCommunicationRating(), review.getTechnicalRelevanceRating(),
            parseTags(review.getProcessTags()),
            review.getText(), review.getPros(), review.getCons(), review.getAdvice(),
            review.getMissionYear(), review.getMissionQuarter(), review.getPricingKind(), review.getWorkMode(),
            review.getTjmBracket(), review.isVerifiedBilling(), review.isVerifiedSiret(),
            review.getHeldReasons() == null ? List.of() : Stream.of(review.getHeldReasons().split(",")).toList(),
            review.getUpdatedAt());
    }

    /** A review the member wrote, for the account's GDPR data export. */
    public record Exported(
        String companyName,
        NetworkReviewKind kind,
        NetworkReviewTrack track,
        Integer paymentRating,
        Integer processRating,
        Integer rateRating,
        Boolean wouldWorkAgain,
        Integer communicationRating,
        Integer technicalRelevanceRating,
        List<ReviewProcessTag> processTags,
        String text,
        String pros,
        String cons,
        String advice,
        Integer missionYear,
        Integer missionQuarter,
        OfferPricingKind pricingKind,
        WorkMode workMode,
        String tjmBracket,
        boolean verifiedBilling,
        boolean verifiedSiret,
        NetworkReviewStatus status,
        LocalDateTime createdAt) {

        public Exported {
            processTags = processTags == null ? List.of() : List.copyOf(processTags);
        }
    }

    /** The reviews the member wrote, whatever became of them, for the account's data export. */
    @Transactional(readOnly = true)
    public List<Exported> export(Long userId) {
        return reviews.findByAuthorId(userId).stream().map(review -> new Exported(
            review.getCompanyName(), review.getKind(), safeTrack(review),
            review.getPaymentRating(), review.getProcessRating(), review.getRateRating(),
            review.getWouldWorkAgain(), review.getCommunicationRating(), review.getTechnicalRelevanceRating(),
            parseTags(review.getProcessTags()),
            review.getText(), review.getPros(), review.getCons(), review.getAdvice(),
            review.getMissionYear(), review.getMissionQuarter(), review.getPricingKind(), review.getWorkMode(),
            review.getTjmBracket(), review.isVerifiedBilling(), review.isVerifiedSiret(),
            review.getStatus(), review.getCreatedAt())).toList();
    }
}
