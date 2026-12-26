package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.MarketReportDto;
import dev.swirlit.indezy.model.enums.Seniority;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

class MarketReportServiceTest {

    private static final Clock FIXED = Clock.fixed(Instant.parse("2026-10-15T10:00:00Z"), ZoneOffset.UTC);

    @Test
    void computesMidpointRatesAndParsesQuarters() {
        assertThat(MarketReportService.midpointRate(500, 600)).isEqualTo(550);
        assertThat(MarketReportService.midpointRate(500, null)).isEqualTo(500);
        assertThat(MarketReportService.midpointRate(500, 0)).isEqualTo(500);
        assertThat(MarketReportService.midpointRate(null, 600)).isEqualTo(600);
        assertThat(MarketReportService.midpointRate(0, 600)).isEqualTo(600);
        assertThat(MarketReportService.midpointRate(null, null)).isNull();
        assertThat(MarketReportService.midpointRate(0, 0)).isNull();
        assertThat(MarketReportService.midpointRate(-10, -5)).isNull();

        assertThat(MarketReportService.start("2026-Q3")).isEqualTo(LocalDate.of(2026, 7, 1));
        assertThatThrownBy(() -> MarketReportService.start("2026-Q5")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void buildsQuarterlyReportWithRegionsSenioritiesDeduplicationAndThresholds() {
        EntityManager em = Mockito.mock(EntityManager.class);
        TypedQuery<Object[]> query = Mockito.mock(TypedQuery.class);
        when(em.createQuery(anyString(), eq(Object[].class))).thenReturn(query);
        when(query.setParameter(anyString(), any())).thenReturn(query);

        List<Object[]> currentRows = new ArrayList<>();
        // 10 senior Java missions in Ile-de-France ("11") + 1 duplicate copyGroup row
        for (int i = 1; i <= 10; i++) {
            currentRows.add(new Object[]{(long) i, null, " Java ", "11", Seniority.SENIOR, 500 + i * 10, 600 + i * 10});
        }
        currentRows.add(new Object[]{100L, 99L, "Java", "11", Seniority.SENIOR, 700, 700});
        currentRows.add(new Object[]{101L, 99L, "Java", "11", Seniority.SENIOR, 700, 700});
        // 10 missions in unknown region code "ZZ" with null seniority & skill-less / blank-skill / zero-rate rows
        for (int i = 20; i < 30; i++) {
            currentRows.add(new Object[]{(long) i, null, i % 2 == 0 ? null : "   ", "ZZ", null, 550, null});
        }
        // Invalid/zero rate row and below-threshold skill ("Rust") & below-threshold region ("53") & null region
        currentRows.add(new Object[]{200L, null, "Java", null, Seniority.JUNIOR, 0, 0});
        currentRows.add(new Object[]{201L, null, "Rust", null, Seniority.JUNIOR, null, 650});
        currentRows.add(new Object[]{202L, null, "Rust", "53", Seniority.JUNIOR, 620, 620});

        // Previous quarter: 10 Java missions + 1 skill-less + 2 Rust (below threshold)
        List<Object[]> previousRows = new ArrayList<>();
        for (int i = 1; i <= 10; i++) {
            previousRows.add(new Object[]{(long) i, null, "Java", "11", Seniority.SENIOR, 500, 500});
        }
        previousRows.add(new Object[]{50L, null, null, "11", Seniority.SENIOR, 500, 500});
        previousRows.add(new Object[]{51L, null, "", "11", Seniority.SENIOR, 500, 500});
        previousRows.add(new Object[]{52L, null, "Rust", "11", Seniority.SENIOR, 600, 600});

        when(query.getResultList()).thenReturn(currentRows, previousRows, List.of(), List.of());

        MarketReportService service = new MarketReportService(em, FIXED);

        // Blank quarter defaults to last complete quarter (2026-Q3).
        MarketReportDto report = service.report("   ");
        assertThat(report.quarter()).isEqualTo("2026-Q3");
        assertThat(report.overall()).isNotNull();
        assertThat(report.skills()).hasSize(1);
        MarketReportDto.Skill java = report.skills().getFirst();
        assertThat(java.skill()).isEqualTo("Java");
        assertThat(java.previousMedian()).isEqualTo(500);
        assertThat(java.bySeniority()).containsKey(Seniority.SENIOR);
        assertThat(java.byRegion()).containsKey("11");
        assertThat(report.regions()).extracting(MarketReportDto.RegionFigure::regionCode).containsExactlyInAnyOrder("11", "ZZ");

        // Empty quarter (2026-Q2) suppresses overall figure because missions < THRESHOLD.
        MarketReportDto empty = service.report("2026-Q2");
        assertThat(empty.overall()).isNull();
        assertThat(empty.skills()).isEmpty();
        assertThat(empty.regions()).isEmpty();

        assertThatThrownBy(() -> service.report("1999-Q1")).isInstanceOf(IllegalArgumentException.class);
    }
}
