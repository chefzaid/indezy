package dev.swirlit.indezy.integration;

import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Lists read their records' relations in batches rather than one record at a time: the queries a list costs stay about
 * the same however many records it holds.
 */
class QueryCountIntegrationTest extends TwoAccountsIntegrationTest {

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

    @Test
    @SuppressWarnings("unchecked")
    void listsTheProjectsContactsAndClientsWithoutAQueryPerRecord() {
        for (int index = 0; index < 30; index++) {
            long client = idOf(call(alice, HttpMethod.POST, "/clients", Map.of("companyName", "Client " + index, "city", "Lyon", "isFinal", true,
                "freelanceId", alice.freelanceId()), Map.class));
            call(alice, HttpMethod.POST, "/projects", Map.of("role", "Mission " + index, "dailyRate", 600, "status", "CONTACT", "clientId", client,
                "techStack", "Java"), Map.class);
            call(alice, HttpMethod.POST, "/contacts", Map.of("firstName", "Contact", "lastName", "N" + index, "email", "c" + index + "@client.example",
                "clientId", client), Map.class);
        }
        long statements = statementsFor(() -> assertThat(call(alice, HttpMethod.GET, "/projects/by-freelance/" + alice.freelanceId(), null,
            List.class).getBody()).hasSizeGreaterThanOrEqualTo(30));
        assertThat(statements).isLessThan(15);
        long board = statementsFor(() -> assertThat(call(alice, HttpMethod.GET, "/projects/kanban/" + alice.freelanceId(), null, Map.class)
            .getStatusCode().is2xxSuccessful()).isTrue());
        assertThat(board).isLessThan(15);
        long contacts = statementsFor(() -> assertThat(call(alice, HttpMethod.GET, "/contacts/by-freelance/" + alice.freelanceId(), null,
            List.class).getBody()).hasSizeGreaterThanOrEqualTo(30));
        long clients = statementsFor(() -> assertThat(call(alice, HttpMethod.GET, "/clients/by-freelance/" + alice.freelanceId(), null,
            List.class).getBody()).hasSizeGreaterThanOrEqualTo(30));
        assertThat(contacts).isLessThan(15);
        assertThat(clients).isLessThan(15);
    }
}
