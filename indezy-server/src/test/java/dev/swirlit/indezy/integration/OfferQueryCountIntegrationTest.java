package dev.swirlit.indezy.integration;

import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The offer feed and its pages read the workspace's states, notes and sites in batches: what they cost stays the same with
 * ten offers saved and noted, or thirty.
 */
class OfferQueryCountIntegrationTest extends OfferIntegrationTestSupport {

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

    private Long first;

    private void seed(int from, int to) {
        Instant now = Instant.now();
        for (int index = from; index < to; index++) {
            // Every third offer from the same publisher, whose page then lists more of them.
            String publisher = index % 3 == 0 ? "Conseil Partagé" : "Conseil " + index;
            long id = offers.save(offer("count-" + index, "Développeur Java " + index, publisher, now.minus(Duration.ofMinutes(index)),
                45.76, 4.83)).getId();
            first = first == null ? id : first;
            call(alice, HttpMethod.PUT, "/offers/" + id + "/state", Map.of("saved", true, "note", "Rappeler " + index));
        }
    }

    @Test
    void costsTheSameQueriesWithTenOrThirtyOffers() {
        List<String> paths = List.of("/offers", "/offers?view=SAVED", "/offers?q=java", "/offers?sort=RATE", "/offers/market", "/offers/skills",
            "/offers/regions", "/offers/sites", "/offers/sites/health", "/offers/searches", "/offers/blocked-publishers/suggestions",
            "/offers/skills-gap");
        seed(0, 10);
        paths = new java.util.ArrayList<>(paths);
        paths.addAll(List.of("/offers/market/trends", "/offers/publishers/Conseil Partagé", "/offers/" + first, "/offers/blocked-publishers",
            "/offers/hidden-words/suggestions", "/offers/searches/suggestions", "/offers/searches/alerts"));
        // Each path read as a page reads it: a refusal would count nothing.
        paths.forEach(path -> assertThat(call(alice, HttpMethod.GET, path, null, String.class).getStatusCode().is2xxSuccessful()).as(path).isTrue());
        Map<String, Long> ten = new LinkedHashMap<>();
        paths.forEach(path -> ten.put(path, statementsFor(() -> call(alice, HttpMethod.GET, path, null, String.class))));
        seed(10, 30);
        paths.forEach(path -> assertThat(statementsFor(() -> call(alice, HttpMethod.GET, path, null, String.class)))
            .as(path).isLessThanOrEqualTo(ten.get(path) + 2));
    }
}
