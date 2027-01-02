package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.BillingIdentityDto;
import dev.swirlit.indezy.dto.ForfaitTrackingDtos.DraftedMilestoneInvoice;
import dev.swirlit.indezy.dto.ForfaitTrackingDtos.MilestoneSummary;
import dev.swirlit.indezy.dto.ForfaitTrackingDtos.MilestoneView;
import dev.swirlit.indezy.dto.ForfaitTrackingDtos.MilestoneWrite;
import dev.swirlit.indezy.dto.ForfaitTrackingDtos.TimeEntryView;
import dev.swirlit.indezy.dto.ForfaitTrackingDtos.TimeEntryWrite;
import dev.swirlit.indezy.dto.ForfaitTrackingDtos.TimeTrackingSummary;
import dev.swirlit.indezy.dto.InvoiceDtos;
import dev.swirlit.indezy.exception.FieldRejectedException;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Invoice;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.ProjectMilestone;
import dev.swirlit.indezy.model.ProjectTimeEntry;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.InvoiceCurrency;
import dev.swirlit.indezy.model.enums.InvoiceStatus;
import dev.swirlit.indezy.model.enums.MilestoneStatus;
import dev.swirlit.indezy.repository.InvoiceRepository;
import dev.swirlit.indezy.repository.ProjectMilestoneRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.ProjectTimeEntryRepository;
import dev.swirlit.indezy.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Manages fixed-price (FORFAIT) project billing milestones (with 1-click invoice drafting) and private
 * internal time tracking to compute the real effective TJM vs target TJM.
 */
@Service
@RequiredArgsConstructor
public class ForfaitTrackingService {

    private static final BigDecimal HUNDRED = new BigDecimal("100");

    private final ProjectRepository projects;
    private final ProjectMilestoneRepository milestones;
    private final ProjectTimeEntryRepository timeEntries;
    private final InvoiceRepository invoices;
    private final InvoiceService invoiceService;
    private final UserRepository users;

    @Transactional(readOnly = true)
    public MilestoneSummary listMilestones(Long freelanceId, Long projectId) {
        Project project = requireProject(freelanceId, projectId);
        List<ProjectMilestone> rows = milestones.findByProjectIdOrderBySortOrderAscIdAsc(projectId);
        Map<Long, InvoiceStatus> invoiceStatuses = loadInvoiceStatuses(rows);

        BigDecimal fixedBudget = project.getFixedBudget() != null ? BigDecimal.valueOf(project.getFixedBudget()) : BigDecimal.ZERO;
        BigDecimal totalHt = BigDecimal.ZERO;
        BigDecimal totalPct = BigDecimal.ZERO;
        BigDecimal invoicedHt = BigDecimal.ZERO;
        BigDecimal paidHt = BigDecimal.ZERO;

        List<MilestoneView> views = new java.util.ArrayList<>(rows.size());
        for (ProjectMilestone m : rows) {
            MilestoneStatus effective = effectiveStatus(m, invoiceStatuses);
            totalHt = totalHt.add(m.getAmountHt());
            if (m.getPercentage() != null) {
                totalPct = totalPct.add(m.getPercentage());
            } else if (fixedBudget.signum() > 0) {
                totalPct = totalPct.add(m.getAmountHt().multiply(HUNDRED).divide(fixedBudget, 2, RoundingMode.HALF_UP));
            }
            if (effective == MilestoneStatus.INVOICED || effective == MilestoneStatus.PAID) {
                invoicedHt = invoicedHt.add(m.getAmountHt());
            }
            if (effective == MilestoneStatus.PAID) {
                paidHt = paidHt.add(m.getAmountHt());
            }
            views.add(toMilestoneView(m, effective));
        }

        boolean exceeds = (totalPct.compareTo(HUNDRED) > 0) ||
            (fixedBudget.signum() > 0 && totalHt.compareTo(fixedBudget) > 0);
        return new MilestoneSummary(fixedBudget.setScale(2, RoundingMode.HALF_UP),
            totalHt.setScale(2, RoundingMode.HALF_UP), totalPct.setScale(2, RoundingMode.HALF_UP),
            invoicedHt.setScale(2, RoundingMode.HALF_UP), paidHt.setScale(2, RoundingMode.HALF_UP),
            exceeds, views);
    }

    @Transactional
    public MilestoneView createMilestone(Long freelanceId, Long projectId, MilestoneWrite req) {
        Project project = requireProject(freelanceId, projectId);
        List<ProjectMilestone> existing = milestones.findByProjectIdOrderBySortOrderAscIdAsc(projectId);
        BigDecimal amount = resolveAmount(project, req.percentage(), req.amountHt());
        BigDecimal pct = resolvePercentage(project, req.percentage(), amount);
        checkCap(existing, null, pct, req.allowOver100Pct());

        ProjectMilestone m = new ProjectMilestone();
        m.setProject(project);
        m.setFreelanceId(freelanceId);
        m.setTitle(req.title().strip());
        m.setPercentage(pct);
        m.setAmountHt(amount);
        m.setDueDate(req.dueDate());
        m.setStatus(req.status() != null && req.status() != MilestoneStatus.INVOICED && req.status() != MilestoneStatus.PAID ?
            req.status() : MilestoneStatus.PLANNED);
        m.setSortOrder(req.sortOrder() != null ? req.sortOrder() : existing.size());
        return toMilestoneView(milestones.saveAndFlush(m), m.getStatus());
    }

    @Transactional
    public MilestoneView updateMilestone(Long freelanceId, Long projectId, Long milestoneId, MilestoneWrite req) {
        Project project = requireProject(freelanceId, projectId);
        ProjectMilestone m = requireMilestone(freelanceId, projectId, milestoneId);
        if (req.version() != null && m.getVersion() != null && !req.version().equals(m.getVersion())) {
            throw new OptimisticLockingFailureException("Milestone was modified concurrently");
        }
        if (hasActiveInvoice(m)) {
            throw new InvalidStateException("An invoiced milestone cannot be edited while linked to an invoice");
        }
        List<ProjectMilestone> existing = milestones.findByProjectIdOrderBySortOrderAscIdAsc(projectId);
        BigDecimal amount = resolveAmount(project, req.percentage(), req.amountHt());
        BigDecimal pct = resolvePercentage(project, req.percentage(), amount);
        checkCap(existing, milestoneId, pct, req.allowOver100Pct());

        m.setTitle(req.title().strip());
        m.setPercentage(pct);
        m.setAmountHt(amount);
        m.setDueDate(req.dueDate());
        if (req.status() != null && req.status() != MilestoneStatus.INVOICED && req.status() != MilestoneStatus.PAID) {
            m.setStatus(req.status());
        }
        if (req.sortOrder() != null) {
            m.setSortOrder(req.sortOrder());
        }
        return toMilestoneView(milestones.saveAndFlush(m), m.getStatus());
    }

    @Transactional
    public void deleteMilestone(Long freelanceId, Long projectId, Long milestoneId) {
        deleteMilestone(freelanceId, projectId, milestoneId, null);
    }

    @Transactional
    public void deleteMilestone(Long freelanceId, Long projectId, Long milestoneId, Long version) {
        requireProject(freelanceId, projectId);
        ProjectMilestone m = requireMilestone(freelanceId, projectId, milestoneId);
        OptimisticLocks.check(m, version);
        if (hasActiveInvoice(m)) {
            throw new InvalidStateException("Delete the linked draft invoice before removing this milestone");
        }
        milestones.delete(m);
    }

    /** Drafts an invoice for the given milestone and links it atomically. */
    @Transactional
    public DraftedMilestoneInvoice draftInvoice(Long freelanceId, Long projectId, Long milestoneId) {
        return draftInvoice(freelanceId, projectId, milestoneId, null);
    }

    /** Drafts an invoice for the given milestone and links it atomically, enforcing an optional optimistic-lock version. */
    @Transactional
    public DraftedMilestoneInvoice draftInvoice(Long freelanceId, Long projectId, Long milestoneId, Long version) {
        Project project = requireProject(freelanceId, projectId);
        ProjectMilestone m = milestones.lockByIdAndProjectIdAndFreelanceId(milestoneId, projectId, freelanceId)
            .orElseGet(() -> requireMilestone(freelanceId, projectId, milestoneId));
        OptimisticLocks.check(ProjectMilestone.class, m.getId(), version, m.getVersion());
        if (hasActiveInvoice(m)) {
            throw new InvalidStateException("This milestone is already linked to an invoice");
        }
        Client billTo = project.getMiddleman() != null ? project.getMiddleman() : project.getClient();
        if (billTo == null) {
            throw new InvalidStateException("Project has no client to invoice");
        }
        BillingIdentityDto seller = BillingIdentityService.toDto(project.getFreelance());
        BigDecimal vatRate = Boolean.TRUE.equals(seller.vatExempt()) ?
            BigDecimal.ZERO : BigDecimal.valueOf(Objects.requireNonNullElse(seller.vatRate(), 20.0)).setScale(2, RoundingMode.HALF_UP);
        String desc = project.getRole() + " — " + m.getTitle() +
            (m.getPercentage() != null ? " (" + m.getPercentage().stripTrailingZeros().toPlainString() + "%)" : "");
        if (desc.length() > 300) {
            desc = desc.substring(0, 300);
        }

        DocumentLanguage language = project.getFreelance() != null && project.getFreelance().getEmail() != null ?
            users.findByEmail(project.getFreelance().getEmail())
                .map(u -> "en".equalsIgnoreCase(u.getLanguagePreference()) ? DocumentLanguage.EN : DocumentLanguage.FR)
                .orElse(DocumentLanguage.FR) : DocumentLanguage.FR;
        InvoiceDtos.Draft draft = new InvoiceDtos.Draft(
            billTo.getId(), project.getId(), null, null, language, null,
            List.of(new InvoiceDtos.Line(desc, BigDecimal.ONE, m.getAmountHt(), vatRate)),
            InvoiceCurrency.EUR, null, null, null, null);
        InvoiceDtos.Invoice created = invoiceService.create(freelanceId, draft);

        m.setInvoiceId(created.id());
        m.setStatus(MilestoneStatus.INVOICED);
        ProjectMilestone saved = milestones.saveAndFlush(m);
        return new DraftedMilestoneInvoice(toMilestoneView(saved, MilestoneStatus.INVOICED), created);
    }

    @Transactional(readOnly = true)
    public TimeTrackingSummary listTimeEntries(Long freelanceId, Long projectId) {
        Project project = requireProject(freelanceId, projectId);
        List<ProjectTimeEntry> rows = timeEntries.findByProjectIdOrderByWorkedOnDescIdDesc(projectId);
        BigDecimal totalDays = rows.stream().map(ProjectTimeEntry::getDays)
            .reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2, RoundingMode.HALF_UP);
        BigDecimal budget = project.getFixedBudget() != null ?
            BigDecimal.valueOf(project.getFixedBudget()).setScale(2, RoundingMode.HALF_UP) : BigDecimal.ZERO;

        BigDecimal effectiveTjm = totalDays.signum() > 0 && budget.signum() > 0 ?
            budget.divide(totalDays, 2, RoundingMode.HALF_UP) : null;

        Integer target = resolveTargetDailyRate(project);
        BigDecimal gapPct = null;
        String health = "NEUTRAL";
        if (effectiveTjm != null && target != null && target > 0) {
            BigDecimal targetDec = BigDecimal.valueOf(target);
            gapPct = effectiveTjm.subtract(targetDec).multiply(HUNDRED)
                .divide(targetDec, 1, RoundingMode.HALF_UP);
            if (effectiveTjm.compareTo(targetDec) >= 0) {
                health = "HEALTHY";
            } else if (effectiveTjm.compareTo(targetDec.multiply(new BigDecimal("0.85"))) >= 0) {
                health = "WATCH";
            } else {
                health = "DANGER";
            }
        }
        return new TimeTrackingSummary(budget, totalDays, effectiveTjm, target, gapPct, health,
            rows.stream().map(this::toTimeView).toList());
    }

    @Transactional
    public TimeEntryView addTimeEntry(Long freelanceId, Long projectId, TimeEntryWrite req) {
        Project project = requireProject(freelanceId, projectId);
        ProjectTimeEntry entry = new ProjectTimeEntry();
        entry.setProject(project);
        entry.setFreelanceId(freelanceId);
        entry.setWorkedOn(req.workedOn());
        entry.setDays(req.days().setScale(2, RoundingMode.HALF_UP));
        entry.setNote(req.note() == null || req.note().isBlank() ? null : req.note().strip());
        return toTimeView(timeEntries.save(entry));
    }

    @Transactional
    public void deleteTimeEntry(Long freelanceId, Long projectId, Long entryId) {
        deleteTimeEntry(freelanceId, projectId, entryId, null);
    }

    @Transactional
    public void deleteTimeEntry(Long freelanceId, Long projectId, Long entryId, Long version) {
        requireProject(freelanceId, projectId);
        ProjectTimeEntry entry = timeEntries.findById(entryId)
            .filter(e -> Objects.equals(e.getFreelanceId(), freelanceId) &&
                e.getProject() != null && Objects.equals(e.getProject().getId(), projectId))
            .orElseThrow(() -> new ResourceNotFoundException("Time entry not found"));
        OptimisticLocks.check(entry, version);
        timeEntries.delete(entry);
    }

    @Transactional(readOnly = true)
    public List<MilestoneView> exportMilestones(Long freelanceId) {
        return milestones.findByFreelanceIdOrderByProjectIdAscSortOrderAscIdAsc(freelanceId).stream()
            .map(m -> toMilestoneView(m, m.getStatus())).toList();
    }

    @Transactional(readOnly = true)
    public List<TimeEntryView> exportTimeEntries(Long freelanceId) {
        return timeEntries.findByFreelanceIdOrderByWorkedOnDescIdDesc(freelanceId).stream()
            .map(this::toTimeView).toList();
    }

    private Integer resolveTargetDailyRate(Project project) {
        if (project.getDailyRate() != null && project.getDailyRate() > 0) {
            return project.getDailyRate();
        }
        if (project.getFreelance().getEmail() != null) {
            return users.findByEmail(project.getFreelance().getEmail())
                .map(u -> u.getTargetDailyRate())
                .filter(r -> r != null && r > 0)
                .orElse(null);
        }
        return null;
    }

    private Map<Long, InvoiceStatus> loadInvoiceStatuses(List<ProjectMilestone> rows) {
        List<Long> invIds = rows.stream().map(ProjectMilestone::getInvoiceId).filter(Objects::nonNull).toList();
        if (invIds.isEmpty()) {
            return Map.of();
        }
        return invoices.findAllById(invIds).stream()
            .collect(Collectors.toMap(Invoice::getId, Invoice::getStatus));
    }

    private boolean hasActiveInvoice(ProjectMilestone m) {
        if (m.getInvoiceId() == null) {
            return false;
        }
        return invoices.findById(m.getInvoiceId())
            .map(inv -> inv.getStatus() != InvoiceStatus.CREDITED)
            .orElse(false);
    }

    private static MilestoneStatus effectiveStatus(ProjectMilestone m, Map<Long, InvoiceStatus> statuses) {
        if (m.getInvoiceId() != null) {
            InvoiceStatus st = statuses.get(m.getInvoiceId());
            if (st == InvoiceStatus.PAID) {
                return MilestoneStatus.PAID;
            }
            if (st == InvoiceStatus.CREDITED || st == null) {
                return MilestoneStatus.READY;
            }
            return MilestoneStatus.INVOICED;
        }
        return m.getStatus();
    }

    private static BigDecimal resolveAmount(Project project, BigDecimal pct, BigDecimal amount) {
        if (amount != null && amount.compareTo(BigDecimal.ZERO) > 0) {
            return amount.setScale(2, RoundingMode.HALF_UP);
        }
        if (pct != null && pct.compareTo(BigDecimal.ZERO) > 0 && project.getFixedBudget() != null && project.getFixedBudget() > 0) {
            return BigDecimal.valueOf(project.getFixedBudget()).multiply(pct).divide(HUNDRED, 2, RoundingMode.HALF_UP);
        }
        throw new FieldRejectedException("amountHt", "Provide either an amount HT or a percentage on a budgeted project");
    }

    private static BigDecimal resolvePercentage(Project project, BigDecimal pct, BigDecimal amount) {
        if (pct != null) {
            if (pct.compareTo(BigDecimal.ZERO) <= 0) {
                throw new FieldRejectedException("percentage", "Percentage must be greater than 0");
            }
            return pct.setScale(2, RoundingMode.HALF_UP);
        }
        if (project.getFixedBudget() != null && project.getFixedBudget() > 0) {
            return amount.multiply(HUNDRED).divide(BigDecimal.valueOf(project.getFixedBudget()), 2, RoundingMode.HALF_UP);
        }
        return null;
    }

    private static void checkCap(List<ProjectMilestone> existing, Long excludeId, BigDecimal newPct, Boolean allowOver) {
        if (Boolean.TRUE.equals(allowOver) || newPct == null) {
            return;
        }
        BigDecimal sum = existing.stream()
            .filter(m -> !Objects.equals(m.getId(), excludeId))
            .map(ProjectMilestone::getPercentage)
            .filter(Objects::nonNull)
            .reduce(BigDecimal.ZERO, BigDecimal::add)
            .add(newPct);
        if (sum.compareTo(HUNDRED) > 0) {
            throw new FieldRejectedException("percentage", "Total milestone percentage cannot exceed 100%");
        }
    }

    private Project requireProject(Long freelanceId, Long projectId) {
        return projects.findById(projectId)
            .filter(p -> p.getFreelance() != null && Objects.equals(p.getFreelance().getId(), freelanceId))
            .orElseThrow(() -> new ResourceNotFoundException("Project not found"));
    }

    private ProjectMilestone requireMilestone(Long freelanceId, Long projectId, Long milestoneId) {
        return milestones.findById(milestoneId)
            .filter(m -> Objects.equals(m.getFreelanceId(), freelanceId) &&
                m.getProject() != null && Objects.equals(m.getProject().getId(), projectId))
            .orElseThrow(() -> new ResourceNotFoundException("Milestone not found"));
    }

    private MilestoneView toMilestoneView(ProjectMilestone m, MilestoneStatus status) {
        return new MilestoneView(m.getId(), m.getProject().getId(), m.getTitle(), m.getPercentage(),
            m.getAmountHt(), m.getDueDate(), status, m.getInvoiceId(), m.getSortOrder(), m.getVersion());
    }

    private TimeEntryView toTimeView(ProjectTimeEntry e) {
        return new TimeEntryView(e.getId(), e.getProject().getId(), e.getWorkedOn(), e.getDays(), e.getNote());
    }
}
