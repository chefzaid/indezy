package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.repository.ContactRelationRepository;
import dev.swirlit.indezy.repository.ProjectReferralRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.util.List;
import java.util.Map;

import static dev.swirlit.indezy.integration.RacedOnce.racedOnce;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;

/**
 * A mission's co-optation or a link between two contacts saved twice at the same moment (a double click): the second
 * save, tried once more, lands on the row the first created, kept once.
 */
@MockitoSpyBean(types = {ProjectReferralRepository.class, ContactRelationRepository.class, dev.swirlit.indezy.repository.BookingPageRepository.class})
class WorkspaceRaceIntegrationTest extends TwoAccountsIntegrationTest {

    @Autowired
    private ProjectReferralRepository referrals;

    @Autowired
    private ContactRelationRepository relations;

    @Test
    @SuppressWarnings("unchecked")
    void savesACooptationOnce() {
        long project = idOf(call(alice, HttpMethod.POST, "/projects", Map.of("role", "Lead Kafka", "dailyRate", 600, "status", "WON",
            "clientId", aliceClientId, "freelanceId", alice.freelanceId(), "startDate", "2026-09-01", "durationInMonths", 6), Map.class));
        Map<String, Object> referral = Map.of("referrer", "@leo_m", "direction", "I_PAY", "status", "PROMISED");
        call(alice, HttpMethod.PUT, "/projects/" + project + "/referral", referral, Map.class);
        racedOnce(referrals).findByProjectId(any());

        ResponseEntity<Map> again = call(alice, HttpMethod.PUT, "/projects/" + project + "/referral",
            Map.of("referrer", "@leo_m", "direction", "I_PAY", "status", "DUE"), Map.class);

        assertThat(again.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat((Map<String, Object>) again.getBody().get("referral")).containsEntry("status", "DUE");
        assertThat(referrals.findAll()).filteredOn(found -> found.getProjectId().equals(project)).hasSize(1);
    }

    @Test
    void linksTwoContactsOnce() {
        long lea = idOf(call(alice, HttpMethod.POST, "/contacts", Map.of("firstName", "Léa", "lastName", "Martin", "clientId", aliceClientId),
            Map.class));
        long paul = idOf(call(alice, HttpMethod.POST, "/contacts", Map.of("firstName", "Paul", "lastName", "Durand", "clientId", aliceClientId),
            Map.class));
        call(alice, HttpMethod.PUT, "/contacts/" + lea + "/relations", Map.of("otherId", paul), Map.class);
        racedOnce(relations).findByFirstIdAndSecondId(any(), any());

        ResponseEntity<Map> again = call(alice, HttpMethod.PUT, "/contacts/" + lea + "/relations", Map.of("otherId", paul, "note", "Binôme"),
            Map.class);

        assertThat(again.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(again.getBody()).containsEntry("note", "Binôme");
        assertThat(relations.findAll()).filteredOn(found -> found.getFirst().getId().equals(Math.min(lea, paul))).hasSize(1);
    }

    @Autowired
    private dev.swirlit.indezy.repository.BookingPageRepository pages;

    @Test
    void setsUpTheBookingPageOnce() {
        Map<String, Object> settings = Map.of("enabled", true, "title", "Appel", "durationMinutes", 30, "bufferMinutes", 0, "minNoticeHours", 0,
            "maxDaysAhead", 14, "windows", List.of(Map.of("dayOfWeek", "MONDAY", "start", "09:00", "end", "12:00")));
        Object slug = call(alice, HttpMethod.PUT, "/users/booking-page", settings, Map.class).getBody().get("slug");
        racedOnce(pages).findByFreelanceId(alice.freelanceId());

        ResponseEntity<Map> again = call(alice, HttpMethod.PUT, "/users/booking-page", settings, Map.class);

        assertThat(again.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(again.getBody()).containsEntry("slug", slug);
        assertThat(pages.findAll()).filteredOn(page -> page.getFreelanceId().equals(alice.freelanceId())).hasSize(1);
    }
}

