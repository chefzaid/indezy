package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.dto.NetworkDtos.ConfidentialKind;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.ProfileExperience;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.ProfileExperienceRepository;
import dev.swirlit.indezy.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NetworkConfidentialityServiceTest {

    @Mock
    private NetworkService network;
    @Mock
    private UserRepository users;
    @Mock
    private FreelanceRepository freelances;
    @Mock
    private ClientRepository clients;
    @Mock
    private ContactRepository contacts;
    @Mock
    private ProfileExperienceRepository experiences;

    private NetworkConfidentialityService service;

    @BeforeEach
    void setUp() {
        service = new NetworkConfidentialityService(network, users, freelances, clients, contacts);
        service.setExperiences(experiences);
    }

    @Test
    void detectsWorkspaceClientsEsnsDomainsSirensContactsEmployersAndGenericPii() {
        assertThat(service.check(1L, "   ")).isEmpty();

        User u = new User();
        u.setEmail("dev@indezy.test");
        Freelance f = new Freelance();
        f.setId(10L);
        when(users.findById(1L)).thenReturn(Optional.of(u));
        when(freelances.findByEmail("dev@indezy.test")).thenReturn(Optional.of(f));

        Client bank = new Client();
        bank.setCompanyName("Société Générale Assurances");
        bank.setIsFinal(true);
        bank.setCity("Paris");
        bank.setDomain("https://www.socgen.fr/fr/home");
        bank.setSiren("552120222");

        Client esn = new Client();
        esn.setCompanyName("Capgemini");
        esn.setIsFinal(false);
        esn.setDomain("invalid");

        Contact rec = new Contact();
        rec.setFirstName("Alice");
        rec.setLastName("Dupontel");
        rec.setEmail("alice@capgemini.fr");
        rec.setPhone("06 12 34 56 78");

        ProfileExperience exp = new ProfileExperience();
        exp.setEmployer("Datadog");

        when(clients.findByFreelanceId(10L)).thenReturn(List.of(bank, esn));
        when(contacts.findByFreelanceId(10L)).thenReturn(List.of(rec));
        when(experiences.findByFreelanceId(10L)).thenReturn(List.of(exp));

        String text = "Mission chez Société Générale Assurances (socgen.fr, 552 120 222) via Capgemini. " +
            "Recruteur Dupontel (alice@capgemini.fr, 06 12 34 56 78). Ex-Datadog. " +
            "Autre email john@external.io, tél +33 6 99 88 77 66, " +
            "IBAN FR76 3000 6000 0112 3456 7890 189, SIRET 123 456 789 00012, SIREN: 987 654 321.";

        List<NetworkDtos.ConfidentialMatch> matches = service.check(1L, text);
        assertThat(matches).extracting(NetworkDtos.ConfidentialMatch::kind).contains(
            ConfidentialKind.CLIENT, ConfidentialKind.ESN, ConfidentialKind.CONTACT,
            ConfidentialKind.EMPLOYER, ConfidentialKind.EMAIL, ConfidentialKind.PHONE, ConfidentialKind.IDENTIFIER);
        assertThat(matches).extracting(NetworkDtos.ConfidentialMatch::found)
            .contains("Société Générale Assurances", "socgen.fr", "552 120 222", "Capgemini",
                "Dupontel", "alice@capgemini.fr", "Datadog", "john@external.io",
                "+33 6 99 88 77 66", "FR76 3000 6000 0112 3456 7890 189", "123 456 789 00012", "987 654 321");
    }

    @Test
    void detectsGenericPiiEvenWithoutWorkspace() {
        when(users.findById(2L)).thenReturn(Optional.empty());
        List<NetworkDtos.ConfidentialMatch> matches = service.check(2L, "Contact me at test@example.org or 07.11.22.33.44");
        assertThat(matches).extracting(NetworkDtos.ConfidentialMatch::kind)
            .containsExactlyInAnyOrder(ConfidentialKind.EMAIL, ConfidentialKind.PHONE);
    }

    @Test
    void handlesNullsShortNamesNonWordBoundariesOverlapsInvalidIbansAndMultiCharFolds() {
        assertThat(service.check(1L, null)).isEmpty();
        assertThat(NetworkConfidentialityService.foldKeepingLength("Œuvre")).isEqualTo("œuvre");

        // User with null email -> workspace null; experiences null
        User noEmail = new User();
        noEmail.setEmail(null);
        when(users.findById(3L)).thenReturn(Optional.of(noEmail));
        service.setExperiences(null);
        assertThat(service.check(3L, "Short IBAN FR12 3456 7890 and too long IBAN FR12 3456 7890 1234 5678 9012 3456 7890 1234"))
            .isEmpty();

        // Workspace with edge-case clients (null/blank/short domain, short & 14-digit siren, null name) & contacts
        User u = new User();
        u.setEmail("dev@indezy.test");
        Freelance f = new Freelance();
        f.setId(10L);
        when(users.findById(1L)).thenReturn(Optional.of(u));
        when(freelances.findByEmail("dev@indezy.test")).thenReturn(Optional.of(f));

        Client c1 = new Client();
        c1.setCompanyName(null);
        c1.setDomain("   ");
        c1.setSiren("12345");
        Client c2 = new Client();
        c2.setCompanyName("AB");
        c2.setDomain("a.b");
        c2.setSiren("55212022200012");
        Client c3 = new Client();
        c3.setCompanyName("Datadog");
        c3.setDomain("datadog.com");

        Contact shortContact = new Contact();
        shortContact.setFirstName("Bo");
        shortContact.setLastName("Li");
        shortContact.setEmail("   ");
        shortContact.setPhone("1234");

        Contact nullContact = new Contact();
        nullContact.setFirstName("Claire");
        nullContact.setLastName(null);
        nullContact.setEmail(null);
        nullContact.setPhone(null);

        when(clients.findByFreelanceId(10L)).thenReturn(List.of(c1, c2, c3));
        when(contacts.findByFreelanceId(10L)).thenReturn(List.of(shortContact, nullContact));

        // Partial-word match ("MyDatadogApp") ignored; exact "Datadog" + "55212022200012" matched once (overlap skipped)
        String text = "MyDatadogApp uses Datadog and SIRET 55212022200012 at datadog.com";
        List<NetworkDtos.ConfidentialMatch> found = service.check(1L, text);
        assertThat(found).extracting(NetworkDtos.ConfidentialMatch::found)
            .contains("Datadog", "55212022200012", "datadog.com");

        // Start-of-string wholeWord match, combining-mark fold length 0 (!= 1), overlapping IBAN on client name, short 13-char IBAN
        assertThat(NetworkConfidentialityService.foldKeepingLength("ﬁle")).isEqualTo("ﬁle");
        assertThat(NetworkConfidentialityService.foldKeepingLength("a\u0301")).isEqualTo("a\u0301");
        Client ibanNamed = new Client();
        ibanNamed.setCompanyName("FR76 3000 6000 0112 3456 7890 189");
        when(clients.findByFreelanceId(10L)).thenReturn(List.of(c3, ibanNamed));
        String edgeText = "Datadog and FR76 3000 6000 0112 3456 7890 189 plus FR12345678901";
        assertThat(service.check(1L, edgeText)).extracting(NetworkDtos.ConfidentialMatch::found)
            .contains("Datadog", "FR76 3000 6000 0112 3456 7890 189");
    }
}
