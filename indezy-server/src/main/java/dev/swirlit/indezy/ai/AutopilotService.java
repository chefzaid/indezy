package dev.swirlit.indezy.ai;

import dev.swirlit.indezy.dto.DashboardStatsDto;
import dev.swirlit.indezy.dto.OfferDto;
import dev.swirlit.indezy.dto.OfferSearchRequest;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.AutopilotDraft;
import dev.swirlit.indezy.model.AutopilotPack;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.ContactInteraction;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.JobOffer;
import dev.swirlit.indezy.model.OfferVerdict;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.InteractionDirection;
import dev.swirlit.indezy.model.enums.OfferPricingKind;
import dev.swirlit.indezy.repository.AutopilotDraftRepository;
import dev.swirlit.indezy.repository.AutopilotPackRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.JobOfferRepository;
import dev.swirlit.indezy.repository.OfferVerdictRepository;
import dev.swirlit.indezy.repository.SavedOfferSearchRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.service.ContactInteractionService;
import dev.swirlit.indezy.service.OfferSearchService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The daily autopilot run (docs/features.md#daily-autopilot): every night, for the accounts that turned it on, the new
 * offers of the last day that fit the profile get their verdict and deal-breakers (as **Should I apply? (AI)** gives
 * them), {@value #MAX_OFFERS} at most, from the account's AI allowance and stopping when it is used up; the dashboard lists
 * them in the morning.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AutopilotService {

    /** Offers triaged a night at most, per account. */
    static final int MAX_OFFERS = 10;
    /** Follow-ups drafted a night at most, per account. */
    static final int MAX_DRAFTS = 5;
    /** Applications prepared a night at most, per account, for the offers found worth applying to. */
    static final int MAX_PACKS = 3;
    /** How long a draft is kept, and how long before a contact is drafted for again. */
    static final Duration DRAFT_KEPT = Duration.ofDays(7);
    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");
    private static final Duration DAY = Duration.ofDays(1);

    private final UserRepository users;
    private final FreelanceRepository freelances;
    private final OfferSearchService search;
    private final OfferTriageAiService triage;
    private final OfferVerdictRepository verdicts;
    private final JobOfferRepository offers;
    private final AiService ai;
    private final ContactInteractionService interactions;
    private final MessageAiService messages;
    private final AutopilotDraftRepository drafts;
    private final ContactRepository contacts;
    private final ApplicationPackAiService applications;
    private final AutopilotPackRepository packs;
    private final Clock clock;
    private dev.swirlit.indezy.service.ContactEmailService contactEmails;
    private SavedOfferSearchRepository savedSearches;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setOptionalDependencies(dev.swirlit.indezy.service.ContactEmailService emailService,
                                 SavedOfferSearchRepository savedSearchRepository) {
        this.contactEmails = emailService;
        this.savedSearches = savedSearchRepository;
    }

    /** An offer triaged, as the morning's list shows it. */
    public record Prepared(Long offerId, String title, String company, boolean goodFit, String verdict, List<String> dealBreakers,
                           LocalDateTime at) {

        public Prepared {
            dealBreakers = List.copyOf(dealBreakers);
        }
    }

    /** A follow-up drafted overnight: for whom, about which opportunity, its subject and text. */
    public record Drafted(Long id, Long contactId, String contact, String company, Long projectId, String subject, String body,
                          LocalDateTime at, boolean answer) {

        @Override
        public String toString() {
            return "Drafted[id=" + id + ", contactId=" + contactId + ", projectId=" + projectId + ", answer=" + answer + "]";
        }
    }

    /** An application prepared overnight: for which offer, the email, the screening answers and the rate to propose. */
    public record Pack(Long id, Long offerId, String title, String company, String subject, String message, List<String> screening,
                       Integer rate, LocalDateTime at) {

        public Pack {
            screening = List.copyOf(screening);
        }

        @Override
        public String toString() {
            return "Pack[id=" + id + ", offerId=" + offerId + ", rate=" + rate + "]";
        }
    }

    /**
     * Whether the run is on, the offers triaged in the last day (worth applying to first), the follow-ups drafted and the
     * applications prepared this week.
     */
    public record Queue(boolean on, List<Prepared> offers, List<Drafted> drafts, List<Pack> packs) {

        public Queue {
            offers = List.copyOf(offers);
            drafts = List.copyOf(drafts);
            packs = List.copyOf(packs);
        }
    }

    @Scheduled(cron = "0 10 4 * * *", zone = "Europe/Paris")
    public void runNightly() {
        LocalDate today = LocalDate.now(clock.withZone(PARIS));
        List<User> autopilotUsers = users.findByAutopilotTrue();
        if (autopilotUsers.isEmpty()) {
            return;
        }
        List<String> emails = autopilotUsers.stream()
            .map(User::getEmail)
            .filter(java.util.Objects::nonNull)
            .distinct()
            .toList();
        java.util.Map<String, Freelance> freelancesByEmail = new java.util.HashMap<>();
        if (!emails.isEmpty()) {
            for (Freelance f : freelances.findByEmailIn(emails)) {
                if (f.getEmail() != null) {
                    freelancesByEmail.putIfAbsent(f.getEmail(), f);
                }
            }
        }
        for (User user : autopilotUsers) {
            try {
                // Claim per-account in a short transaction so no JDBC connection is held across LLM HTTP calls.
                if (user.getId() != null && users.claimAutopilotRun(user.getId(), today) == 0) {
                    continue;
                }
                Freelance workspace = user.getEmail() == null ? null : freelancesByEmail.get(user.getEmail());
                int triaged = run(user, workspace);
                int drafted = draft(user, workspace);
                if (triaged + drafted > 0) {
                    log.info("Autopilot triaged {} offer(s) and drafted {} follow-up(s) for account {}", triaged, drafted, user.getId());
                }
            } catch (RuntimeException e) {
                log.warn("Autopilot run failed for account {}: {}", user.getId(), e.getMessage());
            }
        }
    }

    /** Triages the account's new offers that fit and have no verdict yet; how many were. */
    int run(User user) {
        if (!user.isActive() || !Boolean.TRUE.equals(user.getAutopilot())) {
            return 0;
        }
        return run(user, freelances.findByEmail(user.getEmail()).orElse(null));
    }

    int run(User user, Freelance workspace) {
        if (!user.isActive() || !Boolean.TRUE.equals(user.getAutopilot())) {
            return 0;
        }
        if (workspace == null || !ai.status(user.getId()).available()) {
            return 0;
        }
        Long freelanceId = workspace.getId();
        OfferSearchRequest request = new OfferSearchRequest();
        request.setMatchesProfile(true);
        request.setUnseenOnly(true);
        request.setHideSuspicious(true);
        request.setSort(OfferSearchRequest.Sort.MATCH);
        Instant now = clock.instant();
        List<OfferDto> found = new ArrayList<>(search.foundBetween(freelanceId, request, now.minus(DAY), now, MAX_OFFERS * 3).content());
        if (hasForfaitSavedSearch(freelanceId)) {
            OfferSearchRequest forfaitRequest = new OfferSearchRequest();
            forfaitRequest.setMatchesProfile(true);
            forfaitRequest.setUnseenOnly(true);
            forfaitRequest.setHideSuspicious(true);
            forfaitRequest.setPricingKind(OfferPricingKind.FORFAIT);
            forfaitRequest.setSort(OfferSearchRequest.Sort.MATCH);
            java.util.Set<Long> seenIds = found.stream().map(OfferDto::id).collect(Collectors.toSet());
            for (OfferDto offer : search.foundBetween(freelanceId, forfaitRequest, now.minus(DAY), now, MAX_OFFERS).content()) {
                if (seenIds.add(offer.id())) {
                    found.add(offer);
                }
            }
        }
        DocumentLanguage language = "fr".equalsIgnoreCase(user.getLanguagePreference()) ? DocumentLanguage.FR : DocumentLanguage.EN;
        int triaged = 0;
        List<Long> worth = new ArrayList<>();
        java.util.Set<Long> existingVerdictOfferIds = found.isEmpty() ? java.util.Set.of() :
            verdicts.findByFreelanceIdAndOfferIdIn(freelanceId, found.stream().map(OfferDto::id).toList()).stream()
                .map(OfferVerdict::getOfferId).collect(Collectors.toSet());
        for (OfferDto offer : found) {
            if (triaged >= MAX_OFFERS) {
                break;
            }
            if (existingVerdictOfferIds.contains(offer.id())) {
                continue;
            }
            try {
                if (triage.triage(user.getId(), freelanceId, offer.id(), language).goodFit()) {
                    worth.add(offer.id());
                }
                triaged++;
            } catch (InvalidStateException e) {
                // The allowance is used up: the rest waits for the member, or for next month.
                return triaged;
            }
        }
        prepare(user, freelanceId, worth, language);
        return triaged;
    }

    /** Prepares the application, by email to the ESN, of the first {@value #MAX_PACKS} offers found worth applying to. */
    private void prepare(User user, Long freelanceId, List<Long> worth, DocumentLanguage language) {
        if (worth.isEmpty()) {
            return;
        }
        java.util.Set<Long> existingPackOfferIds = packs.findOfferIdsByFreelanceIdAndOfferIdIn(freelanceId, worth);
        int prepared = 0;
        for (Long offerId : worth) {
            if (prepared >= MAX_PACKS) {
                return;
            }
            if (existingPackOfferIds.contains(offerId)) {
                continue;
            }
            ApplicationPackAiService.Draft written;
            try {
                written = applications.pack(user.getId(), freelanceId, offerId, ApplicationPackAiService.Channel.ESN_EMAIL, language);
            } catch (InvalidStateException e) {
                return;
            }
            AutopilotPack pack = new AutopilotPack();
            pack.setFreelanceId(freelanceId);
            pack.setOfferId(offerId);
            pack.setSubject(cut(written.subject(), AutopilotPack.SUBJECT_MAX));
            pack.setMessage(cut(written.message(), AutopilotPack.TEXT_MAX));
            pack.setScreening(cut(written.screening().stream().map(answer -> answer.question() + " — " + answer.answer())
                .collect(Collectors.joining("\n")), AutopilotPack.TEXT_MAX));
            pack.setRate(written.rate() > 0 ? written.rate() : null);
            packs.save(pack);
            prepared++;
        }
    }

    /** Every night, the drafts and applications older than a week go. */
    @Scheduled(cron = "0 40 5 * * *", zone = "Europe/Paris")
    public void dropOld() {
        LocalDateTime before = LocalDateTime.now(clock.withZone(ZoneId.systemDefault())).minus(DRAFT_KEPT);
        drafts.deleteOlderThan(before);
        packs.deleteOlderThan(before);
    }

    private boolean hasForfaitSavedSearch(Long freelanceId) {
        SavedOfferSearchRepository repo = this.savedSearches;
        if (repo == null) {
            return false;
        }
        return repo.findByFreelanceIdOrderByNameAsc(freelanceId).stream()
            .anyMatch(saved -> saved.getFilters() != null && saved.getFilters().contains("FORFAIT"));
    }

    /** Returns the latest autopilot-prepared application pack for a given feed offer, if one exists. */
    @Transactional(readOnly = true)
    public Optional<Pack> packForOffer(Long freelanceId, Long offerId) {
        return packs.findFirstByFreelanceIdAndOfferIdOrderByCreatedAtDesc(freelanceId, offerId)
            .flatMap(pack -> offers.findById(pack.getOfferId()).map(offer -> new Pack(
                pack.getId(), pack.getOfferId(), offer.getTitle(), offer.getCompany(),
                pack.getSubject(), pack.getMessage(), breakers(pack.getScreening()), pack.getRate(), pack.getCreatedAt())));
    }

    /** Sets an application aside: the member sent it their own way, or does not want it. */
    @Transactional
    public void dismissPack(Long freelanceId, Long packId) {
        packs.delete(packs.findByIdAndFreelanceId(packId, freelanceId).orElseThrow(() -> new ResourceNotFoundException("Application not found")));
    }

    /**
     * Drafts a follow-up for the account's contacts waiting for an answer about an opportunity, the longest waiting
     * first, {@value #MAX_DRAFTS} at most, none for a contact drafted for this week; how many were.
     */
    int draft(User user) {
        if (!user.isActive() || !Boolean.TRUE.equals(user.getAutopilot())) {
            return 0;
        }
        return draft(user, freelances.findByEmail(user.getEmail()).orElse(null));
    }

    int draft(User user, Freelance workspace) {
        if (!user.isActive() || !Boolean.TRUE.equals(user.getAutopilot())) {
            return 0;
        }
        if (workspace == null || !ai.status(user.getId()).available()) {
            return 0;
        }
        Long freelanceId = workspace.getId();
        LocalDate today = LocalDate.now(clock.withZone(PARIS));
        LocalDateTime draftCutoff = LocalDateTime.now(clock.withZone(ZoneId.systemDefault())).minus(DRAFT_KEPT);
        DocumentLanguage language = "fr".equalsIgnoreCase(user.getLanguagePreference()) ? DocumentLanguage.FR : DocumentLanguage.EN;
        java.util.Set<Long> recentlyDrafted = drafts.findByFreelanceIdAndCreatedAtAfterOrderByCreatedAtDesc(freelanceId, draftCutoff).stream()
            .map(AutopilotDraft::getContactId).filter(java.util.Objects::nonNull)
            .collect(java.util.stream.Collectors.toCollection(java.util.HashSet::new));
        int drafted = 0;
        for (DashboardStatsDto.FollowUpDue due : interactions.followUpsDue(freelanceId, user.getFollowUpDays(), today)) {
            if (drafted >= MAX_DRAFTS) {
                break;
            }
            if (recentlyDrafted.contains(due.getContactId())) {
                continue;
            }
            MessageAiService.Draft written;
            try {
                written = due.getProjectId() != null ?
                    messages.draft(user.getId(), due.getProjectId(), MessageAiService.Kind.FOLLOW_UP, language, null) :
                    messages.draftContactFollowUp(user.getId(), due.getContactId(), language);
            } catch (InvalidStateException e) {
                break;
            }
            AutopilotDraft draft = new AutopilotDraft();
            draft.setFreelanceId(freelanceId);
            draft.setContactId(due.getContactId());
            draft.setProjectId(due.getProjectId());
            draft.setSubject(cut(written.subject(), AutopilotDraft.SUBJECT_MAX));
            draft.setBody(cut(written.body(), AutopilotDraft.BODY_MAX));
            drafts.save(draft);
            recentlyDrafted.add(due.getContactId());
            drafted++;
        }
        return drafted;
    }

    /** Sets a draft aside: the member sent it their own way, or does not want it. */
    @Transactional
    public void dismiss(Long freelanceId, Long draftId) {
        drafts.delete(drafts.findByIdAndFreelanceId(draftId, freelanceId)
            .orElseThrow(() -> new ResourceNotFoundException("Draft not found")));
    }

    /** Options for sending an autopilot draft with optional edited subject/body and delivery flags. */
    public record SendDraftOptions(String subject, String body, boolean track, boolean copy, boolean dossier,
                                   DocumentLanguage language) {
    }

    /** Sends an autopilot draft (with optional edited subject/body) through Indezy and records it as SENT. */
    public dev.swirlit.indezy.dto.ContactInteractionDto sendDraft(Long userId, Long freelanceId, Long draftId,
                                                                  SendDraftOptions options) {
        dev.swirlit.indezy.service.ContactEmailService emailService = this.contactEmails;
        if (emailService == null) {
            throw new InvalidStateException("Email service is unavailable");
        }
        AutopilotDraft draft = drafts.findByIdAndFreelanceId(draftId, freelanceId)
            .orElseThrow(() -> new ResourceNotFoundException("Draft not found"));
        if (draft.getSentAt() != null) {
            throw new InvalidStateException("This draft has already been sent");
        }
        String finalSubject = options.subject() != null && !options.subject().isBlank() ?
            cut(options.subject(), AutopilotDraft.SUBJECT_MAX) : draft.getSubject();
        String finalBody = options.body() != null && !options.body().isBlank() ?
            cut(options.body(), AutopilotDraft.BODY_MAX) : draft.getBody();
        if (drafts.claimDraftSend(draftId, freelanceId, finalSubject, finalBody, clock.instant()) == 0) {
            throw new InvalidStateException("This draft has already been sent");
        }
        boolean dispatched = false;
        try {
            dev.swirlit.indezy.dto.ContactInteractionDto sent = emailService.send(userId, freelanceId, draft.getContactId(),
                new dev.swirlit.indezy.service.ContactEmailService.Message(draft.getProjectId(), finalSubject, finalBody,
                    options.track(), options.copy(), options.language(), options.dossier(), null, null, null, null, null, false));
            dispatched = true;
            return sent;
        } finally {
            if (!dispatched) {
                drafts.releaseDraftSend(draftId, freelanceId);
            }
        }
    }

    private static String cut(String text, int max) {
        String stripped = text == null ? "" : text.strip();
        return stripped.length() > max ? stripped.substring(0, max) : stripped;
    }

    /**
     * Whether a later exchange made the draft pointless: for a follow-up, any (the contact answered, or was followed up
     * another way); for an answer, one the freelancer sent (they answered already).
     */
    static boolean overtaken(AutopilotDraft draft, List<ContactInteraction> later) {
        return draft.getCreatedAt() != null && later.stream().anyMatch(interaction -> interaction.getCreatedAt() != null &&
            interaction.getCreatedAt().isAfter(draft.getCreatedAt()) &&
            (!Boolean.TRUE.equals(draft.getAnswer()) || interaction.getDirection() == InteractionDirection.OUTGOING));
    }

    /** The offers triaged for the workspace in the last day, those worth applying to first, then the newest. */
    @Transactional(readOnly = true)
    public Queue queue(Long userId, Long freelanceId) {
        boolean on = users.findById(userId).map(User::getAutopilot).orElse(false);
        LocalDateTime since = LocalDateTime.now(clock.withZone(ZoneId.systemDefault())).minus(DAY);
        List<OfferVerdict> recent = verdicts.findByFreelanceIdAndCreatedAtAfterOrderByCreatedAtDesc(freelanceId, since);
        Map<Long, JobOffer> byId = offers.findAllById(recent.stream().map(OfferVerdict::getOfferId).toList()).stream()
            .collect(Collectors.toMap(JobOffer::getId, Function.identity()));
        List<Prepared> prepared = recent.stream().filter(verdict -> byId.containsKey(verdict.getOfferId()))
            .map(verdict -> new Prepared(verdict.getOfferId(), byId.get(verdict.getOfferId()).getTitle(),
                byId.get(verdict.getOfferId()).getCompany(), verdict.isGoodFit(), verdict.getVerdict(), breakers(verdict.getDealBreakers()),
                verdict.getCreatedAt()))
            .sorted((one, other) -> Boolean.compare(other.goodFit(), one.goodFit()))
            .toList();
        List<AutopilotDraft> written = drafts.findByFreelanceIdAndCreatedAtAfterOrderByCreatedAtDesc(freelanceId,
            LocalDateTime.now(clock.withZone(ZoneId.systemDefault())).minus(DRAFT_KEPT)).stream()
            .filter(draft -> draft.getSentAt() == null).toList();
        List<Long> draftContactIds = written.stream().map(AutopilotDraft::getContactId).filter(java.util.Objects::nonNull).distinct().toList();
        Map<Long, Contact> people = draftContactIds.isEmpty() ? Map.of() :
            contacts.findWithClientByIdInAndFreelanceId(draftContactIds, freelanceId).stream()
                .collect(Collectors.toMap(Contact::getId, Function.identity()));
        Map<Long, List<ContactInteraction>> later = written.isEmpty() ? Map.of() : interactions.recordedSince(people.keySet(),
            written.stream().map(AutopilotDraft::getCreatedAt).filter(java.util.Objects::nonNull).min(Comparator.naturalOrder())
                .orElse(LocalDateTime.MIN));
        List<Drafted> drafted = written.stream().filter(draft -> people.containsKey(draft.getContactId()))
            .filter(draft -> !overtaken(draft, later.getOrDefault(draft.getContactId(), List.of())))
            .map(draft -> {
                Contact contact = people.get(draft.getContactId());
                return new Drafted(draft.getId(), contact.getId(), contact.getFullName(),
                    contact.getClient() == null ? null : contact.getClient().getCompanyName(), draft.getProjectId(), draft.getSubject(),
                    draft.getBody(), draft.getCreatedAt(), Boolean.TRUE.equals(draft.getAnswer()));
            }).toList();
        List<AutopilotPack> applied = packs.findByFreelanceIdAndCreatedAtAfterOrderByCreatedAtDesc(freelanceId,
            LocalDateTime.now(clock.withZone(ZoneId.systemDefault())).minus(DRAFT_KEPT));
        Map<Long, JobOffer> packOffers = offers.findAllById(applied.stream().map(AutopilotPack::getOfferId).toList()).stream()
            .collect(Collectors.toMap(JobOffer::getId, Function.identity()));
        List<Pack> ready = applied.stream().filter(pack -> packOffers.containsKey(pack.getOfferId()))
            .map(pack -> new Pack(pack.getId(), pack.getOfferId(), packOffers.get(pack.getOfferId()).getTitle(),
                packOffers.get(pack.getOfferId()).getCompany(), pack.getSubject(), pack.getMessage(), breakers(pack.getScreening()),
                pack.getRate(), pack.getCreatedAt()))
            .toList();
        return new Queue(on, prepared, drafted, ready);
    }

    private static List<String> breakers(String stored) {
        return stored == null || stored.isBlank() ? List.of() : Arrays.stream(stored.split("\n")).filter(line -> !line.isBlank()).toList();
    }
}
