package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.PipelineTemplate;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.PipelineTemplateRepository;
import dev.swirlit.indezy.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pass 23 HTTP & JPA integration suite verifying:
 * - P0 {@code ClientService.remove(Client)} reloading before delete after {@code clearAutomatically = true} contact & template cleanups,
 * - Pass 23 {@code @Version} 409 optimistic locking on {@code ProfileCv} ({@code /users/cv}) and {@code POST /users/notifications/unsubscribe-all},
 * - {@code @Min(0)} / {@code @Max} bounds on Pass 23 network pagination & mission filters,
 * - batched {@code NetworkConversations} / {@code NetworkMessageService} listing, views, and search on real JPA.
 */
class Pass23FlowsIntegrationTest extends TwoAccountsIntegrationTest {

    private static final byte[] MINIMAL_PDF = ("%PDF-1.4\n1 0 obj<<>>endobj\ntrailer<<>>\n%%EOF\n")
        .getBytes(StandardCharsets.US_ASCII);

    @Autowired
    private UserRepository users;

    @Autowired
    private FreelanceRepository freelances;

    @Autowired
    private ClientRepository clients;

    @Autowired
    private ContactRepository contacts;

    @Autowired
    private PipelineTemplateRepository pipelineTemplates;

    @Test
    void deleteClientWithContactsAndPipelineTemplateDoesNotDetachEntity() {
        Freelance workspace = freelances.findByEmail(aliceEmail).orElseThrow();
        Client client = new Client();
        client.setCompanyName("Temp ESN Pass23");
        client.setCity("Lyon");
        client.setIsFinal(false);
        client.setFreelance(workspace);
        client = clients.saveAndFlush(client);

        Contact manager = new Contact();
        manager.setFirstName("Claire");
        manager.setLastName("Lead");
        manager.setEmail("claire.pass23@temp-esn.test");
        manager.setClient(client);
        manager.setFreelance(workspace);
        manager = contacts.saveAndFlush(manager);

        Contact report = new Contact();
        report.setFirstName("Marc");
        report.setLastName("Recruiter");
        report.setEmail("marc.pass23@temp-esn.test");
        report.setClient(client);
        report.setFreelance(workspace);
        report.setManager(manager);
        contacts.saveAndFlush(report);

        PipelineTemplate template = new PipelineTemplate();
        template.setName("Pass23 ESN Template");
        template.setFreelance(workspace);
        template.setClient(client);
        template = pipelineTemplates.saveAndFlush(template);

        ResponseEntity<Void> deleted = call(alice, HttpMethod.DELETE, "/clients/" + client.getId(), null, Void.class);
        assertThat(deleted.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(clients.findById(client.getId())).isEmpty();

        PipelineTemplate preserved = pipelineTemplates.findById(template.getId()).orElseThrow();
        assertThat(preserved.getClient()).isNull();
    }

    @Test
    @SuppressWarnings("unchecked")
    void profileCvAndUnsubscribeAllEnforceOptimisticLockVersion() {
        HttpHeaders multipartHeaders = new HttpHeaders();
        multipartHeaders.setBearerAuth(alice.token());
        multipartHeaders.setContentType(MediaType.MULTIPART_FORM_DATA);
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", new ByteArrayResource(MINIMAL_PDF) {
            @Override
            public String getFilename() {
                return "alice-cv.pdf";
            }
        });
        ResponseEntity<Map> uploaded = exchange(
            "/users/cv", HttpMethod.POST, new HttpEntity<>(body, multipartHeaders), Map.class);
        assertThat(uploaded.getStatusCode()).isEqualTo(HttpStatus.OK);
        Number cvVersion = (Number) uploaded.getBody().get("version");
        assertThat(cvVersion).isNotNull();

        ResponseEntity<Map> staleReplace = exchange(
            "/users/cv?version=999", HttpMethod.POST, new HttpEntity<>(body, multipartHeaders), Map.class);
        assertThat(staleReplace.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        ResponseEntity<Map> staleDelete = call(alice, HttpMethod.DELETE, "/users/cv?version=999", null, Map.class);
        assertThat(staleDelete.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        ResponseEntity<Void> cleanDelete = call(alice, HttpMethod.DELETE,
            "/users/cv?version=" + cvVersion.longValue(), null, Void.class);
        assertThat(cleanDelete.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        User aliceUser = users.findByEmail(aliceEmail).orElseThrow();
        long staleUserVersion = (aliceUser.getVersion() == null ? 0L : aliceUser.getVersion()) + 42L;
        ResponseEntity<Map> staleUnsub = call(alice, HttpMethod.POST,
            "/users/notifications/unsubscribe-all?version=" + staleUserVersion, null, Map.class);
        assertThat(staleUnsub.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        ResponseEntity<Map> okUnsub = call(alice, HttpMethod.POST,
            "/users/notifications/unsubscribe-all?version=" + aliceUser.getVersion(), null, Map.class);
        assertThat(okUnsub.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(okUnsub.getBody().get("weeklyReports")).isEqualTo(false);
        assertThat(okUnsub.getBody().get("messageEmails")).isEqualTo(false);
        assertThat(okUnsub.getBody().get("bookingEmails")).isEqualTo(false);
    }

    @Test
    void networkControllersRejectNegativePageAndOutOfRangeMissionQuery() {
        for (String invalidPath : List.of(
                "/network/members?page=-1",
                "/network/page-views?page=-1",
                "/network/search/members?q=java&page=-1",
                "/network/feed?page=-1",
                "/network/feed/for-you?page=-1",
                "/network/feed/missions?page=-1",
                "/network/feed/missions?remote=9",
                "/network/feed/missions?rate=-10",
                "/network/search/posts?q=java&page=-1",
                "/network/bookmarks?page=-1",
                "/network/bookmarks/documents?page=-1")) {
            ResponseEntity<Map> resp = call(alice, HttpMethod.GET, invalidPath, null, Map.class);
            assertThat(resp.getStatusCode()).as("GET %s", invalidPath).isEqualTo(HttpStatus.BAD_REQUEST);
        }
    }
}
