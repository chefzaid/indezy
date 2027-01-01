package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.BookingDtos;
import dev.swirlit.indezy.exception.FieldRejectedException;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.exception.TooManyRequestsException;
import dev.swirlit.indezy.mail.BookingEmailComposer;
import dev.swirlit.indezy.mail.Email;
import dev.swirlit.indezy.mail.MailException;
import dev.swirlit.indezy.mail.ResendMailer;
import dev.swirlit.indezy.model.Booking;
import dev.swirlit.indezy.model.BookingPage;
import dev.swirlit.indezy.model.BookingWindow;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.StepStatus;
import dev.swirlit.indezy.model.enums.WebhookEvent;
import dev.swirlit.indezy.repository.BookingPageRepository;
import dev.swirlit.indezy.repository.BookingRepository;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.InterviewStepRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.util.Tokens;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The workspace's booking link (see docs/features.md#booking-link): its settings, the free starts it shows a recruiter,
 * the calls booked through it, and a limit on bookings so the link cannot fill the calendar: five an hour from one
 * address, twenty a day for the workspace.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class BookingService {

    static final int PER_ADDRESS_PER_HOUR = 5;
    static final int PER_DAY = 20;
    /** How long an interview step keeps the calendar busy: it has no end of its own. */
    static final Duration STEP_LENGTH = Duration.ofHours(1);
    private static final String SLUG_LETTERS = "abcdefghijkmnpqrstuvwxyz23456789";
    private static final int SLUG_LENGTH = 16;
    private static final Set<StepStatus> NOT_BUSY = Set.of(StepStatus.CANCELED, StepStatus.FAILED);

    private final BookingPageRepository pages;
    private final BookingRepository bookings;
    private final InterviewStepRepository steps;
    private final FreelanceRepository freelances;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();
    private WebhookPublisher webhooks = WebhookPublisher.NONE;
    private UserRepository users;
    private ClientRepository clients;
    private ContactRepository contacts;
    private ContactInteractionRepository interactions;
    private ProjectRepository projectRepository;
    private ProjectService projectService;
    private ResendMailer mailer;
    private BookingEmailComposer emailComposer;
    private dev.swirlit.indezy.repository.UnavailabilityPeriodRepository unavailability;
    private Transactions tx = Transactions.inline();
    private final RecentAttempts byAddress = new RecentAttempts(PER_ADDRESS_PER_HOUR, Duration.ofHours(1), 1_000);

    @Autowired(required = false)
    void setTransactions(Transactions transactions) {
        if (transactions != null) {
            this.tx = transactions;
        }
    }

    /** Tells the workspace's webhooks of the calls booked; none until Spring sets it (unit tests build the service by hand). */
    @Autowired
    void setWebhooks(WebhookPublisher webhooks) {
        this.webhooks = webhooks;
    }

    @Autowired(required = false)
    void setUsers(UserRepository users) {
        this.users = users;
    }

    @Autowired(required = false)
    void setCrmDependencies(ClientRepository clientRepo, ContactRepository contactRepo, ProjectService projects) {
        this.clients = clientRepo;
        this.contacts = contactRepo;
        this.projectService = projects;
    }

    @Autowired(required = false)
    void setConversionDependencies(ContactInteractionRepository interactionRepo, ProjectRepository projectRepo) {
        this.interactions = interactionRepo;
        this.projectRepository = projectRepo;
    }

    @Autowired(required = false)
    void setMailDependencies(ResendMailer mailSender, BookingEmailComposer composer) {
        this.mailer = mailSender;
        this.emailComposer = composer;
    }

    @Autowired(required = false)
    void setUnavailability(dev.swirlit.indezy.repository.UnavailabilityPeriodRepository repo) {
        this.unavailability = repo;
    }

    @Transactional(readOnly = true)
    public BookingDtos.Page page(Long freelanceId) {
        return pages.findByFreelanceId(freelanceId).map(BookingService::toDto)
            .orElseGet(() -> new BookingDtos.Page(null, new BookingDtos.Settings(false, "", 30, 15, 24, 21, List.of())));
    }

    @dev.swirlit.indezy.config.RetriedOnRace
    @Transactional
    public BookingDtos.Page save(Long freelanceId, BookingDtos.Settings settings) {
        Map<DayOfWeek, List<BookingDtos.Window>> byDay = new EnumMap<>(DayOfWeek.class);
        for (BookingDtos.Window window : settings.windows()) {
            if (!window.start().isBefore(window.end())) {
                throw new FieldRejectedException("windows", "A day's hours end after they start");
            }
            byDay.computeIfAbsent(window.dayOfWeek(), ignored -> new ArrayList<>()).add(window);
        }
        for (List<BookingDtos.Window> dayWindows : byDay.values()) {
            dayWindows.sort(Comparator.comparing(BookingDtos.Window::start));
            for (int i = 1; i < dayWindows.size(); i++) {
                if (dayWindows.get(i - 1).end().isAfter(dayWindows.get(i).start())) {
                    throw new FieldRejectedException("windows", "Ranges on the same day cannot overlap");
                }
            }
        }
        BookingPage page = pages.findByFreelanceId(freelanceId).orElseGet(() -> {
            BookingPage created = new BookingPage();
            created.setFreelanceId(freelanceId);
            created.setSlug(newSlug());
            return created;
        });
        if (page.getId() != null) {
            OptimisticLocks.check(BookingPage.class, page.getId(), settings.version(), page.getVersion());
        }
        page.setEnabled(settings.enabled());
        page.setTitle(settings.title().strip());
        page.setDurationMinutes(settings.durationMinutes());
        page.setBufferMinutes(settings.bufferMinutes());
        page.setMinNoticeHours(settings.minNoticeHours());
        page.setMaxDaysAhead(settings.maxDaysAhead());
        page.setLocation(blankToNull(settings.location()));
        page.setWindows(settings.windows().stream().map(window -> new BookingWindow(window.dayOfWeek(), window.start(), window.end()))
            .sorted(Comparator.comparing(BookingWindow::getDayOfWeek).thenComparing(BookingWindow::getStart)).toList());
        return toDto(pages.saveAndFlush(page));
    }

    /** A new address for the link; the old one stops working. */
    @Transactional
    public BookingDtos.Page renewLink(Long freelanceId) {
        return renewLink(freelanceId, null);
    }

    /** A new address for the link, enforcing an optional optimistic-lock version. */
    @Transactional
    public BookingDtos.Page renewLink(Long freelanceId, Long version) {
        BookingPage page = pages.findByFreelanceId(freelanceId).orElseThrow(() -> new ResourceNotFoundException("Booking link not found"));
        OptimisticLocks.check(BookingPage.class, page.getId(), version, page.getVersion());
        page.setSlug(newSlug());
        return toDto(pages.saveAndFlush(page));
    }

    /** The calls of the last 30 days and to come, the soonest first. */
    @Transactional(readOnly = true)
    public List<BookingDtos.Booking> list(Long freelanceId) {
        return bookings.findByFreelanceIdAndEndsAtAfterOrderByStartsAtAsc(freelanceId, clock.instant().minus(Duration.ofDays(30))).stream()
            .map(BookingService::toDto).toList();
    }

    @Transactional
    public BookingDtos.Booking cancel(Long freelanceId, Long id) {
        return cancel(freelanceId, id, null);
    }

    /** Cancels a booked call with optional optimistic-lock version check. */
    @Transactional
    public BookingDtos.Booking cancel(Long freelanceId, Long id, Long version) {
        Booking booking = bookings.findByIdAndFreelanceId(id, freelanceId).orElseThrow(() -> new ResourceNotFoundException("Booking not found"));
        OptimisticLocks.check(Booking.class, id, version, booking.getVersion());
        if (booking.getCancelledAt() == null) {
            booking.setCancelledAt(clock.instant());
            bookings.saveAndFlush(booking);
            cancelLinkedStep(booking);
            webhooks.publish(freelanceId, WebhookEvent.CALL_CANCELLED, WebhookPayloads.booking(booking));
            String freelancerName = freelancer(freelanceId);
            DocumentLanguage lang = ownerLanguage(freelanceId);
            sendAfterCommit(emailComposer == null ? null :
                emailComposer.composeCancellation(booking, booking.getEmail(), freelancerName, false, lang));
        }
        return toDto(booking);
    }

    /** Downloads a single booked call's .ics calendar invite for the workspace owner. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public String ics(Long freelanceId, Long id) {
        record BookingIcsData(Booking booking, String location) {
        }
        BookingIcsData data = tx.read(() -> {
            Booking booking = bookings.findByIdAndFreelanceId(id, freelanceId)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found"));
            String location = pages.findByFreelanceId(freelanceId).map(BookingPage::getLocation).orElse(null);
            return new BookingIcsData(booking, location);
        });
        return CalendarIcsService.bookingIcs(data.booking(), null, data.location(), clock.instant());
    }

    /** Downloads a single booked call's .ics calendar invite by its private recruiter token. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public String icsByCancelToken(String token) {
        record PublicBookingIcsData(Booking booking, String freelancerName, String location) {
        }
        PublicBookingIcsData data = tx.read(() -> {
            Booking booking = byCancelToken(token);
            String location = pages.findByFreelanceId(booking.getFreelanceId()).map(BookingPage::getLocation).orElse(null);
            return new PublicBookingIcsData(booking, freelancer(booking.getFreelanceId()), location);
        });
        return CalendarIcsService.bookingIcs(data.booking(), data.freelancerName(), data.location(), clock.instant());
    }

    /** Cancels a booked call using the private token emailed to the recruiter and notifies the freelancer. */
    @Transactional
    public BookingDtos.Confirmation cancelByToken(String token) {
        Booking booking = byCancelToken(token);
        if (booking.getEndsAt().isBefore(clock.instant())) {
            throw new InvalidStateException("A past call cannot be cancelled");
        }
        if (booking.getCancelledAt() == null) {
            booking.setCancelledAt(clock.instant());
            bookings.saveAndFlush(booking);
            cancelLinkedStep(booking);
            webhooks.publish(booking.getFreelanceId(), WebhookEvent.CALL_CANCELLED, WebhookPayloads.booking(booking));
            pushBooking(booking.getFreelanceId(), booking, true);
            String ownerEmail = ownerEmail(booking.getFreelanceId());
            if (ownerEmail != null) {
                DocumentLanguage lang = ownerLanguage(booking.getFreelanceId());
                sendAfterCommit(emailComposer == null ? null :
                    emailComposer.composeCancellation(booking, ownerEmail, booking.getName(), true, lang));
            }
        }
        return new BookingDtos.Confirmation(booking.getStartsAt(), booking.getEndsAt(),
            freelancer(booking.getFreelanceId()), token.strip());
    }

    private void cancelLinkedStep(Booking booking) {
        BookingCrmConversionHelper.cancelLinkedStep(steps, booking);
    }

    /** Converts a booked call into a CRM client + contact (reusing matches) and optionally creates a pipeline opportunity. */
    @Transactional
    public BookingDtos.ConvertResult convertToCrm(Long freelanceId, Long bookingId, BookingDtos.ConvertRequest request) {
        BookingCrmConversionHelper.Dependencies deps = new BookingCrmConversionHelper.Dependencies(
            bookings, freelances, steps, clients, contacts, projectService, projectRepository, interactions);
        return BookingCrmConversionHelper.convertToCrm(deps, freelanceId, bookingId, request, ownerLanguage(freelanceId));
    }

    @Transactional(readOnly = true)
    public List<BookingDtos.Booking> export(Long freelanceId) {
        return bookings.findByFreelanceIdOrderByStartsAtAsc(freelanceId).stream().map(BookingService::toDto).toList();
    }

    @Transactional(readOnly = true)
    public BookingDtos.PublicPage publicPage(String slug) {
        BookingPage page = open(pages.findBySlug(slug));
        return new BookingDtos.PublicPage(freelancer(page.getFreelanceId()), page.getTitle(), page.getDurationMinutes(),
            BookingSlots.PARIS.getId(), free(page), page.getLocation());
    }

    /** Books a free start, checked again under a lock on the page so two recruiters never get the same call. */
    @Transactional
    public BookingDtos.Confirmation book(String slug, BookingDtos.Request request, String address) {
        BookingPage page = open(pages.lockBySlug(slug));
        limit(page.getFreelanceId(), address);
        boolean free = free(page).stream().flatMap(day -> day.starts().stream()).anyMatch(request.start()::equals);
        if (!free) {
            throw new InvalidStateException("This time is no longer free: choose another one");
        }
        Booking booking = new Booking();
        booking.setFreelanceId(page.getFreelanceId());
        booking.setStartsAt(request.start());
        booking.setEndsAt(request.start().plus(Duration.ofMinutes(page.getDurationMinutes())));
        booking.setName(request.name().strip());
        booking.setEmail(request.email().strip());
        booking.setCompany(blankToNull(request.company()));
        booking.setPhone(blankToNull(request.phone()));
        booking.setMessage(blankToNull(request.message()));
        String rawCancelToken = Tokens.random();
        booking.setCancelToken(Tokens.sha256Hex(rawCancelToken));
        Booking saved = bookings.save(booking);
        String freelancerName = freelancer(page.getFreelanceId());
        log.info("Booking {} made through the link of workspace {}", saved.getId(), page.getFreelanceId());
        webhooks.publish(page.getFreelanceId(), WebhookEvent.CALL_BOOKED, WebhookPayloads.booking(saved));
        pushBooking(page.getFreelanceId(), saved, false);
        String ics = CalendarIcsService.bookingIcs(saved, freelancerName, page.getLocation(), clock.instant());
        DocumentLanguage lang = ownerLanguage(page.getFreelanceId());
        sendAfterCommit(emailComposer == null ? null :
            emailComposer.composeRecruiterConfirmation(saved, freelancerName, ownerEmail(page.getFreelanceId()),
                rawCancelToken, ics, lang, page.getLocation()));
        return new BookingDtos.Confirmation(saved.getStartsAt(), saved.getEndsAt(), freelancerName, rawCancelToken, page.getLocation());
    }

    private List<BookingDtos.Day> free(BookingPage page) {
        Instant now = clock.instant();
        LocalDateTime from = LocalDateTime.ofInstant(now.minus(STEP_LENGTH), BookingSlots.PARIS);
        LocalDateTime to = LocalDateTime.ofInstant(now.plus(Duration.ofDays(page.getMaxDaysAhead() + 2L)), BookingSlots.PARIS);
        List<BookingSlots.Busy> busy = new ArrayList<>(Stream.concat(
            bookings.findByFreelanceIdAndEndsAtAfterOrderByStartsAtAsc(page.getFreelanceId(), now).stream()
                .filter(booking -> booking.getCancelledAt() == null)
                .map(booking -> new BookingSlots.Busy(booking.getStartsAt(), booking.getEndsAt())),
            steps.findByFreelanceIdAndDateBetween(page.getFreelanceId(), from, to).stream()
                .filter(step -> step.getDate() != null && !NOT_BUSY.contains(step.getStatus()))
                .map(step -> {
                    Instant start = step.getDate().atZone(BookingSlots.PARIS).toInstant();
                    return new BookingSlots.Busy(start, start.plus(STEP_LENGTH));
                }))
            .toList());
        var unavailRepo = this.unavailability;
        if (unavailRepo != null) {
            unavailRepo.findByFreelanceIdAndEndDateGreaterThanEqualAndStartDateLessThanEqualOrderByStartDateAsc(
                    page.getFreelanceId(), from.toLocalDate(), to.toLocalDate()).stream()
                .filter(dev.swirlit.indezy.model.UnavailabilityPeriod::isBlockBooking)
                .forEach(p -> busy.add(new BookingSlots.Busy(
                    p.getStartDate().atStartOfDay(BookingSlots.PARIS).toInstant(),
                    p.getEndDate().plusDays(1).atStartOfDay(BookingSlots.PARIS).toInstant())));
        }
        return BookingSlots.free(page, now, busy);
    }

    /** Five bookings an hour from one address, twenty a day for the workspace. */
    private void limit(Long freelanceId, String address) {
        Instant now = clock.instant();
        LocalDateTime dayAgo = LocalDateTime.ofInstant(now.minus(Duration.ofDays(1)), java.time.ZoneId.systemDefault());
        if (bookings.countByFreelanceIdAndCreatedAtAfter(freelanceId, dayAgo) >= PER_DAY) {
            throw new TooManyRequestsException("This link takes no more bookings today", Duration.ofHours(1));
        }
        if (!byAddress.tryAcquire(address, now)) {
            throw new TooManyRequestsException("Too many bookings from here: try again later", Duration.ofHours(1));
        }
    }

    private BookingPage open(Optional<BookingPage> page) {
        return page.filter(BookingPage::isEnabled).filter(this::ownerActive)
            .orElseThrow(() -> new ResourceNotFoundException("Booking link not found"));
    }

    private boolean ownerActive(BookingPage page) {
        return ownerActive(page.getFreelanceId());
    }

    private boolean ownerActive(Long freelanceId) {
        UserRepository userRepo = this.users;
        if (userRepo == null) {
            return true;
        }
        return freelances.findById(freelanceId)
            .flatMap(freelance -> userRepo.findByEmail(freelance.getEmail()))
            .map(User::isActive)
            .orElse(false);
    }

    private String freelancer(Long freelanceId) {
        return freelances.findById(freelanceId).map(BookingService::name).orElse("");
    }

    private static String name(Freelance freelance) {
        return Stream.of(freelance.getFirstName(), freelance.getLastName()).filter(part -> part != null && !part.isBlank())
            .collect(Collectors.joining(" "));
    }

    private String newSlug() {
        StringBuilder slug = new StringBuilder(SLUG_LENGTH);
        for (int i = 0; i < SLUG_LENGTH; i++) {
            slug.append(SLUG_LETTERS.charAt(random.nextInt(SLUG_LETTERS.length())));
        }
        return slug.toString();
    }

    private static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }

    private static BookingDtos.Page toDto(BookingPage page) {
        return new BookingDtos.Page(page.getSlug(), new BookingDtos.Settings(page.isEnabled(), page.getTitle(), page.getDurationMinutes(),
            page.getBufferMinutes(), page.getMinNoticeHours(), page.getMaxDaysAhead(), page.getWindows().stream()
            .map(window -> new BookingDtos.Window(window.getDayOfWeek(), window.getStart(), window.getEnd())).toList(),
            page.getLocation(), page.getVersion()));
    }

    private dev.swirlit.indezy.push.PushService pushService;

    @Autowired(required = false)
    void setPushService(dev.swirlit.indezy.push.PushService push) {
        this.pushService = push;
    }

    private void pushBooking(Long freelanceId, Booking booking, boolean cancelled) {
        var push = this.pushService;
        var userRepo = this.users;
        if (push == null || userRepo == null) {
            return;
        }
        freelances.findById(freelanceId)
            .map(Freelance::getEmail)
            .flatMap(userRepo::findByEmail)
            .ifPresent(user -> {
                String who = booking.getCompany() != null ? booking.getName() + " (" + booking.getCompany() + ")" : booking.getName();
                java.util.Map<DocumentLanguage, String[]> texts = cancelled ?
                    java.util.Map.of(
                        DocumentLanguage.FR, new String[]{"Appel annulé", who + " a annulé l'appel réservé."},
                        DocumentLanguage.EN, new String[]{"Call cancelled", who + " cancelled the booked call."}) :
                    java.util.Map.of(
                        DocumentLanguage.FR, new String[]{"Nouvel appel réservé", who + " a réservé un appel."},
                        DocumentLanguage.EN, new String[]{"New call booked", who + " booked a call."});
                push.notify(dev.swirlit.indezy.push.PushEvent.BOOKINGS, List.of(user.getId()), texts, "/booking");
            });
    }

    private Booking byCancelToken(String token) {
        if (token == null || token.isBlank()) {
            throw new ResourceNotFoundException("Booking not found");
        }
        String cleaned = token.strip();
        return bookings.findByCancelToken(Tokens.sha256Hex(cleaned))
            .or(() -> bookings.findByCancelToken(cleaned))
            .filter(booking -> ownerActive(booking.getFreelanceId()))
            .orElseThrow(() -> new ResourceNotFoundException("Booking not found"));
    }

    private String ownerEmail(Long freelanceId) {
        return freelances.findById(freelanceId).map(Freelance::getEmail).orElse(null);
    }

    private DocumentLanguage ownerLanguage(Long freelanceId) {
        UserRepository userRepo = this.users;
        if (userRepo == null) {
            return DocumentLanguage.FR;
        }
        return freelances.findById(freelanceId)
            .flatMap(f -> userRepo.findByEmail(f.getEmail()))
            .filter(u -> "en".equalsIgnoreCase(u.getLanguagePreference()))
            .map(u -> DocumentLanguage.EN)
            .orElse(DocumentLanguage.FR);
    }

    /** Sends an email after the surrounding DB transaction commits so no DB lock is held across HTTP. */
    private void sendAfterCommit(Email email) {
        ResendMailer mailSender = this.mailer;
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

    private static BookingDtos.Booking toDto(Booking booking) {
        return new BookingDtos.Booking(booking.getId(), booking.getStartsAt(), booking.getEndsAt(), booking.getName(), booking.getEmail(),
            booking.getCompany(), booking.getMessage(), booking.getCancelledAt(), booking.getContactId(), booking.getProjectId(),
            booking.getPhone(), booking.getVersion());
    }
}
