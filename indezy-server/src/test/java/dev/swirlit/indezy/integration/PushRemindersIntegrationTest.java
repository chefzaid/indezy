package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.model.PushSubscription;
import dev.swirlit.indezy.push.PushEvent;
import dev.swirlit.indezy.push.PushReminders;
import dev.swirlit.indezy.push.PushService;
import dev.swirlit.indezy.repository.PushSubscriptionRepository;
import dev.swirlit.indezy.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The interview reminder as the schedule runs it (not through the proxy of {@link PushReminders#interviews()}): the steps
 * read without a transaction around them, each pushed in one of its own, the opportunity's client named in the text.
 */
class PushRemindersIntegrationTest extends TwoAccountsIntegrationTest {

    @MockitoBean
    private PushService push;

    @Autowired
    private PushReminders reminders;

    @Autowired
    private PushSubscriptionRepository subscriptions;

    @Autowired
    private UserRepository users;

    @Test
    @SuppressWarnings("unchecked")
    void pushesAnInterviewWithinTheHourNamingItsClient() {
        when(push.available()).thenReturn(true);
        long userId = users.findByEmail(aliceEmail).orElseThrow().getId();
        PushSubscription subscription = new PushSubscription();
        subscription.setUserId(userId);
        subscription.setEndpoint("https://push.example/alice-" + userId);
        subscription.setP256dh("key");
        subscription.setAuth("auth");
        subscriptions.save(subscription);
        long project = idOf(call(alice, HttpMethod.POST, "/projects", Map.of("role", "Lead Java", "dailyRate", 650, "clientId", aliceClientId),
            Map.class));
        LocalDateTime soon = LocalDateTime.now(ZoneId.of("Europe/Paris")).plusMinutes(30).truncatedTo(ChronoUnit.MINUTES);
        call(alice, HttpMethod.POST, "/interview-steps", Map.of("title", "Entretien technique", "status", "PLANNED",
            "date", soon.toString(), "projectId", project), Map.class);

        reminders.interviewsSoon();

        org.mockito.ArgumentCaptor<Map<dev.swirlit.indezy.model.enums.DocumentLanguage, String[]>> text =
            org.mockito.ArgumentCaptor.forClass(Map.class);
        verify(push, timeout(2000)).notify(eq(PushEvent.INTERVIEWS), eq(List.of(userId)), text.capture(), eq("/projects/" + project));
        assertThat(text.getValue().get(dev.swirlit.indezy.model.enums.DocumentLanguage.FR)[1]).contains("Lead Java").contains("(");
    }
}
