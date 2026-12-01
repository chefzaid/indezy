package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.service.ContactImportService;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Alice pastes her client's contacts: those she has already, case aside, are skipped; a file too large is refused whole. */
class ContactImportIntegrationTest extends TwoAccountsIntegrationTest {

    private ResponseEntity<Map> importing(String content) {
        return call(alice, HttpMethod.POST, "/contacts/import/by-client/" + aliceClientId, Map.of("content", content), Map.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void skipsTheContactsTheWorkspaceHasAndRefusesAFileTooLarge() {
        call(alice, HttpMethod.POST, "/contacts", Map.of("firstName", "Marie", "lastName", "Dubois", "email", "Marie.Dubois@Acme.example",
            "clientId", aliceClientId), Map.class);
        // Bob's contact with the same email is his own: it skips nothing of Alice's.
        long bobClient = idOf(call(bob, HttpMethod.POST, "/clients", Map.of("companyName", "Bob Corp", "city", "Lyon", "isFinal", true,
            "freelanceId", bob.freelanceId()), Map.class));
        call(bob, HttpMethod.POST, "/contacts", Map.of("firstName", "Paul", "email", "paul@acme.example", "clientId", bobClient), Map.class);

        ResponseEntity<Map> imported = importing("""
            First Name,Last Name,Email
            Marie,Dubois,marie.dubois@acme.example
            Paul,Martin,PAUL@acme.example
            Léa,Petit,lea@acme.example
            Léa,Petit,Lea@Acme.example
            """);
        assertThat(imported.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(imported.getBody()).containsEntry("imported", 2).containsEntry("skipped", 2).containsEntry("total", 4);
        assertThat((List<Map<String, Object>>) call(alice, HttpMethod.GET, "/contacts/by-client/" + aliceClientId, null, List.class).getBody())
            .extracting(contact -> contact.get("firstName")).containsExactlyInAnyOrder("Marie", "Paul", "Léa");

        StringBuilder many = new StringBuilder("First Name\n");
        for (int i = 0; i <= ContactImportService.CONTACTS_MAX; i++) {
            many.append("Contact").append(i).append('\n');
        }
        ResponseEntity<Map> refused = importing(many.toString());
        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(refused.getBody()).containsEntry("message", "Import at most 1,000 contacts at once");
        assertThat(importing("x".repeat(ContactImportService.CONTENT_MAX + 1)).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(alice, HttpMethod.GET, "/contacts/by-client/" + aliceClientId, null, List.class).getBody()).hasSize(3);
    }
}
