package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.OfferBoardVisitDto;
import dev.swirlit.indezy.dto.OfferSiteExclusionDto;
import dev.swirlit.indezy.dto.OfferSiteHealthDto;
import dev.swirlit.indezy.dto.OfferSiteHealthDto.LeftOut;
import dev.swirlit.indezy.dto.OfferSiteHealthDto.Site;
import dev.swirlit.indezy.dto.OfferSiteHealthDto.Status;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.OfferBoardVisit;
import dev.swirlit.indezy.model.OfferSiteExclusion;
import dev.swirlit.indezy.model.OfferSiteStatus;
import dev.swirlit.indezy.model.enums.OfferLeftOutSite;
import dev.swirlit.indezy.model.enums.OfferSite;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.JobOfferRepository;
import dev.swirlit.indezy.repository.OfferBoardVisitRepository;
import dev.swirlit.indezy.repository.OfferSiteExclusionRepository;
import dev.swirlit.indezy.repository.OfferSiteStatusRepository;
import dev.swirlit.indezy.scraping.OfferProperties;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OfferSiteHealthServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-19T10:00:00Z");

    private final OfferSiteStatusRepository statuses = mock(OfferSiteStatusRepository.class);
    private final JobOfferRepository offers = mock(JobOfferRepository.class);
    private final OfferSiteExclusionRepository exclusions = mock(OfferSiteExclusionRepository.class);
    private final FreelanceRepository freelances = mock(FreelanceRepository.class);
    private final OfferBoardVisitRepository visits = mock(OfferBoardVisitRepository.class);
    private final OfferSiteHealthService service = new OfferSiteHealthService(statuses, offers, exclusions, freelances, visits,
        properties(true), Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void describesEachSitesCollectionWithTheFailingOnesFirst() {
        OfferSiteStatus freeWork = status(OfferSite.FREE_WORK, NOW.minus(Duration.ofMinutes(10)));
        freeWork.setLastSuccessAt(NOW.minus(Duration.ofMinutes(10)));
        freeWork.setLastFound(120);
        freeWork.setLastNew(4);
        OfferSiteStatus yeets = status(OfferSite.YEETS, NOW.minus(Duration.ofHours(2)));
        yeets.setConsecutiveFailures(3);
        yeets.setLastError("SiteResponseException: 503");
        OfferSiteStatus lehibou = status(OfferSite.LEHIBOU, NOW.minus(Duration.ofHours(1)));
        lehibou.setRunningSince(NOW.minus(Duration.ofMinutes(2)));
        OfferSiteStatus stuck = status(OfferSite.COLLECTIVE, NOW.minus(Duration.ofHours(3)));
        stuck.setLastSuccessAt(NOW.minus(Duration.ofHours(3)));
        stuck.setRunningSince(NOW.minus(Duration.ofHours(2)));
        when(statuses.findAll()).thenReturn(List.of(freeWork, yeets, lehibou, stuck));
        when(offers.countOpenBySite(NOW)).thenReturn(List.<Object[]>of(new Object[] {OfferSite.FREE_WORK, 812L}));
        when(offers.collectionBySite(NOW.minus(Duration.ofDays(1)), NOW.minus(Duration.ofDays(7))))
            .thenReturn(List.<Object[]>of(new Object[] {OfferSite.FREE_WORK, 40L, 210L, NOW.minus(Duration.ofHours(1))}));
        when(exclusions.findSitesByFreelanceId(3L)).thenReturn(List.of(OfferSite.YEETS));
        when(visits.findByFreelanceIdOrderBySite(3L)).thenReturn(List.of(visit(OfferLeftOutSite.MALT, NOW.minus(Duration.ofDays(2)))));
        when(freelances.findProfileSkills(3L)).thenReturn(List.of("Java", "Spring Boot", "Angular", "Kubernetes"));
        when(freelances.findProfileCity(3L)).thenReturn(Optional.of("Paris"));

        OfferSiteHealthDto health = service.health(3L);

        assertThat(health.refreshEnabled()).isTrue();
        assertThat(health.sites()).hasSize(OfferSite.values().length);
        assertThat(health.sites().get(0)).isEqualTo(new Site(OfferSite.YEETS, "Yeets", "https://www.yeets.fr", Status.FAILING,
            NOW.minus(Duration.ofHours(2)), null, NOW.plus(Duration.ofHours(1)), "SiteResponseException: 503", 3, null, null, 0, 0, 0,
            null, true, null));
        assertThat(health.sites().get(1).name()).isEqualTo("Beyond Skills IT");
        assertThat(site(health, OfferSite.FREE_WORK)).isEqualTo(new Site(OfferSite.FREE_WORK, "Free-Work", "https://www.free-work.com",
            Status.OK, NOW.minus(Duration.ofMinutes(10)), NOW.minus(Duration.ofMinutes(10)), NOW.plus(Duration.ofHours(1)), null, 0, 120, 4,
            40, 210, 812, NOW.minus(Duration.ofHours(1)), false, NOW.plus(Duration.ofMinutes(5))));
        assertThat(site(health, OfferSite.LEHIBOU).status()).isEqualTo(Status.RUNNING);
        // A run that never finished an hour on no longer holds its site.
        assertThat(site(health, OfferSite.COLLECTIVE).status()).isEqualTo(Status.OK);
        assertThat(site(health, OfferSite.KOINO).status()).isEqualTo(Status.WAITING);
        assertThat(site(health, OfferSite.KOINO).refreshAvailableAt()).isNull();
        assertThat(health.leftOut()).hasSize(OfferLeftOutSite.values().length).first()
            .isEqualTo(new OfferSiteHealthDto.LeftOut(OfferLeftOutSite.HITECHPROS, "HiTechPros", "https://www.hitechpros.com",
                OfferLeftOutSite.Kind.VISIT, OfferLeftOutSite.Access.MEMBERSHIP, null, null));
        assertThat(health.leftOut()).filteredOn(site -> site.site() == OfferLeftOutSite.MALT).singleElement()
            .satisfies(malt -> {
                assertThat(malt.kind()).isEqualTo(OfferLeftOutSite.Kind.MATCHING);
                assertThat(malt.visitedAt()).isEqualTo(NOW.minus(Duration.ofDays(2)));
                assertThat(malt.freelanceSearchUrl()).isNull();
            });
        assertThat(health.leftOut()).filteredOn(site -> site.site() == OfferLeftOutSite.LINKEDIN).singleElement()
            .satisfies(linkedin -> {
                assertThat(linkedin.access()).isEqualTo(OfferLeftOutSite.Access.SIGN_IN);
                assertThat(linkedin.freelanceSearchUrl())
                    .isEqualTo("https://www.linkedin.com/jobs/search/?f_JT=C&keywords=Java+Spring+Boot+Angular&location=Paris");
            });
        assertThat(health.leftOut()).filteredOn(site -> site.site() == OfferLeftOutSite.INDEED).singleElement()
            .satisfies(indeed -> assertThat(indeed.freelanceSearchUrl())
                .isEqualTo("https://fr.indeed.com/jobs?sc=0kf%3Ajt%28subcontract%29%3B&q=Java+Spring+Boot+Angular&l=Paris"));
        assertThat(health.leftOut()).filteredOn(site -> site.site() == OfferLeftOutSite.HELLOWORK).singleElement()
            .satisfies(hellowork -> assertThat(hellowork.freelanceSearchUrl())
                .isEqualTo("https://www.hellowork.com/fr-fr/emploi/recherche.html?c=Independant&k=Java+Spring+Boot+Angular&l=Paris"));
        // WeLoveDevs places a city by coordinates only: its link narrows on the keywords alone.
        assertThat(health.leftOut()).filteredOn(site -> site.site() == OfferLeftOutSite.WELOVEDEVS).singleElement()
            .satisfies(welovedevs -> assertThat(welovedevs.freelanceSearchUrl()).isEqualTo(
                "https://welovedevs.com/fr/app/jobs?refinementList%5BcontractTypes%5D%5B0%5D=freelance&query=Java+Spring+Boot+Angular"));
        assertThat(health.leftOut()).filteredOn(site -> site.kind() == OfferLeftOutSite.Kind.FIXED_PRICE).extracting(LeftOut::site)
            .containsExactly(OfferLeftOutSite.UPWORK, OfferLeftOutSite.PEOPLEPERHOUR, OfferLeftOutSite.COMEUP,
                OfferLeftOutSite.WORKS_404, OfferLeftOutSite.FIVERR);
        assertThat(health.leftOut()).filteredOn(site -> site.kind() == OfferLeftOutSite.Kind.PERMANENT).extracting(LeftOut::site)
            .containsExactly(OfferLeftOutSite.INDEED, OfferLeftOutSite.HELLOWORK, OfferLeftOutSite.WELCOME_TO_THE_JUNGLE,
                OfferLeftOutSite.WELOVEDEVS, OfferLeftOutSite.URBAN_LINKER, OfferLeftOutSite.BLUECODERS, OfferLeftOutSite.UNLCK,
                OfferLeftOutSite.KONEKT);
    }

    @Test
    void tellsWhenReadingOnRequestIsOff() {
        OfferSiteHealthService off = new OfferSiteHealthService(statuses, offers, exclusions, freelances, visits, properties(false),
            Clock.fixed(NOW, ZoneOffset.UTC));

        OfferSiteHealthDto health = off.health(null);

        assertThat(health.refreshEnabled()).isFalse();
        assertThat(health.sites()).noneMatch(Site::excluded);
        assertThat(health.leftOut()).filteredOn(site -> site.site() == OfferLeftOutSite.INDEED).singleElement()
            .satisfies(indeed -> assertThat(indeed.freelanceSearchUrl())
                .isEqualTo("https://fr.indeed.com/jobs?sc=0kf%3Ajt%28subcontract%29%3B"));
        verify(exclusions, never()).findSitesByFreelanceId(any());
    }

    @Test
    void fallsBackToProfilePositionForFreelanceSearchShortcutsWhenSkillsAreEmpty() {
        when(freelances.findProfileSkills(3L)).thenReturn(List.of());
        when(freelances.findProfilePosition(3L)).thenReturn(Optional.of("Développeur Java"));
        when(freelances.findProfileCity(3L)).thenReturn(Optional.empty());

        OfferSiteHealthDto health = service.health(3L);

        assertThat(health.leftOut()).filteredOn(site -> site.site() == OfferLeftOutSite.INDEED).singleElement()
            .satisfies(indeed -> assertThat(indeed.freelanceSearchUrl())
                .isEqualTo("https://fr.indeed.com/jobs?sc=0kf%3Ajt%28subcontract%29%3B&q=D%C3%A9veloppeur+Java"));

        // Blank city, blank position, null skills list, and skills list containing null & blank entries
        when(freelances.findProfileCity(3L)).thenReturn(Optional.of("   "));
        when(freelances.findProfileSkills(3L)).thenReturn(null);
        when(freelances.findProfilePosition(3L)).thenReturn(Optional.of("   "));
        OfferSiteHealthDto blankProfile = service.health(3L);
        assertThat(blankProfile.leftOut()).filteredOn(site -> site.site() == OfferLeftOutSite.INDEED).singleElement()
            .satisfies(indeed -> assertThat(indeed.freelanceSearchUrl())
                .isEqualTo("https://fr.indeed.com/jobs?sc=0kf%3Ajt%28subcontract%29%3B"));

        when(freelances.findProfileSkills(3L)).thenReturn(java.util.Arrays.asList(null, "   ", "Kafka"));
        OfferSiteHealthDto sparseSkills = service.health(3L);
        assertThat(sparseSkills.leftOut()).filteredOn(site -> site.site() == OfferLeftOutSite.INDEED).singleElement()
            .satisfies(indeed -> assertThat(indeed.freelanceSearchUrl()).contains("q=Kafka"));
    }

    @Test
    void excludesASiteOnceAndBringsItBack() {
        Freelance freelance = new Freelance();
        when(freelances.getReferenceById(3L)).thenReturn(freelance);
        when(exclusions.existsByFreelanceIdAndSite(3L, OfferSite.YEETS)).thenReturn(false, true);

        assertThat(service.setExcluded(3L, OfferSite.YEETS, true)).isEqualTo(new OfferSiteExclusionDto(OfferSite.YEETS, true));
        service.setExcluded(3L, OfferSite.YEETS, true);
        assertThat(service.setExcluded(3L, OfferSite.YEETS, false)).isEqualTo(new OfferSiteExclusionDto(OfferSite.YEETS, false));

        ArgumentCaptor<OfferSiteExclusion> saved = ArgumentCaptor.forClass(OfferSiteExclusion.class);
        verify(exclusions).save(saved.capture());
        assertThat(saved.getValue().getFreelance()).isSameAs(freelance);
        assertThat(saved.getValue().getSite()).isEqualTo(OfferSite.YEETS);
        verify(exclusions).deleteByFreelanceIdAndSite(3L, OfferSite.YEETS);
    }

    @Test
    void recordsTheDayASiteWasVisitedAndForgetsIt() {
        Freelance freelance = new Freelance();
        when(freelances.getReferenceById(3L)).thenReturn(freelance);
        OfferBoardVisit known = visit(OfferLeftOutSite.OPTEAMIS, NOW.minus(Duration.ofDays(9)));
        when(visits.findByFreelanceIdAndSite(3L, OfferLeftOutSite.OPTEAMIS)).thenReturn(Optional.of(known));

        assertThat(service.visit(3L, OfferLeftOutSite.MALT)).isEqualTo(new OfferBoardVisitDto(OfferLeftOutSite.MALT, NOW));
        assertThat(service.visit(3L, OfferLeftOutSite.OPTEAMIS)).isEqualTo(new OfferBoardVisitDto(OfferLeftOutSite.OPTEAMIS, NOW));
        assertThat(known.getVisitedAt()).isEqualTo(NOW);
        assertThat(service.clearVisit(3L, OfferLeftOutSite.MALT)).isEqualTo(new OfferBoardVisitDto(OfferLeftOutSite.MALT, null));
        verify(visits).deleteByFreelanceIdAndSite(3L, OfferLeftOutSite.MALT);
        when(visits.findByFreelanceIdAndSite(3L, OfferLeftOutSite.KONEKT)).thenReturn(Optional.empty());
        assertThat(service.visit(3L, OfferLeftOutSite.KONEKT).site()).isEqualTo(OfferLeftOutSite.KONEKT);
        when(visits.findByFreelanceIdOrderBySite(3L)).thenReturn(List.of(known));
        assertThat(service.visits(3L)).containsExactly(new OfferBoardVisitDto(OfferLeftOutSite.OPTEAMIS, NOW));
    }

    private static OfferBoardVisit visit(OfferLeftOutSite site, Instant at) {
        OfferBoardVisit visit = new OfferBoardVisit();
        visit.setSite(site);
        visit.setVisitedAt(at);
        return visit;
    }

    private static Site site(OfferSiteHealthDto health, OfferSite site) {
        return health.sites().stream().filter(found -> found.site() == site).findFirst().orElseThrow();
    }

    private static OfferSiteStatus status(OfferSite site, Instant lastRunAt) {
        OfferSiteStatus status = new OfferSiteStatus(site, NOW.plus(Duration.ofHours(1)));
        status.setLastRunAt(lastRunAt);
        return status;
    }

    static OfferProperties properties(boolean collectionEnabled) {
        return new OfferProperties(collectionEnabled, Duration.ofMinutes(5), Duration.ofSeconds(2), 10, Duration.ofHours(1), 90,
            "IndezyBot/test", false, "http://127.0.0.1", "http://127.0.0.1:9/geocodage");
    }
}
