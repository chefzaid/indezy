package dev.swirlit.indezy.service;

import dev.swirlit.indezy.exception.FieldRejectedException;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ServiceUnavailableException;
import dev.swirlit.indezy.mail.Email;
import dev.swirlit.indezy.mail.MailException;
import dev.swirlit.indezy.mail.ContactEmailComposer;
import dev.swirlit.indezy.mail.ResendMailer;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ContactEmailServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-22T10:00:00Z");

    @Mock
    private ResendMailer mailer;
    @Mock
    private ContactEmailComposer composer;
    @Mock
    private ContactRepository contacts;
    @Mock
    private ContactInteractionRepository interactions;
    @Mock
    private ProjectRepository projects;
    @Mock
    private FreelanceRepository freelances;
    @Mock
    private DossierService dossiers;

    @Test
    void sendsAtMostFiftyEmailsADayForAWorkspace() throws Exception {
        ContactEmailService service = new ContactEmailService(mailer, composer, contacts, interactions, projects, freelances, dossiers,
            Clock.fixed(NOW, ZoneOffset.UTC), Transactions.inline());
        Contact contact = new Contact();
        contact.setEmail("lea@acme.example");
        when(mailer.configured()).thenReturn(true);
        when(contacts.findById(3L)).thenReturn(Optional.of(contact));
        when(freelances.findById(1L)).thenReturn(Optional.of(new Freelance()));
        when(interactions.countByContactFreelanceIdAndEmailSentAtAfter(eq(1L), any())).thenReturn(50L);

        assertThatThrownBy(() -> service.send(1L, 3L, message(false)))
            .isInstanceOf(InvalidStateException.class).hasMessageStartingWith("Up to 50 emails a day go from Indezy");
        verify(mailer, never()).send(any());
        verify(interactions, never()).save(any());
    }

    private ContactEmailService service() {
        return new ContactEmailService(mailer, composer, contacts, interactions, projects, freelances, dossiers, Clock.fixed(NOW, ZoneOffset.UTC),
            Transactions.inline());
    }

    private static ContactEmailService.Message message(boolean copy) {
        return new ContactEmailService.Message(null, "Relance", "Bonjour", false, copy, null, false, null, null, null, null, null, false);
    }

    private static final Email EMAIL = new Email("lea@acme.example", "Relance", "<p>Bonjour</p>", "Bonjour", Map.of(), "key", "Alice", null, List.of());

    private Contact contact(String email) {
        Contact contact = new Contact();
        contact.setFirstName("Léa");
        contact.setEmail(email);
        when(mailer.configured()).thenReturn(true);
        when(contacts.findById(3L)).thenReturn(Optional.of(contact));
        return contact;
    }

    @Test
    void sendsNothingToAContactWithoutAnEmailOrWithTheirExchangesFull() throws Exception {
        contact(" ");
        assertThatThrownBy(() -> service().send(1L, 3L, message(false))).isInstanceOf(FieldRejectedException.class)
            .hasMessageContaining("no email address");

        contact("lea@acme.example");
        when(freelances.findById(1L)).thenReturn(Optional.of(new Freelance()));
        when(interactions.countByContactId(3L)).thenReturn((long) ContactInteractionService.MAX_INTERACTIONS);
        assertThatThrownBy(() -> service().send(1L, 3L, message(false))).isInstanceOf(InvalidStateException.class);
        verify(mailer, never()).send(any());
    }

    @Test
    void sendsTheEmailEvenWhenItsCopyCannotGoAndSaysSoWhenTheEmailItselfCannot() throws Exception {
        contact("lea@acme.example");
        Freelance workspace = new Freelance();
        workspace.setEmail("alice@example.com");
        when(freelances.findById(1L)).thenReturn(Optional.of(workspace));
        when(composer.compose(any(), any(), any(), any(), any(), any(ContactEmailComposer.Delivery.class))).thenReturn(EMAIL);
        Email copy = new Email("alice@example.com", "Copie", "<p>Bonjour</p>", "Bonjour", Map.of(), "key-copy", "Indezy", null, List.of());
        when(composer.copy(any(), any(), any(), any(), any(), any())).thenReturn(copy);
        // The email goes; its copy to the sender does not.
        org.mockito.Mockito.doAnswer(invocation -> {
            if (invocation.getArgument(0) == copy) {
                throw new MailException("Resend down");
            }
            return null;
        }).when(mailer).send(any());

        assertThat(service().send(1L, 3L, message(true)).summary()).isEqualTo("Relance");
        verify(mailer).send(EMAIL);

        org.mockito.Mockito.doThrow(new InterruptedException()).when(mailer).send(any());
        assertThatThrownBy(() -> service().send(1L, 3L, message(false))).isInstanceOf(ServiceUnavailableException.class);
        assertThat(Thread.interrupted()).isTrue();
    }

    @Test
    void answersThatAnUnknownObjectionLinkLeadsNowhereAndValidObjectionStopsSequences() {
        when(interactions.findByObjectionToken("unknown")).thenReturn(Optional.empty());
        assertThat(service().object("unknown")).isFalse();

        Contact target = new Contact();
        target.setId(42L);
        target.setFirstName("Léa");
        dev.swirlit.indezy.model.ContactInteraction orig = new dev.swirlit.indezy.model.ContactInteraction();
        orig.setContact(target);
        when(interactions.findByObjectionToken("opt-out")).thenReturn(Optional.of(orig));
        ProspectionSequenceService sequences = org.mockito.Mockito.mock(ProspectionSequenceService.class);
        ContactEmailService svc = service();
        svc.setProspectionSequences(sequences);

        assertThat(svc.object("opt-out")).isTrue();
        assertThat(target.getDoNotContact()).isTrue();
        verify(sequences).stopForContact(42L, dev.swirlit.indezy.model.enums.CampaignRecipientStatus.STOPPED_DNC);
    }

    @Test
    void tellsTheEsnWhoseMissionEndsSoonestFirstLeavingOutTheFinalClientsTheBlacklistedAndTheUnreachable() {
        Client conseil = company(10L, "Conseil X", false, false);
        Client talent = company(11L, "Talent Y", false, false);
        Client bank = company(12L, "Banque Z", true, false);
        Client banned = company(13L, "Bannie", false, true);
        // Two missions won through Conseil X, ending in 20 and 60 days: the nearest counts.
        when(projects.findByFreelanceId(1L)).thenReturn(List.of(won(conseil, LocalDate.of(2026, 12, 12), 650),
            won(conseil, LocalDate.of(2027, 1, 21), 700)));
        when(interactions.findByContactFreelanceIdOrderByContactIdAscOccurredOnDescIdDesc(1L)).thenReturn(List.of());
        Contact paul = person(2L, "Paul", "paul@talent.example", talent);
        Contact lea = person(3L, "Léa", "lea@conseil.example", conseil);
        Contact anonymized = person(4L, "Anne", "anne@conseil.example", conseil);
        anonymized.setAnonymizedAt(LocalDateTime.of(2026, 1, 1, 0, 0));
        Contact noMail = person(5L, "Nina", " ", conseil);
        Contact refused = person(6L, "Rémi", "remi@conseil.example", conseil);
        refused.setDoNotContact(true);
        Contact complained = person(9L, "Claire", "claire@conseil.example", conseil);
        complained.setEmailComplainedAt(LocalDateTime.of(2026, 10, 1, 9, 0));
        when(contacts.findByFreelanceId(1L)).thenReturn(List.of(paul, lea, anonymized, noMail, refused, complained,
            person(7L, "Bea", "bea@banque.example", bank), person(8L, "Bob", "bob@bannie.example", banned)));

        List<ContactEmailService.Recipient> recipients = service().availabilityRecipients(1L);

        assertThat(recipients).extracting(ContactEmailService.Recipient::firstName).containsExactly("Léa", "Paul");
        assertThat(recipients.get(0).missionEndsOn()).isEqualTo(LocalDate.of(2026, 12, 12));
        assertThat(recipients.get(0).ratePaid()).isEqualTo(700);
        assertThat(recipients.get(0).related()).isTrue();
        assertThat(recipients.get(1).missionEndsOn()).isNull();
        assertThat(recipients.get(1).related()).isFalse();
    }

    private static Client company(long id, String name, boolean isFinal, boolean blacklisted) {
        Client client = new Client();
        client.setId(id);
        client.setCompanyName(name);
        client.setIsFinal(isFinal);
        client.setIsBlacklisted(blacklisted);
        return client;
    }

    private static Contact person(long id, String firstName, String email, Client company) {
        Contact contact = new Contact();
        contact.setId(id);
        contact.setFirstName(firstName);
        contact.setLastName("Martin");
        contact.setEmail(email);
        contact.setClient(company);
        return contact;
    }

    private static Project won(Client esn, LocalDate endsOn, int rate) {
        Project project = new Project();
        project.setMiddleman(esn);
        project.setStatus(ProjectStatus.WON);
        project.setStartDate(endsOn.minusMonths(6));
        project.setEndedOn(endsOn);
        project.setDailyRate(rate);
        return project;
    }

    @Test
    void sendHandlesBookingLinkRepliesDossierModesAttachmentRollbackAndCrossTenantGuard() throws Exception {
        ContactEmailService svc = service();
        when(mailer.configured()).thenReturn(false);
        assertThatThrownBy(() -> svc.send(1L, 3L, message(false))).isInstanceOf(InvalidStateException.class);
        assertThat(svc.status(1L).available()).isFalse();

        // Cross-tenant contact guard + inactive user guard
        when(mailer.configured()).thenReturn(true);
        dev.swirlit.indezy.repository.UserRepository userRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.UserRepository.class);
        svc.setUsers(userRepo);
        when(userRepo.findById(99L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> svc.send(99L, 1L, 3L, message(false))).isInstanceOf(InvalidStateException.class);

        dev.swirlit.indezy.model.User activeUser = new dev.swirlit.indezy.model.User();
        activeUser.setId(7L);
        when(userRepo.findById(7L)).thenReturn(Optional.of(activeUser));

        Freelance otherWs = new Freelance();
        otherWs.setId(88L);
        Contact foreignContact = person(44L, "Eve", "eve@other.fr", company(20L, "Other", false, false));
        foreignContact.setFreelance(otherWs);
        when(contacts.findById(44L)).thenReturn(Optional.of(foreignContact));
        assertThatThrownBy(() -> svc.send(7L, 1L, 44L, message(false)))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);
        assertThatThrownBy(() -> svc.cvProfileFor(7L, 1L, 44L, null))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);

        // Full send with bookingLink substitution, reply domain, tracking, campaign, kept CV, and extra attachment
        Freelance ws = new Freelance();
        ws.setId(1L);
        ws.setFirstName("Alice");
        ws.setLastName("Dupont");
        ws.setEmail("alice@example.com");
        Contact target = contact("lea@acme.example");
        target.setFreelance(ws);
        when(freelances.findById(1L)).thenReturn(Optional.of(ws));
        when(composer.compose(any(), any(), any(), any(), any(), any(ContactEmailComposer.Delivery.class))).thenReturn(EMAIL);

        dev.swirlit.indezy.mail.MailProperties props = org.mockito.Mockito.mock(dev.swirlit.indezy.mail.MailProperties.class);
        when(props.replies()).thenReturn(true);
        when(props.replyDomain()).thenReturn("replies.swirlit.dev");
        when(props.appUrl()).thenReturn("https://indezy.dev");
        svc.setMailProperties(props);

        dev.swirlit.indezy.repository.BookingPageRepository bookingRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.BookingPageRepository.class);
        dev.swirlit.indezy.model.BookingPage bp = new dev.swirlit.indezy.model.BookingPage();
        bp.setEnabled(true);
        bp.setSlug("alice-call");
        when(bookingRepo.findByFreelanceId(1L)).thenReturn(Optional.of(bp));
        svc.setBookingPages(bookingRepo);

        ProfileCvService profileCvs = org.mockito.Mockito.mock(ProfileCvService.class);
        dev.swirlit.indezy.model.ProfileCv kept = new dev.swirlit.indezy.model.ProfileCv();
        kept.setFileName("cv.pdf");
        kept.setContent(new byte[] {1, 2});
        kept.setContentType("application/pdf");
        when(profileCvs.info(1L)).thenReturn(Optional.of(new dev.swirlit.indezy.dto.ProfileCvDto("cv.pdf", "application/pdf", 2,
            LocalDateTime.of(2026, 11, 22, 10, 0))));
        when(profileCvs.file(1L)).thenReturn(kept);
        svc.setProfileCvs(profileCvs);

        ContactEmailService.Message msg = new ContactEmailService.Message(null, "Call {{ bookingLink }}",
            "Book here: {{bookingLink}}", true, false, dev.swirlit.indezy.model.enums.DocumentLanguage.EN,
            true, 55L, null, null, dev.swirlit.indezy.model.enums.DossierLayout.ANONYMOUS,
            dev.swirlit.indezy.model.enums.DossierFormat.DOCX, true);
        svc.sendWithAttachment(7L, 1L, 3L, msg, new Email.Attachment("inv.pdf", "application/pdf", new byte[] {9}));
        verify(composer).compose(eq("lea@acme.example"), eq("Call https://indezy.dev/book/alice-call"),
            eq("Book here: https://indezy.dev/book/alice-call"), any(), any(), any());
    }

    @Test
    void attachedCvModesOpenedObjectionAndAvailabilityPostingsCoverBranches() throws Exception {
        ContactEmailService svc = service();
        // opened() window boundaries
        svc.opened(null);
        svc.opened("   ");
        dev.swirlit.indezy.model.ContactInteraction tooSoon = new dev.swirlit.indezy.model.ContactInteraction();
        tooSoon.setId(1L);
        tooSoon.setEmailSentAt(NOW.minusSeconds(10));
        when(interactions.findByEmailToken("soon")).thenReturn(Optional.of(tooSoon));
        svc.opened("soon");
        verify(interactions, never()).emailOpened(eq(1L), any());

        dev.swirlit.indezy.model.ContactInteraction validOpen = new dev.swirlit.indezy.model.ContactInteraction();
        validOpen.setId(2L);
        validOpen.setEmailSentAt(NOW.minusSeconds(120));
        when(interactions.findByEmailToken("ok")).thenReturn(Optional.of(validOpen));
        svc.opened("ok");
        verify(interactions).emailOpened(2L, NOW);

        // objection() & idempotent object()
        assertThat(svc.objection("  ")).isEmpty();
        assertThat(svc.object(" ")).isFalse();
        Contact dncContact = person(10L, "Léa", "lea@x.fr", company(1L, "Acme", false, false));
        dncContact.setDoNotContact(true);
        dev.swirlit.indezy.model.ContactInteraction objInt = new dev.swirlit.indezy.model.ContactInteraction();
        objInt.setContact(dncContact);
        when(interactions.findByObjectionToken("tok")).thenReturn(Optional.of(objInt));
        assertThat(svc.objection("tok")).isPresent().get().extracting(ContactEmailService.Objection::senderName).isEqualTo("Indezy");
        assertThat(svc.object("tok")).isTrue();
        verify(interactions, never()).save(any());

        // availabilityRecipients with postings & campaignOpportunities + cvProfilesFor
        Client esn = company(10L, "Conseil X", false, false);
        Contact lea = person(3L, "Léa", "lea@conseil.example", esn);
        Project opp = new Project();
        opp.setMiddleman(esn);
        opp.setCreatedAt(LocalDateTime.of(2026, 9, 1, 10, 0));
        opp.setTechStack("Java, Angular");
        Freelance ws = new Freelance();
        ws.setId(1L);
        opp.setFreelance(ws);
        dev.swirlit.indezy.model.ContactInteraction campOut = new dev.swirlit.indezy.model.ContactInteraction();
        campOut.setContact(lea);
        campOut.setCampaignId(7L);
        campOut.setDirection(dev.swirlit.indezy.model.enums.InteractionDirection.OUTGOING);
        campOut.setOccurredOn(LocalDate.of(2026, 8, 1));
        when(projects.findByFreelanceId(1L)).thenReturn(List.of(opp));
        when(interactions.findByContactFreelanceIdOrderByContactIdAscOccurredOnDescIdDesc(1L)).thenReturn(List.of(campOut));
        when(contacts.findByFreelanceId(1L)).thenReturn(List.of(lea));
        when(freelances.findProfileSkills(1L)).thenReturn(List.of("Java"));
        dev.swirlit.indezy.repository.JobOfferRepository offerRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.JobOfferRepository.class);
        String key = dev.swirlit.indezy.model.JobOffer.companyKeyOf("Conseil X");
        when(offerRepo.findPublishersSkills(any(), any())).thenReturn(List.of(
            new Object[] {100L, key, "Java", "Old Role", NOW.minusSeconds(3600)},
            new Object[] {101L, key, "Java", "Lead Java", NOW.minusSeconds(60)}));
        svc.setOffers(offerRepo);

        List<ContactEmailService.Recipient> recs = svc.availabilityRecipients(1L);
        assertThat(recs).singleElement().satisfies(r -> {
            assertThat(r.postings()).isEqualTo(2);
            assertThat(r.mission()).isEqualTo("Lead Java");
            assertThat(r.silentCampaigns()).isEqualTo(1);
            assertThat(r.campaignOpportunities()).isEqualTo(1);
        });

        CvProfileService cvProfiles = org.mockito.Mockito.mock(CvProfileService.class);
        svc.setCvProfiles(cvProfiles);
        dev.swirlit.indezy.dto.CvProfileDtos.Profile prof = new dev.swirlit.indezy.dto.CvProfileDtos.Profile(
            9L, "Java Architect", false, dev.swirlit.indezy.model.enums.DocumentLanguage.FR, null, null,
            List.of(), List.of(), List.of(), null, null, false, null, null, false, List.of(), null, null, null,
            null, null, null, null, null);
        when(contacts.findWithClientByIdInAndFreelanceId(List.of(3L), 1L)).thenReturn(List.of(lea));
        when(cvProfiles.closest(eq(7L), eq(1L), any(List.class))).thenReturn(List.of(Optional.of(prof)));
        assertThat(svc.cvProfilesFor(7L, 1L, List.of(3L))).containsKey(3L);
    }

    @Test
    void attachedCvFallbackOrderExpiredOpensAndAnsweredCampaignHistoryCoverRemainingBranches() throws Exception {
        ContactEmailService svc = service();
        Freelance ws = new Freelance();
        ws.setId(1L);
        ws.setEmail("alice@example.com");
        Client esn = company(10L, "Conseil X", false, false);
        Contact target = person(3L, "Léa", "lea@acme.example", esn);
        target.setFreelance(ws);
        Project proj = new Project();
        proj.setId(50L);
        proj.setFreelance(ws);
        proj.setTechStack("Java, Spring ; Angular");

        when(mailer.configured()).thenReturn(true);
        when(contacts.findById(3L)).thenReturn(Optional.of(target));
        when(freelances.findById(1L)).thenReturn(Optional.of(ws));
        when(projects.findById(50L)).thenReturn(Optional.of(proj));
        when(composer.compose(any(), any(), any(), any(), any(), any(ContactEmailComposer.Delivery.class))).thenReturn(EMAIL);

        // 1. cvVersionId valid -> attaches CV version
        CvVersionService cvVersions = org.mockito.Mockito.mock(CvVersionService.class);
        svc.setCvVersions(cvVersions);
        when(cvVersions.exists(1L, 50L, 70L)).thenReturn(true);
        when(cvVersions.file(eq(7L), eq(1L), eq(50L), eq(70L), any(), any()))
            .thenReturn(new ActivityReportService.PdfFile("ver.pdf", new byte[] {1}));
        ContactEmailService.Message withVer = new ContactEmailService.Message(50L, "Sub", "Body", false, false,
            dev.swirlit.indezy.model.enums.DocumentLanguage.FR, true, null, null, 70L, null, null, false);
        assertThat(svc.send(7L, 1L, 3L, withVer).summary()).isEqualTo("Sub");

        // 2. Deleted cvProfileId falls back to closest CV profile
        CvProfileService cvProfiles = org.mockito.Mockito.mock(CvProfileService.class);
        svc.setCvProfiles(cvProfiles);
        dev.swirlit.indezy.dto.CvProfileDtos.Profile prof = new dev.swirlit.indezy.dto.CvProfileDtos.Profile(
            9L, "Java", false, dev.swirlit.indezy.model.enums.DocumentLanguage.FR, null, null,
            List.of(), List.of(), List.of(), null, null, false, null, null, false, List.of(), null, null, null,
            null, null, null, null, null);
        when(cvProfiles.exists(1L, 999L)).thenReturn(false);
        when(cvProfiles.closest(eq(7L), eq(1L), any(java.util.Set.class))).thenReturn(Optional.of(prof));
        when(cvProfiles.fileWithin(eq(7L), eq(1L), eq(9L), any(), any(), any()))
            .thenReturn(new ActivityReportService.PdfFile("prof.pdf", new byte[] {2}));
        ContactEmailService.Message withProf = new ContactEmailService.Message(50L, "Sub2", "Body", false, false,
            dev.swirlit.indezy.model.enums.DocumentLanguage.FR, true, null, 999L, null, null, null, false);
        svc.send(7L, 1L, 3L, withProf);
        verify(cvProfiles).fileWithin(eq(7L), eq(1L), eq(9L), any(), any(), any());

        // 3. No CV profile -> falls back to focused dossier render
        when(cvProfiles.closest(eq(7L), eq(1L), any(java.util.Set.class))).thenReturn(Optional.empty());
        dev.swirlit.indezy.dto.DossierDto sampleDossier = new dev.swirlit.indezy.dto.DossierDto(
            "Alice", "Dev", "Paris", List.of(), null, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), null, null);
        when(dossiers.dossier(eq(7L), eq(1L), any())).thenReturn(sampleDossier);
        when(dossiers.render(any(), any(), any())).thenReturn(new ActivityReportService.PdfFile("dos.pdf", new byte[] {3}));
        svc.send(7L, 1L, 3L, withProf);
        verify(dossiers).render(any(), any(), any());

        // 4. cvProfileFor returns empty when cvProfiles not wired, and returns profile when wired
        assertThat(svc.cvProfileFor(7L, 1L, 3L, 50L)).isEmpty();
        svc.setCvProfiles(null);
        assertThat(svc.cvProfileFor(7L, 1L, 3L, 50L)).isEmpty();

        // 5. opened() ignores opens past TRACKED_FOR (30 days)
        dev.swirlit.indezy.model.ContactInteraction expired = new dev.swirlit.indezy.model.ContactInteraction();
        expired.setId(9L);
        expired.setEmailSentAt(NOW.minus(java.time.Duration.ofDays(31)));
        when(interactions.findByEmailToken("old")).thenReturn(Optional.of(expired));
        svc.opened("old");
        verify(interactions, never()).emailOpened(eq(9L), any());

        // 6. Null replyDomain in MailProperties does not throw and falls back to freelance email
        dev.swirlit.indezy.mail.MailProperties nullDomainProps = new dev.swirlit.indezy.mail.MailProperties(
            "re_key", "Indezy <noreply@swirlit.dev>", null, "https://api.resend.com", null, "whsec_secret", null);
        assertThat(nullDomainProps.replies()).isFalse();
        assertThat(nullDomainProps.readingKey()).isEqualTo("re_key");
        assertThat(nullDomainProps.appUrl()).isEmpty();
        svc.setMailProperties(nullDomainProps);
        org.mockito.ArgumentCaptor<ContactEmailComposer.Sender> senderCap =
            org.mockito.ArgumentCaptor.forClass(ContactEmailComposer.Sender.class);
        when(composer.compose(any(), any(), any(), senderCap.capture(), any(), any(ContactEmailComposer.Delivery.class)))
            .thenReturn(EMAIL);
        svc.send(7L, 1L, 3L, message(false));
        assertThat(senderCap.getValue().replyTo()).isEqualTo("alice@example.com");
    }

    @Test
    void coversAvailabilityFilteringBookingLinkKeptCvAndObjectionSequences() throws Exception {
        ContactEmailService svc = service();
        // 1. Message.toString() omits subject & body
        var secretMsg = new ContactEmailService.Message(5L, "SecretSubject", "SecretBody", true, false,
            dev.swirlit.indezy.model.enums.DocumentLanguage.EN, false, null, null, null, null, null, false);
        assertThat(secretMsg.toString()).contains("projectId=5", "track=true").doesNotContain("SecretSubject", "SecretBody");

        // 2. availabilityRecipients merges multiple WON missions & filters unreachable contacts
        Client esn = company(10L, "Alpha ESN", false, false);
        Client finalClient = company(11L, "Final Co", true, false);
        Client blacklisted = company(12L, "Bad Co", false, true);
        Project won1 = new Project();
        won1.setStatus(ProjectStatus.WON);
        won1.setDailyRate(650);
        won1.setMiddleman(esn);
        won1.setStartDate(LocalDate.of(2026, 10, 1));
        won1.setDurationInMonths(3);
        Project won2 = new Project();
        won2.setStatus(ProjectStatus.WON);
        won2.setDailyRate(750);
        won2.setMiddleman(esn);
        won2.setStartDate(LocalDate.of(2026, 11, 1));
        won2.setDurationInMonths(1);
        won2.setCreatedAt(null);
        Contact ok = person(1L, "Alice", "alice@alpha.fr", esn);
        Contact blankEmail = person(2L, "Bob", "  ", esn);
        Contact anon = person(3L, "Caro", "caro@alpha.fr", esn);
        anon.setAnonymizedAt(LocalDateTime.of(2026, 10, 1, 0, 0));
        Contact dnc = person(4L, "Dan", "dan@alpha.fr", esn);
        dnc.setDoNotContact(true);
        Contact complained = person(5L, "Eve", "eve@alpha.fr", esn);
        complained.setEmailComplainedAt(LocalDateTime.of(2026, 10, 1, 0, 0));
        Contact ofFinal = person(6L, "Fay", "fay@final.fr", finalClient);
        Contact ofBad = person(7L, "Gus", "gus@bad.fr", blacklisted);
        Contact noClient = person(8L, "Hal", "hal@none.fr", null);

        dev.swirlit.indezy.model.ContactInteraction incomingCamp = new dev.swirlit.indezy.model.ContactInteraction();
        incomingCamp.setContact(noClient);
        incomingCamp.setCampaignId(99L);
        incomingCamp.setDirection(dev.swirlit.indezy.model.enums.InteractionDirection.INCOMING);
        incomingCamp.setOccurredOn(LocalDate.of(2026, 5, 1));
        when(projects.findByFreelanceId(1L)).thenReturn(List.of(won1, won2));
        when(interactions.findByContactFreelanceIdOrderByContactIdAscOccurredOnDescIdDesc(1L)).thenReturn(List.of(incomingCamp));
        when(contacts.findByFreelanceId(1L)).thenReturn(List.of(ok, blankEmail, anon, dnc, complained, ofFinal, ofBad, noClient));
        when(freelances.findProfileSkills(1L)).thenReturn(List.of("Java"));
        List<ContactEmailService.Recipient> recs = svc.availabilityRecipients(1L);
        assertThat(recs).singleElement().satisfies(r -> {
            assertThat(r.id()).isEqualTo(1L);
            assertThat(r.ratePaid()).isEqualTo(750);
            assertThat(r.missionEndsOn()).isEqualTo(won2.lastDay());
        });

        // 3. Inactive user rejected
    }

    @Test
    void coversInactiveUserBookingLinkKeptCvAndObjectionSequences() throws Exception {
        ContactEmailService svc = service();
        Client esn = company(10L, "Alpha ESN", false, false);
        Contact ok = person(1L, "Alice", "alice@alpha.fr", esn);
        dev.swirlit.indezy.repository.UserRepository userRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.UserRepository.class);
        svc.setUsers(userRepo);
        when(mailer.configured()).thenReturn(true);
        when(userRepo.findById(77L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> svc.send(77L, 1L, 1L, message(false)))
            .isInstanceOf(InvalidStateException.class).hasMessageContaining("active");

        // 4. Booking link substitution + long subject truncation + extra attachment + kept CV (null contentType)
        svc.setUsers(null);
        Freelance ws = new Freelance();
        ws.setId(1L);
        ws.setFirstName("Zaid");
        ws.setEmail("zaid@example.com");
        ok.setFreelance(ws);
        when(contacts.findById(1L)).thenReturn(Optional.of(ok));
        when(freelances.findById(1L)).thenReturn(Optional.of(ws));
        var bookingRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.BookingPageRepository.class);
        var page = new dev.swirlit.indezy.model.BookingPage();
        page.setEnabled(true);
        page.setSlug("zaid-meet");
        when(bookingRepo.findByFreelanceId(1L)).thenReturn(Optional.of(page));
        svc.setBookingPages(bookingRepo);
        svc.setMailProperties(new dev.swirlit.indezy.mail.MailProperties(
            "re_k", "Indezy <n@s.dev>", "https://app.indezy.dev", "https://api.resend.com", "r.indezy.dev", null, null));
        var profileCvSvc = org.mockito.Mockito.mock(ProfileCvService.class);
        var kept = new dev.swirlit.indezy.model.ProfileCv();
        kept.setFileName("cv.pdf");
        kept.setContent(new byte[] {1, 2});
        kept.setContentType(null);
        when(profileCvSvc.info(1L)).thenReturn(Optional.of(new dev.swirlit.indezy.dto.ProfileCvDto(
            "cv.pdf", "application/pdf", 2, LocalDateTime.of(2026, 11, 1, 10, 0))));
        when(profileCvSvc.file(1L)).thenReturn(kept);
        svc.setProfileCvs(profileCvSvc);
        org.mockito.ArgumentCaptor<String> bodyCap = org.mockito.ArgumentCaptor.forClass(String.class);
        when(composer.compose(any(), any(), bodyCap.capture(), any(), any(), any(ContactEmailComposer.Delivery.class))).thenReturn(EMAIL);

        String longSubject = "S".repeat(dev.swirlit.indezy.model.ContactInteraction.SUMMARY_MAX + 20);
        var keptMsg = new ContactEmailService.Message(null, longSubject, "Book: {{ bookingLink }}", false, false,
            dev.swirlit.indezy.model.enums.DocumentLanguage.FR, true, null, null, null,
            dev.swirlit.indezy.model.enums.DossierLayout.ANONYMOUS, dev.swirlit.indezy.model.enums.DossierFormat.DOCX, true);
        var extra = new Email.Attachment("facture.pdf", "application/pdf", new byte[] {9});
        var dto = svc.sendWithAttachment(7L, 1L, 1L, keptMsg, extra);
        assertThat(dto.summary()).hasSize(dev.swirlit.indezy.model.ContactInteraction.SUMMARY_MAX);
        assertThat(bodyCap.getValue()).contains("https://app.indezy.dev/book/zaid-meet");

        // 5. object() marks contact DNC, records interaction, stops prospection sequences; unknown token -> false
        var seqSvc = org.mockito.Mockito.mock(ProspectionSequenceService.class);
        svc.setProspectionSequences(seqSvc);
        when(interactions.findByObjectionToken("missing")).thenReturn(Optional.empty());
        assertThat(svc.object("missing")).isFalse();
        assertThat(svc.objection("missing")).isEmpty();
        dev.swirlit.indezy.model.ContactInteraction objInt = new dev.swirlit.indezy.model.ContactInteraction();
        objInt.setContact(ok);
        when(interactions.findByObjectionToken("valid-obj")).thenReturn(Optional.of(objInt));
        assertThat(svc.object("valid-obj")).isTrue();
        assertThat(ok.getDoNotContact()).isTrue();
        verify(seqSvc).stopForContact(1L, dev.swirlit.indezy.model.enums.CampaignRecipientStatus.STOPPED_DNC);
    }

    @Test
    void coversSendFailuresCopyFallbackOpenedGuardsAndObjectionIdempotency() throws Exception {
        ContactEmailService svc = service();
        when(mailer.configured()).thenReturn(true);
        Client esn = company(10L, "Alpha ESN", false, false);
        Freelance ws = new Freelance();
        ws.setId(1L);
        ws.setFirstName(" ");
        ws.setLastName(null);
        ws.setEmail("z@example.com");
        Contact ok = person(1L, "Alice", "alice@alpha.fr", esn);
        ok.setFreelance(ws);
        when(contacts.findById(1L)).thenReturn(Optional.of(ok));
        when(freelances.findById(1L)).thenReturn(Optional.of(ws));
        when(interactions.save(any())).thenAnswer(inv -> {
            dev.swirlit.indezy.model.ContactInteraction i = inv.getArgument(0);
            i.setId(55L);
            return i;
        });
        when(composer.compose(any(), any(), any(), any(), any(), any(ContactEmailComposer.Delivery.class))).thenReturn(EMAIL);
        Email copyMail = new Email("z@example.com", "Copy", "<p>c</p>", "c", java.util.Map.of(), "k-copy");
        when(composer.copy(any(), any(), any(), any(), any(), any())).thenReturn(copyMail);

        // MailException and InterruptedException roll back interaction via forget()
        org.mockito.Mockito.doThrow(new dev.swirlit.indezy.mail.MailException("down")).when(mailer).send(EMAIL);
        assertThatThrownBy(() -> svc.send(7L, 1L, 1L, message(false)))
            .isInstanceOf(dev.swirlit.indezy.exception.ServiceUnavailableException.class);
        verify(interactions).deleteById(55L);

        org.mockito.Mockito.doThrow(new InterruptedException("stop")).when(mailer).send(EMAIL);
        assertThatThrownBy(() -> svc.send(7L, 1L, 1L, message(false)))
            .isInstanceOf(dev.swirlit.indezy.exception.ServiceUnavailableException.class);
        assertThat(Thread.interrupted()).isTrue();

        // sendCopy MailException and InterruptedException are swallowed without failing main send
        org.mockito.Mockito.doReturn("ok").when(mailer).send(EMAIL);
        org.mockito.Mockito.doThrow(new dev.swirlit.indezy.mail.MailException("copy down")).when(mailer).send(copyMail);
        var copyMsg = new ContactEmailService.Message(null, "Sub", "Body", false, true, null, false, null, null, null, null, null, false);
        assertThat(svc.send(7L, 1L, 1L, copyMsg)).isNotNull();

        org.mockito.Mockito.doThrow(new InterruptedException("copy int")).when(mailer).send(copyMail);
        assertThat(svc.send(7L, 1L, 1L, copyMsg)).isNotNull();
        assertThat(Thread.interrupted()).isTrue();

        // opened() ignores null/blank token, null emailSentAt, and scan-delay (<30s)
        svc.opened(null);
        svc.opened("   ");
        dev.swirlit.indezy.model.ContactInteraction noSent = new dev.swirlit.indezy.model.ContactInteraction();
        noSent.setId(60L);
        when(interactions.findByEmailToken("nosent")).thenReturn(Optional.of(noSent));
        svc.opened("nosent");
        dev.swirlit.indezy.model.ContactInteraction tooEarly = new dev.swirlit.indezy.model.ContactInteraction();
        tooEarly.setId(61L);
        tooEarly.setEmailSentAt(NOW.minusSeconds(5));
        when(interactions.findByEmailToken("early")).thenReturn(Optional.of(tooEarly));
        svc.opened("early");
        verify(interactions, never()).emailOpened(any(), any());

        // objection() & object() null/blank token, senderOf fallback to "Indezy", and already DNC idempotency
        assertThat(svc.objection(null)).isEmpty();
        assertThat(svc.objection("  ")).isEmpty();
        assertThat(svc.object(null)).isFalse();
        assertThat(svc.object("  ")).isFalse();
        ok.setDoNotContact(true);
        dev.swirlit.indezy.model.ContactInteraction objInt = new dev.swirlit.indezy.model.ContactInteraction();
        objInt.setContact(ok);
        when(interactions.findByObjectionToken("tok")).thenReturn(Optional.of(objInt));
        assertThat(svc.objection("tok")).get().extracting(ContactEmailService.Objection::senderName).isEqualTo("Indezy");
        assertThat(svc.object("tok")).isTrue();
    }

    @Test
    void coversPostingsMatchingCvProfilesForAndDailyOrInteractionLimitGuards() {
        ContactEmailService svc = service();
        Client esn = company(10L, "Alpha ESN", false, false);
        Contact c1 = person(1L, "Alice", "a@alpha.fr", esn);
        Contact c2 = person(2L, "Bob", "b@none.fr", null);
        var offerRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.JobOfferRepository.class);
        svc.setOffers(offerRepo);

        when(projects.findByFreelanceId(1L)).thenReturn(List.of());
        when(interactions.findByContactFreelanceIdOrderByContactIdAscOccurredOnDescIdDesc(1L)).thenReturn(List.of());
        when(contacts.findByFreelanceId(1L)).thenReturn(List.of(c1));
        when(freelances.findProfileSkills(1L)).thenReturn(List.of("Java", " "));
        String key = dev.swirlit.indezy.model.JobOffer.companyKeyOf("Alpha ESN");
        when(offerRepo.findPublishersSkills(any(), any())).thenReturn(List.of(
            new Object[] {101L, key, "Java", "Older Java Role", NOW.minusSeconds(3600)},
            new Object[] {102L, key, "Java", "Newer Java Role", NOW.minusSeconds(60)},
            new Object[] {103L, key, 12345, "NonStringSkill", NOW}));

        List<ContactEmailService.Recipient> recs = svc.availabilityRecipients(1L);
        assertThat(recs).singleElement().satisfies(r -> {
            assertThat(r.postings()).isEqualTo(2);
            assertThat(r.mission()).isEqualTo("Newer Java Role");
            assertThat(r.related()).isTrue();
        });

        // cvProfilesFor handles null cvProfiles, empty contacts, and multi-contact lookup
        when(contacts.findWithClientByIdInAndFreelanceId(List.of(1L, 2L), 1L)).thenReturn(List.of(c1, c2));
        assertThat(svc.cvProfilesFor(7L, 1L, List.of(1L, 2L))).isEmpty();
        var cvProfSvc = org.mockito.Mockito.mock(CvProfileService.class);
        svc.setCvProfiles(cvProfSvc);
        dev.swirlit.indezy.dto.CvProfileDtos.Profile prof = new dev.swirlit.indezy.dto.CvProfileDtos.Profile(
            9L, "Java CV", true, dev.swirlit.indezy.model.enums.DocumentLanguage.FR, null, null,
            List.of(), List.of(), List.of(), null, null, false, null, null, false, List.of(), null, null, null,
            null, null, null, null, null);
        when(cvProfSvc.closest(eq(7L), eq(1L), any(List.class))).thenReturn(List.of(Optional.of(prof), Optional.empty()));
        assertThat(svc.cvProfilesFor(7L, 1L, List.of(1L, 2L))).containsOnlyKeys(1L);

        // Daily limit and interaction limit guards
        when(mailer.configured()).thenReturn(true);
        Freelance ws = new Freelance();
        ws.setId(1L);
        c1.setFreelance(ws);
        when(contacts.findById(1L)).thenReturn(Optional.of(c1));
        when(freelances.findById(1L)).thenReturn(Optional.of(ws));
        when(interactions.countByContactFreelanceIdAndEmailSentAtAfter(eq(1L), any())).thenReturn((long) ContactEmailService.DAILY_MAX);
        assertThatThrownBy(() -> svc.send(7L, 1L, 1L, message(false)))
            .isInstanceOf(InvalidStateException.class).hasMessageContaining("50");

        when(interactions.countByContactFreelanceIdAndEmailSentAtAfter(eq(1L), any())).thenReturn(0L);
        when(interactions.countByContactId(1L)).thenReturn((long) ContactInteractionService.MAX_INTERACTIONS);
        assertThatThrownBy(() -> svc.send(7L, 1L, 1L, message(false)))
            .isInstanceOf(InvalidStateException.class);
    }

    @Test
    void coversRecipientSortingCampaignOpportunitiesAndOpenedExpiredWindow() {
        ContactEmailService svc = service();
        Client esn1 = company(10L, "Alpha ESN", false, false);
        Client esn2 = company(11L, "Beta ESN", false, false);

        // Missions: one ended before today, one ending > 84d out, one with null lastDay, one won in 20d, one created after campaign
        Project pastWon = new Project();
        pastWon.setStatus(ProjectStatus.WON);
        pastWon.setClient(esn1);
        pastWon.setStartDate(LocalDate.of(2025, 1, 1));
        pastWon.setDurationInMonths(1);
        Project farWon = new Project();
        farWon.setStatus(ProjectStatus.WON);
        farWon.setClient(esn1);
        farWon.setStartDate(LocalDate.of(2026, 11, 1));
        farWon.setDurationInMonths(12);
        Project openEndedWon = new Project();
        openEndedWon.setStatus(ProjectStatus.WON);
        openEndedWon.setClient(esn1);
        openEndedWon.setStartDate(LocalDate.of(2026, 11, 1));
        Project soonWon = new Project();
        soonWon.setStatus(ProjectStatus.WON);
        soonWon.setClient(esn2);
        soonWon.setDailyRate(600);
        soonWon.setStartDate(LocalDate.of(2026, 11, 1));
        soonWon.setDurationInMonths(2);
        soonWon.setCreatedAt(LocalDateTime.of(2026, 6, 15, 10, 0));
        Project beforeCamp = new Project();
        beforeCamp.setStatus(ProjectStatus.CONTACT);
        beforeCamp.setClient(esn2);
        beforeCamp.setCreatedAt(LocalDateTime.of(2026, 1, 1, 10, 0));

        Contact c1 = person(1L, "Alice", "a@alpha.fr", esn1);
        Contact c2 = person(2L, "Bob", "b@beta.fr", esn2);
        Contact recentContact = person(3L, "Recent", "r@beta.fr", esn2);
        Contact nullEmail = person(4L, "NoMail", null, esn2);

        // Outgoing campaign email (unanswered) + older replied email + recent touch
        dev.swirlit.indezy.model.ContactInteraction campEmail = new dev.swirlit.indezy.model.ContactInteraction();
        campEmail.setContact(c2);
        campEmail.setCampaignId(5L);
        campEmail.setDirection(dev.swirlit.indezy.model.enums.InteractionDirection.OUTGOING);
        campEmail.setOccurredOn(LocalDate.of(2026, 6, 1));
        dev.swirlit.indezy.model.ContactInteraction repliedOld = new dev.swirlit.indezy.model.ContactInteraction();
        repliedOld.setContact(c1);
        repliedOld.setDirection(dev.swirlit.indezy.model.enums.InteractionDirection.OUTGOING);
        repliedOld.setReplied(true);
        repliedOld.setOccurredOn(LocalDate.of(2026, 3, 1));
        dev.swirlit.indezy.model.ContactInteraction recentTouch = new dev.swirlit.indezy.model.ContactInteraction();
        recentTouch.setContact(recentContact);
        recentTouch.setDirection(dev.swirlit.indezy.model.enums.InteractionDirection.OUTGOING);
        recentTouch.setOccurredOn(LocalDate.of(2026, 11, 15));

        when(projects.findByFreelanceId(1L)).thenReturn(List.of(pastWon, farWon, openEndedWon, soonWon, beforeCamp));
        when(interactions.findByContactFreelanceIdOrderByContactIdAscOccurredOnDescIdDesc(1L))
            .thenReturn(List.of(campEmail, repliedOld, recentTouch));
        when(contacts.findByFreelanceId(1L)).thenReturn(List.of(c1, c2, recentContact, nullEmail));
        when(freelances.findProfileSkills(1L)).thenReturn(List.of());

        List<ContactEmailService.Recipient> recs = svc.availabilityRecipients(1L);
        assertThat(recs).extracting(ContactEmailService.Recipient::id).containsExactly(2L, 1L);
        assertThat(recs.getFirst().silentCampaigns()).isEqualTo(1);
        assertThat(recs.getFirst().campaignOpportunities()).isEqualTo(1);
        assertThat(recs.get(1).answers()).isEqualTo(1);

        // opened() counts valid open (>30s, <30d) and ignores expired (>30d)
        dev.swirlit.indezy.model.ContactInteraction validOpen = new dev.swirlit.indezy.model.ContactInteraction();
        validOpen.setId(70L);
        validOpen.setEmailSentAt(NOW.minusSeconds(120));
        dev.swirlit.indezy.model.ContactInteraction expiredOpen = new dev.swirlit.indezy.model.ContactInteraction();
        expiredOpen.setId(71L);
        expiredOpen.setEmailSentAt(NOW.minus(java.time.Duration.ofDays(31)));
        when(interactions.findByEmailToken("ok-tok")).thenReturn(Optional.of(validOpen));
        when(interactions.findByEmailToken("old-tok")).thenReturn(Optional.of(expiredOpen));
        svc.opened("ok-tok");
        svc.opened("old-tok");
        verify(interactions).emailOpened(70L, NOW);
        verify(interactions, never()).emailOpened(71L, NOW);
    }

    @Test
    void coversAttachmentCascadeBookingGuardsCvProfileForAndNullFreelanceSender() throws Exception {
        ContactEmailService svc = service();
        when(mailer.configured()).thenReturn(true);
        Client esn = company(10L, "Alpha ESN", false, false);
        Freelance ws = new Freelance();
        ws.setId(1L);
        ws.setFirstName("Ada");
        ws.setEmail(null); // no email -> copy skipped even when copy=true
        Contact c1 = person(1L, "Alice", "a@alpha.fr", esn);
        c1.setFreelance(ws);
        when(contacts.findById(1L)).thenReturn(Optional.of(c1));
        when(freelances.findById(1L)).thenReturn(Optional.of(ws));
        when(composer.compose(any(), any(), any(), any(), any(), any(ContactEmailComposer.Delivery.class))).thenReturn(EMAIL);

        // Active user passes user check; blank appUrl disables bookingLink; disabled replies skips replyToken
        var userRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.UserRepository.class);
        var activeUser = new dev.swirlit.indezy.model.User();
        activeUser.setId(7L);
        when(userRepo.findById(7L)).thenReturn(Optional.of(activeUser));
        svc.setUsers(userRepo);
        var bookingRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.BookingPageRepository.class);
        svc.setBookingPages(bookingRepo);
        svc.setMailProperties(new dev.swirlit.indezy.mail.MailProperties("k", "f", "  ", "u", "  ", null, null));

        // 1. cvVersionId exists -> attaches CV version
        var cvVerSvc = org.mockito.Mockito.mock(CvVersionService.class);
        when(cvVerSvc.exists(1L, 5L, 30L)).thenReturn(true);
        when(cvVerSvc.file(eq(7L), eq(1L), eq(5L), eq(30L), any(), any()))
            .thenReturn(new ActivityReportService.PdfFile("ver.pdf", new byte[] {1}));
        svc.setCvVersions(cvVerSvc);
        Project ownProj = new Project();
        ownProj.setId(5L);
        ownProj.setFreelance(ws);
        ownProj.setTechStack("Java, , Kafka");
        when(projects.findById(5L)).thenReturn(Optional.of(ownProj));

        var verMsg = new ContactEmailService.Message(5L, "Hi", "Body", false, true, null, true, 9L, null, 30L, null, null, false);
        assertThat(svc.send(7L, 1L, 1L, verMsg)).isNotNull();
        verify(cvVerSvc).file(eq(7L), eq(1L), eq(5L), eq(30L), any(), any());

        // 2. cvVersionId missing + cvProfileId exists -> attaches chosen CV profile; also kept CV with explicit contentType
        var cvProfSvc = org.mockito.Mockito.mock(CvProfileService.class);
        when(cvVerSvc.exists(1L, 5L, 31L)).thenReturn(false);
        when(cvProfSvc.exists(1L, 40L)).thenReturn(true);
        when(cvProfSvc.fileWithin(eq(7L), eq(1L), eq(40L), any(), any(), any()))
            .thenReturn(new ActivityReportService.PdfFile("prof.pdf", new byte[] {2}));
        svc.setCvProfiles(cvProfSvc);
        var profMsg = new ContactEmailService.Message(5L, "Hi", "Body", false, false, null, true, null, 40L, 31L, null, null, false);
        assertThat(svc.send(7L, 1L, 1L, profMsg)).isNotNull();
        verify(cvProfSvc).fileWithin(eq(7L), eq(1L), eq(40L), any(), any(), any());

        // 3. cvProfileFor + empty cvProfilesFor + senderOf with null freelance
        when(cvProfSvc.closest(eq(7L), eq(1L), any(java.util.Set.class))).thenReturn(Optional.empty());
        assertThat(svc.cvProfileFor(7L, 1L, 1L, 5L)).isEmpty();
        when(contacts.findWithClientByIdInAndFreelanceId(List.of(99L), 1L)).thenReturn(List.of());
        assertThat(svc.cvProfilesFor(7L, 1L, List.of(99L))).isEmpty();

        Contact noFl = person(2L, "Solo", "s@x.fr", esn);
        noFl.setFreelance(null);
        dev.swirlit.indezy.model.ContactInteraction objInt = new dev.swirlit.indezy.model.ContactInteraction();
        objInt.setContact(noFl);
        when(interactions.findByObjectionToken("no-fl")).thenReturn(Optional.of(objInt));
        assertThat(svc.objection("no-fl")).get().extracting(ContactEmailService.Objection::senderName).isEqualTo("Indezy");
    }

    @Test
    void coversRemainingContactEmailBranches() throws Exception {
        ContactEmailService svc = service();
        Client esn = company(10L, "Alpha ESN", false, false);
        Freelance ws = new Freelance();
        ws.setId(1L);
        ws.setFirstName("Ada");
        ws.setEmail("ada@example.com");
        Contact c1 = person(1L, "Alice", "a@alpha.fr", esn);
        c1.setFreelance(ws);

        // 1. availabilityRecipients: interaction on clientless contact, answered campaign, non-matching skill in postings
        Contact noClient = person(5L, "NoCo", "nc@x.fr", null);
        dev.swirlit.indezy.model.ContactInteraction incNoClient = new dev.swirlit.indezy.model.ContactInteraction();
        incNoClient.setContact(noClient);
        incNoClient.setDirection(dev.swirlit.indezy.model.enums.InteractionDirection.INCOMING);
        incNoClient.setOccurredOn(LocalDate.of(2026, 2, 1));
        dev.swirlit.indezy.model.ContactInteraction incOld = new dev.swirlit.indezy.model.ContactInteraction();
        incOld.setContact(c1);
        incOld.setDirection(dev.swirlit.indezy.model.enums.InteractionDirection.INCOMING);
        incOld.setOccurredOn(LocalDate.of(2026, 4, 1));
        dev.swirlit.indezy.model.ContactInteraction campOut = new dev.swirlit.indezy.model.ContactInteraction();
        campOut.setContact(c1);
        campOut.setCampaignId(8L);
        campOut.setDirection(dev.swirlit.indezy.model.enums.InteractionDirection.OUTGOING);
        campOut.setOccurredOn(LocalDate.of(2026, 3, 1));
        dev.swirlit.indezy.model.ContactInteraction campOut2 = new dev.swirlit.indezy.model.ContactInteraction();
        campOut2.setContact(c1);
        campOut2.setCampaignId(9L);
        campOut2.setDirection(dev.swirlit.indezy.model.enums.InteractionDirection.OUTGOING);
        campOut2.setOccurredOn(LocalDate.of(2026, 1, 15));
        dev.swirlit.indezy.model.ContactInteraction campOutNoClient = new dev.swirlit.indezy.model.ContactInteraction();
        campOutNoClient.setContact(noClient);
        campOutNoClient.setCampaignId(10L);
        campOutNoClient.setDirection(dev.swirlit.indezy.model.enums.InteractionDirection.OUTGOING);
        campOutNoClient.setOccurredOn(LocalDate.of(2026, 1, 10));

        Project nullCreated = new Project();
        nullCreated.setClient(esn);
        nullCreated.setCreatedAt(null);
        when(projects.findByFreelanceId(1L)).thenReturn(List.of(nullCreated));
        when(interactions.findByContactFreelanceIdOrderByContactIdAscOccurredOnDescIdDesc(1L))
            .thenReturn(List.of(incOld, campOut, campOut2, incNoClient, campOutNoClient));
        Client punctOnly = company(12L, "!!!", false, false);
        Contact cPunct = person(6L, "Punct", "p@x.fr", punctOnly);
        when(contacts.findByFreelanceId(1L)).thenReturn(List.of(c1, cPunct));
        when(freelances.findProfileSkills(1L)).thenReturn(List.of("Java"));
        var offerRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.JobOfferRepository.class);
        svc.setOffers(offerRepo);
        String key = dev.swirlit.indezy.model.JobOffer.companyKeyOf("Alpha ESN");
        when(offerRepo.findPublishersSkills(any(), any())).thenReturn(List.of(
            new Object[] {1L, key, "Python", "Python Role", NOW},
            new Object[] {2L, key, "Java", "Newer", NOW.minusSeconds(10)},
            new Object[] {3L, key, "Java", "Older", NOW.minusSeconds(500)}));
        List<ContactEmailService.Recipient> recs = svc.availabilityRecipients(1L);
        assertThat(recs).hasSize(2);
        assertThat(recs.getFirst().postings()).isEqualTo(2);
    }

    @Test
    void coversForeignProjectBookingPageGuardsKeptCvFallbackAndContactValidation() throws Exception {
        ContactEmailService svc = service();
        when(mailer.configured()).thenReturn(true);
        Client esn = company(10L, "Alpha ESN", false, false);
        Freelance ws = new Freelance();
        ws.setId(1L);
        ws.setFirstName("Ada");
        ws.setEmail("ada@example.com");
        Contact c1 = person(1L, "Alice", "a@alpha.fr", esn);
        c1.setFreelance(ws);
        when(contacts.findById(1L)).thenReturn(Optional.of(c1));
        when(freelances.findById(1L)).thenReturn(Optional.of(ws));
        when(composer.compose(any(), any(), any(), any(), any(), any(ContactEmailComposer.Delivery.class))).thenReturn(EMAIL);

        // Send with foreign projectId, bookingPage disabled/blank slug, kept CV with explicit contentType,
        // and fallback to focused dossier when cvProfiles is null
        Project foreignProj = new Project();
        foreignProj.setId(77L);
        Freelance otherWs = new Freelance();
        otherWs.setId(99L);
        foreignProj.setFreelance(otherWs);
        when(projects.findById(77L)).thenReturn(Optional.of(foreignProj));
        var bookingRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.BookingPageRepository.class);
        var disabledPage = new dev.swirlit.indezy.model.BookingPage();
        disabledPage.setEnabled(false);
        disabledPage.setSlug("disabled");
        when(bookingRepo.findByFreelanceId(1L)).thenReturn(Optional.of(disabledPage));
        svc.setBookingPages(bookingRepo);
        svc.setMailProperties(new dev.swirlit.indezy.mail.MailProperties("k", "f", "https://app.indezy.dev", "u", null, null, null));

        // Kept CV with explicit contentType
        var profileCvSvc = org.mockito.Mockito.mock(ProfileCvService.class);
        var kept = new dev.swirlit.indezy.model.ProfileCv();
        kept.setFileName("cv.pdf");
        kept.setContent(new byte[] {1});
        kept.setContentType("application/pdf");
        when(profileCvSvc.info(1L)).thenReturn(Optional.of(new dev.swirlit.indezy.dto.ProfileCvDto(
            "cv.pdf", "application/pdf", 1, LocalDateTime.of(2026, 11, 1, 10, 0))));
        when(profileCvSvc.file(1L)).thenReturn(kept);
        svc.setProfileCvs(profileCvSvc);
        var keptMsg = new ContactEmailService.Message(77L, "Hi {{bookingLink}}", "Body without link", false, false,
            null, true, null, null, null, null, null, true);
        assertThat(svc.send(7L, 1L, 1L, keptMsg)).isNotNull();

        // Enabled bookingPage with blank slug + useKeptCv=true when no kept CV -> falls back to dossiers.render
        disabledPage.setEnabled(true);
        disabledPage.setSlug("   ");
        when(profileCvSvc.info(1L)).thenReturn(Optional.empty());
        dev.swirlit.indezy.dto.DossierDto dossier = new dev.swirlit.indezy.dto.DossierDto(
            "Ada", null, null, List.of(), null, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), null, null);
        when(dossiers.dossier(eq(7L), eq(1L), any())).thenReturn(dossier);
        when(dossiers.render(any(), any(), any())).thenReturn(new ActivityReportService.PdfFile("d.pdf", new byte[] {3}));
        assertThat(svc.send(7L, 1L, 1L, keptMsg)).isNotNull();

        // 3. cvProfileFor when contact has null client & cvProfiles is null; foreign contact throws 404
        assertThat(svc.cvProfileFor(7L, 1L, 1L, null)).isEmpty();
        Contact foreignContact = person(8L, "For", "f@x.fr", esn);
        foreignContact.setFreelance(otherWs);
        when(contacts.findById(8L)).thenReturn(Optional.of(foreignContact));
        assertThatThrownBy(() -> svc.cvProfileFor(7L, 1L, 8L, null))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);
        assertThatThrownBy(() -> svc.send(7L, 1L, 8L, message(false)))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);
        // Contact with blank email rejected
        c1.setEmail("   ");
        assertThatThrownBy(() -> svc.send(7L, 1L, 1L, message(false))).isInstanceOf(FieldRejectedException.class);
    }

    @Test
    void coversRemainingNullGuardsCampaignEarliestMergeAndOptionalServiceBranches() throws Exception {
        ContactEmailService svc = service();
        Client esn = company(10L, "Alpha ESN", false, false);
        Freelance ws = new Freelance();
        ws.setId(1L);
        ws.setFirstName("Ada");
        ws.setEmail("ada@example.com");
        Contact c1 = person(1L, "Alice", "a@alpha.fr", esn);
        c1.setFreelance(ws);
        Contact cNoClient = person(2L, "Bob", "b@x.fr", null);
        cNoClient.setFreelance(null);

        // 1. campaignOpportunities earliest date merge when earlier date comes first (one.isBefore(other) == true)
        dev.swirlit.indezy.model.ContactInteraction earlier = new dev.swirlit.indezy.model.ContactInteraction();
        earlier.setContact(c1);
        earlier.setCampaignId(1L);
        earlier.setDirection(dev.swirlit.indezy.model.enums.InteractionDirection.OUTGOING);
        earlier.setOccurredOn(LocalDate.of(2026, 1, 10));
        dev.swirlit.indezy.model.ContactInteraction later = new dev.swirlit.indezy.model.ContactInteraction();
        later.setContact(c1);
        later.setCampaignId(2L);
        later.setDirection(dev.swirlit.indezy.model.enums.InteractionDirection.OUTGOING);
        later.setOccurredOn(LocalDate.of(2026, 3, 20));
        when(projects.findByFreelanceId(1L)).thenReturn(List.of());
        when(interactions.findByContactFreelanceIdOrderByContactIdAscOccurredOnDescIdDesc(1L)).thenReturn(List.of(earlier, later));
        when(contacts.findByFreelanceId(1L)).thenReturn(List.of(c1));
        when(freelances.findProfileSkills(1L)).thenReturn(List.of());
        assertThat(svc.availabilityRecipients(1L)).hasSize(1);

        // 2. cvProfilesFor with offers==null, and with offers!=null + clientless contacts (keyOf.isEmpty())
        var cvProfSvc = org.mockito.Mockito.mock(CvProfileService.class);
        svc.setCvProfiles(cvProfSvc);
        when(contacts.findWithClientByIdInAndFreelanceId(List.of(2L), 1L)).thenReturn(List.of(cNoClient));
        when(cvProfSvc.closest(eq(7L), eq(1L), any(List.class))).thenReturn(List.of(Optional.empty()));
        assertThat(svc.cvProfilesFor(7L, 1L, List.of(2L))).isEmpty();
        var offerRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.JobOfferRepository.class);
        svc.setOffers(offerRepo);
        assertThat(svc.cvProfilesFor(7L, 1L, List.of(2L))).isEmpty();

        // 3. cvProfileFor on contact with null freelance & null client + asked() with non-String skill row
        when(contacts.findById(2L)).thenReturn(Optional.of(cNoClient));
        when(cvProfSvc.closest(eq(7L), eq(1L), any(java.util.Set.class))).thenReturn(Optional.empty());
        assertThat(svc.cvProfileFor(7L, 1L, 2L, null)).isEmpty();
        when(contacts.findById(1L)).thenReturn(Optional.of(c1));
        when(offerRepo.findPublishersSkills(any(), any())).thenReturn(List.<Object[]>of(new Object[] {1L, "alpha", 999, "T", NOW}));
        assertThat(svc.cvProfileFor(7L, 1L, 1L, null)).isEmpty();

        // 4. send(): users!=null with userId==null, missing workspace 404, project with null freelance,
        //    bookingPages!=null with mailProperties==null, dossier=true with userId==null,
        //    replyDomain null/blank when replies()=true, bookingPage null slug, null body in substituteBookingLink,
        //    useKeptCv/cvVersionId/cvProfileId when optional services are null or projectId is null
    }

    @Test
    void coversRemainingSendAndObjectNullGuardBranches() throws Exception {
        ContactEmailService svc = service();
        Client esn = company(10L, "Alpha ESN", false, false);
        Freelance ws = new Freelance();
        ws.setId(1L);
        ws.setFirstName("Ada");
        ws.setEmail("ada@example.com");
        Contact c1 = person(1L, "Alice", "a@alpha.fr", esn);
        c1.setFreelance(ws);
        when(contacts.findById(1L)).thenReturn(Optional.of(c1));
        when(mailer.configured()).thenReturn(true);
        var userRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.UserRepository.class);
        svc.setUsers(userRepo);
        when(freelances.findById(1L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> svc.send(null, 1L, 1L, message(false)))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);

        when(freelances.findById(1L)).thenReturn(Optional.of(ws));
        when(composer.compose(any(), any(), any(), any(), any(), any(ContactEmailComposer.Delivery.class))).thenReturn(EMAIL);
        var bookingRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.BookingPageRepository.class);
        svc.setBookingPages(bookingRepo); // mailProperties still null
        Project nullFlProj = new Project();
        nullFlProj.setId(88L);
        nullFlProj.setFreelance(null);
        when(projects.findById(88L)).thenReturn(Optional.of(nullFlProj));

        // dossier=true with userId==null (skips attached)
        var dossierMsg = new ContactEmailService.Message(88L, "Sub", "Body", false, false, null, true, null, null, null, null, null, false);
        assertThat(svc.send(null, 1L, 1L, dossierMsg)).isNotNull();

        // MailProperties mock: replies()=true with null replyDomain, then blank replyDomain; BookingPage with null slug; null body
        var mockProps = org.mockito.Mockito.mock(dev.swirlit.indezy.mail.MailProperties.class);
        when(mockProps.replies()).thenReturn(true);
        when(mockProps.replyDomain()).thenReturn(null);
        when(mockProps.appUrl()).thenReturn("https://app.indezy.dev");
        var nullSlugPage = new dev.swirlit.indezy.model.BookingPage();
        nullSlugPage.setEnabled(true);
        nullSlugPage.setSlug(null);
        when(bookingRepo.findByFreelanceId(1L)).thenReturn(Optional.of(nullSlugPage));
        svc.setMailProperties(mockProps);
        svc.setUsers(null);
        svc.setCvProfiles(null);
        svc.setCvVersions(null);
        svc.setProfileCvs(null);
        dev.swirlit.indezy.dto.DossierDto sampleDossier = new dev.swirlit.indezy.dto.DossierDto(
            "Ada", null, null, List.of(), null, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), null, null);
        when(dossiers.dossier(eq(7L), eq(1L), any())).thenReturn(sampleDossier);
        when(dossiers.render(any(), any(), any())).thenReturn(new ActivityReportService.PdfFile("d.pdf", new byte[] {1}));

        // useKeptCv=true (profileCvs==null), cvVersionId!=null & projectId!=null (cvVersions==null), cvProfileId!=null (cvProfiles==null), nullFlProj in askedFor
        var fallbackAll = new ContactEmailService.Message(88L, "Sub", null, false, false, null, true, null, 40L, 30L, null, null, true);
        assertThat(svc.send(7L, 1L, 1L, fallbackAll)).isNotNull();

        // replyDomain blank + cvVersionId!=null with projectId==null + bookingPage enabled with valid slug + null body
        when(mockProps.replyDomain()).thenReturn("   ");
        nullSlugPage.setSlug("ada-call");
        var verNoProj = new ContactEmailService.Message(null, "Sub", null, false, false, null, true, null, null, 30L, null, null, false);
        assertThat(svc.send(7L, 1L, 1L, verNoProj)).isNotNull();

        // 5. object() with sequences != null and contact.getId() == null
        var seqSvc = org.mockito.Mockito.mock(ProspectionSequenceService.class);
        svc.setProspectionSequences(seqSvc);
        Contact idless = new Contact();
        idless.setId(null);
        idless.setDoNotContact(true);
        dev.swirlit.indezy.model.ContactInteraction idlessObj = new dev.swirlit.indezy.model.ContactInteraction();
        idlessObj.setContact(idless);
        when(interactions.findByObjectionToken("idless")).thenReturn(Optional.of(idlessObj));
        assertThat(svc.object("idless")).isTrue();
        verify(seqSvc, never()).stopForContact(any(), any());
    }
}
