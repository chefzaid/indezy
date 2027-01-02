package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.SubcontractingDtos.EntryView;
import dev.swirlit.indezy.dto.SubcontractingDtos.EntryWrite;
import dev.swirlit.indezy.dto.SubcontractingDtos.SubcontractingSummary;
import dev.swirlit.indezy.dto.SubcontractingDtos.SubcontractorView;
import dev.swirlit.indezy.dto.SubcontractingDtos.SubcontractorWrite;
import dev.swirlit.indezy.exception.FieldRejectedException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Expense;
import dev.swirlit.indezy.model.Invoice;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.ProjectSubcontractor;
import dev.swirlit.indezy.model.SubcontractorEntry;
import dev.swirlit.indezy.model.enums.ExpenseCategory;
import dev.swirlit.indezy.model.enums.InvoiceStatus;
import dev.swirlit.indezy.model.enums.OfferPricingKind;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.ExpenseRepository;
import dev.swirlit.indezy.repository.InvoiceRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.ProjectSubcontractorRepository;
import dev.swirlit.indezy.repository.SubcontractorEntryRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Tracks subcontracted / co-contracted partners, monthly costs, real gross-vs-net mission margin,
 * and optional 1-click Expense (FEES) creation without double-counting.
 */
@Service
@RequiredArgsConstructor
public class SubcontractingService {

    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final BigDecimal DEFAULT_VAT = new BigDecimal("20.0");

    private final ProjectRepository projects;
    private final ProjectSubcontractorRepository subcontractors;
    private final SubcontractorEntryRepository entries;
    private final InvoiceRepository invoices;
    private final ExpenseRepository expenses;
    private ContactRepository contacts;
    private NetworkMemberRepository networkMembers;

    @Autowired(required = false)
    void setContacts(ContactRepository contacts) {
        this.contacts = contacts;
    }

    @Autowired(required = false)
    void setNetworkMembers(NetworkMemberRepository networkMembers) {
        this.networkMembers = networkMembers;
    }

    @Transactional(readOnly = true)
    public SubcontractingSummary summary(Long freelanceId, Long projectId) {
        Project project = requireProject(freelanceId, projectId);
        List<ProjectSubcontractor> subs = subcontractors.findByProjectIdOrderByIdAsc(projectId);
        Map<Long, List<SubcontractorEntry>> bySub = subs.isEmpty() ? Map.of() :
            entries.findBySubcontractorIdInOrderByEntryMonthDescIdDesc(subs.stream().map(ProjectSubcontractor::getId).toList())
                .stream().collect(Collectors.groupingBy(e -> e.getSubcontractor().getId()));

        List<SubcontractorView> views = new java.util.ArrayList<>(subs.size());
        BigDecimal totalCost = BigDecimal.ZERO;
        for (ProjectSubcontractor s : subs) {
            List<SubcontractorEntry> subEntries = bySub.getOrDefault(s.getId(), List.of());
            BigDecimal subDays = subEntries.stream().map(SubcontractorEntry::getDays)
                .filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2, RoundingMode.HALF_UP);
            BigDecimal subCost = subEntries.stream().map(SubcontractorEntry::getCostHt)
                .filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2, RoundingMode.HALF_UP);
            totalCost = totalCost.add(subCost);
            views.add(new SubcontractorView(s.getId(), projectId, s.getContactId(), s.getNetworkMemberId(),
                s.getPartnerName(), s.getDailyCostHt(), s.getFixedCostHt(), s.getRole(), s.getNotes(),
                subDays, subCost, subEntries.stream().map(this::toEntryView).toList(), s.getVersion()));
        }

        BigDecimal gross = computeGrossRevenueHt(freelanceId, project);
        BigDecimal netMargin = gross.subtract(totalCost).setScale(2, RoundingMode.HALF_UP);
        BigDecimal netPct = gross.signum() > 0 ?
            netMargin.multiply(HUNDRED).divide(gross, 1, RoundingMode.HALF_UP) : BigDecimal.ZERO.setScale(1, RoundingMode.HALF_UP);
        return new SubcontractingSummary(gross, totalCost.setScale(2, RoundingMode.HALF_UP), netMargin, netPct, views);
    }

    @Transactional
    public SubcontractorView createSubcontractor(Long freelanceId, Long projectId, SubcontractorWrite req) {
        Project project = requireProject(freelanceId, projectId);
        ProjectSubcontractor s = new ProjectSubcontractor();
        s.setProject(project);
        s.setFreelanceId(freelanceId);
        applySubWrite(freelanceId, s, req);
        ProjectSubcontractor saved = subcontractors.saveAndFlush(s);
        return new SubcontractorView(saved.getId(), projectId, saved.getContactId(), saved.getNetworkMemberId(),
            saved.getPartnerName(), saved.getDailyCostHt(), saved.getFixedCostHt(), saved.getRole(), saved.getNotes(),
            BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP), BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP),
            List.of(), saved.getVersion());
    }

    @Transactional
    public SubcontractorView updateSubcontractor(Long freelanceId, Long projectId, Long subId, SubcontractorWrite req) {
        requireProject(freelanceId, projectId);
        ProjectSubcontractor s = requireSub(freelanceId, projectId, subId);
        if (req.version() != null && s.getVersion() != null && !req.version().equals(s.getVersion())) {
            throw new OptimisticLockingFailureException("Subcontractor was modified concurrently");
        }
        applySubWrite(freelanceId, s, req);
        ProjectSubcontractor saved = subcontractors.saveAndFlush(s);
        List<SubcontractorEntry> subEntries = entries.findBySubcontractorIdInOrderByEntryMonthDescIdDesc(List.of(saved.getId()));
        BigDecimal subDays = subEntries.stream().map(SubcontractorEntry::getDays)
            .filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2, RoundingMode.HALF_UP);
        BigDecimal subCost = subEntries.stream().map(SubcontractorEntry::getCostHt)
            .filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2, RoundingMode.HALF_UP);
        return new SubcontractorView(saved.getId(), projectId, saved.getContactId(), saved.getNetworkMemberId(),
            saved.getPartnerName(), saved.getDailyCostHt(), saved.getFixedCostHt(), saved.getRole(), saved.getNotes(),
            subDays, subCost, subEntries.stream().map(this::toEntryView).toList(), saved.getVersion());
    }

    @Transactional
    public void deleteSubcontractor(Long freelanceId, Long projectId, Long subId) {
        deleteSubcontractor(freelanceId, projectId, subId, null);
    }

    @Transactional
    public void deleteSubcontractor(Long freelanceId, Long projectId, Long subId, Long version) {
        requireProject(freelanceId, projectId);
        ProjectSubcontractor sub = requireSub(freelanceId, projectId, subId);
        OptimisticLocks.check(sub, version);
        subcontractors.delete(sub);
    }

    @Transactional
    public EntryView addEntry(Long freelanceId, Long projectId, Long subId, EntryWrite req) {
        Project project = requireProject(freelanceId, projectId);
        ProjectSubcontractor sub = requireSub(freelanceId, projectId, subId);
        YearMonth month;
        try {
            month = YearMonth.parse(req.month().strip());
        } catch (RuntimeException e) {
            throw new FieldRejectedException("month", "Invalid month format (expected YYYY-MM)");
        }
        String monthKey = month.toString();
        BigDecimal costHt = req.costHt();
        if (costHt == null) {
            if (req.days() != null && sub.getDailyCostHt() != null) {
                costHt = req.days().multiply(sub.getDailyCostHt()).setScale(2, RoundingMode.HALF_UP);
            } else if (sub.getFixedCostHt() != null) {
                costHt = sub.getFixedCostHt().setScale(2, RoundingMode.HALF_UP);
            } else {
                throw new FieldRejectedException("costHt", "Provide a cost HT or days with a daily cost configured");
            }
        } else {
            costHt = costHt.setScale(2, RoundingMode.HALF_UP);
        }

        Long expenseId = null;
        if (Boolean.TRUE.equals(req.linkToExpense())) {
            BigDecimal vatRate = req.vatRate() != null ? req.vatRate() : DEFAULT_VAT;
            BigDecimal vat = costHt.multiply(vatRate).divide(HUNDRED, 2, RoundingMode.HALF_UP);
            Expense exp = new Expense();
            exp.setFreelanceId(freelanceId);
            exp.setSpentOn(req.paidOn() != null ? req.paidOn() : month.atEndOfMonth());
            exp.setLabel("Sous-traitance " + sub.getPartnerName() + " (" + monthKey + ")");
            exp.setCategory(ExpenseCategory.FEES);
            exp.setAmount(costHt.add(vat).setScale(2, RoundingMode.HALF_UP));
            exp.setVatRate(vatRate);
            exp.setVat(vat);
            exp.setProjectId(project.getId());
            exp.setProjectRole(project.getRole());
            exp.setNotes(req.supplierInvoiceRef() != null ? "Ref: " + req.supplierInvoiceRef().strip() : null);
            exp.setRebillable(false);
            expenseId = expenses.saveAndFlush(exp).getId();
        }

        SubcontractorEntry e = new SubcontractorEntry();
        e.setSubcontractor(sub);
        e.setFreelanceId(freelanceId);
        e.setEntryMonth(monthKey);
        e.setDays(req.days() != null ? req.days().setScale(2, RoundingMode.HALF_UP) : null);
        e.setCostHt(costHt);
        e.setSupplierInvoiceRef(blankToNull(req.supplierInvoiceRef()));
        e.setPaidOn(req.paidOn());
        e.setExpenseId(expenseId);
        return toEntryView(entries.saveAndFlush(e));
    }

    @Transactional
    public void deleteEntry(Long freelanceId, Long projectId, Long subId, Long entryId) {
        deleteEntry(freelanceId, projectId, subId, entryId, null);
    }

    @Transactional
    public void deleteEntry(Long freelanceId, Long projectId, Long subId, Long entryId, Long version) {
        requireProject(freelanceId, projectId);
        requireSub(freelanceId, projectId, subId);
        SubcontractorEntry e = entries.findById(entryId)
            .filter(x -> Objects.equals(x.getFreelanceId(), freelanceId) &&
                x.getSubcontractor() != null && Objects.equals(x.getSubcontractor().getId(), subId))
            .orElseThrow(() -> new ResourceNotFoundException("Subcontractor entry not found"));
        OptimisticLocks.check(e, version);
        entries.delete(e);
    }

    @Transactional(readOnly = true)
    public List<SubcontractorView> exportSubcontractors(Long freelanceId) {
        return subcontractors.findByFreelanceIdOrderByProjectIdAscIdAsc(freelanceId).stream()
            .map(s -> new SubcontractorView(s.getId(), s.getProject().getId(), s.getContactId(), s.getNetworkMemberId(),
                s.getPartnerName(), s.getDailyCostHt(), s.getFixedCostHt(), s.getRole(), s.getNotes(),
                BigDecimal.ZERO, BigDecimal.ZERO, List.of(), s.getVersion()))
            .toList();
    }

    @Transactional(readOnly = true)
    public List<EntryView> exportEntries(Long freelanceId) {
        return entries.findByFreelanceIdOrderByEntryMonthDescIdDesc(freelanceId).stream()
            .map(this::toEntryView).toList();
    }

    private BigDecimal computeGrossRevenueHt(Long freelanceId, Project project) {
        List<Invoice> invs = invoices.findByProjectId(project.getId()).stream()
            .filter(i -> Objects.equals(i.getFreelanceId(), freelanceId) && i.getStatus() != InvoiceStatus.DRAFT)
            .toList();
        if (!invs.isEmpty()) {
            return invs.stream().map(i -> {
                InvoiceTotals totals = Objects.requireNonNullElse(InvoiceTotals.inEuros(i), InvoiceTotals.of(i.getLines()));
                BigDecimal ht = totals.excludingVat();
                return i.isCreditNote() ? ht.negate() : ht;
            }).reduce(BigDecimal.ZERO, BigDecimal::add).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
        }
        if (project.getPricingKind() == OfferPricingKind.FORFAIT && project.getFixedBudget() != null) {
            return BigDecimal.valueOf(project.getFixedBudget()).setScale(2, RoundingMode.HALF_UP);
        }
        if (project.getDailyRate() != null && project.getDailyRate() > 0) {
            int days = project.getDurationInMonths() != null ? project.getDurationInMonths() * 20 : 20;
            return BigDecimal.valueOf(project.getDailyRate()).multiply(BigDecimal.valueOf(days)).setScale(2, RoundingMode.HALF_UP);
        }
        return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
    }

    private Project requireProject(Long freelanceId, Long projectId) {
        return projects.findById(projectId)
            .filter(p -> p.getFreelance() != null && Objects.equals(p.getFreelance().getId(), freelanceId))
            .orElseThrow(() -> new ResourceNotFoundException("Project not found"));
    }

    private ProjectSubcontractor requireSub(Long freelanceId, Long projectId, Long subId) {
        return subcontractors.findById(subId)
            .filter(s -> Objects.equals(s.getFreelanceId(), freelanceId) &&
                s.getProject() != null && Objects.equals(s.getProject().getId(), projectId))
            .orElseThrow(() -> new ResourceNotFoundException("Subcontractor not found"));
    }

    private void applySubWrite(Long freelanceId, ProjectSubcontractor s, SubcontractorWrite req) {
        if (req.contactId() != null && contacts != null) {
            contacts.findById(req.contactId())
                .filter(c -> c.getFreelance() != null && Objects.equals(c.getFreelance().getId(), freelanceId))
                .orElseThrow(() -> new ResourceNotFoundException("Contact not found"));
        }
        if (req.networkMemberId() != null && networkMembers != null) {
            networkMembers.findById(req.networkMemberId())
                .filter(m -> m.isActive() && m.getBannedAt() == null)
                .orElseThrow(() -> new ResourceNotFoundException("Network member not found"));
        }
        s.setContactId(req.contactId());
        s.setNetworkMemberId(req.networkMemberId());
        s.setPartnerName(req.partnerName().strip());
        s.setDailyCostHt(req.dailyCostHt() != null ? req.dailyCostHt().setScale(2, RoundingMode.HALF_UP) : null);
        s.setFixedCostHt(req.fixedCostHt() != null ? req.fixedCostHt().setScale(2, RoundingMode.HALF_UP) : null);
        s.setRole(blankToNull(req.role()));
        s.setNotes(blankToNull(req.notes()));
    }

    private EntryView toEntryView(SubcontractorEntry e) {
        return new EntryView(e.getId(), e.getSubcontractor().getId(), e.getEntryMonth(), e.getDays(),
            e.getCostHt(), e.getSupplierInvoiceRef(), e.getPaidOn(), e.getExpenseId());
    }

    private static String blankToNull(String raw) {
        return raw == null || raw.isBlank() ? null : raw.strip();
    }
}
