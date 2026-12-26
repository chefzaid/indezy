package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.OfferMatchDto;
import dev.swirlit.indezy.model.NetworkPost;
import dev.swirlit.indezy.model.NetworkPostDetails;
import dev.swirlit.indezy.repository.JobOfferSpecifications.Origin;
import dev.swirlit.indezy.repository.OfferMatch;
import dev.swirlit.indezy.scraping.GeoLocator;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NetworkMissionMatchServiceTest {

    private static final Origin PARIS = new Origin(48.8589, 2.347);

    private final OfferSearchService offers = mock(OfferSearchService.class);
    private final GeoLocator geoLocator = mock(GeoLocator.class);
    private final NetworkMissionMatchService service = new NetworkMissionMatchService(offers, geoLocator);

    @Test
    void scoresTheMissionsWithTheCitiesAlreadyLocatedAskingNoGeocoding() {
        when(offers.profile(7L)).thenReturn(new OfferMatch.Profile(List.of("Java"), 600, PARIS));
        when(geoLocator.cachedCities(any())).thenReturn(Map.of(
            "Courbevoie", new GeoLocator.Place("Courbevoie", "92", "11", 48.8976, 2.2574),
            "Marseille", new GeoLocator.Place("Marseille", "13", "93", 43.2965, 5.3698)));

        Map<Long, OfferMatchDto> scores = service.scores(7L, List.of(mission(1L, "Courbevoie", 0), mission(2L, "Marseille", 0),
            mission(3L, "Lyon", 0), mission(4L, null, 5), post(5L)));

        assertThat(scores.get(1L).place()).isEqualTo(OfferMatchDto.PlaceFit.NEAR);
        assertThat(scores.get(2L).place()).isEqualTo(OfferMatchDto.PlaceFit.FAR);
        // Lyon not located yet: its place is unknown this time, nothing waited for.
        assertThat(scores.get(3L).place()).isEqualTo(OfferMatchDto.PlaceFit.UNKNOWN);
        assertThat(scores.get(4L).place()).isEqualTo(OfferMatchDto.PlaceFit.REMOTE);
        assertThat(scores).doesNotContainKey(5L);
        verify(geoLocator).cachedCities(List.of("Courbevoie", "Marseille", "Lyon"));
        verify(geoLocator, never()).locate(any(), any());
    }

    @Test
    void scoresNothingForAProfileWithoutSkills() {
        when(offers.profile(7L)).thenReturn(OfferMatch.Profile.NONE);

        assertThat(service.scores(7L, List.of(mission(1L, "Courbevoie", 0)))).isEmpty();
        verify(geoLocator, never()).cachedCities(any());

        // Blank city, null role, HYBRID remoteDays (2), and null remoteDays
        when(offers.profile(7L)).thenReturn(new OfferMatch.Profile(List.of("Java"), 600, PARIS));
        when(geoLocator.cachedCities(any())).thenReturn(Map.of());
        NetworkPost hybridBlankCity = mission(10L, "   ", 2);
        hybridBlankCity.getDetails().setRole(null);
        NetworkPost nullRemote = mission(11L, null, 0);
        nullRemote.getDetails().setRemoteDays(null);
        Map<Long, OfferMatchDto> edgeScores = service.scores(7L, List.of(hybridBlankCity, nullRemote));
        assertThat(edgeScores).containsKeys(10L, 11L);
    }

    private static NetworkPost mission(Long id, String city, int remoteDays) {
        NetworkPostDetails details = new NetworkPostDetails();
        details.setRole("Développeur Java");
        details.setStack("Java, Spring Boot, ");
        details.setCity(city);
        details.setRemoteDays(remoteDays);
        details.setRateMin(550);
        details.setRateMax(650);
        NetworkPost post = post(id);
        post.setDetails(details);
        return post;
    }

    private static NetworkPost post(Long id) {
        NetworkPost post = new NetworkPost();
        post.setId(id);
        return post;
    }
}
