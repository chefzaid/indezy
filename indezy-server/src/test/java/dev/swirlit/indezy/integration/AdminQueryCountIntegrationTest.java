package dev.swirlit.indezy.integration;

import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.TestPropertySource;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** The admin console's pages read their accounts in batches: what they cost stays the same with five accounts more or fifteen. */
@TestPropertySource(properties = "indezy.admin.emails=" + AdminQueryCountIntegrationTest.CHIEF)
class AdminQueryCountIntegrationTest extends TwoAccountsIntegrationTest {

    static final String CHIEF = "chief.counted@example.com";

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    private long statementsFor(Runnable request) {
        Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        statistics.clear();
        request.run();
        long count = statistics.getPrepareStatementCount();
        statistics.setStatisticsEnabled(false);
        return count;
    }

    /** Accounts that sign up, add a client and an opportunity, as members starting out do, and ask support a question. */
    private void accounts(int count) {
        for (int index = 0; index < count; index++) {
            Account account = register("counted" + UUID.randomUUID().toString().substring(0, 6));
            long client = idOf(call(account, HttpMethod.POST, "/clients", Map.of("companyName", "Client " + index, "city", "Lyon", "isFinal", true,
                "freelanceId", account.freelanceId()), Map.class));
            call(account, HttpMethod.POST, "/projects", Map.of("role", "Mission " + index, "dailyRate", 600, "status", "CONTACT", "clientId", client),
                Map.class);
            call(account, HttpMethod.POST, "/support/requests", Map.of("kind", "QUESTION", "subject", "Question " + index,
                "description", "Comment exporter mes factures ?"), Map.class);
        }
    }

    @Test
    void costsTheSameQueriesWithFiveOrFifteenAccountsMore() {
        Account chief = registerAs(CHIEF);
        List<String> paths = List.of("/admin/overview", "/admin/accounts", "/admin/accounts?query=counted", "/admin/features",
            "/admin/help-feedback", "/admin/support/requests", "/admin/network/reports", "/admin/network/reports/dashboard");
        accounts(5);
        // Each path read as a page reads it: a refusal would count nothing.
        paths.forEach(path -> assertThat(call(chief, HttpMethod.GET, path, null, String.class).getStatusCode().is2xxSuccessful()).as(path).isTrue());
        Map<String, Long> five = new LinkedHashMap<>();
        paths.forEach(path -> five.put(path, statementsFor(() -> call(chief, HttpMethod.GET, path, null, String.class))));
        accounts(10);
        paths.forEach(path -> assertThat(statementsFor(() -> call(chief, HttpMethod.GET, path, null, String.class)))
            .as(path).isLessThanOrEqualTo(five.get(path) + 2));
    }
}
