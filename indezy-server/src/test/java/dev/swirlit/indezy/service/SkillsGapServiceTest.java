package dev.swirlit.indezy.service;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class SkillsGapServiceTest {

    @Test
    void showsNothingBelowTenMatchingOffersAndKeepsTheAskedSkillsOnly() {
        Map<Long, Set<String>> offers = new HashMap<>();
        for (long id = 0; id < 9; id++) {
            offers.put(id, Set.of("java", "kafka"));
        }
        offers.put(100L, Set.of("python"));
        assertThat(SkillsGapService.measure(Set.of("java"), offers, Map.of()).matchingOffers()).isEqualTo(9);
        assertThat(SkillsGapService.measure(Set.of("java"), offers, Map.of()).gaps()).isEmpty();

        offers.put(9L, Set.of("java", "rust"));
        offers.put(10L, Set.of("java", "rust"));
        SkillsGapService.SkillsGap gap = SkillsGapService.measure(Set.of("java"), offers, Map.of("kafka", "Kafka"));
        assertThat(gap.matchingOffers()).isEqualTo(11);
        // Rust: 2 offers, under the 3 needed; Kafka named as most written.
        assertThat(gap.gaps()).containsExactly(new SkillsGapService.Gap("Kafka", 9, 82));

        // Skill appearing in >= 3 offers but < 10% of matching offers (3/40 = 8%) is filtered out
        Map<Long, Set<String>> forty = new HashMap<>();
        for (long id = 0; id < 40; id++) {
            forty.put(id, id < 3 ? Set.of("java", "scala") : Set.of("java"));
        }
        assertThat(SkillsGapService.measure(Set.of("java"), forty, Map.of()).gaps()).isEmpty();

        // Snapshot caching (fresh hit vs expired refresh) and empty folded skill key skipped
        dev.swirlit.indezy.repository.JobOfferRepository offerRepo =
            org.mockito.Mockito.mock(dev.swirlit.indezy.repository.JobOfferRepository.class);
        dev.swirlit.indezy.repository.FreelanceRepository freelanceRepo =
            org.mockito.Mockito.mock(dev.swirlit.indezy.repository.FreelanceRepository.class);
        java.time.Instant[] clockTime = {java.time.Instant.parse("2026-11-20T10:00:00Z")};
        java.time.Clock mutableClock = new java.time.Clock() {
            @Override
            public java.time.ZoneId getZone() {
                return java.time.ZoneOffset.UTC;
            }

            @Override
            public java.time.Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public java.time.Instant instant() {
                return clockTime[0];
            }
        };
        SkillsGapService svc = new SkillsGapService(offerRepo, freelanceRepo, mutableClock);
        org.mockito.Mockito.when(freelanceRepo.findProfileSkills(1L)).thenReturn(java.util.List.of("Java"));
        org.mockito.Mockito.when(offerRepo.findOpenSkills(org.mockito.ArgumentMatchers.any()))
            .thenReturn(java.util.List.of(new Object[] {1L, "!!!"}, new Object[] {1L, "Java"}));

        assertThat(svc.gap(1L).matchingOffers()).isEqualTo(1);
        // Second call within 10-minute cache window hits cached snapshot
        assertThat(svc.gap(1L).matchingOffers()).isEqualTo(1);
        // Third call after cache expiry re-reads snapshot
        clockTime[0] = clockTime[0].plus(java.time.Duration.ofMinutes(15));
        assertThat(svc.gap(1L).matchingOffers()).isEqualTo(1);
        org.mockito.Mockito.verify(offerRepo, org.mockito.Mockito.times(2)).findOpenSkills(org.mockito.ArgumentMatchers.any());
    }
}
