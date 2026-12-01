package dev.swirlit.indezy.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class InboxWatcherServiceTest {

    @Test
    void readsTheSenderFromTheEnvelopeOrFromTheMessageTheMemberForwardedByHand() {
        assertThat(InboxWatcherService.sender("Léa Martin <Lea@Acme.example>", "", "alice@example.com")).isEqualTo("lea@acme.example");
        String forwarded = """
            À voir.

            ---------- Forwarded message ---------
            De : Léa Martin <lea@acme.example>
            Date: lun. 23 nov. 2026
            Subject: Mission Java""";
        assertThat(InboxWatcherService.sender("Alice <alice@example.com>", forwarded, "alice@example.com")).isEqualTo("lea@acme.example");
        assertThat(InboxWatcherService.sender("alice@example.com", "> From: Alice <alice@example.com>\n> From: paul@esn.example",
            "alice@example.com")).isEqualTo("paul@esn.example");
        assertThat(InboxWatcherService.sender("alice@example.com", "Rien", "alice@example.com")).isNull();
        assertThat(InboxWatcherService.sender(null, null, null)).isNull();
    }

    @Test
    void knowsThePublicMailboxProvidersWhoseDomainSaysNothingOfACompany() {
        assertThat(InboxWatcherService.webmail("gmail.com")).isTrue();
        assertThat(InboxWatcherService.webmail("Outlook.fr")).isTrue();
        assertThat(InboxWatcherService.webmail("yahoo.co.uk")).isTrue();
        assertThat(InboxWatcherService.webmail("acme.example")).isFalse();
        assertThat(InboxWatcherService.webmail("liveperson.com")).isFalse();
    }

    @Test
    void readsACompanysDomainWhateverWayItIsWritten() {
        assertThat(InboxWatcherService.bare("https://www.Acme.example/jobs")).isEqualTo("acme.example");
        assertThat(InboxWatcherService.bare(" acme.example ")).isEqualTo("acme.example");
    }

    @Test
    void namesANewContactFromTheirAddressWhenItSpellsAName() {
        assertThat(InboxWatcherService.name("jean.dupont")).containsExactly("Jean", "Dupont");
        assertThat(InboxWatcherService.name("jean-pierre_de.la-tour")).containsExactly("Jean-Pierre", "De La-Tour");
        assertThat(InboxWatcherService.name("élodie.marchand")).containsExactly("Élodie", "Marchand");
        assertThat(InboxWatcherService.name("recrutement")).containsExactly("recrutement", null);
        assertThat(InboxWatcherService.name("jdupont42.rh")).containsExactly("jdupont42.rh", null);
        assertThat(InboxWatcherService.name("jean..dupont")).containsExactly("jean..dupont", null);
    }

    @Test
    void namesANewContactAsTheHeaderDoesWhenItNamesTheirAddress() {
        assertThat(InboxWatcherService.displayName("Léa Morel <lea.morel@kappa.example>", "lea.morel@kappa.example"))
            .hasValueSatisfying(name -> assertThat(name).containsExactly("Léa", "Morel"));
        assertThat(InboxWatcherService.displayName("\"Jean-Pierre de la Tour\" <JP@Kappa.example>", "jp@kappa.example"))
            .hasValueSatisfying(name -> assertThat(name).containsExactly("Jean-Pierre", "de la Tour"));
        // A role, a single word, someone else's address or none: the address's own name is taken instead.
        assertThat(InboxWatcherService.displayName("Recrutement <jobs@kappa.example>", "jobs@kappa.example")).isEmpty();
        assertThat(InboxWatcherService.displayName("Service RH 2 <rh@kappa.example>", "rh@kappa.example")).isEmpty();
        assertThat(InboxWatcherService.displayName("Alice Martin <alice@me.example>", "lea.morel@kappa.example")).isEmpty();
        assertThat(InboxWatcherService.displayName("lea.morel@kappa.example", "lea.morel@kappa.example")).isEmpty();
        assertThat(InboxWatcherService.displayName(null, "lea.morel@kappa.example")).isEmpty();
    }

    @Test
    void namesTheCompanyOfADomainPastACountrysSecondLevel() {
        assertThat(InboxWatcherService.companyName("acme.fr")).isEqualTo("Acme");
        assertThat(InboxWatcherService.companyName("mail.acme.fr")).isEqualTo("Acme");
        assertThat(InboxWatcherService.companyName("acme.co.uk")).isEqualTo("Acme");
        assertThat(InboxWatcherService.companyName("rh.acme.com.au")).isEqualTo("Acme");
        assertThat(InboxWatcherService.companyName("lyon.gouv.fr")).isEqualTo("Lyon");
        // A company whose own name is a second level, under a generic ending, keeps it.
        assertThat(InboxWatcherService.companyName("co.com")).isEqualTo("Co");
        assertThat(InboxWatcherService.companyName("localhost")).isEqualTo("Localhost");
    }
}
