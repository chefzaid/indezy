package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.mail.Email;
import dev.swirlit.indezy.mail.MailException;
import dev.swirlit.indezy.mail.ResendMailer;
import dev.swirlit.indezy.model.enums.FeatureFlag;
import dev.swirlit.indezy.service.FeatureFlagService;
import dev.swirlit.indezy.service.WeeklyDigestService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Alice's weekly digest over HTTP, Resend replaced: turned on from her notifications, sent once a week in English with
 * her interview and the new offer matching her profile, given back when Resend refuses it, never sent to Bob, who left it
 * off, and stopped by the mailbox's one-click unsubscribe.
 */
@TestPropertySource(properties = "indezy.mail.resend-api-key=re_test")
class WeeklyDigestIntegrationTest extends OfferIntegrationTestSupport {

    @MockitoBean
    private ResendMailer mailer;

    @Autowired
    private WeeklyDigestService digests;

    @Autowired
    private FeatureFlagService flags;

    @Test
    @SuppressWarnings("unchecked")
    void sendsAliceHerWeekOnceAndStopsFromTheEmail() throws Exception {
        when(mailer.configured()).thenReturn(true);
        when(mailer.send(any())).thenThrow(new MailException("Resend refused it")).thenReturn("49a3999c");
        users.findByEmail(alice.email()).ifPresent(user -> {
            user.setSkills(List.of("Java"));
            user.setLanguagePreference("en");
            users.save(user);
        });
        Map<String, Object> settings = new HashMap<>(call(alice, HttpMethod.GET, "/users/notifications", null).getBody());
        settings.put("weeklyReports", true);
        assertThat(call(alice, HttpMethod.PUT, "/users/notifications", settings).getBody()).containsEntry("weeklyReports", true);
        long clientId = ((Number) call(alice, HttpMethod.POST, "/clients", Map.of("companyName", "Acme", "city", "Lyon", "isFinal", true,
            "freelanceId", alice.freelanceId())).getBody().get("id")).longValue();
        long projectId = ((Number) call(alice, HttpMethod.POST, "/projects", Map.of("role", "Lead Java", "dailyRate", 650,
            "freelanceId", alice.freelanceId(), "clientId", clientId, "status", "INTERVIEW")).getBody().get("id")).longValue();
        assertThat(call(alice, HttpMethod.POST, "/interview-steps", Map.of("title", "Technical interview", "projectId", projectId,
            "status", "PLANNED", "date", LocalDateTime.now().plusDays(2).withNano(0).toString())).getStatusCode()).isEqualTo(HttpStatus.CREATED);
        LocalDate week = LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));

        // Refused by Resend: given back, and sent at the next run.
        assertThat(digests.send(week)).isZero();
        assertThat(digests.send(week)).isEqualTo(1);
        assertThat(digests.send(week)).isZero();

        ArgumentCaptor<Email> sent = ArgumentCaptor.forClass(Email.class);
        verify(mailer, org.mockito.Mockito.times(2)).send(sent.capture());
        Email email = sent.getValue();
        assertThat(email.to()).isEqualTo(alice.email());
        assertThat(email.subject()).startsWith("Your Indezy week of");
        assertThat(email.text()).contains("Technical interview", "Lead Java (Acme)", "1 open opportunities", "1 new offer matches your profile",
            "Développeur Java Spring");
        assertThat(email.idempotencyKey()).isEqualTo("weekly-digest/" + users.findByEmail(alice.email()).orElseThrow().getId() + "/" + week);
        String unsubscribe = email.headers().get("List-Unsubscribe");
        assertThat(unsubscribe).contains("/api/public/weekly-digest/unsubscribe/");

        // The mailbox's one-click unsubscribe stops it.
        String token = unsubscribe.substring(unsubscribe.lastIndexOf('/') + 1, unsubscribe.length() - 1);
        assertThat(restTemplate.postForEntity(url("/public/weekly-digest/unsubscribe/" + token), null, String.class).getStatusCode())
            .isEqualTo(HttpStatus.OK);
        assertThat(call(alice, HttpMethod.GET, "/users/notifications", null).getBody()).containsEntry("weeklyReports", false);
        assertThat(restTemplate.postForEntity(url("/public/weekly-digest/unsubscribe/not-a-token"), null, String.class).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);
        clearInvocations(mailer);
        assertThat(digests.send(week.plusWeeks(1))).isZero();
        verify(mailer, never()).send(any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void leavesOutTheSectionsAliceDoesNotWant() throws Exception {
        when(mailer.configured()).thenReturn(true);
        when(mailer.send(any())).thenReturn("49a3999c");
        users.findByEmail(alice.email()).ifPresent(user -> {
            user.setSkills(List.of("Java"));
            user.setLanguagePreference("en");
            users.save(user);
        });
        Map<String, Object> settings = new HashMap<>(call(alice, HttpMethod.GET, "/users/notifications", null).getBody());
        assertThat((List<String>) settings.get("weeklyDigestSections")).hasSize(11);
        settings.put("weeklyReports", true);
        settings.put("weeklyDigestSections", List.of("PIPELINE", "MISSIONS_ENDING"));
        assertThat((List<String>) call(alice, HttpMethod.PUT, "/users/notifications", settings).getBody().get("weeklyDigestSections"))
            .containsExactlyInAnyOrder("PIPELINE", "MISSIONS_ENDING");
        // A change naming only another switch keeps the sections.
        assertThat((List<String>) call(alice, HttpMethod.PUT, "/users/notifications", Map.of("newOffersBadge", true)).getBody()
            .get("weeklyDigestSections")).containsExactlyInAnyOrder("PIPELINE", "MISSIONS_ENDING");
        long clientId = ((Number) call(alice, HttpMethod.POST, "/clients", Map.of("companyName", "Acme", "city", "Lyon", "isFinal", true,
            "freelanceId", alice.freelanceId())).getBody().get("id")).longValue();
        long projectId = ((Number) call(alice, HttpMethod.POST, "/projects", Map.of("role", "Lead Java", "dailyRate", 650,
            "freelanceId", alice.freelanceId(), "clientId", clientId, "status", "INTERVIEW")).getBody().get("id")).longValue();
        call(alice, HttpMethod.POST, "/interview-steps", Map.of("title", "Technical interview", "projectId", projectId,
            "status", "PLANNED", "date", LocalDateTime.now().plusDays(2).withNano(0).toString()));

        assertThat(digests.send(LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)))).isEqualTo(1);
        ArgumentCaptor<Email> sent = ArgumentCaptor.forClass(Email.class);
        verify(mailer).send(sent.capture());
        assertThat(sent.getValue().text()).contains("1 open opportunities").doesNotContain("Technical interview", "new offer");

        // Only the offers kept, the next week: the new offer and nothing else.
        clearInvocations(mailer);
        call(alice, HttpMethod.PUT, "/users/notifications", Map.of("weeklyDigestSections", List.of("OFFERS")));
        assertThat(digests.send(LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).plusWeeks(1))).isEqualTo(1);
        verify(mailer).send(sent.capture());
        assertThat(sent.getValue().text()).contains("new offer").doesNotContain("open opportunities", "Technical interview");
    }

    @Test
    void tellsAliceTheWeeksMostLikedPostOfTheTagsSheFollows() throws Exception {
        when(mailer.configured()).thenReturn(true);
        when(mailer.send(any())).thenReturn("49a3999c");
        users.findByEmail(alice.email()).ifPresent(user -> {
            user.setLanguagePreference("en");
            users.save(user);
        });
        call(alice, HttpMethod.PUT, "/users/notifications", Map.of("weeklyReports", true, "weeklyDigestSections", List.of("NETWORK_TAGS")));
        LocalDate week = LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        // The network off: nothing to say (each empty week is still claimed, so each try is a week later).
        flags.set(FeatureFlag.SOCIAL_NETWORK, false);
        digests.send(week);
        verify(mailer, never()).send(org.mockito.ArgumentMatchers.argThat(email -> email.to().equals(alice.email())));

        flags.set(FeatureFlag.SOCIAL_NETWORK, true);
        try {
            Account carol = register("Carol");
            for (Account member : List.of(alice, bob, carol)) {
                call(member, HttpMethod.PUT, "/network/membership", Map.of("handle", "m_" + UUID.randomUUID().toString().substring(0, 8)
                    .replace("-", ""), "fields", Map.of("photo", true, "headline", true, "stack", true, "location", true,
                    "availability", true, "languages", true, "remote", false)));
            }
            String tag = "t" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
            digests.send(week.plusWeeks(1));
            verify(mailer, never()).send(org.mockito.ArgumentMatchers.argThat(email -> email.to().equals(alice.email())));
            assertThat(call(alice, HttpMethod.PUT, "/network/tags/" + tag + "/follow", null, List.class).getBody()).contains(tag);
            Object liked = call(bob, HttpMethod.POST, "/network/posts", Map.of("text", "Retour sur #" + tag + " en production")).getBody().get("id");
            call(carol, HttpMethod.POST, "/network/posts", Map.of("text", "Sans J'aime #" + tag));
            call(carol, HttpMethod.PUT, "/network/posts/" + liked + "/like", null);

            assertThat(digests.send(week.plusWeeks(2))).isPositive();
            ArgumentCaptor<Email> sent = ArgumentCaptor.forClass(Email.class);
            verify(mailer, org.mockito.Mockito.atLeastOnce()).send(sent.capture());
            Email toAlice = sent.getAllValues().stream().filter(email -> email.to().equals(alice.email())).findFirst().orElseThrow();
            assertThat(toAlice.text()).contains("Most liked in the tags you follow", "#" + tag + " · Bob",
                "\"Retour sur #" + tag + " en production\" (1 likes)", "/network/tags/" + tag).doesNotContain("Sans J'aime");
        } finally {
            flags.set(FeatureFlag.SOCIAL_NETWORK, true);
        }
    }

    @Test
    void sendsNothingWithoutResendAndKnowsNoBlankOrOverlongLink() throws Exception {
        when(mailer.configured()).thenReturn(false);
        assertThat(digests.send(LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)))).isZero();
        verify(mailer, never()).send(any());

        assertThatThrownBy(() -> digests.unsubscribe(null)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> digests.unsubscribe("  ")).isInstanceOf(ResourceNotFoundException.class);
        assertThat(restTemplate.postForEntity(url("/public/weekly-digest/unsubscribe/" + "a".repeat(65)), null, String.class).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);
    }
}
