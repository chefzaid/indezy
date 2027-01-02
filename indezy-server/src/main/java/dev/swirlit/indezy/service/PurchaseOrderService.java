package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.DashboardStatsDto;
import dev.swirlit.indezy.dto.PurchaseOrderDtos;
import dev.swirlit.indezy.exception.FieldRejectedException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.ActivityDay;
import dev.swirlit.indezy.model.Invoice;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.PurchaseOrder;
import dev.swirlit.indezy.model.enums.ActivityReportStatus;
import dev.swirlit.indezy.model.enums.InvoiceStatus;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.repository.ActivityReportRepository;
import dev.swirlit.indezy.repository.InvoiceRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.PurchaseOrderRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * A mission's purchase orders and their amendments (see docs/features.md#purchase-orders), with what its activity
 * reports used of each: the days worked over the order's period, their amount at the mission's daily rate (or invoiced
 * amount on forfait missions), and an alert from 80 % of the closest ceiling or when expiring soon.
 */
@Service
@RequiredArgsConstructor
public class PurchaseOrderService {

    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");
    private static final BigDecimal NEAR = new BigDecimal("0.8");
    private static final int EXPIRING_DAYS = 30;

    private final PurchaseOrderRepository orders;
    private final ProjectRepository projects;
    private final ActivityReportRepository reports;
    private final Clock clock;
    private InvoiceRepository invoices;

    @Autowired(required = false)
    void setInvoices(InvoiceRepository invoiceRepository) {
        this.invoices = invoiceRepository;
    }

    @Transactional(readOnly = true)
    public List<PurchaseOrderDtos.Order> list(Long freelanceId, Long projectId) {
        Project project = project(freelanceId, projectId);
        return views(project, orders.findByProjectIdOrderByIdAsc(projectId));
    }

    /** Every mission's orders with their amendments and usage, grouped by project ID in batched queries. */
    @Transactional(readOnly = true)
    public Map<Long, List<PurchaseOrderDtos.Order>> listByProject(Long freelanceId) {
        Map<Long, List<PurchaseOrderDtos.Order>> result = new java.util.LinkedHashMap<>();
        viewsByProject(freelanceId).forEach((project, list) -> result.put(project.getId(), list));
        return result;
    }

    private Map<Project, List<PurchaseOrderDtos.Order>> viewsByProject(Long freelanceId) {
        List<PurchaseOrder> allOrders = orders.findByProjectFreelanceIdOrderByIdAsc(freelanceId);
        if (allOrders.isEmpty()) {
            return Map.of();
        }
        Map<Project, List<PurchaseOrder>> byProject = allOrders.stream()
            .collect(Collectors.groupingBy(PurchaseOrder::getProject));
        Map<Long, List<ActivityDay>> daysByProject = reports.findByProjectFreelanceIdOrderByReportYearDescReportMonthDesc(freelanceId)
            .stream()
            .filter(report -> report.getStatus() != ActivityReportStatus.REJECTED && report.getProject() != null)
            .collect(Collectors.groupingBy(
                report -> report.getProject().getId(),
                Collectors.flatMapping(report -> report.getDays().stream(), Collectors.toList())));
        boolean anyNeedsInvoices = byProject.keySet().stream()
            .anyMatch(p -> p.getDailyRate() == null || p.getDailyRate() <= 0) && invoices != null;
        Map<Long, List<Invoice>> invoicesByProject = anyNeedsInvoices ?
            invoices.findByFreelanceIdOrderByCreatedAtDesc(freelanceId).stream()
                .filter(i -> i.getProjectId() != null)
                .collect(Collectors.groupingBy(Invoice::getProjectId)) : Map.of();
        Map<Project, List<PurchaseOrderDtos.Order>> result = new java.util.LinkedHashMap<>();
        for (var entry : byProject.entrySet()) {
            Project project = entry.getKey();
            result.put(project, viewsWithPreloaded(project, entry.getValue(),
                daysByProject.getOrDefault(project.getId(), List.of()),
                invoicesByProject.getOrDefault(project.getId(), List.of())));
        }
        return result;
    }

    /** Every mission's orders with their amendments and usage, for the account data export. */
    @Transactional(readOnly = true)
    public List<PurchaseOrderDtos.Order> export(Long freelanceId) {
        return listByProject(freelanceId).values().stream()
            .flatMap(List::stream)
            .sorted(Comparator.comparing(PurchaseOrderDtos.Order::id)).toList();
    }

    /** Writes an order, or an amendment to one of the mission's orders, and answers with the order as it now stands. */
    @Transactional
    public PurchaseOrderDtos.Order create(Long freelanceId, Long projectId, PurchaseOrderDtos.Write write) {
        Project project = project(freelanceId, projectId);
        PurchaseOrder order = new PurchaseOrder();
        order.setProject(project);
        if (write.amendsId() != null) {
            PurchaseOrder amended = orders.findById(write.amendsId())
                .filter(found -> found.getProject().getId().equals(projectId) && !found.isAmendment())
                .orElseThrow(() -> new ResourceNotFoundException("Purchase order not found"));
            order.setAmendsId(amended.getId());
        }
        apply(order, write);
        orders.save(order);
        return orderOf(project, order);
    }

    /** Changes an order or an amendment (an amendment stays with its order), answering with the order as it now stands. */
    @Transactional
    public PurchaseOrderDtos.Order update(Long freelanceId, Long id, PurchaseOrderDtos.Write write) {
        PurchaseOrder order = order(freelanceId, id);
        OptimisticLocks.check(PurchaseOrder.class, id, write.version(), order.getVersion());
        apply(order, write);
        return orderOf(order.getProject(), orders.saveAndFlush(order));
    }

    /** Deletes an amendment, or an order with its amendments. */
    @Transactional
    public void delete(Long freelanceId, Long id) {
        delete(freelanceId, id, null);
    }

    /** Deletes an amendment or order with optional optimistic-lock version check. */
    @Transactional
    public void delete(Long freelanceId, Long id, Long version) {
        PurchaseOrder order = order(freelanceId, id);
        OptimisticLocks.check(order, version);
        if (!order.isAmendment()) {
            orders.deleteAll(orders.findByAmendsId(order.getId()));
        }
        orders.delete(order);
    }

    /** The workspace's orders running today with 80%+ used, any exceeded order (even past periodEnd), or expiring soon on active WON missions. */
    @Transactional(readOnly = true)
    public List<DashboardStatsDto.PurchaseOrderAlert> alerts(Long freelanceId) {
        LocalDate today = LocalDate.now(clock.withZone(PARIS));
        LocalDate expiringHorizon = today.plusDays(EXPIRING_DAYS);
        return viewsByProject(freelanceId).entrySet().stream()
            .flatMap(entry -> {
                Project project = entry.getKey();
                boolean activeWon = project.getStatus() == ProjectStatus.WON && project.getEndedOn() == null && project.getArchivedAt() == null;
                return entry.getValue().stream()
                    .filter(order -> shouldAlert(order, today, expiringHorizon, activeWon))
                    .map(order -> {
                        LocalDate end = order.usage().periodEnd();
                        Long daysUntilEnd = end == null ? null : ChronoUnit.DAYS.between(today, end);
                        int percent = order.usage().share() == null ? 0 :
                            order.usage().share().multiply(BigDecimal.valueOf(100)).setScale(0, RoundingMode.DOWN).intValue();
                        return new DashboardStatsDto.PurchaseOrderAlert(order.id(), project.getId(), project.getRole(),
                            order.number(), percent, order.usage().daysLeft(), order.usage().level() == PurchaseOrderDtos.Level.EXCEEDED,
                            end, daysUntilEnd);
                    });
            })
            .sorted(Comparator.comparing(DashboardStatsDto.PurchaseOrderAlert::isExceeded).reversed()
                .thenComparing(Comparator.comparing(DashboardStatsDto.PurchaseOrderAlert::getPercentUsed).reversed())
                .thenComparingLong(alert -> alert.getDaysUntilEnd() == null ? Long.MAX_VALUE : alert.getDaysUntilEnd()))
            .toList();
    }

    private static boolean shouldAlert(PurchaseOrderDtos.Order order, LocalDate today, LocalDate expiringHorizon, boolean activeWon) {
        if (order.periodStart().isAfter(today)) {
            return false;
        }
        PurchaseOrderDtos.Level level = order.usage().level();
        LocalDate end = order.usage().periodEnd();
        if (level == PurchaseOrderDtos.Level.EXCEEDED) {
            return true;
        }
        boolean running = end == null || !end.isBefore(today);
        if (level != PurchaseOrderDtos.Level.OK && running) {
            return true;
        }
        return activeWon && end != null && !end.isBefore(today) && !end.isAfter(expiringHorizon);
    }

    private void apply(PurchaseOrder order, PurchaseOrderDtos.Write write) {
        LocalDate start;
        if (order.isAmendment()) {
            if (write.dayCeiling() == null && write.amountCeiling() == null && write.periodEnd() == null) {
                throw new FieldRejectedException("dayCeiling", "An amendment adds days, euros or a later end");
            }
            start = orders.findById(order.getAmendsId()).map(PurchaseOrder::getPeriodStart).orElse(null);
            order.setPeriodStart(null);
        } else {
            if (write.periodStart() == null) {
                throw new FieldRejectedException("periodStart", "An order starts on a date");
            }
            if (write.dayCeiling() == null && write.amountCeiling() == null) {
                throw new FieldRejectedException("dayCeiling", "An order has a ceiling in days or in euros");
            }
            start = write.periodStart();
            order.setPeriodStart(start);
        }
        if (write.periodEnd() != null && start != null && write.periodEnd().isBefore(start)) {
            throw new FieldRejectedException("periodEnd", "The end comes before the start");
        }
        order.setNumber(write.number().strip());
        order.setPeriodEnd(write.periodEnd());
        order.setDayCeiling(cents(write.dayCeiling()));
        order.setAmountCeiling(cents(write.amountCeiling()));
        order.setNotes(write.notes() == null || write.notes().isBlank() ? null : write.notes().strip());
    }

    /** The order an order or an amendment belongs to, as it now stands. */
    private PurchaseOrderDtos.Order orderOf(Project project, PurchaseOrder written) {
        Long orderId = written.isAmendment() ? written.getAmendsId() : written.getId();
        return views(project, orders.findByProjectIdOrderByIdAsc(project.getId())).stream()
            .filter(order -> order.id().equals(orderId)).findFirst()
            .orElseThrow(() -> new ResourceNotFoundException("Purchase order not found"));
    }

    private List<PurchaseOrderDtos.Order> views(Project project, List<PurchaseOrder> all) {
        List<ActivityDay> days = all.isEmpty() ? List.of() : reports.findByProjectIdOrderByReportYearDescReportMonthDesc(project.getId())
            .stream()
            .filter(report -> report.getStatus() != ActivityReportStatus.REJECTED)
            .flatMap(report -> report.getDays().stream()).toList();
        boolean needsInvoices = !all.isEmpty() && (project.getDailyRate() == null || project.getDailyRate() <= 0) && invoices != null;
        List<Invoice> projectInvoices = needsInvoices ? invoices.findByProjectId(project.getId()) : List.of();
        return viewsWithPreloaded(project, all, days, projectInvoices);
    }

    private static List<PurchaseOrderDtos.Order> viewsWithPreloaded(Project project, List<PurchaseOrder> all,
                                                                    List<ActivityDay> days, List<Invoice> projectInvoices) {
        Map<Long, List<PurchaseOrder>> amendments = all.stream().filter(PurchaseOrder::isAmendment)
            .collect(Collectors.groupingBy(PurchaseOrder::getAmendsId));
        return all.stream().filter(order -> !order.isAmendment())
            .map(order -> view(project, order, amendments.getOrDefault(order.getId(), List.of()), days, projectInvoices)).toList();
    }

    private static PurchaseOrderDtos.Order view(Project project, PurchaseOrder order, List<PurchaseOrder> amendments,
                                                List<ActivityDay> days, List<Invoice> projectInvoices) {
        List<PurchaseOrder> parts = Stream.concat(Stream.of(order), amendments.stream()).toList();
        BigDecimal dayCeiling = sum(parts.stream().map(PurchaseOrder::getDayCeiling));
        BigDecimal amountCeiling = sum(parts.stream().map(PurchaseOrder::getAmountCeiling));
        LocalDate end = parts.stream().map(PurchaseOrder::getPeriodEnd).filter(Objects::nonNull).max(Comparator.naturalOrder()).orElse(null);
        BigDecimal worked = BigDecimal.valueOf(days.stream()
            .filter(day -> !day.getDate().isBefore(order.getPeriodStart()) && (end == null || !day.getDate().isAfter(end)))
            .mapToDouble(ActivityDay::getWorkedDuration).sum()).setScale(2, RoundingMode.HALF_UP);
        BigDecimal rate = project.getDailyRate() == null || project.getDailyRate() <= 0 ?
            null : BigDecimal.valueOf(project.getDailyRate());
        boolean forfait = project.getPricingKind() == dev.swirlit.indezy.model.enums.OfferPricingKind.FORFAIT;
        BigDecimal amount = rate != null ? worked.multiply(rate).setScale(2, RoundingMode.HALF_UP) :
            (forfait && amountCeiling != null ? invoicedAmount(projectInvoices, order.getPeriodStart(), end) : null);

        BigDecimal share = null;
        BigDecimal daysLeft = null;
        if (dayCeiling != null && dayCeiling.signum() > 0) {
            share = worked.divide(dayCeiling, 4, RoundingMode.HALF_UP);
            daysLeft = dayCeiling.subtract(worked);
        }
        if (amountCeiling != null && amountCeiling.signum() > 0 && amount != null) {
            BigDecimal byAmount = amount.divide(amountCeiling, 4, RoundingMode.HALF_UP);
            share = share == null ? byAmount : share.max(byAmount);
            if (rate != null && rate.signum() > 0) {
                BigDecimal left = amountCeiling.subtract(amount).divide(rate, 2, RoundingMode.FLOOR);
                daysLeft = daysLeft == null ? left : daysLeft.min(left);
            }
        }
        PurchaseOrderDtos.Level level = PurchaseOrderDtos.Level.OK;
        if (share != null && share.compareTo(BigDecimal.ONE) > 0) {
            level = PurchaseOrderDtos.Level.EXCEEDED;
        } else if (share != null && share.compareTo(NEAR) >= 0) {
            level = PurchaseOrderDtos.Level.NEAR;
        }
        List<PurchaseOrderDtos.Amendment> amendmentViews = amendments.stream().map(amendment -> new PurchaseOrderDtos.Amendment(
            amendment.getId(), amendment.getNumber(), amendment.getPeriodEnd(), amendment.getDayCeiling(), amendment.getAmountCeiling(),
            amendment.getNotes(), amendment.getVersion())).toList();
        return new PurchaseOrderDtos.Order(order.getId(), project.getId(), order.getNumber(), order.getPeriodStart(), order.getPeriodEnd(),
            order.getDayCeiling(), order.getAmountCeiling(), order.getNotes(), amendmentViews,
            new PurchaseOrderDtos.Usage(dayCeiling, amountCeiling, end, worked, amount, share, daysLeft, level), order.getVersion());
    }

    /** Net excluding-VAT amount invoiced on a forfait mission during the purchase order's period. */
    private static BigDecimal invoicedAmount(List<Invoice> projectInvoices, LocalDate start, LocalDate end) {
        if (projectInvoices == null || projectInvoices.isEmpty()) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        BigDecimal sum = BigDecimal.ZERO;
        for (Invoice invoice : projectInvoices) {
            // Keep CREDITED originals so issued credit notes net against them instead of double-subtracting.
            if (invoice.getStatus() == InvoiceStatus.DRAFT) {
                continue;
            }
            LocalDate ref = invoice.getPeriodStart() != null ? invoice.getPeriodStart() : invoice.getIssueDate();
            if (ref == null || ref.isBefore(start) || (end != null && ref.isAfter(end))) {
                continue;
            }
            InvoiceTotals inEur = InvoiceTotals.inEuros(invoice);
            BigDecimal ht = (inEur != null ? inEur : InvoiceTotals.of(invoice.getLines())).excludingVat();
            sum = invoice.isCreditNote() ? sum.subtract(ht) : sum.add(ht);
        }
        return sum.max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
    }

    /** As stored: to the hundredth. */
    private static BigDecimal cents(BigDecimal value) {
        return value == null ? null : value.setScale(2, RoundingMode.HALF_UP);
    }

    /** The sum of the values given, or empty when none is. */
    private static BigDecimal sum(Stream<BigDecimal> values) {
        return values.filter(Objects::nonNull).reduce(BigDecimal::add).orElse(null);
    }

    private Project project(Long freelanceId, Long projectId) {
        return projects.findById(projectId)
            .filter(project -> project.getFreelance() != null && freelanceId.equals(project.getFreelance().getId()))
            .orElseThrow(() -> new ResourceNotFoundException("Project not found"));
    }

    private PurchaseOrder order(Long freelanceId, Long id) {
        return orders.findByIdAndProjectFreelanceId(id, freelanceId)
            .orElseThrow(() -> new ResourceNotFoundException("Purchase order not found"));
    }
}
