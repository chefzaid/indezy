package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.NetworkReviewDtos;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.NetworkReviewKind;
import dev.swirlit.indezy.model.enums.NetworkReviewTrack;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.repository.InvoiceRepository;
import dev.swirlit.indezy.repository.NetworkReviewRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Computes contextual company-review nudges for a workspace: eligible clients/ESNs after paid billing,
 * 3+ months on mission, or post-interview opportunity closure.
 */
@Service
@RequiredArgsConstructor
class NetworkReviewNudgeService {

    static final int MAX_NUDGES = NetworkReviewService.MAX_NUDGES;

    private final NetworkService network;
    private final NetworkReviewRepository reviews;
    private final ProjectRepository projects;

    private InvoiceRepository invoices;
    private Clock clock = Clock.systemUTC();

    @Autowired(required = false)
    void setInvoices(InvoiceRepository repository) {
        this.invoices = repository;
    }

    @Autowired(required = false)
    void setClock(Clock systemClock) {
        this.clock = systemClock != null ? systemClock : Clock.systemUTC();
    }

    @Transactional(readOnly = true)
    List<NetworkReviewDtos.ReviewNudge> nudges(Long userId, Long freelanceId) {
        network.requireMember(userId);
        Set<String> alreadyReviewed = reviews.findByAuthorId(userId).stream()
            .map(r -> r.getCompanyKey() + "|" + NetworkReviewService.safeTrack(r).name())
            .collect(Collectors.toSet());
        LocalDate threeMonthsAgo = LocalDate.now(clock.withZone(ZoneId.of("Europe/Paris"))).minusMonths(3);
        LocalDateTime sixtyDaysAgo = LocalDateTime.now(clock.withZone(ZoneId.systemDefault())).minusDays(60);

        List<Project> workspaceProjects = projects.findByFreelanceId(freelanceId);
        Set<Long> paidClientIds = loadPaidClientIds(freelanceId, workspaceProjects);
        Set<Long> interviewedClientIds = loadInterviewedClientIds(freelanceId);

        List<NetworkReviewDtos.ReviewNudge> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Project p : workspaceProjects) {
            if (out.size() >= MAX_NUDGES) {
                break;
            }
            if (p.getStatus() == ProjectStatus.WON) {
                addMissionNudgesForProject(p, threeMonthsAgo, paidClientIds, alreadyReviewed, seen, out);
            } else if ((p.getStatus() == ProjectStatus.LOST || p.getStatus() == ProjectStatus.WITHDRAWN) &&
                p.getUpdatedAt() != null && p.getUpdatedAt().isAfter(sixtyDaysAgo)) {
                addInterviewNudgesForProject(p, interviewedClientIds, alreadyReviewed, seen, out);
            }
        }
        return out;
    }

    private Set<Long> loadPaidClientIds(Long freelanceId, List<Project> workspaceProjects) {
        if (invoices == null) {
            return Set.of();
        }
        List<Object[]> rows = invoices.findPaidClientAndProjectIds(freelanceId);
        if (rows == null || rows.isEmpty()) {
            return Set.of();
        }
        Set<Long> paidClients = new HashSet<>();
        Set<Long> paidProjects = new HashSet<>();
        for (Object[] row : rows) {
            if (row[0] instanceof Long cid) {
                paidClients.add(cid);
            }
            if (row[1] instanceof Long pid) {
                paidProjects.add(pid);
            }
        }
        if (!paidProjects.isEmpty()) {
            for (Project p : workspaceProjects) {
                if (p.getId() != null && paidProjects.contains(p.getId())) {
                    projectClients(p).forEach(c -> paidClients.add(c.getId()));
                }
            }
        }
        return paidClients;
    }

    private Set<Long> loadInterviewedClientIds(Long freelanceId) {
        List<Object[]> rows = projects.findInterviewedClientAndMiddlemanIds(freelanceId);
        if (rows == null || rows.isEmpty()) {
            return Set.of();
        }
        Set<Long> ids = new HashSet<>();
        for (Object[] row : rows) {
            if (row[0] instanceof Long cid) {
                ids.add(cid);
            }
            if (row[1] instanceof Long mid) {
                ids.add(mid);
            }
        }
        return ids;
    }

    private void addMissionNudgesForProject(Project project, LocalDate threeMonthsAgo, Set<Long> paidClientIds,
                                            Set<String> alreadyReviewed, Set<String> seen,
                                            List<NetworkReviewDtos.ReviewNudge> out) {
        for (Client target : projectClients(project)) {
            if (out.size() >= MAX_NUDGES) {
                return;
            }
            String compKey = NetworkReviewService.key(target);
            String dedup = compKey + "|MISSION";
            boolean reviewed = CompanyKeys.lookupKeys(target).stream().anyMatch(k -> alreadyReviewed.contains(k + "|MISSION"));
            if (reviewed || !seen.add(dedup)) {
                continue;
            }
            boolean paid = paidClientIds.contains(target.getId());
            boolean threeMonths = project.getStartDate() != null && !project.getStartDate().isAfter(threeMonthsAgo);
            if (paid || threeMonths) {
                out.add(new NetworkReviewDtos.ReviewNudge(target.getId(), target.getCompanyName(), kind(target),
                    NetworkReviewTrack.MISSION, paid ? "PAID_INVOICE" : "THREE_MONTHS_ON_MISSION",
                    project.getId(), project.getRole()));
            }
        }
    }

    private void addInterviewNudgesForProject(Project project, Set<Long> interviewedClientIds, Set<String> alreadyReviewed,
                                              Set<String> seen, List<NetworkReviewDtos.ReviewNudge> out) {
        for (Client target : projectClients(project)) {
            if (out.size() >= MAX_NUDGES) {
                return;
            }
            String compKey = NetworkReviewService.key(target);
            String dedup = compKey + "|INTERVIEW";
            boolean reviewed = CompanyKeys.lookupKeys(target).stream().anyMatch(k -> alreadyReviewed.contains(k + "|INTERVIEW"));
            if (reviewed || !seen.add(dedup)) {
                continue;
            }
            if (interviewedClientIds.contains(target.getId())) {
                out.add(new NetworkReviewDtos.ReviewNudge(target.getId(), target.getCompanyName(), kind(target),
                    NetworkReviewTrack.INTERVIEW, "POST_INTERVIEW_CLOSED", project.getId(), project.getRole()));
            }
        }
    }

    private static List<Client> projectClients(Project project) {
        List<Client> list = new ArrayList<>(2);
        if (project.getClient() != null) {
            list.add(project.getClient());
        }
        if (project.getMiddleman() != null &&
            (project.getClient() == null || !Objects.equals(project.getMiddleman().getId(), project.getClient().getId()))) {
            list.add(project.getMiddleman());
        }
        return list;
    }

    private static NetworkReviewKind kind(Client client) {
        return Boolean.FALSE.equals(client.getIsFinal()) ? NetworkReviewKind.ESN : NetworkReviewKind.CLIENT;
    }
}
