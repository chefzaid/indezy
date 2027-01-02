package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.ContactImportResultDto;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ContactImportServiceTest {

    @Mock
    private ClientRepository clientRepository;

    @Mock
    private ContactRepository contactRepository;

    @InjectMocks
    private ContactImportService contactImportService;

    private Client client;

    @BeforeEach
    void setUp() {
        Freelance freelance = new Freelance();
        freelance.setId(1L);
        client = new Client();
        client.setId(5L);
        client.setFreelance(freelance);
    }

    @Test
    void parseReadsCsvColumnsIncludingQuotedCommas() {
        String csv = """
            First Name,Last Name,Email,Phone
            Marie,Dubois,marie@x.com,+33 1 23
            "Anne","Smith, Jr.",anne@y.com,
            """;

        List<ContactImportService.ParsedContact> parsed = contactImportService.parse(csv);

        assertThat(parsed).hasSize(2);
        assertThat(parsed.get(0)).extracting(
            ContactImportService.ParsedContact::firstName,
            ContactImportService.ParsedContact::lastName,
            ContactImportService.ParsedContact::email,
            ContactImportService.ParsedContact::phone)
            .containsExactly("Marie", "Dubois", "marie@x.com", "+33 1 23");
        assertThat(parsed.get(1).lastName()).isEqualTo("Smith, Jr.");
    }

    private static List<String> row(ContactImportService.ParsedContact contact) {
        return java.util.Arrays.asList(contact.firstName(), contact.lastName(), contact.email(), contact.phone());
    }

    @Test
    void readsAGoogleContactsExportTheValueColumnsRatherThanTheirLabels() {
        String csv = """
            First Name,Middle Name,Last Name,E-mail 1 - Label,E-mail 1 - Value,Phone 1 - Label,Phone 1 - Value
            Léa,,Martin,* Work,lea@acme.fr,Mobile,+33 6 11 22 33 44
            """;

        assertThat(contactImportService.parse(csv)).singleElement().extracting(ContactImportServiceTest::row)
            .isEqualTo(List.of("Léa", "Martin", "lea@acme.fr", "+33 6 11 22 33 44"));
    }

    @Test
    void readsAnOutlookExportItsEmailHeaderHyphenated() {
        String csv = """
            First Name,Last Name,E-mail Address,Mobile Phone
            Paul,Durand,paul@banque.fr,06 12 34 56 78
            """;

        assertThat(contactImportService.parse(csv)).singleElement().extracting(ContactImportServiceTest::row)
            .isEqualTo(List.of("Paul", "Durand", "paul@banque.fr", "06 12 34 56 78"));
    }

    @Test
    void readsAFrenchExcelExportSeparatedBySemicolonsWithFrenchHeaders() {
        String csv = "\uFEFFPrénom;Nom;Courriel;Téléphone\n\"Inès\";\"Bernard; RH\";ines@esn.fr;01 23 45 67 89\nJean;;jean@esn.fr;\n";

        assertThat(contactImportService.parse(csv)).extracting(ContactImportServiceTest::row).containsExactly(
            List.of("Inès", "Bernard; RH", "ines@esn.fr", "01 23 45 67 89"), java.util.Arrays.asList("Jean", null, "jean@esn.fr", ""));
    }

    @Test
    void readsLinkedInConnectionsCsvWithNotesPreambleAndFrenchLastNameVariant() {
        String linkedin = """
            Notes:
            "When exporting your connection data, you may notice that some of the email addresses are missing."

            First Name,Last Name,URL,Email Address,Company,Position,Connected On
            Claire,Moreau,https://www.linkedin.com/in/claire,claire@acme.fr,Acme,VP Engineering,20 Dec 2026
            """;
        List<ContactImportService.ParsedContact> parsedLinkedIn = contactImportService.parse(linkedin);
        assertThat(parsedLinkedIn).singleElement().satisfies(contact -> {
            assertThat(contact.firstName()).isEqualTo("Claire");
            assertThat(contact.lastName()).isEqualTo("Moreau");
            assertThat(contact.email()).isEqualTo("claire@acme.fr");
            assertThat(contact.jobTitle()).isEqualTo("VP Engineering");
        });

        String frenchVariant = "Prénom;Nom de famille;Nom de l'entreprise;Email\nLucas;Martin;Capgemini;lucas@cap.fr\n";
        List<ContactImportService.ParsedContact> parsedFrench = contactImportService.parse(frenchVariant);
        assertThat(parsedFrench).singleElement().extracting(ContactImportServiceTest::row)
            .isEqualTo(List.of("Lucas", "Martin", "lucas@cap.fr", ""));
    }

    @Test
    void splitsAWholeNameColumnWhenNoFirstNameIsGiven() {
        String csv = "Name\tEmail Address\nMarie Curie\tmarie@lab.fr\n";

        assertThat(contactImportService.parse(csv)).singleElement().extracting(ContactImportServiceTest::row)
            .isEqualTo(List.of("Marie", "Curie", "marie@lab.fr", ""));
    }

    @Test
    void readsAnAppleVcardItsGroupedFoldedAndEscapedLines() {
        String vcard = "BEGIN:VCARD\r\nVERSION:3.0\r\nN;CHARSET=UTF-8:Durand\\, fils;Jean-Pierre;;;\r\nFN:Jean-Pierre Durand\r\n" +
            "item1.EMAIL;type=INTERNET;type=pref:jean-pierre.durand@une-tres-longue-\r\n adresse.fr\r\nitem2.TEL;type=CELL:+33 6 00 00 00 01\r\n" +
            "END:VCARD\r\n";

        assertThat(contactImportService.parse(vcard)).singleElement().extracting(ContactImportServiceTest::row)
            .isEqualTo(List.of("Jean-Pierre", "Durand, fils", "jean-pierre.durand@une-tres-longue-adresse.fr", "+33 6 00 00 00 01"));
    }

    @Test
    void parseReadsVcardEntries() {
        String vcard = """
            BEGIN:VCARD
            VERSION:3.0
            FN:John Doe
            EMAIL;TYPE=WORK:john@doe.com
            TEL;TYPE=CELL:+33 6 12 34
            END:VCARD
            """;

        List<ContactImportService.ParsedContact> parsed = contactImportService.parse(vcard);

        assertThat(parsed).hasSize(1);
        assertThat(parsed.getFirst().firstName()).isEqualTo("John");
        assertThat(parsed.getFirst().lastName()).isEqualTo("Doe");
        assertThat(parsed.getFirst().email()).isEqualTo("john@doe.com");
        assertThat(parsed.getFirst().phone()).isEqualTo("+33 6 12 34");
    }

    @Test
    void parseResetsFieldsBetweenVcardEntries() {
        String vcards = """
            BEGIN:VCARD
            FN:John Doe
            EMAIL:john@doe.com
            TEL:+33 6 12 34
            END:VCARD
            BEGIN:VCARD
            FN:Jane
            END:VCARD
            """;

        List<ContactImportService.ParsedContact> parsed = contactImportService.parse(vcards);

        assertThat(parsed).hasSize(2);
        assertThat(parsed.get(1)).extracting(
            ContactImportService.ParsedContact::firstName,
            ContactImportService.ParsedContact::lastName,
            ContactImportService.ParsedContact::email,
            ContactImportService.ParsedContact::phone)
            .containsExactly("Jane", null, null, null);
    }

    @Test
    void importForClientSkipsDuplicateEmailsAndCreatesTheRest() {
        String csv = """
            First Name,Last Name,Email
            Marie,Dubois,marie@x.com
            Pierre,Martin,pierre@y.com
            """;
        when(clientRepository.findById(5L)).thenReturn(Optional.of(client));
        when(contactRepository.findLowerEmailsIn(eq(1L), any())).thenReturn(List.of("marie@x.com"));

        ContactImportResultDto result = contactImportService.importForClient(5L, csv);

        assertThat(result.getTotal()).isEqualTo(2);
        assertThat(result.getImported()).isEqualTo(1);
        assertThat(result.getSkipped()).isEqualTo(1);

        verify(contactRepository, times(1)).saveAllAndFlush(any());
    }

    @Test
    void refusesAFileOfMoreThanAThousandContactsWholeAndReadsTheWorkspacesEmailsOnce() {
        when(clientRepository.findById(5L)).thenReturn(Optional.of(client));
        StringBuilder csv = new StringBuilder("First Name,Email\n");
        for (int i = 0; i <= ContactImportService.CONTACTS_MAX; i++) {
            csv.append("Contact").append(i).append(",c").append(i).append("@x.com\n");
        }
        assertThatThrownBy(() -> contactImportService.importForClient(5L, csv.toString()))
            .isInstanceOf(IllegalArgumentException.class).hasMessage("Import at most 1,000 contacts at once");
        verify(contactRepository, never()).saveAllAndFlush(any());

        // A thousand are imported, their emails checked against the workspace's in one query.
        String thousand = csv.substring(0, csv.lastIndexOf("Contact" + ContactImportService.CONTACTS_MAX));
        when(contactRepository.findLowerEmailsIn(eq(1L), any())).thenReturn(List.of());
        assertThat(contactImportService.importForClient(5L, thousand).getImported()).isEqualTo(ContactImportService.CONTACTS_MAX);
        verify(contactRepository, times(1)).findLowerEmailsIn(eq(1L), any());
    }

    @Test
    void skipsAnEmailAlreadyThereOrTwiceInTheFileCaseAsideAndKeepsOnlyRealEmails() {
        String csv = """
            First Name,Last Name,Email
            Marie,Dubois,Marie@X.com
            Marie,Dubois,marie@x.COM
            Jean,Petit,N/A
            Léa,,lea@y.fr
            """;
        when(clientRepository.findById(5L)).thenReturn(Optional.of(client));
        when(contactRepository.findLowerEmailsIn(eq(1L), any())).thenReturn(List.of("lea@y.fr"));

        ContactImportResultDto result = contactImportService.importForClient(5L, csv);

        assertThat(result.getImported()).isEqualTo(2);
        assertThat(result.getSkipped()).isEqualTo(2);
        @SuppressWarnings("unchecked")
        org.mockito.ArgumentCaptor<List<Contact>> saved = org.mockito.ArgumentCaptor.forClass(List.class);
        verify(contactRepository).saveAllAndFlush(saved.capture());
        assertThat(saved.getValue()).extracting(Contact::getFirstName, Contact::getEmail)
            .containsExactly(org.assertj.core.groups.Tuple.tuple("Marie", "Marie@X.com"), org.assertj.core.groups.Tuple.tuple("Jean", null));
    }

    @Test
    void cutsANameLongerThanAContactHolds() {
        String csv = "First Name,Last Name\n" + "A".repeat(300) + ",Durand\n";
        when(clientRepository.findById(5L)).thenReturn(Optional.of(client));

        contactImportService.importForClient(5L, csv);

        @SuppressWarnings("unchecked")
        org.mockito.ArgumentCaptor<List<Contact>> saved = org.mockito.ArgumentCaptor.forClass(List.class);
        verify(contactRepository).saveAllAndFlush(saved.capture());
        assertThat(saved.getValue().getFirst().getFirstName()).hasSize(ContactImportService.FIELD_MAX);
    }

    @Test
    void readsAQuoteWrittenTwiceInsideAQuotedFieldAndSkipsBlankLines() {
        String csv = "First Name,Last Name,Email\n\n\"Jean \"\"JJ\"\"\",Dupont,jj@acme.fr\n   \nLéa,Martin,pas-un-email\n";

        // Read as written: the address is checked when the contacts are kept.
        assertThat(contactImportService.parse(csv)).extracting(ContactImportServiceTest::row).containsExactly(
            List.of("Jean \"JJ\"", "Dupont", "jj@acme.fr", ""), List.of("Léa", "Martin", "pas-un-email", ""));
    }

    @Test
    void readsJobTitleFromCsvAndVcardAndPersistsIt() {
        String csv = "First Name,Last Name,Job Title,Email\nMarie,Dubois,Engineering Manager,marie@x.com\n";
        List<ContactImportService.ParsedContact> csvParsed = contactImportService.parse(csv);
        assertThat(csvParsed).singleElement().extracting(ContactImportService.ParsedContact::jobTitle).isEqualTo("Engineering Manager");

        String vcard = "BEGIN:VCARD\nFN:Jean Dupont\nTITLE:Tech Lead\nEMAIL:jean@x.com\nEND:VCARD\n";
        List<ContactImportService.ParsedContact> vcardParsed = contactImportService.parse(vcard);
        assertThat(vcardParsed).singleElement().extracting(ContactImportService.ParsedContact::jobTitle).isEqualTo("Tech Lead");

        when(clientRepository.findById(5L)).thenReturn(Optional.of(client));
        when(contactRepository.findLowerEmailsIn(eq(1L), any())).thenReturn(List.of());
        contactImportService.importForClient(5L, csv);
        @SuppressWarnings("unchecked")
        org.mockito.ArgumentCaptor<List<Contact>> saved = org.mockito.ArgumentCaptor.forClass(List.class);
        verify(contactRepository).saveAllAndFlush(saved.capture());
        assertThat(saved.getValue().getFirst().getJobTitle()).isEqualTo("Engineering Manager");
    }

    @Test
    void readsNothingFromAnEmptyFileOrOneWithoutAHeader() {
        assertThat(contactImportService.parse(null)).isEmpty();
        assertThat(contactImportService.parse("  \n ")).isEmpty();
    }

    @Test
    void parsesCompanyFromCsvAndVcardAndImportsAcrossCompanies() {
        String csv = "First Name,Last Name,Company,Email\nClaire,Moreau,Capgemini,claire@cap.fr\nLuc,Roy,NewCo,luc@newco.fr\n";
        List<ContactImportService.ParsedContact> parsed = contactImportService.parse(csv);
        assertThat(parsed).extracting(ContactImportService.ParsedContact::company).containsExactly("Capgemini", "NewCo");

        String vcard = "BEGIN:VCARD\nFN:Jean Dupont\nORG:Sopra Steria;Digital\nEMAIL:jean@sopra.fr\nEND:VCARD\n";
        assertThat(contactImportService.parse(vcard)).singleElement()
            .extracting(ContactImportService.ParsedContact::company).isEqualTo("Sopra Steria");

        dev.swirlit.indezy.repository.FreelanceRepository freelanceRepo = mock(dev.swirlit.indezy.repository.FreelanceRepository.class);
        contactImportService.setFreelanceRepository(freelanceRepo);
        Freelance freelance = client.getFreelance();
        client.setCompanyName("Capgemini");
        when(freelanceRepo.findById(1L)).thenReturn(Optional.of(freelance));
        when(clientRepository.findByFreelanceId(1L)).thenReturn(List.of(client));
        when(clientRepository.save(any(Client.class))).thenAnswer(inv -> inv.getArgument(0));
        when(contactRepository.findLowerEmailsIn(eq(1L), any())).thenReturn(List.of());

        ContactImportResultDto result = contactImportService.importForFreelance(1L, csv, null);
        assertThat(result.getImported()).isEqualTo(2);
        verify(clientRepository, times(1)).save(any(Client.class));
        @SuppressWarnings("unchecked")
        org.mockito.ArgumentCaptor<List<Contact>> saved = org.mockito.ArgumentCaptor.forClass(List.class);
        verify(contactRepository).saveAllAndFlush(saved.capture());
        assertThat(saved.getValue()).hasSize(2);
    }

    @Test
    void importForFreelanceHandlesDefaultsDuplicatesWithoutEmailNotesAndValidationGuards() {
        // Missing FreelanceRepository guard
        assertThatThrownBy(() -> contactImportService.importForFreelance(1L, "First Name\nAlice\n", null))
            .isInstanceOf(IllegalStateException.class);

        dev.swirlit.indezy.repository.FreelanceRepository freelanceRepo = mock(dev.swirlit.indezy.repository.FreelanceRepository.class);
        contactImportService.setFreelanceRepository(freelanceRepo);
        Freelance freelance = client.getFreelance();
        client.setCompanyName("Default Corp");
        when(freelanceRepo.findById(1L)).thenReturn(Optional.of(freelance));
        when(clientRepository.findByFreelanceId(1L)).thenReturn(List.of(client));

        // Unknown defaultClientId -> 404
        assertThatThrownBy(() -> contactImportService.importForFreelance(1L, "First Name\nAlice\n", 999L))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);

        // Existing contact without email deduplicated by normalized first+last+company
        Contact existingNoEmail = new Contact();
        existingNoEmail.setFirstName("Élodie");
        existingNoEmail.setLastName("Martin");
        existingNoEmail.setClient(client);
        when(contactRepository.findByFreelanceId(1L)).thenReturn(List.of(existingNoEmail));
        when(clientRepository.save(any(Client.class))).thenAnswer(inv -> inv.getArgument(0));

        String csv = "First Name,Last Name,Company,Email,Notes\n" +
            "Elodie,Martin,,,Duplicate no email\n" +
            "Paul,Durand,,,Falls back to default client\n" +
            "Nadia,Ben,NewEsn,nadia@newesn.fr,Met at meetup\n";
        ContactImportResultDto res = contactImportService.importForFreelance(1L, csv, 5L, Boolean.FALSE, "Lyon");
        assertThat(res.getImported()).isEqualTo(2);
        assertThat(res.getSkipped()).isEqualTo(1);
        org.mockito.ArgumentCaptor<Client> savedClient = org.mockito.ArgumentCaptor.forClass(Client.class);
        verify(clientRepository).save(savedClient.capture());
        assertThat(savedClient.getValue().getCity()).isEqualTo("Lyon");
        assertThat(savedClient.getValue().getIsFinal()).isFalse();

        // Fallback "Sans entreprise" when no company and no defaultClientId + vCard NOTE unescaping
        String vcard = "BEGIN:VCARD\nFN:Sam Lee\nNOTE:Line 1\\nLine 2\\, ok\nEND:VCARD\n";
        List<ContactImportService.ParsedContact> vParsed = contactImportService.parse(vcard);
        assertThat(vParsed).singleElement().extracting(ContactImportService.ParsedContact::notes)
            .isEqualTo("Line 1\nLine 2, ok");
        ContactImportResultDto fallbackRes = contactImportService.importForFreelance(1L, vcard, null, Boolean.TRUE, null);
        assertThat(fallbackRes.getImported()).isEqualTo(1);
    }

    @Test
    void csvNeverMistakesCompanyNameForPersonNameAndHandlesHeaderVariantsAndEdgeCases() {
        // CSV with Company Name column and a row missing First Name must NOT import the company name as the contact's name!
        String csvWithCompanyName = """
            First Name,Last Name,Company Name,Email
            ,Durand,Acme Corp,anon@acme.fr
            Alice,Martin,Acme Corp,alice@acme.fr
            """;
        List<ContactImportService.ParsedContact> parsed = contactImportService.parse(csvWithCompanyName);
        assertThat(parsed).singleElement().satisfies(c -> {
            assertThat(c.firstName()).isEqualTo("Alice");
            assertThat(c.company()).isEqualTo("Acme Corp");
        });

        // Fallback name column when only "Contact Name" exists, plus tab/semicolon tie-breaking and headerless fallback
        String customNameCsv = "Contact Name\tMail\tPortable\tRemarques\nJean-Luc Picard\tjl@starfleet.fr\t0601020304\tCaptain\n";
        assertThat(contactImportService.parse(customNameCsv)).singleElement().satisfies(c -> {
            assertThat(c.firstName()).isEqualTo("Jean-Luc");
            assertThat(c.lastName()).isEqualTo("Picard");
            assertThat(c.email()).isEqualTo("jl@starfleet.fr");
            assertThat(c.phone()).isEqualTo("0601020304");
            assertThat(c.notes()).isEqualTo("Captain");
        });

        // Headerless / unrecognized CSV preamble falls back cleanly without crashing
        assertThat(contactImportService.parse("colA,colB\nfoo,bar\n")).isEmpty();

        // vCard with structured N having single part, duplicate EMAIL/TEL/TITLE/ORG/NOTE ignored after first, and missing FN skipped
        String vcardEdge = "BEGIN:VCARD\nN:Solo\nEMAIL:first@x.fr\nEMAIL:second@x.fr\n" +
            "TEL:+33111\nTEL:+33222\nTITLE;CHARSET=UTF-8:Lead\nTITLE:Ignored\n" +
            "ORG;CHARSET=UTF-8:Alpha\\;Co;Unit\nORG:Ignored\nNOTE;CHARSET=UTF-8:Hi\\NThere\nNOTE:Ignored\nEND:VCARD\n" +
            "BEGIN:VCARD\nEMAIL:noname@x.fr\nEND:VCARD\n";
        List<ContactImportService.ParsedContact> vc = contactImportService.parse(vcardEdge);
        assertThat(vc).isEmpty(); // N:Solo has empty given name and no FN -> skipped safely

        String vcardMulti = "BEGIN:VCARD\nFN:Marc\nEMAIL:m1@x.fr\nEMAIL:m2@x.fr\n" +
            "TEL:+331\nTEL:+332\nTITLE;LANG=fr:CTO\nTITLE:Other\nORG;LANG=fr:Beta\\;Inc;Div\nORG:Other\n" +
            "NOTE;LANG=fr:A\\NB\nNOTE:Other\nEND:VCARD\n";
        assertThat(contactImportService.parse(vcardMulti)).singleElement().satisfies(c -> {
            assertThat(c.firstName()).isEqualTo("Marc");
            assertThat(c.email()).isEqualTo("m1@x.fr");
            assertThat(c.phone()).isEqualTo("+331");
            assertThat(c.jobTitle()).isEqualTo("CTO");
            assertThat(c.company()).isEqualTo("Beta;Inc");
            assertThat(c.notes()).isEqualTo("A\nB");
        });
    }

    @Test
    void importForClientAndFreelanceValidateLimitsDeduplicateNoEmailAndRejectMissingEntities() {
        when(clientRepository.findById(99L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> contactImportService.importForClient(99L, "First Name\nBob\n"))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);

        // No-email duplicate inside importForClient
        client.setCompanyName("Acme");
        when(clientRepository.findById(5L)).thenReturn(Optional.of(client));
        when(contactRepository.findByFreelanceId(1L)).thenReturn(List.of());
        ContactImportResultDto noEmailDup = contactImportService.importForClient(5L,
            "First Name,Last Name\nZoé,Blanc\nZoe,Blanc\n");
        assertThat(noEmailDup.getImported()).isEqualTo(1);
        assertThat(noEmailDup.getSkipped()).isEqualTo(1);

        // importForFreelance missing freelance and >1000 cap
        dev.swirlit.indezy.repository.FreelanceRepository freelanceRepo = mock(dev.swirlit.indezy.repository.FreelanceRepository.class);
        contactImportService.setFreelanceRepository(freelanceRepo);
        when(freelanceRepo.findById(77L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> contactImportService.importForFreelance(77L, "First Name\nBob\n", null))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);

        when(freelanceRepo.findById(1L)).thenReturn(Optional.of(client.getFreelance()));
        StringBuilder overLimit = new StringBuilder("First Name,Email\n");
        for (int i = 0; i <= ContactImportService.CONTACTS_MAX; i++) {
            overLimit.append("U").append(i).append(",u").append(i).append("@x.fr\n");
        }
        assertThatThrownBy(() -> contactImportService.importForFreelance(1L, overLimit.toString(), null))
            .isInstanceOf(IllegalArgumentException.class);

        // Duplicate email skipped in importForFreelance
        when(clientRepository.findByFreelanceId(1L)).thenReturn(List.of(client));
        when(contactRepository.findLowerEmailsIn(eq(1L), any())).thenReturn(List.of("dup@x.fr"));
        ContactImportResultDto emailDup = contactImportService.importForFreelance(1L,
            "First Name,Company,Email\nDup,Acme,DUP@x.fr\nFresh,Acme,fresh@x.fr\n", null);
        assertThat(emailDup.getImported()).isEqualTo(1);
        assertThat(emailDup.getSkipped()).isEqualTo(1);
    }

    @Test
    void preservesMultilineQuotedCsvFieldsAndHandlesVcardEscapedBackslashesAndFallbackEmails() {
        // Multi-line quoted Notes (LF & CRLF) must stay inside Alice's contact and never spawn garbage contacts
        String multilineCsv = "First Name,Last Name,Email,Notes\r\n" +
            "Alice,Martin,alice@acme.fr,\"Met at Devoxx\r\nLikes \"\"Java\"\" & Kafka\"\r\n" +
            "Bob,Dupont,bob@acme.fr,\"Line 1\nLine 2\"\n";
        List<ContactImportService.ParsedContact> parsedCsv = contactImportService.parse(multilineCsv);
        assertThat(parsedCsv).hasSize(2);
        assertThat(parsedCsv.get(0).notes()).isEqualTo("Met at Devoxx\r\nLikes \"Java\" & Kafka");
        assertThat(parsedCsv.get(1).firstName()).isEqualTo("Bob");
        assertThat(parsedCsv.get(1).notes()).isEqualTo("Line 1\nLine 2");

        // vCard NOTE with escaped backslash before 'n' (C:\\new) must not corrupt into newline,
        // custom EMAILTYPE/TELTYPE properties must be ignored, and invalid first EMAIL falls back to valid second EMAIL
        String vcard = "BEGIN:VCARD\nFN:Claire Moreau\nEMAILTYPE:PREF\nEMAIL:N/A\nEMAIL;TYPE=WORK:claire@acme.fr\n" +
            "TELTYPE:CELL\nTEL;TYPE=WORK:+33 6 99 88 77 66\nNOTE:Path C:\\\\new\\nSecond line\\, end\\;\nEND:VCARD\n";
        List<ContactImportService.ParsedContact> parsedVcard = contactImportService.parse(vcard);
        assertThat(parsedVcard).singleElement().satisfies(c -> {
            assertThat(c.email()).isEqualTo("claire@acme.fr");
            assertThat(c.phone()).isEqualTo("+33 6 99 88 77 66");
            assertThat(c.notes()).isEqualTo("Path C:\\new\nSecond line, end;");
        });
    }

    @Test
    void parsesUtf8BomVcardFoldedLinesAppleGroupsSemicolonCsvAndLinkedInPreamble() {
        // UTF-8 BOM vCard with folded lines and Apple item1.EMAIL prefix
        String bomVcard = "\uFEFFBEGIN:VCARD\r\n" +
            "FN:Alice \r\n Martin\r\n" +
            "item1.EMAIL;type=INTERNET:alice@acme.fr\r\n" +
            "NOTE:Part 1\r\n\tPart 2\r\n" +
            "END:VCARD\r\n";
        assertThat(contactImportService.parse(bomVcard)).singleElement().satisfies(c -> {
            assertThat(c.firstName()).isEqualTo("Alice");
            assertThat(c.lastName()).isEqualTo("Martin");
            assertThat(c.email()).isEqualTo("alice@acme.fr");
            assertThat(c.notes()).isEqualTo("Part 1Part 2");
        });

        // LinkedIn 3-line Notes preamble + French semicolon CSV
        String linkedIn = "Notes:\n\"When exporting your connection data, you may notice that some email addresses are missing.\"\n\n" +
            "Prénom;Nom;Courriel;Téléphone;Poste;Société;Commentaire\n" +
            "Luc;Bernard;luc@beta.fr;0600000001;CTO;Beta SAS;LinkedIn\n";
        assertThat(contactImportService.parse(linkedIn)).singleElement().satisfies(c -> {
            assertThat(c.firstName()).isEqualTo("Luc");
            assertThat(c.lastName()).isEqualTo("Bernard");
            assertThat(c.email()).isEqualTo("luc@beta.fr");
            assertThat(c.phone()).isEqualTo("0600000001");
            assertThat(c.jobTitle()).isEqualTo("CTO");
            assertThat(c.company()).isEqualTo("Beta SAS");
            assertThat(c.notes()).isEqualTo("LinkedIn");
        });

        // Google Contacts label vs value columns (must skip E-mail 1 - Label / Phone 1 - Type)
        String google = "Given Name,Family Name,E-mail 1 - Label,E-mail 1 - Value,Phone 1 - Type,Phone 1 - Value\n" +
            "Nina,Roy,Work,nina@gamma.fr,Mobile,+33612345678\n";
        assertThat(contactImportService.parse(google)).singleElement().satisfies(c -> {
            assertThat(c.email()).isEqualTo("nina@gamma.fr");
            assertThat(c.phone()).isEqualTo("+33612345678");
        });

        // importForClient enforces > CONTACTS_MAX cap before opening a DB transaction
        StringBuilder overLimit = new StringBuilder("First Name,Email\n");
        for (int i = 0; i <= ContactImportService.CONTACTS_MAX; i++) {
            overLimit.append("U").append(i).append(",u").append(i).append("@x.fr\n");
        }
        assertThatThrownBy(() -> contactImportService.importForClient(5L, overLimit.toString()))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void coversHeaderEdgeCasesFrenchNomVariantsTabPrecedenceVcardEscapesAndNullClientFields() {
        // French header variants: Nom société / Nom entreprise / Nom complet skipped as last name; Nom de naissance matched
        String frenchCols = "Nom complet;Nom entreprise;Nom societe;Nom company;Prenom;Nom de naissance;Email\n" +
            "Jean Dupont;Acme;Acme;Acme;Jean;Dupont;jean@acme.fr\n";
        assertThat(contactImportService.parse(frenchCols)).singleElement().satisfies(c -> {
            assertThat(c.firstName()).isEqualTo("Jean");
            assertThat(c.lastName()).isEqualTo("Dupont");
        });

        // Fallback nameCol skips Nick Name / User Name / File Name / Middle Name / Organization Name and picks Contact Name
        String skipNoise = "Nick Name\tUser Name\tFile Name\tMiddle Name\tOrganization Name\tContact Name\tEmail\n" +
            "jj\tjuser\tf1\tM\tOrg\tJulie Bernard\tjulie@org.fr\n";
        assertThat(contactImportService.parse(skipNoise)).singleElement().satisfies(c -> {
            assertThat(c.firstName()).isEqualTo("Julie");
            assertThat(c.lastName()).isEqualTo("Bernard");
        });

        // Tab wins over semicolon when more tabs; single-column headerless; short row with missing columns
        String shortRow = "First Name,Last Name,Email\nOnlyFirst\n,NoFirst,a@b.fr\n";
        assertThat(contactImportService.parse(shortRow)).singleElement()
            .extracting(ContactImportService.ParsedContact::firstName).isEqualTo("OnlyFirst");

        // vCard edge cases: FN with param, blank EMAIL, invalid second EMAIL, unknown escape & trailing backslash in NOTE, line without colon
        String vcardEdges = "BEGIN:VCARD\nFN;CHARSET=UTF-8:Lina Ray\nEMAIL:\nEMAIL:not-valid\nEMAIL:still-bad\n" +
            "ORG:\nNOTE:Keep \\x and trailing \\\nMALFORMED_NO_COLON\nEND:VCARD\n";
        assertThat(contactImportService.parse(vcardEdges)).singleElement().satisfies(c -> {
            assertThat(c.firstName()).isEqualTo("Lina");
            assertThat(c.lastName()).isEqualTo("Ray");
            assertThat(c.email()).isEqualTo("not-valid");
            assertThat(c.company()).isNull();
            assertThat(c.notes()).isEqualTo("Keep \\x and trailing \\");
        });

        // ParsedContact convenience constructors + importForFreelance with existing client having null companyName & existing contacts with email / null client
        assertThat(new ContactImportService.ParsedContact("A", "B", "a@b.fr", "01").jobTitle()).isNull();
        assertThat(new ContactImportService.ParsedContact("A", "B", "a@b.fr", "01", "Dev").company()).isNull();
        assertThat(new ContactImportService.ParsedContact("A", "B", "a@b.fr", "01", "Dev", "Co").notes()).isNull();

        dev.swirlit.indezy.repository.FreelanceRepository freelanceRepo = mock(dev.swirlit.indezy.repository.FreelanceRepository.class);
        contactImportService.setFreelanceRepository(freelanceRepo);
        Client namelessClient = new Client();
        namelessClient.setId(9L);
        namelessClient.setCompanyName(null);
        Contact withEmail = new Contact();
        withEmail.setFirstName("Has");
        withEmail.setEmail("has@x.fr");
        Contact noClientNoEmail = new Contact();
        noClientNoEmail.setFirstName("Ghost");
        noClientNoEmail.setEmail("   ");
        when(freelanceRepo.findById(1L)).thenReturn(Optional.of(client.getFreelance()));
        when(clientRepository.findByFreelanceId(1L)).thenReturn(List.of(namelessClient));
        when(contactRepository.findByFreelanceId(1L)).thenReturn(List.of(withEmail, noClientNoEmail));
        when(clientRepository.save(any(Client.class))).thenAnswer(inv -> inv.getArgument(0));

        ContactImportResultDto r = contactImportService.importForFreelance(1L, "First Name\nBob\n", null, null, "   ");
        assertThat(r.getImported()).isEqualTo(1);
    }

    @Test
    void coversBlankCsvFallbackPreambleQuotesUnescapingAndOverlongEmailTruncation() {
        // Blank-only CSV returns empty (headerIndex < 0)
        assertThat(contactImportService.parse("   \n\n  ")).isEmpty();

        // Preamble > 15 lines without contact header falls back to first non-blank line;
        // RFC 4180 CRLF + escaped double quotes "" inside quoted field + multiline quoted field
        String crlfQuoted = "First Name,Last Name,Email,Notes\r\n" +
            "\"Alice\",\"O\"\"Connor\",alice@acme.fr,\"Line 1\r\nLine \"\"2\"\"\"\r\n" +
            "   \r\n" +
            "Bob,Smith," + "a".repeat(250) + "@acme.fr,Short\r\n";
        List<ContactImportService.ParsedContact> parsed = contactImportService.parse(crlfQuoted);
        assertThat(parsed).hasSize(2);
        assertThat(parsed.getFirst().lastName()).isEqualTo("O\"Connor");
        assertThat(parsed.getFirst().notes()).isEqualTo("Line 1\r\nLine \"2\"");

        // Header variants: surname / mail / portable / tel + label exclusion on phone/email + company name skipped in nameCol
        String variants = "Company Name;Phone Label;Portable;Mail;Surname;First Name\n" +
            "Acme;Work;0611223344;s@acme.fr;Durand;Paul\n";
        assertThat(contactImportService.parse(variants)).singleElement().satisfies(c -> {
            assertThat(c.firstName()).isEqualTo("Paul");
            assertThat(c.lastName()).isEqualTo("Durand");
            assertThat(c.phone()).isEqualTo("0611223344");
            assertThat(c.email()).isEqualTo("s@acme.fr");
        });

        // vCard: N with single component (no semicolon), NOTE with \N and \, \; \\, tab-folded line, duplicate TEL/TITLE/ORG/NOTE ignored
        String vcardFull = "BEGIN:VCARD\n" +
            "N:SinglePart\n" +
            "FN:SinglePart\n" +
            "TEL:0601020304\n" +
            "TEL:0699999999\n" +
            "TITLE:CTO\n" +
            "TITLE:Ignored\n" +
            "ORG:Acme\\;SAS\n" +
            "ORG:Ignored\n" +
            "NOTE:Line1\\NComma\\,Semi\\;Slash\\\\\n" +
            "\tCont\n" +
            "NOTE:Ignored\n" +
            "END:VCARD\n";
        assertThat(contactImportService.parse(vcardFull)).singleElement().satisfies(c -> {
            assertThat(c.phone()).isEqualTo("0601020304");
            assertThat(c.jobTitle()).isEqualTo("CTO");
            assertThat(c.company()).isEqualTo("Acme;SAS");
            assertThat(c.notes()).isEqualTo("Line1\nComma,Semi;Slash\\Cont");
        });

        // importForClient rejects overlong email cleanly (email() returns null) and truncates >255-char fields
        when(clientRepository.findById(5L)).thenReturn(Optional.of(client));
        when(contactRepository.saveAllAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        String overlong = "First Name,Email,Notes\n" + "A".repeat(300) + "," + "x".repeat(250) + "@example.com,ok\n";
        assertThat(contactImportService.importForClient(5L, overlong).getImported()).isEqualTo(1);
    }

    @Test
    void coversBomBlankCsvHeaderFiltersBareCrTrailingQuoteVcardEmptyPartsAndUnfolding() {
        // 1. UTF-8 BOM followed by blank lines -> splitCsvRecords yields blank lines -> firstNonBlankIndex returns -1 -> headerIndex < 0
        assertThat(contactImportService.parse("\uFEFF   \n   ")).isEmpty();
        assertThat(contactImportService.parse("\uFEFF")).isEmpty();

        // 2. Fallback nameCol skips company/organization/org non-exact columns, lastName-only header recognized,
        //    phone header matches mobile/tel and rejects mobile label, tabs beat semicolons when tabs > semicolons > commas
        String mixedSep = "Company Subname;Organization Subname;Org Subname\tMobile Label\tMobile\tContact Name\tEmail\n" +
            "Co;Org;O\tWork\t0611111111\tAda Lovelace\tada@x.fr";
        assertThat(contactImportService.parse(mixedSep)).singleElement().satisfies(c -> {
            assertThat(c.firstName()).isEqualTo("Ada");
            assertThat(c.lastName()).isEqualTo("Lovelace");
            assertThat(c.phone()).isEqualTo("0611111111");
        });

        // Last-name-only header (no First Name, no Full Name, no Email) + Tel header + bare '\r' + trailing '\r' + closing quote at EOF
        String bareCr = "Last Name,Tel\r\"Dupont\",\"0600000001\"\r";
        assertThat(contactImportService.parse(bareCr)).isEmpty(); // no first name column -> empty but parses header & records
        String trailingQuote = "First Name,Tel\r\"Alice\",\"0600000002\"";
        assertThat(contactImportService.parse(trailingQuote)).singleElement().satisfies(c -> {
            assertThat(c.firstName()).isEqualTo("Alice");
            assertThat(c.phone()).isEqualTo("0600000002");
        });

        // 3. vCard: leading space on first line + blank line inside unfolded, N:; & ORG:; (empty split), property with ';' and no ':'
        String vcardEdge = " BEGIN:VCARD\n\nN:;\nFN:Eva Roy\nORG:;\nTITLE;CHARSET=UTF-8\nEND:VCARD";
        assertThat(contactImportService.parse(vcardEdge)).singleElement().satisfies(c -> {
            assertThat(c.firstName()).isEqualTo("Eva");
            assertThat(c.lastName()).isEqualTo("Roy");
            assertThat(c.company()).isNull();
            assertThat(c.jobTitle()).isNull();
        });

        // 4. normalizeKey with non-null blank lastName in existingNameKeys
        Contact blankLast = new Contact();
        blankLast.setFirstName("Nora");
        blankLast.setLastName("   ");
        blankLast.setEmail(null);
        blankLast.setClient(client);
        client.setCompanyName("Acme");
        when(clientRepository.findById(5L)).thenReturn(Optional.of(client));
        when(contactRepository.findByFreelanceId(1L)).thenReturn(List.of(blankLast));
        ContactImportResultDto dupRes = contactImportService.importForClient(5L, "First Name\nNora\n");
        assertThat(dupRes.getSkipped()).isEqualTo(1);
    }
}
