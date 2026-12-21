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

        verify(contactRepository, times(1)).save(any(Contact.class));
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
        verify(contactRepository, never()).save(any(Contact.class));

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
        org.mockito.ArgumentCaptor<Contact> saved = org.mockito.ArgumentCaptor.forClass(Contact.class);
        verify(contactRepository, times(2)).save(saved.capture());
        assertThat(saved.getAllValues()).extracting(Contact::getFirstName, Contact::getEmail)
            .containsExactly(org.assertj.core.groups.Tuple.tuple("Marie", "Marie@X.com"), org.assertj.core.groups.Tuple.tuple("Jean", null));
    }

    @Test
    void cutsANameLongerThanAContactHolds() {
        String csv = "First Name,Last Name\n" + "A".repeat(300) + ",Durand\n";
        when(clientRepository.findById(5L)).thenReturn(Optional.of(client));

        contactImportService.importForClient(5L, csv);

        org.mockito.ArgumentCaptor<Contact> saved = org.mockito.ArgumentCaptor.forClass(Contact.class);
        verify(contactRepository).save(saved.capture());
        assertThat(saved.getValue().getFirstName()).hasSize(ContactImportService.FIELD_MAX);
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
        org.mockito.ArgumentCaptor<Contact> saved = org.mockito.ArgumentCaptor.forClass(Contact.class);
        verify(contactRepository).save(saved.capture());
        assertThat(saved.getValue().getJobTitle()).isEqualTo("Engineering Manager");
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
        verify(contactRepository, times(2)).save(any(Contact.class));
    }
}
