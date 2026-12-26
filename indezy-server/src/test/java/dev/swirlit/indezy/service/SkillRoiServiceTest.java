package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.SkillRoiDtos.SkillRoiReport;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.WorkMode;
import dev.swirlit.indezy.repository.JobOfferRepository;
import dev.swirlit.indezy.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SkillRoiServiceTest {

    private static final Instant NOW = Instant.parse("2026-06-15T12:00:00Z");

    @Mock
    private JobOfferRepository offers;
    @Mock
    private UserRepository users;

    @Test
    void analyzesAdjacentSkillLiftsFiltersByRegionAndRemoteAndEnforcesThreshold() {
        SkillRoiService service = new SkillRoiService(offers, users, Clock.fixed(NOW, ZoneOffset.UTC));
        User u = new User();
        u.setSkills(java.util.Arrays.asList("Java", null, "  "));
        when(users.findById(1L)).thenReturn(Optional.of(u));

        List<Object[]> rows = new ArrayList<>();
        // 15 recent remote IDF offers with Java + Kubernetes at 750-850 (midpoint 800)
        for (long i = 1; i <= 15; i++) {
            rows.add(new Object[]{i, 750, 850, "IDF", WorkMode.REMOTE, NOW.minusSeconds(86400L * 5), "Java"});
            rows.add(new Object[]{i, 750, 850, "IDF", WorkMode.REMOTE, NOW.minusSeconds(86400L * 5), "Kubernetes"});
        }
        // 16 older remote IDF offers with Java + Kafka at 650 (min only -> 650)
        for (long i = 16; i <= 31; i++) {
            rows.add(new Object[]{i, 650, null, "IDF", WorkMode.REMOTE, NOW.minusSeconds(86400L * 50), "Java"});
            rows.add(new Object[]{i, 650, null, "IDF", WorkMode.REMOTE, NOW.minusSeconds(86400L * 50), "Kafka"});
        }
        // Non-matching offer (only Go + Rust -> incrementalOnlyCount) + sparse skill + blank skill + wrong region + onsite
        rows.add(new Object[]{100L, null, 700, "IDF", WorkMode.REMOTE, NOW.minusSeconds(86400L * 2), "Go"});
        rows.add(new Object[]{100L, null, 700, "IDF", WorkMode.REMOTE, NOW.minusSeconds(86400L * 2), "Kubernetes"});
        rows.add(new Object[]{101L, 600, 600, "IDF", WorkMode.REMOTE, NOW, "   "});
        rows.add(new Object[]{102L, 600, 600, "ARA", WorkMode.REMOTE, NOW, "Java"});
        rows.add(new Object[]{103L, 600, 600, "IDF", WorkMode.ONSITE, NOW, "Java"});
        when(offers.findRecentRegieOfferSkills(any())).thenReturn(rows);

        SkillRoiReport report = service.analyze(1L, "IDF", true);
        assertThat(report.baselineOffers()).isEqualTo(31);
        assertThat(report.topAdjacentSkills()).hasSize(2);
        assertThat(report.topAdjacentSkills().getFirst().skill()).isEqualTo("Kubernetes");
        assertThat(report.topAdjacentSkills().getFirst().medianDeltaEur()).isPositive();
        assertThat(report.topAdjacentSkills().getFirst().incrementalOffers()).isEqualTo(16);

        // Empty profile with offers hits normalizedProfile.isEmpty() in loop, and with no offers returns null baseline
        when(users.findById(2L)).thenReturn(Optional.empty());
        assertThat(service.analyze(2L, null, false).baselineOffers()).isPositive();
        when(offers.findRecentRegieOfferSkills(any())).thenReturn(List.of());
        SkillRoiReport empty = service.analyze(2L, null, false);
        assertThat(empty.baselineMedianTjm()).isNull();
        assertThat(empty.topAdjacentSkills()).isEmpty();

        // Blank regionCode, null skill row, null publishedAt, and >=15 co-occurring offers without rates
        User javaUser = new User();
        javaUser.setSkills(List.of("Java"));
        when(users.findById(3L)).thenReturn(Optional.of(javaUser));
        List<Object[]> edgeRows = new ArrayList<>();
        edgeRows.add(new Object[]{1L, 600, 600, "IDF", WorkMode.ONSITE, null, null});
        for (long i = 2; i <= 17; i++) {
            edgeRows.add(new Object[]{i, null, null, "IDF", WorkMode.ONSITE, null, "Java"});
            edgeRows.add(new Object[]{i, null, null, "IDF", WorkMode.ONSITE, null, "Docker"});
        }
        when(offers.findRecentRegieOfferSkills(any())).thenReturn(edgeRows);
        SkillRoiReport noRates = service.analyze(3L, "   ", false);
        assertThat(noRates.baselineOffers()).isEqualTo(16);
        assertThat(noRates.baselineMedianTjm()).isNull();
        assertThat(noRates.topAdjacentSkills()).isEmpty();
    }
}
