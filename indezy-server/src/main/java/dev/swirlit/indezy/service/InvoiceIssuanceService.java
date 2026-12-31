package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.BillingIdentityDto;
import dev.swirlit.indezy.dto.InvoiceDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Invoice;
import dev.swirlit.indezy.model.InvoiceCounter;
import dev.swirlit.indezy.model.PurchaseOrder;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.InvoiceCurrency;
import dev.swirlit.indezy.model.enums.InvoiceStatus;
import dev.swirlit.indezy.model.enums.VatTreatment;
import dev.swirlit.indezy.model.enums.WebhookEvent;
import dev.swirlit.indezy.push.PushEvent;
import lombok.extern.slf4j.Slf4j;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Handles invoice issuance (numbering, fiscal/VAT validation, credit-note settlement, PO BT-13 resolution),
 * full/partial payment recording, and overdue reminder logging extracted from {@link InvoiceService}.
 */
@Slf4j
final class InvoiceIssuanceService {

    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");

    private final InvoiceService service;

    InvoiceIssuanceService(InvoiceService service) {
        this.service = service;
    }

    InvoiceDtos.Invoice issue(Long freelanceId, Long id, InvoiceDtos.Issue request) {
        Invoice invoice = service.draft(freelanceId, id);
        if (request != null) {
            OptimisticLocks.check(Invoice.class, id, request.version(), invoice.getVersion());
        }
        BillingIdentityDto seller = BillingIdentityService.toDto(service.freelancesRepo().findById(freelanceId)
            .orElseThrow(() -> new ResourceNotFoundException("Workspace not found")));
        if (!Boolean.TRUE.equals(seller.complete())) {
            throw new InvalidStateException("Complete the billing identity before issuing an invoice");
        }
        Client client = service.clientsRepo().findById(invoice.getClientId())
            .orElseThrow(() -> new InvalidStateException("The invoice's client no longer exists"));
        if (client.getAddress() == null || client.getAddress().isBlank()) {
            throw new InvalidStateException("The client needs an address to be invoiced");
        }
        LocalDate today = LocalDate.now(service.clock().withZone(PARIS));
        LocalDate issued = request == null || request.issueDate() == null ? today : request.issueDate();
        validateIssuanceRules(invoice, seller, client, issued, today);
        // Acquire the year counter lock before checking latest issue date so concurrent issues serialize chronologically.
        InvoiceCounter counter = lockCounter(freelanceId, issued.getYear());
        service.invoicesRepo().findLatestIssueDate(freelanceId).filter(issued::isBefore).ifPresent(latest -> {
            throw new InvalidStateException("An invoice cannot be dated before the last one issued, on " + latest);
        });
        Invoice credited = invoice.isCreditNote() ? creditable(freelanceId, invoice) : null;
        counter.setLastNumber(counter.getLastNumber() + 1);
        invoice.setNumber(String.format("%s%d-%04d", seller.invoicePrefix(), issued.getYear(), counter.getLastNumber()));
        invoice.setIssueDate(issued);
        invoice.setDueDate(invoice.isCreditNote() ? null : issued.plusDays(seller.paymentTermDays()));
        invoice.setSeller(InvoiceService.seller(seller));
        invoice.setBuyer(InvoiceService.buyer(client));
        if (invoice.getPurchaseOrderNumber() == null) {
            invoice.setPurchaseOrderNumber(activePurchaseOrderNumber(invoice, issued));
        }
        invoice.setStatus(InvoiceStatus.ISSUED);
        settleCreditedInvoice(credited, issued);
        log.info("Workspace {} issued invoice {}", freelanceId, invoice.getId());
        service.webhooksPublisher().publish(freelanceId,
            invoice.isCreditNote() ? WebhookEvent.CREDIT_NOTE_ISSUED : WebhookEvent.INVOICE_ISSUED,
            WebhookPayloads.invoice(invoice));
        if (invoice.isCreditNote()) {
            service.webhooksPublisher().publish(freelanceId, WebhookEvent.INVOICE_ISSUED, WebhookPayloads.invoice(invoice));
        }
        return service.toDto(service.invoicesRepo().saveAndFlush(invoice));
    }

    private void validateIssuanceRules(Invoice invoice, BillingIdentityDto seller, Client client,
                                       LocalDate issued, LocalDate today) {
        if (issued.isAfter(today)) {
            throw new IllegalArgumentException("An invoice cannot be issued at a later date");
        }
        if (Boolean.TRUE.equals(seller.vatExempt()) &&
                invoice.getLines().stream().anyMatch(line -> line.getVatRate().signum() > 0)) {
            throw new InvalidStateException("A VAT-exempt seller cannot issue an invoice with VAT");
        }
        if (invoice.getVatTreatment() == VatTreatment.EU_REVERSE_CHARGE) {
            if (client.getVatNumber() == null || client.getVatNumber().isBlank()) {
                throw new InvalidStateException("An intra-EU reverse-charge invoice requires the buyer's EU VAT number");
            }
            if (invoice.getLines().stream().anyMatch(line -> line.getVatRate().signum() > 0)) {
                throw new InvalidStateException("An intra-EU reverse-charge invoice must have 0% VAT on all lines");
            }
        }
        if (invoice.getVatTreatment() == VatTreatment.NON_EU_EXPORT &&
                invoice.getLines().stream().anyMatch(line -> line.getVatRate().signum() > 0)) {
            throw new InvalidStateException("A non-EU export invoice must have 0% VAT on all lines");
        }
        if (!invoice.isCreditNote() && InvoiceTotals.of(invoice.getLines()).total().signum() < 0) {
            throw new InvalidStateException("An invoice cannot total less than zero: issue a credit note instead");
        }
        if (invoice.getCurrency() != InvoiceCurrency.EUR && invoice.getExchangeRate() == null) {
            throw new InvalidStateException("An invoice in " + invoice.getCurrency() + " needs its rate to the euro at the issue date");
        }
    }

    private void settleCreditedInvoice(Invoice credited, LocalDate issued) {
        if (credited == null) {
            return;
        }
        BigDecimal originalTotal = InvoiceTotals.of(credited.getLines()).total();
        BigDecimal totalCredited = service.creditedTotal(credited);
        if (totalCredited.compareTo(originalTotal) >= 0) {
            credited.setStatus(InvoiceStatus.CREDITED);
            service.expensesRepo().release(credited.getId());
            if (service.projectMilestonesRepo() != null) {
                service.projectMilestonesRepo().releaseInvoice(credited.getId());
            }
        } else if (credited.getStatus() == InvoiceStatus.ISSUED && credited.getPaidAmount() != null &&
                credited.getPaidAmount().compareTo(originalTotal.subtract(totalCredited).max(BigDecimal.ZERO)) >= 0) {
            credited.setStatus(InvoiceStatus.PAID);
            if (credited.getPaidOn() == null) {
                credited.setPaidOn(issued);
            }
        }
    }

    InvoiceDtos.Invoice pay(Long freelanceId, Long id, InvoiceDtos.Payment payment) {
        Invoice invoice = service.invoice(freelanceId, id);
        if (payment != null) {
            OptimisticLocks.check(invoice, payment.version());
        }
        if (invoice.getStatus() == InvoiceStatus.DRAFT) {
            throw new InvalidStateException("A draft cannot be paid: issue it first");
        }
        if (invoice.isCreditNote() || invoice.getStatus() == InvoiceStatus.CREDITED) {
            throw new InvalidStateException("A credit note, or an invoice it cancelled, is not paid");
        }
        LocalDate paidOn = payment == null ? null : payment.paidOn();
        if (paidOn == null) {
            invoice.setPaidOn(null);
            invoice.setPaidAmount(null);
            invoice.setStatus(InvoiceStatus.ISSUED);
            return service.toDto(service.invoicesRepo().saveAndFlush(invoice));
        }
        if (invoice.getIssueDate() != null && paidOn.isBefore(invoice.getIssueDate())) {
            throw new IllegalArgumentException("The payment date cannot be before the invoice issue date");
        }
        if (paidOn.isAfter(LocalDate.now(service.clock().withZone(PARIS)))) {
            throw new IllegalArgumentException("The payment date cannot be in the future");
        }
        BigDecimal netTotal = InvoiceTotals.of(invoice.getLines()).total()
            .subtract(service.creditedTotal(invoice)).max(BigDecimal.ZERO);
        BigDecimal amount = payment.amount();
        if (amount == null) {
            boolean newlyPaid = invoice.getStatus() != InvoiceStatus.PAID;
            invoice.setPaidAmount(netTotal);
            invoice.setPaidOn(paidOn);
            invoice.setStatus(InvoiceStatus.PAID);
            if (newlyPaid) {
                service.webhooksPublisher().publish(freelanceId, WebhookEvent.INVOICE_PAID, WebhookPayloads.invoice(invoice));
                pushInvoice(freelanceId, invoice, true);
            }
            return service.toDto(service.invoicesRepo().saveAndFlush(invoice));
        }
        if (amount.signum() <= 0) {
            throw new IllegalArgumentException("Payment amount must be positive");
        }
        BigDecimal alreadyPaid = Objects.requireNonNullElse(invoice.getPaidAmount(), BigDecimal.ZERO);
        BigDecimal nextPaid = alreadyPaid.add(amount.setScale(2, RoundingMode.HALF_UP));
        if (nextPaid.compareTo(netTotal) > 0) {
            throw new IllegalArgumentException("Payment exceeds the remaining amount due: " +
                netTotal.subtract(alreadyPaid).max(BigDecimal.ZERO));
        }
        boolean newlyPaid = invoice.getStatus() != InvoiceStatus.PAID;
        invoice.setPaidAmount(nextPaid);
        invoice.setPaidOn(paidOn);
        if (nextPaid.compareTo(netTotal) >= 0) {
            invoice.setStatus(InvoiceStatus.PAID);
            if (newlyPaid) {
                service.webhooksPublisher().publish(freelanceId, WebhookEvent.INVOICE_PAID, WebhookPayloads.invoice(invoice));
                pushInvoice(freelanceId, invoice, true);
            }
        } else {
            invoice.setStatus(InvoiceStatus.ISSUED);
        }
        return service.toDto(service.invoicesRepo().saveAndFlush(invoice));
    }

    InvoiceDtos.Invoice reminded(Long freelanceId, Long id) {
        return reminded(freelanceId, id, null);
    }

    InvoiceDtos.Invoice reminded(Long freelanceId, Long id, Long version) {
        Invoice invoice = service.invoice(freelanceId, id);
        OptimisticLocks.check(Invoice.class, invoice.getId(), version, invoice.getVersion());
        LocalDate today = LocalDate.now(service.clock().withZone(PARIS));
        if (invoice.isCreditNote() || invoice.getStatus() != InvoiceStatus.ISSUED ||
                invoice.getDueDate() == null || !invoice.getDueDate().isBefore(today)) {
            throw new InvalidStateException("Only an overdue invoice is reminded of");
        }
        invoice.setRemindedOn(today);
        service.webhooksPublisher().publish(freelanceId, WebhookEvent.INVOICE_OVERDUE, WebhookPayloads.invoice(invoice));
        pushInvoice(freelanceId, invoice, false);
        return service.toDto(service.invoicesRepo().saveAndFlush(invoice));
    }

    String activePurchaseOrderNumber(Invoice invoice, LocalDate onDate) {
        var purchaseOrders = service.purchaseOrdersRepo();
        if (purchaseOrders == null || invoice.getProjectId() == null) {
            return null;
        }
        List<PurchaseOrder> orders = purchaseOrders.findByProjectIdOrderByIdAsc(invoice.getProjectId());
        if (orders.isEmpty()) {
            return null;
        }
        LocalDate ref = invoice.getPeriodStart() != null ? invoice.getPeriodStart() : onDate;
        List<PurchaseOrder> roots = orders.stream().filter(order -> !order.isAmendment()).toList();
        for (int i = roots.size() - 1; i >= 0; i--) {
            PurchaseOrder po = roots.get(i);
            boolean afterStart = po.getPeriodStart() == null || !ref.isBefore(po.getPeriodStart());
            LocalDate effectiveEnd = orders.stream()
                .filter(amend -> po.getId().equals(amend.getAmendsId()) && amend.getPeriodEnd() != null)
                .map(PurchaseOrder::getPeriodEnd)
                .max(LocalDate::compareTo)
                .orElse(po.getPeriodEnd());
            boolean beforeEnd = effectiveEnd == null || !ref.isAfter(effectiveEnd);
            if (afterStart && beforeEnd) {
                return po.getNumber();
            }
        }
        return roots.isEmpty() ? orders.get(orders.size() - 1).getNumber() : roots.get(roots.size() - 1).getNumber();
    }

    private Invoice creditable(Long freelanceId, Invoice note) {
        Invoice credited = service.invoicesRepo().lockByIdAndFreelanceId(note.getCreditedInvoiceId(), freelanceId)
            .or(() -> service.invoicesRepo().findByIdAndFreelanceId(note.getCreditedInvoiceId(), freelanceId))
            .orElseThrow(() -> new ResourceNotFoundException("Invoice not found"));
        if (credited.getStatus() == InvoiceStatus.CREDITED) {
            throw new InvalidStateException("The invoice is already cancelled by its credit notes");
        }
        BigDecimal noteTotal = InvoiceTotals.of(note.getLines()).total();
        if (noteTotal.signum() <= 0) {
            throw new InvalidStateException("A credit note must credit a positive amount");
        }
        BigDecimal left = InvoiceTotals.of(credited.getLines()).total().subtract(service.creditedTotal(credited));
        if (noteTotal.compareTo(left) > 0) {
            throw new InvalidStateException("A credit note cannot credit more than what is left of its invoice: " + left);
        }
        return credited;
    }

    private InvoiceCounter lockCounter(Long freelanceId, int year) {
        return service.countersRepo().findByFreelanceIdAndYear(freelanceId, year).orElseGet(() -> {
            InvoiceCounter created = new InvoiceCounter();
            created.setFreelanceId(freelanceId);
            created.setYear(year);
            return service.countersRepo().saveAndFlush(created);
        });
    }

    private void pushInvoice(Long freelanceId, Invoice invoice, boolean paid) {
        var push = service.pushService();
        var userRepo = service.userRepo();
        if (push == null || userRepo == null) {
            return;
        }
        service.freelancesRepo().findById(freelanceId)
            .map(Freelance::getEmail)
            .flatMap(userRepo::findByEmail)
            .ifPresent(user -> {
                String number = Objects.toString(invoice.getNumber(), "#" + invoice.getId());
                Map<DocumentLanguage, String[]> texts = paid ?
                    Map.of(
                        DocumentLanguage.FR, new String[]{"Facture payée", "La facture " + number + " est réglée."},
                        DocumentLanguage.EN, new String[]{"Invoice paid", "Invoice " + number + " has been paid."}) :
                    Map.of(
                        DocumentLanguage.FR, new String[]{"Facture en retard", "Relance enregistrée pour la facture " + number + "."},
                        DocumentLanguage.EN, new String[]{"Overdue invoice", "Reminder logged for invoice " + number + "."});
                push.notify(PushEvent.INVOICES, List.of(user.getId()), texts, "/invoices");
            });
    }
}
