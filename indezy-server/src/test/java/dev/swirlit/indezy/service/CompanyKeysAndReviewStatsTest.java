package dev.swirlit.indezy.service;

import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.NetworkReview;
import dev.swirlit.indezy.model.enums.NetworkReviewTrack;
import dev.swirlit.indezy.model.enums.ReviewProcessTag;
import dev.swirlit.indezy.model.enums.ReviewTrend;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class CompanyKeysAndReviewStatsTest {

    @Test
    void normalizesKeysSirensTruncatesOverlongNamesAndCanonicalizesWatchKeys() {
        Client withSiret = new Client();
        withSiret.setCompanyName("Capgemini Technology Services");
        withSiret.setSiret("479 766 842 00019");
        assertThat(CompanyKeys.key(withSiret)).isEqualTo("siren:479766842");
        assertThat(CompanyKeys.lookupKeys(withSiret))
            .containsExactly("siren:479766842", "name:capgemini technology services");

        Client longName = new Client();
        longName.setCompanyName("a".repeat(200));
        assertThat(CompanyKeys.key(longName)).hasSize(CompanyKeys.MAX_KEY_LENGTH);
        assertThat(CompanyKeys.nameKey("   ")).isNull();

        assertThat(CompanyKeys.canonicalize("SIREN:479 766 842", "Capgemini", null)).isEqualTo("siren:479766842");
        assertThat(CompanyKeys.canonicalize("NAME:  Étoile & Co! ", "Étoile", null)).isEqualTo("name:etoile co");
        assertThat(CompanyKeys.canonicalize("479-766-842", "Capgemini", null)).isEqualTo("siren:479766842");
        assertThat(CompanyKeys.canonicalize("   ", "Acme Corp", null)).isEqualTo("name:acme corp");
        assertThat(CompanyKeys.canonicalize("siren:bad", "Acme Corp", "552100554")).isEqualTo("siren:552100554");
    }

    @Test
    void excludesUnratedZeroScoresFromAveragesAndTrendAndHandlesInterviewTrack() {
        NetworkReview unrated = new NetworkReview();
        unrated.setTrack(NetworkReviewTrack.MISSION);
        assertThat(NetworkReviewStats.score(unrated)).isZero();

        NetworkReview m1 = missionReview(1L, 5, 5, 5, LocalDateTime.of(2026, 11, 1, 10, 0));
        NetworkReview m2 = missionReview(2L, 5, 4, 5, LocalDateTime.of(2026, 10, 1, 10, 0));
        NetworkReview old1 = missionReview(3L, 2, 2, 2, LocalDateTime.of(2025, 1, 1, 10, 0));
        NetworkReview old2 = missionReview(4L, 2, 3, 2, LocalDateTime.of(2024, 12, 1, 10, 0));

        // Including unrated review must NOT drag averages or trend down toward 0.0
        var avg = NetworkReviewStats.missionAverages(List.of(m1, unrated));
        assertThat(avg.overall()).isEqualTo(5.0);
        assertThat(avg.payment()).isEqualTo(5.0);

        var trend = NetworkReviewStats.trend(
            List.of(m1, m2, unrated, old1, old2),
            LocalDateTime.of(2025, 12, 1, 0, 0));
        assertThat(trend).isNotNull();
        assertThat(trend.direction()).isEqualTo(ReviewTrend.IMPROVING);
        assertThat(trend.recentAverage()).isGreaterThan(4.5);

        // Unrated-only recent group yields null trend
        assertThat(NetworkReviewStats.trend(List.of(unrated, unrated, old1, old2),
            LocalDateTime.of(2025, 12, 1, 0, 0))).isNull();

        NetworkReview iv = new NetworkReview();
        iv.setId(9L);
        iv.setAuthorId(7L);
        iv.setTrack(NetworkReviewTrack.INTERVIEW);
        iv.setProcessRating(4);
        iv.setRateRating(5);
        iv.setCommunicationRating(3);
        iv.setTechnicalRelevanceRating(4);
        iv.setProcessTags("GHOSTING, UNKNOWN_TAG, FAST_AND_RESPECTFUL");
        var ivAvg = NetworkReviewStats.interviewAverages(List.of(iv));
        assertThat(ivAvg.overall()).isEqualTo(4.0);
        assertThat(ivAvg.tagCounts()).containsOnlyKeys(ReviewProcessTag.GHOSTING, ReviewProcessTag.FAST_AND_RESPECTFUL);

        var dto = NetworkReviewStats.toReviewDto(iv, 7L, Map.of(9L, 3L), Set.of(9L));
        assertThat(dto.helpfulCount()).isEqualTo(3L);
        assertThat(dto.helpfulVotedByMe()).isTrue();
        assertThat(dto.mine()).isTrue();
    }

    private static NetworkReview missionReview(Long id, int pay, int proc, int rate, LocalDateTime updatedAt) {
        NetworkReview r = new NetworkReview();
        r.setId(id);
        r.setAuthorId(id);
        r.setTrack(NetworkReviewTrack.MISSION);
        r.setPaymentRating(pay);
        r.setProcessRating(proc);
        r.setRateRating(rate);
        r.setUpdatedAt(updatedAt);
        return r;
    }
}
