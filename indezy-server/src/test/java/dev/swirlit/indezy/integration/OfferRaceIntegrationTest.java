package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.model.enums.OfferLeftOutSite;
import dev.swirlit.indezy.model.enums.OfferSite;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.util.List;
import java.util.Map;

import static dev.swirlit.indezy.integration.RacedOnce.racedOnce;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.verify;

/**
 * A change to an offer, a site or a publisher whose row another request created at the same moment: each repository
 * first answers there is none, as it did to the request that raced, so the insert breaks the unique key; the change is
 * tried once more in a transaction of its own and lands on the row there, kept once.
 */
@MockitoSpyBean(types = {dev.swirlit.indezy.repository.JobOfferStateRepository.class,
    dev.swirlit.indezy.repository.OfferBoardVisitRepository.class, dev.swirlit.indezy.repository.OfferSiteExclusionRepository.class,
    dev.swirlit.indezy.repository.OfferPublisherBlockRepository.class})
class OfferRaceIntegrationTest extends OfferIntegrationTestSupport {

    @Test
    void savesAnOfferWhoseStateWasCreatedAtTheSameMoment() {
        call(alice, HttpMethod.PUT, "/offers/" + paris.getId() + "/state", Map.of("seen", true));
        racedOnce(states).findByFreelanceIdAndOfferId(alice.freelanceId(), paris.getId());

        ResponseEntity<Map> saved = call(alice, HttpMethod.PUT, "/offers/" + paris.getId() + "/state", Map.of("saved", true));

        assertThat(saved.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(saved.getBody()).containsEntry("saved", true).containsEntry("seen", true);
        assertThat(states.findAll()).filteredOn(state -> state.getOffer().getId().equals(paris.getId())).hasSize(1);
        verify(states, atLeast(2)).findByFreelanceIdAndOfferId(alice.freelanceId(), paris.getId());
    }

    @Test
    void savesAndMarksSeenAnOfferChangedAtTheSameMoment() throws Exception {
        call(alice, HttpMethod.PUT, "/offers/" + paris.getId() + "/state", Map.of("hidden", false));
        // Opening the offer marks it seen while it is saved and noted, from several tabs at once: each change is kept.
        java.util.concurrent.ExecutorService tabs = java.util.concurrent.Executors.newFixedThreadPool(6);
        try {
            List<Map<String, Object>> changes = List.of(Map.of("seen", true), Map.of("saved", true), Map.of("note", "Rappeler lundi"),
                Map.of("seen", true), Map.of("saved", true), Map.of("seen", true));
            List<java.util.concurrent.Future<HttpStatus>> sent = new java.util.ArrayList<>();
            for (Map<String, Object> change : changes) {
                sent.add(tabs.submit(() -> HttpStatus.valueOf(call(alice, HttpMethod.PUT, "/offers/" + paris.getId() + "/state", change)
                    .getStatusCode().value())));
            }
            for (java.util.concurrent.Future<HttpStatus> answer : sent) {
                assertThat(answer.get(60, java.util.concurrent.TimeUnit.SECONDS)).isEqualTo(HttpStatus.OK);
            }
        } finally {
            tabs.shutdownNow();
        }
        assertThat(call(alice, HttpMethod.PUT, "/offers/" + paris.getId() + "/state", Map.of()).getBody())
            .containsEntry("saved", true).containsEntry("seen", true).containsEntry("note", "Rappeler lundi");
    }

    @Test
    void recordsAVisitOrAnExclusionOfASiteCreatedAtTheSameMoment() {
        call(alice, HttpMethod.PUT, "/offers/sites/left-out/MALT/visit", null);
        racedOnce(visits).findByFreelanceIdAndSite(alice.freelanceId(), OfferLeftOutSite.MALT);
        assertThat(call(alice, HttpMethod.PUT, "/offers/sites/left-out/MALT/visit", null).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(visits.findAll()).filteredOn(visit -> visit.getSite() == OfferLeftOutSite.MALT).hasSize(1);

        call(alice, HttpMethod.PUT, "/offers/sites/FREE_WORK/exclusion", Map.of("excluded", true));
        racedOnce(exclusions).existsByFreelanceIdAndSite(alice.freelanceId(), OfferSite.FREE_WORK);
        ResponseEntity<Map> excluded = call(alice, HttpMethod.PUT, "/offers/sites/FREE_WORK/exclusion", Map.of("excluded", true));
        assertThat(excluded.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(excluded.getBody()).containsEntry("excluded", true);
        assertThat(exclusions.findAll()).filteredOn(exclusion -> exclusion.getSite() == OfferSite.FREE_WORK).hasSize(1);
    }

    @Test
    void blocksAPublisherBlockedAtTheSameMomentOnce() {
        Object first = call(alice, HttpMethod.POST, "/offers/blocked-publishers", Map.of("name", "Conseil Z")).getBody().get("id");
        racedOnce(blocks).findByFreelanceIdAndPublisherKey(eq(alice.freelanceId()), any());

        ResponseEntity<Map> again = call(alice, HttpMethod.POST, "/offers/blocked-publishers", Map.of("name", "Conseil Z"));

        assertThat(again.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(again.getBody()).containsEntry("id", first);
        assertThat(blocks.findAll()).hasSize(1);
    }

    @Test
    void importsAnOfferOrForgetsAnApplicationWhoseStateWasCreatedAtTheSameMoment() {
        call(alice, HttpMethod.PUT, "/offers/" + paris.getId() + "/state", Map.of("seen", true));
        racedOnce(states).findByFreelanceIdAndOfferId(alice.freelanceId(), paris.getId());

        ResponseEntity<Map> imported = call(alice, HttpMethod.POST, "/offers/" + paris.getId() + "/import", null);

        assertThat(imported.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(states.findAll()).filteredOn(state -> state.getOffer().getId().equals(paris.getId())).hasSize(1)
            .allSatisfy(state -> assertThat(state.getImportedProject()).isNotNull());

        racedOnce(states).findByFreelanceIdAndOfferId(alice.freelanceId(), paris.getId());
        assertThat(call(alice, HttpMethod.DELETE, "/offers/" + paris.getId() + "/application", null).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(states.findAll()).filteredOn(state -> state.getOffer().getId().equals(paris.getId())).hasSize(1);
    }
}
