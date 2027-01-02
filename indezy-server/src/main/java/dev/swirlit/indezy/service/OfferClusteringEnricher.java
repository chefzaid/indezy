package dev.swirlit.indezy.service;

import dev.swirlit.indezy.config.PostgresCatalog;
import dev.swirlit.indezy.dto.OfferStateDto;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.JobOffer;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.JobOfferRepository;
import dev.swirlit.indezy.repository.JobOfferStateRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.service.OfferClusterMatcher.PipelineMatch;
import jakarta.persistence.EntityManager;
import lombok.extern.slf4j.Slf4j;
import org.hibernate.Session;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Batch enrichment loaders (skills, pipeline doublon matches, open projects, workspace ESN scorecards) and PostgreSQL
 * advisory-lock helpers extracted from {@link OfferClusteringService}.
 */
@Slf4j
final class OfferClusteringEnricher {

    private static final long ADVISORY_LOCK_KEY = 71042913L;
    private static final int UPDATE_CHUNK = 500;

    private OfferClusteringEnricher() {
    }

    static Map<Long, Set<String>> loadSkillSets(JobOfferRepository offers, List<JobOffer> candidates) {
        List<Long> ids = candidates.stream().map(JobOffer::getId).toList();
        Map<Long, Set<String>> map = new HashMap<>();
        for (int start = 0; start < ids.size(); start += UPDATE_CHUNK) {
            List<Long> chunk = ids.subList(start, Math.min(ids.size(), start + UPDATE_CHUNK));
            for (Object[] row : offers.findSkillsOf(chunk)) {
                if (row[0] instanceof Long id && row[1] instanceof String skill && !skill.isBlank()) {
                    map.computeIfAbsent(id, k -> new HashSet<>())
                        .add(skill.strip().toLowerCase(Locale.ROOT));
                }
            }
        }
        return map;
    }

    static Map<String, List<PipelineMatch>> findPipelineMatches(
        JobOfferRepository offers,
        JobOfferStateRepository states,
        Long freelanceId,
        Collection<String> clusterKeys
    ) {
        List<JobOffer> siblings = offers.findByClusterKeyIn(clusterKeys);
        if (siblings.isEmpty()) {
            return Map.of();
        }
        Map<Long, JobOffer> byId = siblings.stream().collect(Collectors.toMap(JobOffer::getId, Function.identity()));
        List<OfferStateDto> siblingStates = states.findStates(freelanceId, byId.keySet());
        Map<String, List<PipelineMatch>> result = new HashMap<>();
        for (OfferStateDto st : siblingStates) {
            boolean inPipeline = st.importedProjectId() != null || st.application() != null;
            if (!inPipeline) {
                continue;
            }
            JobOffer sib = byId.get(st.offerId());
            if (sib != null && sib.getClusterKey() != null) {
                String company = sib.getCompany() != null && !sib.getCompany().isBlank() ?
                    sib.getCompany() : sib.getSite().getDisplayName();
                result.computeIfAbsent(sib.getClusterKey(), ignored -> new ArrayList<>())
                    .add(new PipelineMatch(sib.getId(), st.importedProjectId(), company));
            }
        }
        return result;
    }

    static List<Project> loadOpenProjects(ProjectRepository projects, Long freelanceId) {
        if (freelanceId == null || projects == null) {
            return List.of();
        }
        return projects.findByFreelanceId(freelanceId).stream()
            .filter(p -> p.getArchivedAt() == null && (p.getStatus() == null || !p.getStatus().isRefused()))
            .toList();
    }

    static Map<String, CompanyScorecardService.Scorecard> loadWorkspaceScorecards(
        ClientRepository clients,
        CompanyScorecardService scorecards,
        Long freelanceId,
        List<JobOffer> members
    ) {
        if (freelanceId == null) {
            return Map.of();
        }
        Set<String> needed = members.stream().map(JobOffer::getCompanyKey).filter(Objects::nonNull).collect(Collectors.toSet());
        if (needed.isEmpty()) {
            return Map.of();
        }
        Map<String, Client> matchedByKey = new LinkedHashMap<>();
        for (Client c : clients.findByFreelanceId(freelanceId)) {
            String key = JobOffer.companyKeyOf(c.getCompanyName());
            if (key != null && needed.contains(key)) {
                matchedByKey.putIfAbsent(key, c);
            }
        }
        if (matchedByKey.isEmpty()) {
            return Map.of();
        }
        Map<Long, CompanyScorecardService.Scorecard> batch = scorecards.scorecardsForCompanies(
            freelanceId, new ArrayList<>(matchedByKey.values()));
        Map<String, CompanyScorecardService.Scorecard> out = new HashMap<>();
        matchedByKey.forEach((key, client) -> {
            CompanyScorecardService.Scorecard sc = batch.get(client.getId());
            if (sc != null && sc.opportunities() > 0) {
                out.put(key, sc);
            }
        });
        return out;
    }

    static boolean tryAdvisoryLock(EntityManager entityManager, JdbcTemplate jdbc) {
        try {
            if (!isPostgresDatabase(entityManager, jdbc)) {
                return true;
            }
            Object locked = entityManager.createNativeQuery("SELECT pg_try_advisory_xact_lock(:key)")
                .setParameter("key", ADVISORY_LOCK_KEY)
                .getSingleResult();
            return Boolean.TRUE.equals(locked);
        } catch (RuntimeException ex) {
            log.debug("Advisory lock unavailable on current database, continuing without lock: {}", ex.getMessage());
            return true;
        }
    }

    private static boolean isPostgresDatabase(EntityManager entityManager, JdbcTemplate jdbc) {
        if (jdbc != null) {
            return PostgresCatalog.isPostgres(jdbc);
        }
        Session session = entityManager.unwrap(Session.class);
        if (session != null) {
            String product = session.doReturningWork(conn -> conn.getMetaData().getDatabaseProductName());
            return "PostgreSQL".equalsIgnoreCase(product);
        }
        Object dialect = entityManager.getEntityManagerFactory().getProperties().get("hibernate.dialect");
        return dialect != null && dialect.toString().toLowerCase(Locale.ROOT).contains("postgres");
    }
}
