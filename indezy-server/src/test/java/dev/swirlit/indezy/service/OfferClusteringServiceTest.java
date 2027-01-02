package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.OfferClusterDtos;
import dev.swirlit.indezy.dto.OfferStateDto;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.JobOffer;
import dev.swirlit.indezy.model.OfferApplication;
import dev.swirlit.indezy.model.OfferCluster;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.OfferPricingKind;
import dev.swirlit.indezy.model.enums.OfferSite;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.model.enums.WorkMode;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.JobOfferRepository;
import dev.swirlit.indezy.repository.JobOfferStateRepository;
import dev.swirlit.indezy.repository.OfferClusterRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Query;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OfferClusteringServiceTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-06-15T12:00:00Z"), ZoneOffset.UTC);

    @Mock
    private JobOfferRepository offers;
    @Mock
    private OfferClusterRepository clusters;
    @Mock
    private JobOfferStateRepository states;
    @Mock
    private ClientRepository clients;
    @Mock
    private CompanyScorecardService scorecards;
    @Mock
    private EntityManager entityManager;
    @Mock
    private EntityManagerFactory emf;
    @Mock
    private Query query;
    @Mock
    private ProjectRepository projects;

    private OfferClusteringService service;

    @BeforeEach
    void setUp() {
        service = new OfferClusteringService(offers, clusters, states, clients, scorecards, entityManager, FIXED_CLOCK);
        service.setProjects(projects);
        lenient().when(entityManager.getEntityManagerFactory()).thenReturn(emf);
        lenient().when(emf.getProperties()).thenReturn(Map.of("hibernate.dialect", "org.hibernate.dialect.H2Dialect"));
        lenient().when(projects.findByFreelanceId(any())).thenReturn(List.of());
        lenient().when(clients.findByFreelanceId(any())).thenReturn(List.of());
    }

    private JobOffer offer(long id, String company, String title, String description, String dept, WorkMode mode) {
        JobOffer o = new JobOffer();
        o.setId(id);
        o.setSite(OfferSite.FREE_WORK);
        o.setCompany(company);
        o.setTitle(title);
        o.setDescription(description);
        o.setDepartmentCode(dept);
        o.setWorkMode(mode);
        o.setPricingKind(OfferPricingKind.REGIE);
        o.setUrl("https://free-work.com/job/" + id);
        return o;
    }

    @Test
    void clustersOffersFromDistinctEsnsWithHighSkillAndTextOverlap() {
        String bodyA = "Nous recherchons un Architecte Java Spring Boot Kubernetes pour la refonte de la plateforme bancaire " +
            "d'un grand compte à La Défense. Vous interviendrez sur les microservices Kafka, PostgreSQL, CI/CD GitLab et l'observabilité OpenTelemetry.";
        String bodyB = "Pour notre client grand compte bancaire à La Défense, nous cherchons un Architecte Java Spring Boot Kubernetes " +
            "sur la refonte plateforme microservices Kafka, PostgreSQL, CI/CD GitLab et observabilité OpenTelemetry.";
        Set<String> skills = Set.of("java", "spring boot", "kubernetes", "kafka", "postgresql");

        JobOffer a = offer(1L, "ESN Alpha", "Architecte Java Spring Boot Kubernetes", bodyA, "92", WorkMode.HYBRID);
        JobOffer b = offer(2L, "ESN Beta", "Architecte Java / Spring Boot / Kubernetes", bodyB, "92", WorkMode.HYBRID);

        var ca = new OfferClusteringService.Candidate(a, skills,
            OfferClusteringService.tokenSet(a.getTitle(), a.getDescription()),
            OfferClusteringService.trigramSet(a.getTitle() + " " + a.getDescription()),
            OfferClusteringService.bucketKey(a));
        var cb = new OfferClusteringService.Candidate(b, skills,
            OfferClusteringService.tokenSet(b.getTitle(), b.getDescription()),
            OfferClusteringService.trigramSet(b.getTitle() + " " + b.getDescription()),
            OfferClusteringService.bucketKey(b));

        assertThat(ca.bucket()).isEqualTo("REGIE|DEPT:92");
        assertThat(OfferClusteringService.areSimilar(ca, cb)).isTrue();
    }

    @Test
    void neverClustersSamePublisherOrDifferentSkillsAndSupportsCopyGroup() {
        String body = "Nous recherchons un Architecte Java Spring Boot Kubernetes pour la refonte de la plateforme bancaire " +
            "d'un grand compte à La Défense. Vous interviendrez sur les microservices Kafka, PostgreSQL et CI/CD GitLab.";
        Set<String> javaSkills = Set.of("java", "spring boot", "kubernetes", "kafka");
        Set<String> reactSkills = Set.of("react", "typescript", "nextjs", "graphql");

        JobOffer a = offer(1L, "ESN Alpha", "Architecte Java", body, "92", WorkMode.HYBRID);
        JobOffer samePub = offer(2L, "ESN Alpha", "Architecte Java", body, "92", WorkMode.HYBRID);
        JobOffer diffSkills = offer(3L, "ESN Gamma", "Lead Frontend React", body, "92", WorkMode.HYBRID);
        JobOffer copySib = offer(4L, "ESN Delta", "Other", body, "92", WorkMode.HYBRID);
        a.setCopyGroup(9001L);
        copySib.setCopyGroup(9001L);

        var ca = new OfferClusteringService.Candidate(a, javaSkills,
            OfferClusteringService.tokenSet(a.getTitle(), a.getDescription()),
            OfferClusteringService.trigramSet(a.getTitle() + " " + a.getDescription()),
            OfferClusteringService.bucketKey(a));
        var csame = new OfferClusteringService.Candidate(samePub, javaSkills,
            OfferClusteringService.tokenSet(samePub.getTitle(), samePub.getDescription()),
            OfferClusteringService.trigramSet(samePub.getTitle() + " " + samePub.getDescription()),
            OfferClusteringService.bucketKey(samePub));
        var cdiff = new OfferClusteringService.Candidate(diffSkills, reactSkills,
            OfferClusteringService.tokenSet(diffSkills.getTitle(), diffSkills.getDescription()),
            OfferClusteringService.trigramSet(diffSkills.getTitle() + " " + diffSkills.getDescription()),
            OfferClusteringService.bucketKey(diffSkills));
        var ccopy = new OfferClusteringService.Candidate(copySib, reactSkills, Set.of(), Set.of(), "REGIE|DEPT:92");

        assertThat(OfferClusteringService.areSimilar(ca, csame)).isFalse();
        assertThat(OfferClusteringService.areSimilar(ca, cdiff)).isFalse();
        assertThat(OfferClusteringService.areSimilar(ca, ccopy)).isTrue();
        assertThat(OfferClusteringService.jaccard(Set.of(), javaSkills)).isZero();
        assertThat(OfferClusteringService.tokenSet(null, null)).isEmpty();
        assertThat(OfferClusteringService.trigramSet("ab")).isEmpty();
        assertThat(OfferClusteringService.trigramSet("abcd ".repeat(350))).isNotEmpty();
    }

    @Test
    void bucketsRemoteDepartmentCityAndNullProperly() {
        JobOffer remote = offer(1L, "ESN A", "Dev", "x".repeat(150), "75", WorkMode.REMOTE);
        JobOffer paris = offer(2L, "ESN B", "Dev", "x".repeat(150), "75", WorkMode.HYBRID);
        JobOffer cityOnly = offer(3L, "ESN C", "Dev", "x".repeat(150), null, WorkMode.ONSITE);
        cityOnly.setCity("Lyon");
        JobOffer noPlace = offer(4L, "ESN D", "Dev", "x".repeat(150), "  ", WorkMode.ONSITE);
        noPlace.setPricingKind(null);

        assertThat(OfferClusteringService.bucketKey(remote)).isEqualTo("REGIE|REMOTE");
        assertThat(OfferClusteringService.bucketKey(paris)).isEqualTo("REGIE|DEPT:75");
        assertThat(OfferClusteringService.bucketKey(cityOnly)).isEqualTo("REGIE|CITY:lyon");
        assertThat(OfferClusteringService.bucketKey(noPlace)).isNull();
    }

    @Test
    void refreshRespectsAdvisoryLockClearsWhenTooFewAndClustersEligibleOffers() {
        // Postgres lock refused -> returns 0 immediately
        when(emf.getProperties()).thenReturn(Map.of("hibernate.dialect", "org.hibernate.dialect.PostgreSQLDialect"));
        when(entityManager.createNativeQuery(anyString())).thenReturn(query);
        when(query.setParameter(anyString(), any())).thenReturn(query);
        when(query.getSingleResult()).thenReturn(false);
        assertThat(service.refresh()).isZero();
        verify(offers, never()).findClusterCandidates(any(), any());

        // Postgres lock acquired, <2 candidates -> clears all
        when(query.getSingleResult()).thenReturn(true);
        when(offers.findClusterCandidates(any(), any())).thenReturn(List.of());
        assertThat(service.refresh()).isZero();
        verify(offers).clearAllClusterKeys();
        verify(clusters).deleteAll();

        // Two matching offers + one short + one 1-skill + one no-bucket -> 1 cluster saved
        String body = "Nous recherchons un Architecte Java Spring Boot Kubernetes pour la refonte de la plateforme bancaire " +
            "d'un grand compte à La Défense. Vous interviendrez sur les microservices Kafka, PostgreSQL et OpenTelemetry.";
        JobOffer a = offer(1L, "ESN Alpha", "Architecte Java Spring Boot", body, "92", WorkMode.HYBRID);
        a.setRateMin(650);
        a.setRateMax(700);
        JobOffer b = offer(2L, "ESN Beta", "Architecte Java Spring Boot", body, "92", WorkMode.HYBRID);
        b.setRateMin(720);
        JobOffer tooFewSkills = offer(3L, "ESN Gamma", "Solo", body, "92", WorkMode.HYBRID);
        JobOffer noBucket = offer(4L, "ESN Delta", "NoPlace", body, null, WorkMode.ONSITE);
        JobOffer soloRemote = offer(5L, "ESN Eps", "RemoteOnly", body, null, WorkMode.REMOTE);

        when(offers.findClusterCandidates(any(), any())).thenReturn(List.of(a, b, tooFewSkills, noBucket, soloRemote));
        when(offers.findSkillsOf(anyList())).thenReturn(List.of(
            new Object[]{1L, "Java"}, new Object[]{1L, "Spring"}, new Object[]{1L, "Kafka"},
            new Object[]{2L, "Java"}, new Object[]{2L, "Spring"}, new Object[]{2L, "Kafka"},
            new Object[]{3L, "Java"},
            new Object[]{4L, "Java"}, new Object[]{4L, "Spring"},
            new Object[]{5L, "Java"}, new Object[]{5L, "Spring"}));

        int count = service.refresh();
        assertThat(count).isEqualTo(1);
        verify(offers).clearStaleClusterKeys(Set.of(1L, 2L));
        verify(clusters).saveAllAndFlush(anyList());
        verify(offers).setClusterKey(anyString(), eq(List.of(1L, 2L)));
    }

    @Test
    void summariesForAndDetailDetectPipelineAndManualProjectDoublonsWithScorecards() {
        assertThat(service.summariesFor(1L, null)).isEmpty();
        assertThat(service.summariesFor(1L, List.of())).isEmpty();

        String body = "Nous recherchons un Architecte Java Spring Boot Kubernetes pour la refonte de la plateforme bancaire " +
            "d'un grand compte à La Défense. Vous interviendrez sur les microservices Kafka, PostgreSQL et OpenTelemetry.";
        JobOffer o1 = offer(1L, "ESN Alpha", "Architecte Java", body, "92", WorkMode.HYBRID);
        o1.setClusterKey("ck-1");
        o1.setRateMin(650);
        JobOffer o2 = offer(2L, "ESN Beta", "Architecte Java", body, "92", WorkMode.HYBRID);
        o2.setClusterKey("ck-1");
        o2.setRateMin(720);
        JobOffer unclustered = offer(3L, "ESN Solo", "Solo", body, "92", WorkMode.HYBRID);

        OfferCluster cluster = new OfferCluster();
        cluster.setClusterKey("ck-1");
        cluster.setOfferCount(2);
        cluster.setPublisherCount(2);
        cluster.setMinRate(650);
        cluster.setMaxRate(720);
        when(clusters.findAllById(Set.of("ck-1"))).thenReturn(List.of(cluster));
        when(offers.findByClusterKeyIn(Set.of("ck-1"))).thenReturn(List.of(o1, o2));
        when(states.findStates(eq(1L), anyCollection())).thenReturn(List.of(
            new OfferStateDto(2L, false, false, true, 50L, null,
                new OfferApplication(LocalDate.of(2026, 6, 1), null))));

        Map<Long, OfferClusterDtos.Summary> summaries = service.summariesFor(1L, List.of(o1, o2, unclustered));
        assertThat(summaries).containsOnlyKeys(1L, 2L);
        assertThat(summaries.get(1L).alreadyInPipelineCompany()).isEqualTo("ESN Beta");
        assertThat(summaries.get(1L).alreadyInPipelineProjectId()).isEqualTo(50L);
        // Own offer is not flagged as a doublon of itself
        assertThat(summaries.get(2L).alreadyInPipelineCompany()).isNull();

        // Manual project doublon fallback (no feed state) — match by URL, company+role, and text similarity
        when(states.findStates(eq(1L), anyCollection())).thenReturn(List.of());
        Client mid = new Client();
        mid.setId(9L);
        mid.setCompanyName("ESN Beta");
        Project manualProj = new Project();
        manualProj.setId(88L);
        manualProj.setStatus(ProjectStatus.INTERVIEW);
        manualProj.setMiddleman(mid);
        manualProj.setRole("Architecte Java");
        manualProj.setDescription(body);
        when(projects.findByFreelanceId(1L)).thenReturn(List.of(manualProj));

        Map<Long, OfferClusterDtos.Summary> manualSummaries = service.summariesFor(1L, List.of(o1));
        assertThat(manualSummaries.get(1L).alreadyInPipelineProjectId()).isEqualTo(88L);
        assertThat(manualSummaries.get(1L).alreadyInPipelineCompany()).isEqualTo("ESN Beta");

        // detail() with clusterKey + workspace scorecard + manual doublon
        when(offers.findById(1L)).thenReturn(Optional.of(o1));
        when(offers.findByClusterKey("ck-1")).thenReturn(List.of(o2)); // self missing -> added back
        when(clients.findByFreelanceId(1L)).thenReturn(List.of(mid));
        when(scorecards.scorecardsForCompanies(eq(1L), any())).thenReturn(Map.of(9L,
            new CompanyScorecardService.Scorecard(4, 1, 2, 50, 12, 3, 15, 21, 2, 3, 30, 2)));

        OfferClusterDtos.Detail detail = service.detail(1L, 1L);
        assertThat(detail.offerCount()).isEqualTo(2);
        assertThat(detail.rateSpread()).isEqualTo(70);
        assertThat(detail.alreadyInPipelineProjectId()).isEqualTo(88L);
        assertThat(detail.siblings().getFirst().rateMin()).isEqualTo(720);
        assertThat(detail.siblings().getFirst().scorecardMargin()).isEqualTo(18);

        // detail() copyGroup and single fallbacks + 404
        JobOffer copyOnly = offer(10L, "ESN X", "Role X", body, "75", WorkMode.HYBRID);
        copyOnly.setCopyGroup(9L);
        when(offers.findById(10L)).thenReturn(Optional.of(copyOnly));
        when(offers.findCopyGroupOf(copyOnly)).thenReturn(List.of(copyOnly));
        assertThat(service.detail(null, 10L).clusterKey()).isEqualTo("copy-9");

        JobOffer single = offer(11L, "ESN Y", "Role Y", body, "75", WorkMode.HYBRID);
        when(offers.findById(11L)).thenReturn(Optional.of(single));
        assertThat(service.detail(null, 11L).clusterKey()).isEqualTo("single-11");

        when(offers.findById(999L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.detail(1L, 999L)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void doesNotFlagOfferAgainstItsOwnImportedProjectAndDetectsWhenBothSiblingsAreInPipeline() {
        String body = "Nous recherchons un Architecte Java Spring Boot Kubernetes pour la refonte de la plateforme bancaire " +
            "d'un grand compte à La Défense. Vous interviendrez sur les microservices Kafka, PostgreSQL et OpenTelemetry.";
        JobOffer o1 = offer(1L, "ESN Alpha", "Architecte Java", body, "92", WorkMode.HYBRID);
        o1.setClusterKey("ck-2");
        JobOffer o2 = offer(2L, "ESN Beta", "Architecte Java", body, "92", WorkMode.HYBRID);
        o2.setClusterKey("ck-2");

        OfferCluster cluster = new OfferCluster();
        cluster.setClusterKey("ck-2");
        cluster.setOfferCount(2);
        cluster.setPublisherCount(2);
        when(clusters.findAllById(Set.of("ck-2"))).thenReturn(List.of(cluster));
        when(offers.findByClusterKeyIn(Set.of("ck-2"))).thenReturn(List.of(o1, o2));
        when(offers.findById(1L)).thenReturn(Optional.of(o1));
        when(offers.findByClusterKey("ck-2")).thenReturn(List.of(o1, o2));

        // Only o1 is imported as project 50 with link == o1.url -> neither detail(1L) nor summariesFor([o1]) should flag self!
        Project ownProject = new Project();
        ownProject.setId(50L);
        ownProject.setStatus(ProjectStatus.INTERVIEW);
        ownProject.setRole("Architecte Java");
        ownProject.setLink(o1.getUrl());
        ownProject.setDescription(body);
        when(projects.findByFreelanceId(1L)).thenReturn(List.of(ownProject));
        when(states.findStates(eq(1L), anyCollection())).thenReturn(List.of(
            new OfferStateDto(1L, false, false, true, 50L, null, null)));

        OfferClusterDtos.Detail selfDetail = service.detail(1L, 1L);
        assertThat(selfDetail.alreadyInPipelineProjectId()).isNull();
        assertThat(selfDetail.alreadyInPipelineCompany()).isNull();

        Map<Long, OfferClusterDtos.Summary> selfSummary = service.summariesFor(1L, List.of(o1));
        assertThat(selfSummary.get(1L).alreadyInPipelineProjectId()).isNull();

        // When BOTH o1 and o2 are imported, summariesFor(o1) still detects sibling o2!
        when(states.findStates(eq(1L), anyCollection())).thenReturn(List.of(
            new OfferStateDto(1L, false, false, true, 50L, null, null),
            new OfferStateDto(2L, false, false, true, 60L, null, null)));
        Map<Long, OfferClusterDtos.Summary> bothSummaries = service.summariesFor(1L, List.of(o1, o2));
        assertThat(bothSummaries.get(1L).alreadyInPipelineOfferId()).isEqualTo(2L);
        assertThat(bothSummaries.get(1L).alreadyInPipelineCompany()).isEqualTo("ESN Beta");
        assertThat(bothSummaries.get(2L).alreadyInPipelineOfferId()).isEqualTo(1L);
        assertThat(bothSummaries.get(2L).alreadyInPipelineCompany()).isEqualTo("ESN Alpha");
    }

    @Test
    void doesNotMatchUnrelatedManualProjectWhenBothOfferUrlAndProjectLinkAreBlank() {
        String body = "Nous recherchons un Architecte Java Spring Boot Kubernetes pour la refonte de la plateforme bancaire " +
            "d'un grand compte à La Défense. Vous interviendrez sur les microservices Kafka, PostgreSQL et OpenTelemetry.";
        JobOffer o1 = offer(1L, "ESN Alpha", "Architecte Java", body, "92", WorkMode.HYBRID);
        o1.setClusterKey("ck-blank");
        o1.setUrl("   ");
        JobOffer o2 = offer(2L, "ESN Beta", "Architecte Java", body, "92", WorkMode.HYBRID);
        o2.setClusterKey("ck-blank");
        o2.setUrl("");

        OfferCluster cluster = new OfferCluster();
        cluster.setClusterKey("ck-blank");
        cluster.setOfferCount(2);
        cluster.setPublisherCount(2);
        when(clusters.findAllById(Set.of("ck-blank"))).thenReturn(List.of(cluster));
        when(offers.findByClusterKeyIn(Set.of("ck-blank"))).thenReturn(List.of(o1, o2));
        when(states.findStates(eq(1L), anyCollection())).thenReturn(List.of());

        Client unrelatedClient = new Client();
        unrelatedClient.setId(99L);
        unrelatedClient.setCompanyName("Other Company");
        Project unrelated = new Project();
        unrelated.setId(77L);
        unrelated.setStatus(ProjectStatus.CONTACT);
        unrelated.setClient(unrelatedClient);
        unrelated.setRole("Product Designer");
        unrelated.setLink("   ");
        when(projects.findByFreelanceId(1L)).thenReturn(List.of(unrelated));

        Map<Long, OfferClusterDtos.Summary> summaries = service.summariesFor(1L, List.of(o1));
        assertThat(summaries.get(1L).alreadyInPipelineProjectId()).isNull();
        assertThat(summaries.get(1L).alreadyInPipelineCompany()).isNull();
    }

    @Test
    void handlesAdvisoryLockErrorNoClusterFormedTrigramFallbackAndUrlOrCompanyRoleManualMatches() {
        // Advisory lock throws -> continues cleanly; candidates exist but don't match -> clearAllClusterKeys()
        when(entityManager.getEntityManagerFactory()).thenThrow(new RuntimeException("no emf"));
        String bodyA = "Architecte Java Spring Boot Kubernetes microservices Kafka PostgreSQL observabilité OpenTelemetry " +
            "mission longue durée banque La Défense développement backend haute disponibilité.";
        String bodyB = "Consultant SAP FI CO S4HANA migration comptable analytique contrôle de gestion déploiement " +
            "international groupe industriel Paris formation utilisateurs finaux.";
        JobOffer a = offer(1L, "ESN A", "Architecte Java", bodyA, "75", WorkMode.HYBRID);
        JobOffer b = offer(2L, "ESN B", "Consultant SAP", bodyB, "75", WorkMode.HYBRID);
        when(offers.findClusterCandidates(any(), any())).thenReturn(List.of(a, b));
        when(offers.findSkillsOf(anyList())).thenReturn(List.of(
            new Object[]{1L, "Java"}, new Object[]{1L, "Kafka"},
            new Object[]{2L, "SAP"}, new Object[]{2L, "ABAP"}));
        assertThat(service.refresh()).isZero();
        verify(offers).clearAllClusterKeys();

        // Trigram fallback when token Jaccard < 0.65 (e.g., joined/hyphenated words) vs complete mismatch
        var ca = new OfferClusteringService.Candidate(a, Set.of("java", "kafka"),
            Set.of("alpha", "beta", "gamma"), Set.of("abc", "bcd", "cde"), "REGIE|DEPT:75");
        var cbTrigram = new OfferClusteringService.Candidate(b, Set.of("java", "kafka"),
            Set.of("alpha", "delta", "epsilon"), Set.of("abc", "bcd", "cde"), "REGIE|DEPT:75");
        var cbDiff = new OfferClusteringService.Candidate(b, Set.of("java", "kafka"),
            Set.of("zzz"), Set.of("xyz"), "REGIE|DEPT:75");
        assertThat(OfferClusteringService.areSimilar(ca, cbTrigram)).isTrue();
        assertThat(OfferClusteringService.areSimilar(ca, cbDiff)).isFalse();

        // summariesFor edge cases: no cluster keys, cluster missing, publisherCount < 2, freelanceId == null, URL match
        assertThat(service.summariesFor(1L, List.of(a))).isEmpty();
        a.setClusterKey("ck-small");
        OfferCluster small = new OfferCluster();
        small.setClusterKey("ck-small");
        small.setPublisherCount(1);
        when(clusters.findAllById(Set.of("ck-small"))).thenReturn(List.of(small));
        assertThat(service.summariesFor(null, List.of(a))).isEmpty();

        small.setPublisherCount(2);
        small.setOfferCount(2);
        Client direct = new Client();
        direct.setId(5L);
        direct.setCompanyName("ESN A");
        Project urlMatch = new Project();
        urlMatch.setId(70L);
        urlMatch.setStatus(ProjectStatus.CONTACT);
        urlMatch.setClient(direct);
        urlMatch.setLink(a.getUrl());
        Project archived = new Project();
        archived.setId(71L);
        archived.setArchivedAt(java.time.LocalDateTime.of(2026, 1, 1, 0, 0));
        archived.setLink(a.getUrl());
        when(offers.findByClusterKeyIn(Set.of("ck-small"))).thenReturn(List.of());
        when(projects.findByFreelanceId(1L)).thenReturn(List.of(archived, urlMatch));
        Map<Long, OfferClusterDtos.Summary> urlSummary = service.summariesFor(1L, List.of(a));
        assertThat(urlSummary.get(1L).alreadyInPipelineProjectId()).isEqualTo(70L);
        assertThat(urlSummary.get(1L).alreadyInPipelineCompany()).isEqualTo("ESN A");

        // detail() with blank company falls back to site display name, scorecard with 0 opportunities omitted
        JobOffer blankCo = offer(20L, "  ", "Role", bodyA, "75", WorkMode.HYBRID);
        blankCo.setClusterKey("ck-small");
        when(offers.findById(20L)).thenReturn(Optional.of(blankCo));
        when(offers.findByClusterKey("ck-small")).thenReturn(List.of(blankCo, a));
        when(states.findStates(eq(1L), anyCollection())).thenReturn(List.of(
            new OfferStateDto(1L, false, false, true, null, null, new OfferApplication(LocalDate.of(2026, 6, 1), null))));
        when(clients.findByFreelanceId(1L)).thenReturn(List.of(direct));
        when(scorecards.scorecardsForCompanies(eq(1L), any())).thenReturn(Map.of(5L,
            new CompanyScorecardService.Scorecard(0, 0, 0, null, null, 0, null, null, 0, 0, null, 0)));
        OfferClusterDtos.Detail detail = service.detail(1L, 20L);
        assertThat(detail.alreadyInPipelineOfferId()).isEqualTo(1L);
        assertThat(detail.siblings().stream().allMatch(s -> s.scorecardMargin() == null)).isTrue();
    }

    @Test
    void coversNullCompanyKeysBlankCityRemoteClusterManualClientRoleMatchAndUnwiredProjects() {
        String body = "Nous recherchons un Architecte Java Spring Boot Kubernetes pour la refonte de la plateforme bancaire " +
            "d'un grand compte à La Défense. Vous interviendrez sur les microservices Kafka, PostgreSQL et OpenTelemetry.";
        JobOffer remoteA = offer(30L, "ESN Alpha", "Architecte Java", body, null, WorkMode.REMOTE);
        remoteA.setPricingKind(null);
        JobOffer remoteB = offer(31L, "ESN Beta", "Architecte Java", body, null, WorkMode.REMOTE);
        remoteB.setPricingKind(null);
        JobOffer nullDesc = offer(32L, "ESN Gamma", "NoDesc", null, "75", WorkMode.HYBRID);
        when(offers.findClusterCandidates(any(), any())).thenReturn(List.of(remoteA, remoteB, nullDesc));
        when(offers.findSkillsOf(anyList())).thenReturn(List.of(
            new Object[]{30L, "Java"}, new Object[]{30L, "Spring"},
            new Object[]{31L, "Java"}, new Object[]{31L, "Spring"}));
        assertThat(service.refresh()).isEqualTo(1);

        // Manual project matched strictly by same client + same normalized role (short description, different URL)
        remoteA.setClusterKey("ck-remote");
        OfferCluster c = new OfferCluster();
        c.setClusterKey("ck-remote");
        c.setOfferCount(2);
        c.setPublisherCount(2);
        when(clusters.findAllById(Set.of("ck-remote"))).thenReturn(List.of(c));
        when(offers.findByClusterKeyIn(Set.of("ck-remote"))).thenReturn(List.of(remoteA, remoteB));
        when(states.findStates(eq(1L), anyCollection())).thenReturn(List.of(
            new OfferStateDto(30L, false, false, true, null, null, null)));

        Client alphaClient = new Client();
        alphaClient.setId(5L);
        alphaClient.setCompanyName("ESN Alpha");
        Project sameClientRole = new Project();
        sameClientRole.setId(91L);
        sameClientRole.setStatus(ProjectStatus.CONTACT);
        sameClientRole.setClient(alphaClient);
        sameClientRole.setRole("architecte java!");
        sameClientRole.setDescription("Short note");
        Project refused = new Project();
        refused.setId(92L);
        refused.setStatus(ProjectStatus.LOST);
        refused.setClient(alphaClient);
        refused.setRole("Architecte Java");
        when(projects.findByFreelanceId(1L)).thenReturn(List.of(refused, sameClientRole));

        Map<Long, OfferClusterDtos.Summary> matched = service.summariesFor(1L, List.of(remoteA));
        assertThat(matched.get(30L).alreadyInPipelineProjectId()).isEqualTo(91L);
        assertThat(matched.get(30L).alreadyInPipelineCompany()).isEqualTo("ESN Alpha");

        // Unwired projects repo returns cleanly without manual match; missing cluster returns empty
        service.setProjects(null);
        when(clusters.findAllById(Set.of("ck-missing"))).thenReturn(List.of());
        JobOffer missing = offer(33L, "ESN Z", "Role", body, "75", WorkMode.HYBRID);
        missing.setClusterKey("ck-missing");
        assertThat(service.summariesFor(1L, List.of(missing))).isEmpty();
    }

    @Test
    void ignoresNullOrBlankSkillsInRefreshAndCoversJaccardAsymmetryAndDetailNullRates() {
        String body = "Nous recherchons un Architecte Java Spring Boot Kubernetes pour la refonte de la plateforme bancaire " +
            "d'un grand compte à La Défense. Vous interviendrez sur les microservices Kafka, PostgreSQL et OpenTelemetry.";
        JobOffer a = offer(40L, "ESN One", "Architecte Java", body, "75", WorkMode.HYBRID);
        JobOffer b = offer(41L, "ESN Two", "Architecte Java", body, "75", WorkMode.HYBRID);
        when(offers.findClusterCandidates(any(), any())).thenReturn(List.of(a, b));
        when(offers.findSkillsOf(anyList())).thenReturn(List.of(
            new Object[]{40L, null}, new Object[]{40L, "   "}, new Object[]{40L, "Java"}, new Object[]{40L, "Spring"},
            new Object[]{41L, "Java"}, new Object[]{41L, "Spring"}));
        assertThat(service.refresh()).isEqualTo(1);

        // Jaccard when first set is larger than second
        assertThat(OfferClusteringService.jaccard(Set.of("a", "b", "c"), Set.of("b"))).isCloseTo(1.0 / 3.0, org.assertj.core.data.Offset.offset(0.001));
        assertThat(OfferClusteringService.jaccard(Set.of("a"), Set.of())).isZero();

        // detail() when rates are null and company is null -> spread null, doublon falls back to site display name
        JobOffer noCompany = offer(42L, null, "Role", body, "75", WorkMode.HYBRID);
        noCompany.setClusterKey("ck-nulls");
        a.setClusterKey("ck-nulls");
        when(offers.findById(40L)).thenReturn(Optional.of(a));
        when(offers.findByClusterKey("ck-nulls")).thenReturn(List.of(a, noCompany));
        when(states.findStates(eq(1L), anyCollection())).thenReturn(List.of(
            new OfferStateDto(42L, false, false, true, 99L, null, null)));
        OfferClusterDtos.Detail d = service.detail(1L, 40L);
        assertThat(d.rateSpread()).isNull();
        assertThat(d.alreadyInPipelineCompany()).isEqualTo("Free-Work");
    }

    @Test
    void coversTokenTrigramBucketAndManualMatchEdgeBranches() {
        // tokenSet & trigramSet & bucketKey edge inputs
        assertThat(OfferClusteringService.tokenSet("ab cd", null)).isEmpty();
        assertThat(OfferClusteringService.tokenSet(null, "Java Spring")).containsExactlyInAnyOrder("java", "spring");
        assertThat(OfferClusteringService.trigramSet(null)).isEmpty();
        JobOffer blankCity = offer(50L, "ESN X", "Dev", "x".repeat(130), null, WorkMode.ONSITE);
        blankCity.setCity("   ");
        assertThat(OfferClusteringService.bucketKey(blankCity)).isNull();

        // copyGroup mismatch falls through to skill Jaccard
        JobOffer a = offer(51L, "ESN A", "Dev", "x".repeat(130), "75", WorkMode.HYBRID);
        JobOffer b = offer(52L, "ESN B", "Dev", "x".repeat(130), "75", WorkMode.HYBRID);
        a.setCopyGroup(1L);
        b.setCopyGroup(2L);
        var ca = new OfferClusteringService.Candidate(a, Set.of("java", "spring"), Set.of("java"), Set.of("jav"), "REGIE|DEPT:75");
        var cb = new OfferClusteringService.Candidate(b, Set.of("react", "node"), Set.of("react"), Set.of("rea"), "REGIE|DEPT:75");
        assertThat(OfferClusteringService.areSimilar(ca, cb)).isFalse();

        // Manual project with null client/middleman and long non-matching description does not false-match;
        // detail() with null companyKey on all members skips scorecard queries cleanly
        String bodyA = "Architecte Java Spring Boot Kubernetes microservices Kafka PostgreSQL observabilité OpenTelemetry " +
            "mission longue durée banque La Défense développement backend haute disponibilité.";
        String bodyUnrelated = "Consultant SAP FI CO S4HANA migration comptable analytique contrôle de gestion déploiement " +
            "international groupe industriel Paris formation utilisateurs finaux et support niveau trois.";
        JobOffer noKey = offer(53L, null, "Architecte Java", bodyA, "75", WorkMode.HYBRID);
        noKey.setClusterKey("ck-edge");
        JobOffer sib = offer(54L, "  ", "Architecte Java", bodyA, "75", WorkMode.HYBRID);
        sib.setClusterKey("ck-edge");
        OfferCluster c = new OfferCluster();
        c.setClusterKey("ck-edge");
        c.setOfferCount(2);
        c.setPublisherCount(2);
        when(clusters.findAllById(Set.of("ck-edge"))).thenReturn(List.of(c));
        when(offers.findByClusterKeyIn(Set.of("ck-edge"))).thenReturn(List.of(noKey, sib));
        when(states.findStates(eq(1L), anyCollection())).thenReturn(List.of());

        Client midNoName = new Client();
        midNoName.setId(7L);
        midNoName.setCompanyName(null);
        Project longUnrelated = new Project();
        longUnrelated.setId(80L);
        longUnrelated.setStatus(ProjectStatus.CONTACT);
        longUnrelated.setMiddleman(midNoName);
        longUnrelated.setRole("Consultant SAP");
        longUnrelated.setDescription(bodyUnrelated);
        when(projects.findByFreelanceId(1L)).thenReturn(List.of(longUnrelated));

        Map<Long, OfferClusterDtos.Summary> sum = service.summariesFor(1L, List.of(noKey));
        assertThat(sum.get(53L).alreadyInPipelineProjectId()).isNull();

        when(offers.findById(53L)).thenReturn(Optional.of(noKey));
        when(offers.findByClusterKey("ck-edge")).thenReturn(List.of(noKey, sib));
        OfferClusterDtos.Detail d = service.detail(1L, 53L);
        assertThat(d.publisherCount()).isZero();
        assertThat(d.alreadyInPipelineProjectId()).isNull();
    }

    @Test
    void coversNullDialectNonStringSkillRowMissingClusterPartialScorecardAndMiddlemanMatch() {
        // Null hibernate.dialect + non-Long/non-String skill rows + rate min/max update order
        when(emf.getProperties()).thenReturn(Map.of());
        String body = "Nous recherchons un Architecte Java Spring Boot Kubernetes pour la refonte de la plateforme bancaire " +
            "d'un grand compte à La Défense. Vous interviendrez sur les microservices Kafka, PostgreSQL et OpenTelemetry.";
        JobOffer a = offer(60L, "ESN High", "Architecte Java", body, "75", WorkMode.HYBRID);
        a.setRateMin(800);
        JobOffer b = offer(61L, "ESN Low", "Architecte Java", body, "75", WorkMode.HYBRID);
        b.setRateMin(600);
        when(offers.findClusterCandidates(any(), any())).thenReturn(List.of(a, b));
        when(offers.findSkillsOf(anyList())).thenReturn(List.of(
            new Object[]{"bad-id", "Java"}, new Object[]{60L, 42},
            new Object[]{60L, "Java"}, new Object[]{60L, "Spring"},
            new Object[]{61L, "Java"}, new Object[]{61L, "Spring"}));
        assertThat(service.refresh()).isEqualTo(1);

        // summariesFor: one cluster exists, one missing; findPipelineMatches with blank company + non-pipeline sibling
        a.setClusterKey("ck-ok");
        b.setClusterKey("ck-gone");
        JobOffer sibBlank = offer(62L, " ", "Architecte Java", body, "75", WorkMode.HYBRID);
        sibBlank.setClusterKey("ck-ok");
        JobOffer sibNoKey = offer(63L, "ESN Z", "Architecte Java", body, "75", WorkMode.HYBRID);
        OfferCluster ok = new OfferCluster();
        ok.setClusterKey("ck-ok");
        ok.setOfferCount(2);
        ok.setPublisherCount(2);
        when(clusters.findAllById(Set.of("ck-ok", "ck-gone"))).thenReturn(List.of(ok));
        when(offers.findByClusterKeyIn(Set.of("ck-ok", "ck-gone"))).thenReturn(List.of(a, sibBlank, sibNoKey));
        when(states.findStates(eq(1L), anyCollection())).thenReturn(List.of(
            new OfferStateDto(60L, false, false, false, null, null, null),
            new OfferStateDto(62L, false, false, true, null, null, new OfferApplication(LocalDate.of(2026, 6, 2), null)),
            new OfferStateDto(63L, false, false, true, 77L, null, null),
            new OfferStateDto(999L, false, false, true, 78L, null, null)));

        Map<Long, OfferClusterDtos.Summary> sum = service.summariesFor(1L, List.of(a, b));
        assertThat(sum).containsOnlyKeys(60L);
        assertThat(sum.get(60L).alreadyInPipelineCompany()).isEqualTo("Free-Work");

        // detail(): duplicate clients with same companyKey, client with null name, scorecard with null marginMax,
        // middleman companyKey + role match with null project status
        Client dup1 = new Client();
        dup1.setId(1L);
        dup1.setCompanyName("ESN High");
        Client dup2 = new Client();
        dup2.setId(2L);
        dup2.setCompanyName("ESN High");
        Client unnamed = new Client();
        unnamed.setId(3L);
        unnamed.setCompanyName(null);
        Client other = new Client();
        other.setId(4L);
        other.setCompanyName("Unrelated");
        when(clients.findByFreelanceId(1L)).thenReturn(List.of(unnamed, other, dup1, dup2));
        when(scorecards.scorecardsForCompanies(eq(1L), any())).thenReturn(Map.of(1L,
            new CompanyScorecardService.Scorecard(3, 1, 1, 33, 5, 1, 15, null, 0, 1, 10, 0)));

        Project midMatch = new Project();
        midMatch.setId(95L);
        midMatch.setStatus(null);
        midMatch.setMiddleman(dup1);
        midMatch.setRole("Architecte Java");
        midMatch.setDescription(null);
        when(projects.findByFreelanceId(1L)).thenReturn(List.of(midMatch));
        when(offers.findById(60L)).thenReturn(Optional.of(a));
        when(offers.findByClusterKey("ck-ok")).thenReturn(List.of(a, b));
        when(states.findStates(eq(1L), anyCollection())).thenReturn(List.of());

        OfferClusterDtos.Detail detail = service.detail(1L, 60L);
        assertThat(detail.rateSpread()).isEqualTo(200);
        assertThat(detail.alreadyInPipelineProjectId()).isEqualTo(95L);
        assertThat(detail.siblings().getFirst().scorecardMargin()).isNull();
    }

    @Test
    void coversSinglePublisherClusterNullTokensAndManualMatchFallbacks() {
        // Two offers from SAME companyKey -> unioned or skipped, publisherCount < 2 -> no cluster created
        String body = "Nous recherchons un Architecte Java Spring Boot Kubernetes pour la refonte de la plateforme bancaire " +
            "d'un grand compte à La Défense. Vous interviendrez sur les microservices Kafka, PostgreSQL et OpenTelemetry.";
        JobOffer same1 = offer(70L, "ESN Same", "Architecte Java", body, "75", WorkMode.HYBRID);
        JobOffer same2 = offer(71L, "ESN Same", "Architecte Java", body, "75", WorkMode.HYBRID);
        when(offers.findClusterCandidates(any(), any())).thenReturn(List.of(same1, same2));
        when(offers.findSkillsOf(anyList())).thenReturn(List.of(
            new Object[]{70L, "Java"}, new Object[]{70L, "  "}, new Object[]{70L, 42},
            new Object[]{71L, "Java"}));
        assertThat(service.refresh()).isZero();

        // tokenSet & trigramSet null/short/empty edge branches + jaccard asymmetric sizes
        assertThat(OfferClusteringService.tokenSet(null, null)).isEmpty();
        assertThat(OfferClusteringService.tokenSet("a b", "")).isEmpty();
        assertThat(OfferClusteringService.trigramSet("ab")).isEmpty();
        assertThat(OfferClusteringService.jaccard(Set.of("a", "b", "c"), Set.of("b"))).isGreaterThan(0.0);
        assertThat(OfferClusteringService.jaccard(Set.of(), Set.of("b"))).isEqualTo(0.0);

        // Manual match edge cases: null offer URL, project with null client & null middleman, short description,
        // and text-similarity mismatch vs match
        JobOffer o1 = offer(80L, null, "!!!", null, "75", WorkMode.HYBRID);
        o1.setClusterKey("ck-edge");
        o1.setUrl(null);
        OfferCluster c = new OfferCluster();
        c.setClusterKey("ck-edge");
        c.setOfferCount(2);
        c.setPublisherCount(2);
        when(clusters.findAllById(Set.of("ck-edge"))).thenReturn(List.of(c));
        when(offers.findByClusterKeyIn(Set.of("ck-edge"))).thenReturn(List.of(o1));
        when(states.findStates(eq(1L), anyCollection())).thenReturn(List.of());
        Project bare = new Project();
        bare.setId(98L);
        bare.setStatus(ProjectStatus.CONTACT);
        bare.setLink(null);
        bare.setRole("Other");
        bare.setDescription("Short");
        when(projects.findByFreelanceId(1L)).thenReturn(List.of(bare));
        assertThat(service.summariesFor(1L, List.of(o1)).get(80L).alreadyInPipelineProjectId()).isNull();

        // detail() with null companyKey on all members skips scorecard lookup cleanly
        when(offers.findById(80L)).thenReturn(Optional.of(o1));
        when(offers.findByClusterKey("ck-edge")).thenReturn(List.of(o1));
        OfferClusterDtos.Detail det = service.detail(1L, 80L);
        assertThat(det.rateSpread()).isNull();
        assertThat(det.alreadyInPipelineProjectId()).isNull();
    }

    @Test
    void coversShortDescBucketCapThreeWayUnionSingleNamedPublisherAndManualMatchGuards() {
        String body = "Nous recherchons un Architecte Java Spring Boot Kubernetes pour la refonte de la plateforme bancaire " +
            "d'un grand compte à La Défense. Vous interviendrez sur les microservices Kafka, PostgreSQL et OpenTelemetry.";

        // 1. Short description filtered out + 3 mutually similar offers (union with ra == rb) + 2 matching where one has null company (publishers.size() < 2)
        JobOffer shortDesc = offer(100L, "ESN Short", "Dev", "too short", "75", WorkMode.HYBRID);
        JobOffer m1 = offer(101L, "ESN One", "Architecte Java", body, "75", WorkMode.HYBRID);
        JobOffer m2 = offer(102L, "ESN Two", "Architecte Java", body, "75", WorkMode.HYBRID);
        JobOffer m3 = offer(103L, "ESN Three", "Architecte Java", body, "75", WorkMode.HYBRID);
        JobOffer nullPub = offer(104L, null, "Architecte Java", body, "69", WorkMode.HYBRID);
        JobOffer onePub = offer(105L, "ESN Lyon", "Architecte Java", body, "69", WorkMode.HYBRID);
        when(offers.findClusterCandidates(any(), any())).thenReturn(List.of(shortDesc, m1, m2, m3, nullPub, onePub));
        when(offers.findSkillsOf(anyList())).thenReturn(List.of(
            new Object[]{101L, "Java"}, new Object[]{101L, "Spring"},
            new Object[]{102L, "Java"}, new Object[]{102L, "Spring"},
            new Object[]{103L, "Java"}, new Object[]{103L, "Spring"},
            new Object[]{104L, "Java"}, new Object[]{104L, "Spring"},
            new Object[]{105L, "Java"}, new Object[]{105L, "Spring"}));
        assertThat(service.refresh()).isEqualTo(1);

        // 2. Bucket > MAX_BUCKET_SIZE (1001 offers same publisher -> fast O(n^2) exit on companyKey equality)
        List<JobOffer> hugeBucket = new java.util.ArrayList<>(1001);
        List<Object[]> hugeSkills = new java.util.ArrayList<>(2002);
        for (int i = 0; i < 1001; i++) {
            long id = 2000L + i;
            hugeBucket.add(offer(id, "SamePub", "Role", body, "75", WorkMode.HYBRID));
            hugeSkills.add(new Object[]{id, "Java"});
            hugeSkills.add(new Object[]{id, "Spring"});
        }
        when(offers.findClusterCandidates(any(), any())).thenReturn(hugeBucket);
        when(offers.findSkillsOf(anyList())).thenReturn(hugeSkills);
        assertThat(service.refresh()).isZero();

        // 3. summariesFor: self applied with null projectId, sibling with null company, excludeProjectId != p.id,
        //    non-matching/blank project link, sameCompany with blank/different offerTitle, empty offerTokens, unwired projects
        JobOffer o1 = offer(110L, "ESN Alpha", "Architecte Java", body, "75", WorkMode.HYBRID);
        o1.setClusterKey("ck-mix");
        JobOffer o2 = offer(111L, null, "Architecte Java", body, "75", WorkMode.HYBRID);
        o2.setClusterKey("ck-mix");
        JobOffer o3 = offer(112L, "ESN Alpha", "!!!", "ab", "75", WorkMode.HYBRID);
        o3.setClusterKey("ck-mix");
        OfferCluster cl = new OfferCluster();
        cl.setClusterKey("ck-mix");
        cl.setOfferCount(3);
        cl.setPublisherCount(2);
        when(clusters.findAllById(Set.of("ck-mix"))).thenReturn(List.of(cl));
        when(offers.findByClusterKeyIn(Set.of("ck-mix"))).thenReturn(List.of(o1, o2, o3));
        when(states.findStates(eq(1L), anyCollection())).thenReturn(List.of(
            new OfferStateDto(110L, false, false, true, null, null, new OfferApplication(LocalDate.of(2026, 6, 1), null)),
            new OfferStateDto(111L, false, false, true, 55L, null, null)));
        Map<Long, OfferClusterDtos.Summary> sum = service.summariesFor(1L, List.of(o1, o2));
        assertThat(sum.get(110L).alreadyInPipelineCompany()).isEqualTo("Free-Work");

        // Manual project guards: excludeProjectId!=p.id, blank link, different link, sameCompany with mismatched/blank title, empty tokens
        when(states.findStates(eq(1L), anyCollection())).thenReturn(List.of(
            new OfferStateDto(110L, false, false, true, 500L, null, null)));
        Client alpha = new Client();
        alpha.setId(5L);
        alpha.setCompanyName("ESN Alpha");
        Project pBlankLink = new Project();
        pBlankLink.setId(501L);
        pBlankLink.setClient(alpha);
        pBlankLink.setLink("   ");
        pBlankLink.setRole("Other Role");
        Project pOtherLink = new Project();
        pOtherLink.setId(502L);
        pOtherLink.setClient(alpha);
        pOtherLink.setLink("https://different.example/job");
        pOtherLink.setRole("Different");
        when(projects.findByFreelanceId(1L)).thenReturn(List.of(pBlankLink, pOtherLink));
        assertThat(service.summariesFor(1L, List.of(o1, o3)).get(110L).alreadyInPipelineProjectId()).isNull();

        // Empty states so o3 (empty folded title & empty tokens) and null-title offer reach matchPipeline directly
        JobOffer oNullTitle = offer(114L, "ESN Alpha", null, "ab", "75", WorkMode.HYBRID);
        oNullTitle.setClusterKey("ck-mix");
        when(offers.findByClusterKeyIn(Set.of("ck-mix"))).thenReturn(List.of(o3, oNullTitle));
        when(states.findStates(eq(1L), anyCollection())).thenReturn(List.of());
        assertThat(service.summariesFor(1L, List.of(o3, oNullTitle)).get(112L).alreadyInPipelineProjectId()).isNull();

        // detail() with blank company sibling in pipeline falls back to site display name
        JobOffer blankSib = offer(113L, "   ", "Architecte Java", body, "75", WorkMode.HYBRID);
        blankSib.setClusterKey("ck-mix");
        when(offers.findById(110L)).thenReturn(Optional.of(o1));
        when(offers.findByClusterKey("ck-mix")).thenReturn(List.of(o1, blankSib));
        when(states.findStates(eq(1L), anyCollection())).thenReturn(List.of(
            new OfferStateDto(113L, false, false, true, 66L, null, null)));
        assertThat(service.detail(1L, 110L).alreadyInPipelineCompany()).isEqualTo("Free-Work");

        // Unwired projects repo during active summariesFor
        service.setProjects(null);
        when(states.findStates(eq(1L), anyCollection())).thenReturn(List.of());
        assertThat(service.summariesFor(1L, List.of(o1)).get(110L).alreadyInPipelineProjectId()).isNull();
    }

    @Test
    void detectsPostgresViaJdbcAndHibernateSessionMetadataForAdvisoryLock() {
        org.springframework.jdbc.core.JdbcTemplate jdbc = org.mockito.Mockito.mock(org.springframework.jdbc.core.JdbcTemplate.class);
        service.setJdbc(jdbc);
        when(jdbc.execute(any(org.springframework.jdbc.core.ConnectionCallback.class))).thenReturn("PostgreSQL");
        when(entityManager.createNativeQuery("SELECT pg_try_advisory_xact_lock(:key)")).thenReturn(query);
        when(query.setParameter(eq("key"), any())).thenReturn(query);
        when(query.getSingleResult()).thenReturn(Boolean.FALSE);
        assertThat(service.refresh()).isZero();

        when(jdbc.execute(any(org.springframework.jdbc.core.ConnectionCallback.class))).thenReturn("H2");
        when(offers.findClusterCandidates(any(), any())).thenReturn(List.of());
        assertThat(service.refresh()).isZero();

        service.setJdbc(null);
        org.hibernate.Session session = org.mockito.Mockito.mock(org.hibernate.Session.class);
        when(entityManager.unwrap(org.hibernate.Session.class)).thenReturn(session);
        when(session.doReturningWork(any())).thenReturn("PostgreSQL");
        when(query.getSingleResult()).thenReturn(Boolean.FALSE);
        assertThat(service.refresh()).isZero();
    }
}
