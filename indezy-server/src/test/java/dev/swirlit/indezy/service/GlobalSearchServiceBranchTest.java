package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.GlobalSearchResultDto;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.ContactInteraction;
import dev.swirlit.indezy.model.CvProfile;
import dev.swirlit.indezy.model.EmailTemplate;
import dev.swirlit.indezy.model.Expense;
import dev.swirlit.indezy.model.Invoice;
import dev.swirlit.indezy.model.InvoiceLine;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.PurchaseOrder;
import dev.swirlit.indezy.model.Quote;
import dev.swirlit.indezy.model.Source;
import dev.swirlit.indezy.model.Training;
import dev.swirlit.indezy.model.enums.ComplianceDocumentType;
import dev.swirlit.indezy.model.enums.ExpenseCategory;
import dev.swirlit.indezy.model.enums.SourceType;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ComplianceDocumentRepository;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.CvProfileRepository;
import dev.swirlit.indezy.repository.EmailTemplateRepository;
import dev.swirlit.indezy.repository.ExpenseRepository;
import dev.swirlit.indezy.repository.InvoiceRepository;
import dev.swirlit.indezy.repository.ProjectNoteRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.PurchaseOrderRepository;
import dev.swirlit.indezy.repository.QuoteRepository;
import dev.swirlit.indezy.repository.SourceRepository;
import dev.swirlit.indezy.repository.TrainingRepository;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class GlobalSearchServiceBranchTest {

    @Test
    void coversNullOptionalReposAndQueryValidation() {
        ProjectRepository projects = mock(ProjectRepository.class);
        ClientRepository clients = mock(ClientRepository.class);
        ContactRepository contacts = mock(ContactRepository.class);
        ProjectNoteRepository notes = mock(ProjectNoteRepository.class);
        NetworkSearchService network = mock(NetworkSearchService.class);
        GlobalSearchService service = new GlobalSearchService(projects, clients, contacts, notes, network);

        assertThatThrownBy(() -> service.search(1L, 1L, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.search(1L, 1L, "a")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.search(1L, 1L, "   ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.search(1L, 1L, "a".repeat(101))).isInstanceOf(IllegalArgumentException.class);

        when(clients.findByFreelanceId(1L)).thenReturn(List.of());
        when(projects.findByFreelanceId(1L)).thenReturn(List.of());
        when(contacts.findByFreelanceId(1L)).thenReturn(List.of());
        when(notes.findByFreelanceId(1L)).thenReturn(List.of());
        when(network.search(any(), any(), anyInt())).thenReturn(NetworkSearchService.Found.NOTHING);

        GlobalSearchResultDto empty = service.search(1L, 1L, "java");
        assertThat(empty.invoices()).isEmpty();
        assertThat(empty.emailTemplates()).isEmpty();
    }

    @Test
    void coversAllTenOptionalRepositoriesAndFallbackTitles() {
        ProjectRepository projects = mock(ProjectRepository.class);
        ClientRepository clients = mock(ClientRepository.class);
        ContactRepository contacts = mock(ContactRepository.class);
        ProjectNoteRepository notes = mock(ProjectNoteRepository.class);
        NetworkSearchService network = mock(NetworkSearchService.class);
        GlobalSearchService service = new GlobalSearchService(projects, clients, contacts, notes, network);

        InvoiceRepository invoices = mock(InvoiceRepository.class);
        QuoteRepository quotes = mock(QuoteRepository.class);
        ExpenseRepository expenses = mock(ExpenseRepository.class);
        SourceRepository sources = mock(SourceRepository.class);
        PurchaseOrderRepository orders = mock(PurchaseOrderRepository.class);
        TrainingRepository trainings = mock(TrainingRepository.class);
        ComplianceDocumentRepository docs = mock(ComplianceDocumentRepository.class);
        ContactInteractionRepository interactions = mock(ContactInteractionRepository.class);
        CvProfileRepository cvProfiles = mock(CvProfileRepository.class);
        EmailTemplateRepository templates = mock(EmailTemplateRepository.class);
        service.setInvoices(invoices);
        service.setQuotes(quotes);
        service.setExpenses(expenses);
        service.setSources(sources);
        service.setPurchaseOrders(orders);
        service.setTrainings(trainings);
        service.setComplianceDocuments(docs);
        service.setContactInteractions(interactions);
        service.setCvProfiles(cvProfiles);
        service.setEmailTemplates(templates);

        Client c = new Client();
        c.setId(1L);
        c.setCompanyName("Acme");
        Client noId = new Client();
        noId.setCompanyName("NoId");
        when(clients.findByFreelanceId(1L)).thenReturn(List.of(c, noId));
        when(projects.findByFreelanceId(1L)).thenReturn(List.of());
        when(contacts.findByFreelanceId(1L)).thenReturn(List.of());
        when(notes.findByFreelanceId(1L)).thenReturn(List.of());
        when(network.search(any(), any(), anyInt())).thenReturn(NetworkSearchService.Found.NOTHING);

        stubBillingAndExpenses(invoices, quotes, expenses);
        stubSecondaryRepos(sources, orders, trainings, docs, interactions, cvProfiles, templates);

        GlobalSearchResultDto res = service.search(1L, 1L, "java");
        assertThat(res.invoices()).hasSize(2);
        assertThat(res.quotes()).hasSize(2);
        assertThat(res.expenses()).hasSize(3);
        assertThat(res.sources()).hasSize(2);
        assertThat(res.purchaseOrders()).hasSize(2);
        assertThat(res.trainings()).hasSize(1);
        assertThat(res.documents()).hasSize(2);
        assertThat(res.interactions()).hasSize(2);
        assertThat(res.cvProfiles()).hasSize(1);
        assertThat(res.emailTemplates()).hasSize(1);
    }

    private static void stubBillingAndExpenses(InvoiceRepository invoices, QuoteRepository quotes, ExpenseRepository expenses) {
        Invoice inv1 = new Invoice();
        inv1.setId(1L);
        inv1.setNumber("INV-JAVA");
        inv1.setClientId(1L);
        Invoice inv2 = new Invoice();
        inv2.setId(2L);
        inv2.setNumber("   ");
        inv2.setNotes("java fallback");
        inv2.setLines(List.of(new InvoiceLine()));
        when(invoices.findByFreelanceIdOrderByCreatedAtDesc(1L)).thenReturn(List.of(inv1, inv2));

        Quote q1 = new Quote();
        q1.setId(1L);
        q1.setNumber("Q-JAVA");
        q1.setClientId(1L);
        Quote q2 = new Quote();
        q2.setId(2L);
        q2.setNumber("  ");
        q2.setTerms("java terms");
        when(quotes.findByFreelanceIdOrderByCreatedAtDesc(1L)).thenReturn(List.of(q1, q2));

        Expense e1 = new Expense();
        e1.setId(1L);
        e1.setLabel("Java Conf");
        e1.setCategory(ExpenseCategory.TRAVEL);
        e1.setProjectRole("Lead");
        e1.setSpentOn(LocalDate.of(2026, 10, 1));
        Expense e2 = new Expense();
        e2.setId(2L);
        e2.setLabel("   ");
        e2.setCategory(ExpenseCategory.EQUIPMENT);
        e2.setProjectRole("Java Role");
        Expense e3 = new Expense();
        e3.setId(3L);
        e3.setNotes("java bare");
        e3.setSpentOn(LocalDate.of(2026, 10, 2));
        when(expenses.findByFreelanceIdOrderBySpentOnDescIdDesc(1L)).thenReturn(List.of(e1, e2, e3));
    }

    private static void stubSecondaryRepos(SourceRepository sources, PurchaseOrderRepository orders,
                                           TrainingRepository trainings, ComplianceDocumentRepository docs,
                                           ContactInteractionRepository interactions, CvProfileRepository cvProfiles,
                                           EmailTemplateRepository templates) {
        Source s1 = new Source();
        s1.setId(1L);
        s1.setName("JavaBoard");
        s1.setType(SourceType.JOB_BOARD);
        Source s2 = new Source();
        s2.setId(2L);
        s2.setName("Other");
        s2.setNotes("java");
        when(sources.findByFreelanceId(1L)).thenReturn(List.of(s1, s2));

        Project proj = new Project();
        proj.setId(10L);
        proj.setRole("Java Lead");
        PurchaseOrder po1 = new PurchaseOrder();
        po1.setId(1L);
        po1.setNumber("PO-1");
        po1.setProject(proj);
        PurchaseOrder po2 = new PurchaseOrder();
        po2.setId(2L);
        po2.setNumber("PO-JAVA");
        when(orders.findByProjectFreelanceIdOrderByIdAsc(1L)).thenReturn(List.of(po1, po2));

        Training tr = new Training();
        tr.setId(1L);
        tr.setTitle("Java 25");
        tr.setProvider("Oracle");
        when(trainings.findByFreelanceIdOrderByStartsOnDescIdDesc(1L)).thenReturn(List.of(tr));

        ComplianceDocumentRepository.Summary d1 = mock(ComplianceDocumentRepository.Summary.class);
        when(d1.getId()).thenReturn(1L);
        when(d1.getLabel()).thenReturn("Java Cert");
        when(d1.getFileName()).thenReturn("cert.pdf");
        when(d1.getType()).thenReturn(ComplianceDocumentType.OTHER);
        ComplianceDocumentRepository.Summary d2 = mock(ComplianceDocumentRepository.Summary.class);
        when(d2.getId()).thenReturn(2L);
        when(d2.getLabel()).thenReturn("  ");
        when(d2.getFileName()).thenReturn("java-doc.pdf");
        when(docs.findSummaries(1L)).thenReturn(List.of(d1, d2));

        Contact ct = new Contact();
        ct.setId(5L);
        ct.setFirstName("Alice");
        ct.setLastName("Java");
        ContactInteraction i1 = new ContactInteraction();
        i1.setContact(ct);
        i1.setProject(proj);
        i1.setOccurredOn(LocalDate.of(2026, 10, 1));
        i1.setSummary("Discussed java");
        ContactInteraction i2 = new ContactInteraction();
        i2.setContact(ct);
        i2.setSummary("No project java");
        ContactInteraction iNoContact = new ContactInteraction();
        when(interactions.findByContactFreelanceIdOrderByContactIdAscOccurredOnDescIdDesc(1L))
            .thenReturn(List.of(i1, i2, iNoContact));

        CvProfile active = new CvProfile();
        active.setId(1L);
        active.setName("Java CV");
        CvProfile archived = new CvProfile();
        archived.setId(2L);
        archived.setName("Java Old");
        archived.setArchived(true);
        when(cvProfiles.findByFreelanceIdOrderByCreatedAtAscIdAsc(1L)).thenReturn(List.of(active, archived));

        EmailTemplate tpl = new EmailTemplate();
        tpl.setId(1L);
        tpl.setName("Java Pitch");
        tpl.setSubject("Hello");
        tpl.setBody("Body");
        when(templates.findByFreelanceIdOrderByNameAsc(1L)).thenReturn(List.of(tpl));
    }

    @Test
    void coversCombiningMarksQuerySourcesNullDocTitleNonMatchingHitsCrossFieldAndExcerptEdges() {
        ProjectRepository projects = mock(ProjectRepository.class);
        ClientRepository clients = mock(ClientRepository.class);
        ContactRepository contacts = mock(ContactRepository.class);
        ProjectNoteRepository notes = mock(ProjectNoteRepository.class);
        NetworkSearchService network = mock(NetworkSearchService.class);
        GlobalSearchService service = new GlobalSearchService(projects, clients, contacts, notes, network);

        PurchaseOrderRepository orders = mock(PurchaseOrderRepository.class);
        ComplianceDocumentRepository docs = mock(ComplianceDocumentRepository.class);
        ContactInteractionRepository interactions = mock(ContactInteractionRepository.class);
        service.setPurchaseOrders(orders);
        service.setComplianceDocuments(docs);
        service.setContactInteractions(interactions);

        // Two combining marks: typed length >= 2 but words() is empty -> IllegalArgumentException
        assertThatThrownBy(() -> service.search(1L, 1L, "\u0301\u0302")).isInstanceOf(IllegalArgumentException.class);

        when(clients.findByFreelanceId(1L)).thenReturn(List.of());
        when(contacts.findByFreelanceId(1L)).thenReturn(List.of());
        when(notes.findByFreelanceId(1L)).thenReturn(List.of());
        when(network.search(any(), any(), anyInt())).thenReturn(NetworkSearchService.Found.NOTHING);

        Source src = new Source();
        src.setName("JavaSrc");
        Project pWithSrc = new Project();
        pWithSrc.setId(1L);
        pWithSrc.setRole("Architect");
        pWithSrc.setSource(src);
        Project pNoSrc = new Project();
        pNoSrc.setId(2L);
        pNoSrc.setRole("Java Dev");
        when(projects.findByFreelanceId(1L)).thenReturn(List.of(pWithSrc, pNoSrc));

        // Non-matching PO
        PurchaseOrder poMiss = new PurchaseOrder();
        poMiss.setId(9L);
        poMiss.setNumber("PO-UNRELATED");
        when(orders.findByProjectFreelanceIdOrderByIdAsc(1L)).thenReturn(List.of(poMiss));

        // Document with null label & null fileName falling back to typeName ("OTHER"), matching "other"
        ComplianceDocumentRepository.Summary docNullTitle = mock(ComplianceDocumentRepository.Summary.class);
        when(docNullTitle.getId()).thenReturn(3L);
        when(docNullTitle.getLabel()).thenReturn(null);
        when(docNullTitle.getFileName()).thenReturn(null);
        when(docNullTitle.getType()).thenReturn(ComplianceDocumentType.OTHER);
        when(docs.findSummaries(1L)).thenReturn(List.of(docNullTitle));

        // Interaction with no project, non-null occurredOn (matching), plus a non-matching interaction
        Contact ct = new Contact();
        ct.setId(5L);
        ct.setFirstName("Bob");
        ct.setLastName("Smith");
        ContactInteraction iDated = new ContactInteraction();
        iDated.setContact(ct);
        iDated.setOccurredOn(LocalDate.of(2026, 10, 5));
        iDated.setSummary("other topic");
        ContactInteraction iMiss = new ContactInteraction();
        iMiss.setContact(ct);
        iMiss.setSummary("unrelated");
        when(interactions.findByContactFreelanceIdOrderByContactIdAscOccurredOnDescIdDesc(1L))
            .thenReturn(List.of(iDated, iMiss));

        GlobalSearchResultDto res = service.search(1L, 1L, "other");
        assertThat(res.documents()).singleElement().satisfies(h -> assertThat(h.title()).isEqualTo("OTHER"));
        assertThat(res.interactions()).singleElement().satisfies(h -> assertThat(h.subtitle()).isEqualTo("2026-10-05"));
        assertThat(res.purchaseOrders()).isEmpty();

        GlobalSearchResultDto javaRes = service.search(1L, 1L, "java");
        assertThat(javaRes.projects()).hasSize(2);

        // Cross-field hit where TWO words match in fields >= 2 (second word sees excerptIndex >= 0)
        var cross = GlobalSearchService.hit(GlobalSearchService.words("alpha beta"), 1L,
            "Title", "Subtitle", "Title", "Subtitle", "alpha", "beta");
        assertThat(cross).isNotNull();
        assertThat(cross.excerpt()).isEqualTo("alpha");

        // Excerpt edge cases:
        // 1) Decomposed accent makes folded.length() != line.length() -> at = 0
        assertThat(GlobalSearchService.excerpt("De\u0301veloppeur Java", "java")).contains("Java");
        // 2) start > 0 with NO spaces anywhere in text (space < 0) AND end < line.length() with space <= at
        String noSpaces = "a".repeat(60) + "kafka" + "b".repeat(160);
        assertThat(GlobalSearchService.excerpt(noSpaces, "kafka")).startsWith("…").endsWith("…").contains("kafka");
        // 3) start > 0 with first space AFTER `at` (space >= at)
        String spaceOnlyAfterAt = "a".repeat(60) + "kafka " + "b".repeat(160);
        assertThat(GlobalSearchService.excerpt(spaceOnlyAfterAt, "kafka")).startsWith("…").contains("kafka");
    }
}
