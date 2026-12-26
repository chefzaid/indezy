package dev.swirlit.indezy.ai;

import dev.swirlit.indezy.exception.FieldRejectedException;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.ContactInteraction;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.InterviewStep;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.InteractionChannel;
import dev.swirlit.indezy.model.enums.InteractionDirection;
import dev.swirlit.indezy.model.enums.OfferPricingKind;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.model.enums.StepStatus;
import dev.swirlit.indezy.model.enums.WorkMode;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.service.Transactions;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MessageAndBriefAiBranchTest {

    private static Transactions immediateTx() {
        Transactions tx = mock(Transactions.class);
        when(tx.read(any())).thenAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get());
        return tx;
    }

    @Test
    void messageAiCoversPolishDraftAndContactFollowUpBranches() {
        AiService ai = mock(AiService.class);
        ProjectRepository projects = mock(ProjectRepository.class);
        UserRepository users = mock(UserRepository.class);
        ContactRepository contacts = mock(ContactRepository.class);
        ContactInteractionRepository interactions = mock(ContactInteractionRepository.class);

        MessageAiService service = new MessageAiService(ai, immediateTx(), projects);
        assertThatThrownBy(() -> service.draftContactFollowUp(1L, 10L, DocumentLanguage.FR))
            .isInstanceOf(ResourceNotFoundException.class);

        when(ai.structured(any(), eq(AiFeature.MESSAGE), any(), any(), eq(MessageAiService.Draft.class), anyLong(), any()))
            .thenReturn(new MessageAiService.Draft("Sub {{name}}", "Hello {{name}}"));
        for (MessageAiService.Tone tone : MessageAiService.Tone.values()) {
            assertThat(service.polish(1L, "Sub {{ name }}", "Hi {{name}}", tone).body()).contains("{{name}}");
        }
        when(ai.structured(any(), eq(AiFeature.MESSAGE), any(), any(), eq(MessageAiService.Draft.class), anyLong(), any()))
            .thenReturn(new MessageAiService.Draft("Sub", "Dropped var"));
        assertThatThrownBy(() -> service.polish(1L, "Sub", "Hi {{name}}", MessageAiService.Tone.KEEP))
            .isInstanceOf(InvalidStateException.class);
        when(ai.structured(any(), eq(AiFeature.MESSAGE), any(), any(), eq(MessageAiService.Draft.class), anyLong(), any()))
            .thenReturn(new MessageAiService.Draft("Sub", "   "));
        assertThatThrownBy(() -> service.polish(1L, "Sub", "Hi", MessageAiService.Tone.KEEP))
            .isInstanceOf(InvalidStateException.class);
    }

    @Test
    void messageAiCoversProjectDraftAndContactFollowUpBranches() {
        AiService ai = mock(AiService.class);
        ProjectRepository projects = mock(ProjectRepository.class);
        UserRepository users = mock(UserRepository.class);
        ContactRepository contacts = mock(ContactRepository.class);
        ContactInteractionRepository interactions = mock(ContactInteractionRepository.class);

        MessageAiService service = new MessageAiService(ai, immediateTx(), projects);
        service.setContextRepositories(users, contacts, interactions);

        Freelance freelance = new Freelance();
        freelance.setId(1L);
        freelance.setFirstName("Zaid");
        freelance.setLastName("Dev");
        freelance.setEmail("z@ex.com");
        freelance.setAvailabilityDate(LocalDate.of(2026, 11, 1));
        User user = new User();
        user.setId(1L);
        user.setEmail("z@ex.com");
        user.setTargetDailyRate(700);
        user.setSkills(List.of("Java", "Spring"));
        Client client = new Client();
        client.setId(5L);
        client.setCompanyName("ClientCorp");
        Client esn = new Client();
        esn.setId(6L);
        esn.setCompanyName("EsnCorp");
        InterviewStep dated = new InterviewStep();
        dated.setTitle("Tech");
        dated.setStatus(StepStatus.VALIDATED);
        dated.setDate(LocalDateTime.of(2026, 10, 10, 14, 0));
        InterviewStep undated = new InterviewStep();
        undated.setTitle("Final");
        undated.setStatus(StepStatus.WAITING_FEEDBACK);

        Project forfaitProject = new Project();
        forfaitProject.setId(20L);
        forfaitProject.setRole("Portal");
        forfaitProject.setFreelance(freelance);
        forfaitProject.setMiddleman(esn);
        forfaitProject.setClient(client);
        forfaitProject.setPricingKind(OfferPricingKind.FORFAIT);
        forfaitProject.setFixedBudget(15000);
        forfaitProject.setStatus(ProjectStatus.INTERVIEW);
        forfaitProject.setSteps(List.of(dated, undated));

        Project regieProject = new Project();
        regieProject.setId(21L);
        regieProject.setRole("API");
        regieProject.setFreelance(freelance);
        regieProject.setClient(client);
        regieProject.setPricingKind(OfferPricingKind.REGIE);
        regieProject.setDailyRate(650);
        regieProject.setStatus(ProjectStatus.CONTACT);

        Project bareProject = new Project();
        bareProject.setId(22L);
        bareProject.setRole("Bare");
        bareProject.setStatus(ProjectStatus.CONTACT);

        ContactInteraction exchange = new ContactInteraction();
        exchange.setOccurredOn(LocalDate.of(2026, 10, 5));
        exchange.setDirection(InteractionDirection.OUTGOING);
        exchange.setChannel(InteractionChannel.EMAIL);
        exchange.setSummary("Sent CV");

        when(projects.findById(20L)).thenReturn(Optional.of(forfaitProject));
        when(projects.findById(21L)).thenReturn(Optional.of(regieProject));
        when(projects.findById(22L)).thenReturn(Optional.of(bareProject));
        when(users.findById(1L)).thenReturn(Optional.of(user));
        when(users.findByEmail("z@ex.com")).thenReturn(Optional.of(user));
        when(interactions.findByProjectIdOrderByOccurredOnDescIdDesc(20L)).thenReturn(List.of(exchange));
        when(interactions.findByProjectIdOrderByOccurredOnDescIdDesc(21L)).thenReturn(List.of());
        when(interactions.findByProjectIdOrderByOccurredOnDescIdDesc(22L)).thenReturn(List.of());
        when(ai.structured(any(), eq(AiFeature.MESSAGE), any(), any(), eq(MessageAiService.Draft.class), anyLong(), any()))
            .thenReturn(new MessageAiService.Draft(" Subject ", " Body "));

        assertThat(service.draft(1L, 20L, MessageAiService.Kind.APPLICATION, DocumentLanguage.EN, "Mention Java").subject())
            .isEqualTo("Subject");
        assertThat(service.draft(null, 21L, MessageAiService.Kind.FOLLOW_UP, DocumentLanguage.FR, "   ").body()).isEqualTo("Body");
        assertThat(service.draft(null, 22L, MessageAiService.Kind.THANK_YOU, DocumentLanguage.FR, null).body()).isEqualTo("Body");
        assertThat(service.draft(1L, 20L, MessageAiService.Kind.DECLINE, DocumentLanguage.FR, "Polite").body()).isEqualTo("Body");
        assertContactFollowUp(service, contacts, interactions, client, freelance, exchange);
    }

    private static void assertContactFollowUp(MessageAiService service, ContactRepository contacts,
                                              ContactInteractionRepository interactions, Client client,
                                              Freelance freelance, ContactInteraction exchange) {
        Contact contact = new Contact();
        contact.setId(30L);
        contact.setFirstName("Claire");
        contact.setLastName("Dupont");
        contact.setJobTitle("Lead");
        contact.setClient(client);
        contact.setFreelance(freelance);
        when(contacts.findById(30L)).thenReturn(Optional.of(contact));
        when(interactions.findByContactIdOrderByOccurredOnDescIdDesc(30L)).thenReturn(List.of(exchange));
        assertThat(service.draftContactFollowUp(1L, 30L, DocumentLanguage.EN).subject()).isEqualTo("Subject");

        Contact bareContact = new Contact();
        bareContact.setId(31L);
        bareContact.setFirstName("Luc");
        bareContact.setLastName("Roux");
        bareContact.setFreelance(freelance);
        when(contacts.findById(31L)).thenReturn(Optional.of(bareContact));
        when(interactions.findByContactIdOrderByOccurredOnDescIdDesc(31L)).thenReturn(List.of());
        assertThat(service.draftContactFollowUp(null, 31L, DocumentLanguage.FR).body()).isEqualTo("Body");
    }

    @Test
    void offerBriefAndPostingAiCoverAllSanitizationAndPdfBranches() throws Exception {
        AiService ai = mock(AiService.class);
        OfferBriefAiService briefService = new OfferBriefAiService(ai);

        OfferBriefAiService.Reading forfaitReading = new OfferBriefAiService.Reading(
            null, 0, 0, 10, null, List.of("Île-de-France"), "2026-12-01", 100, "  \"Java\" (Spring)  ",
            List.of("crypto"), null, 600_000, 10_000, true, true);
        OfferBriefAiService.Brief b1 = OfferBriefAiService.brief(forfaitReading);
        assertThat(b1.pricingKind()).isEqualTo(OfferPricingKind.FORFAIT);
        assertThat(b1.budgetMin()).isEqualTo(500_000);
        assertThat(b1.minRemoteDays()).isEqualTo(5);
        assertThat(b1.durationMin()).isEqualTo(60);
        assertThat(b1.q()).isEqualTo("Java Spring");
        assertThat(b1.hideSuspicious()).isTrue();
        assertThat(b1.withRateOnly()).isTrue();

        OfferBriefAiService.Reading regieReading = new OfferBriefAiService.Reading(
            List.of("Java"), 500, 900, 0, List.of(WorkMode.REMOTE), List.of(), "bad-date", 0, " \"\" ",
            List.of(), OfferPricingKind.REGIE, 0, 0, false, false);
        when(ai.structured(any(), eq(AiFeature.POSTING), any(), any(), eq(OfferBriefAiService.Reading.class), anyLong(), any()))
            .thenReturn(regieReading);
        OfferBriefAiService.Brief b2 = briefService.read(1L, "Java remote");
        assertThat(b2.pricingKind()).isEqualTo(OfferPricingKind.REGIE);
        assertThat(b2.startBefore()).isNull();
        assertThat(b2.q()).isNull();
        assertThat(b2.hideSuspicious()).isNull();

        PostingAiService postingService = new PostingAiService(ai);
        assertThatThrownBy(() -> postingService.read(1L, "x".repeat(PostingAiService.TEXT_MAX + 1)))
            .isInstanceOf(IllegalArgumentException.class);
        when(ai.structured(any(), eq(AiFeature.POSTING), any(), any(), eq(PostingAiService.Reading.class), anyLong(), any()))
            .thenReturn(new PostingAiService.Reading(" ", "Acme", true, null, 0, null, 12000, null, "Paris",
                WorkMode.HYBRID, 8, "invalid", 0, "Summary"));
        PostingAiService.Posting p1 = postingService.read(1L, "Mission forfait");
        assertThat(p1.pricingKind()).isEqualTo(OfferPricingKind.FORFAIT);
        assertThat(p1.remoteDaysPerMonth()).isEqualTo(20);
        assertThat(p1.startDate()).isNull();

        when(ai.structured(any(), eq(AiFeature.POSTING), any(), any(), eq(PostingAiService.Reading.class), anyLong(), any()))
            .thenReturn(new PostingAiService.Reading("Dev", "", false, "End", 650, OfferPricingKind.REGIE, 0,
                List.of("Java", " "), "", WorkMode.REMOTE, 0, "2026-11-01", 6, ""));
        PostingAiService.Posting p2 = postingService.read(1L, "Mission regie");
        assertThat(p2.pricingKind()).isEqualTo(OfferPricingKind.REGIE);
        assertThat(p2.startDate()).isEqualTo(LocalDate.of(2026, 11, 1));
        assertThat(p2.remoteDaysPerMonth()).isNull();

        assertThatThrownBy(() -> PostingAiService.pdfText(new byte[0])).isInstanceOf(FieldRejectedException.class);
        assertThatThrownBy(() -> PostingAiService.pdfText(new byte[PostingAiService.PDF_MAX_BYTES + 1]))
            .isInstanceOf(FieldRejectedException.class);
        assertThatThrownBy(() -> PostingAiService.pdfText("not a pdf".getBytes())).isInstanceOf(FieldRejectedException.class);

        ByteArrayOutputStream blankPdf = new ByteArrayOutputStream();
        try (PDDocument doc = new PDDocument()) {
            doc.addPage(new PDPage());
            doc.save(blankPdf);
        }
        assertThatThrownBy(() -> PostingAiService.pdfText(blankPdf.toByteArray())).isInstanceOf(FieldRejectedException.class);

        ByteArrayOutputStream encryptedPdf = new ByteArrayOutputStream();
        try (PDDocument doc = new PDDocument()) {
            doc.addPage(new PDPage());
            doc.protect(new StandardProtectionPolicy("owner", "user", new AccessPermission()));
            doc.save(encryptedPdf);
        }
        assertThatThrownBy(() -> PostingAiService.pdfText(encryptedPdf.toByteArray())).isInstanceOf(FieldRejectedException.class);

        ByteArrayOutputStream longPdf = new ByteArrayOutputStream();
        try (PDDocument doc = new PDDocument()) {
            PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            String line = "Java Spring Boot Freelance Mission ".repeat(6);
            for (int p = 0; p < 5; p++) {
                PDPage page = new PDPage();
                doc.addPage(page);
                try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                    cs.beginText();
                    cs.setFont(font, 8);
                    cs.newLineAtOffset(10, 750);
                    for (int l = 0; l < 30; l++) {
                        cs.showText(line);
                        cs.newLineAtOffset(0, -10);
                    }
                    cs.endText();
                }
            }
            doc.save(longPdf);
        }
        PostingAiService.PdfText extracted = PostingAiService.pdfText(longPdf.toByteArray());
        assertThat(extracted.cut()).isTrue();
        assertThat(extracted.text()).hasSize(PostingAiService.TEXT_MAX);

        // Owner-password-only encrypted PDF (empty user password -> opens, then document.isEncrypted() triggers)
        ByteArrayOutputStream ownerEnc = new ByteArrayOutputStream();
        try (PDDocument doc = new PDDocument()) {
            doc.addPage(new PDPage());
            doc.protect(new StandardProtectionPolicy("owner", "", new AccessPermission()));
            doc.save(ownerEnc);
        }
        assertThatThrownBy(() -> PostingAiService.pdfText(ownerEnc.toByteArray())).isInstanceOf(FieldRejectedException.class);

        // PostingAiService: both fixedBudget > 0 and dailyRate > 0 -> REGIE; null and blank startDate
        when(ai.structured(any(), eq(AiFeature.POSTING), any(), any(), eq(PostingAiService.Reading.class), anyLong(), any()))
            .thenReturn(new PostingAiService.Reading("Dev", "Co", false, null, 600, null, 10000, null, "Paris",
                WorkMode.REMOTE, 0, null, 6, "Sum"))
            .thenReturn(new PostingAiService.Reading("Dev", "Co", false, null, 600, null, 0, null, "Paris",
                WorkMode.REMOTE, 0, "   ", 6, "Sum"));
        assertThat(postingService.read(1L, "Both").pricingKind()).isEqualTo(OfferPricingKind.REGIE);
        assertThat(postingService.read(1L, "BlankDate").startDate()).isNull();

        // OfferBriefAiService: budgetMax-only, budget + rateMin > 0, budget + rateMax > 0, and blank startBefore
        assertThat(OfferBriefAiService.brief(new OfferBriefAiService.Reading(
            null, 0, 0, 0, null, null, "   ", 0, null, null, null, 0, 5000, false, false)).pricingKind())
            .isEqualTo(OfferPricingKind.FORFAIT);
        assertThat(OfferBriefAiService.brief(new OfferBriefAiService.Reading(
            null, 600, 0, 0, null, null, null, 0, null, null, null, 5000, 0, false, false)).pricingKind())
            .isNull();
        assertThat(OfferBriefAiService.brief(new OfferBriefAiService.Reading(
            null, 0, 700, 0, null, null, null, 0, null, null, null, 5000, 0, false, false)).pricingKind())
            .isNull();
    }

    @Test
    void messageAiCoversNoInteractionsNullFixedBudgetZeroDailyRateAndNullFreelanceEmail() {
        AiService ai = mock(AiService.class);
        ProjectRepository projects = mock(ProjectRepository.class);
        UserRepository users = mock(UserRepository.class);
        ContactRepository contacts = mock(ContactRepository.class);
        MessageAiService service = new MessageAiService(ai, immediateTx(), projects);
        service.setContextRepositories(users, contacts, null);

        Freelance noEmailFl = new Freelance();
        noEmailFl.setFirstName("Sam");
        noEmailFl.setEmail(null);

        Project forfaitNullBudget = new Project();
        forfaitNullBudget.setId(40L);
        forfaitNullBudget.setRole("Site");
        forfaitNullBudget.setPricingKind(OfferPricingKind.FORFAIT);
        forfaitNullBudget.setFixedBudget(null);
        forfaitNullBudget.setDailyRate(0);
        forfaitNullBudget.setFreelance(noEmailFl);

        when(projects.findById(40L)).thenReturn(Optional.of(forfaitNullBudget));
        when(ai.structured(any(), eq(AiFeature.MESSAGE), any(), any(), eq(MessageAiService.Draft.class), anyLong(), any()))
            .thenReturn(new MessageAiService.Draft("Hi", "Body"));
        assertThat(service.draft(null, 40L, MessageAiService.Kind.APPLICATION, DocumentLanguage.FR, null).subject()).isEqualTo("Hi");

        Contact contact = new Contact();
        contact.setId(41L);
        contact.setFirstName("Tom");
        contact.setFreelance(noEmailFl);
        when(contacts.findById(41L)).thenReturn(Optional.of(contact));
        assertThat(service.draftContactFollowUp(null, 41L, DocumentLanguage.FR).subject()).isEqualTo("Hi");
    }
}
