package dev.swirlit.indezy.service;

import dev.swirlit.indezy.constants.ErrorMessages;
import dev.swirlit.indezy.dto.ExpenseDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.media.ImageDimensions;
import dev.swirlit.indezy.media.MalwareScanner;
import dev.swirlit.indezy.model.BillingIdentity;
import dev.swirlit.indezy.model.Expense;
import dev.swirlit.indezy.model.ExpenseReceipt;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.ExpenseCategory;
import dev.swirlit.indezy.model.enums.ExpenseTreatment;
import dev.swirlit.indezy.model.enums.LegalForm;
import dev.swirlit.indezy.model.enums.VehicleType;
import dev.swirlit.indezy.repository.ExpenseReceiptRepository;
import dev.swirlit.indezy.repository.ExpenseRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.tax.KilometreScale;
import dev.swirlit.indezy.util.AttachmentTypes;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Month;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * A workspace's business expenses, and what they change in its net income by its status: nothing in a micro-entreprise
 * (the flat allowance counts them), a lower taxable profit in an EI au réel or a company, a reimbursement before charges
 * in portage.
 */
@Service
@RequiredArgsConstructor
public class ExpenseService {

    /** The share of the gross a freelancer keeps when the profile sets none, as the opportunities list assumes. */
    static final double DEFAULT_REVERSION_RATE = 55;
    private static final int MONTHS = 12;
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    /** The French VAT rates, in percent: normal, intermediate, reduced, special and none. */
    public static final List<BigDecimal> VAT_RATES = Stream.of("20", "10", "5.5", "2.1", "0").map(BigDecimal::new).toList();

    /** The receipts a workspace may hold before saving their expenses. */
    static final int MAX_UNATTACHED_RECEIPTS = 20;
    /** How long a receipt no expense took is kept. */
    static final Duration KEPT_UNATTACHED = Duration.ofDays(1);
    private static final Set<String> RECEIPT_TYPES = Set.of("application/pdf", "image/png", "image/jpeg", "image/webp");

    private final ExpenseRepository expenses;
    private MalwareScanner scanner;
    private Transactions transactions;
    private UserStorageQuotaService storageQuota;
    private dev.swirlit.indezy.repository.SubcontractorEntryRepository subcontractorEntries;

    @Autowired(required = false)
    void setSubcontractorEntries(dev.swirlit.indezy.repository.SubcontractorEntryRepository entries) {
        this.subcontractorEntries = entries;
    }

    @Autowired(required = false)
    void setStorageQuota(UserStorageQuotaService quota) {
        this.storageQuota = quota;
    }

    @Autowired(required = false)
    void setReceiptUploadSupport(MalwareScanner malwareScanner, Transactions tx) {
        this.scanner = malwareScanner;
        this.transactions = tx;
    }
    private final ExpenseReceiptRepository receipts;
    private final FreelanceRepository freelances;
    private final ProjectRepository projects;
    private final Clock clock;
    private final UserRepository users;

    /** The workspace's expenses of a year, the latest first, or all of them. */
    @Transactional(readOnly = true)
    public List<ExpenseDtos.Expense> list(Long freelanceId, Integer year) {
        List<Expense> found = year == null ? expenses.findByFreelanceIdOrderBySpentOnDescIdDesc(freelanceId) :
            expenses.findByFreelanceIdAndSpentOnBetweenOrderBySpentOnDescIdDesc(freelanceId, LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31));
        Map<Long, ExpenseDtos.Receipt> byExpense = found.isEmpty() ? Map.of() :
            receipts.findSummariesByExpenseIdIn(found.stream().map(Expense::getId).toList()).stream()
                .collect(Collectors.toMap(ExpenseReceiptRepository.Summary::getExpenseId, ExpenseService::toDto, (first, second) -> first));
        return found.stream().map(expense -> toDto(expense, byExpense.get(expense.getId()))).toList();
    }

    @Transactional
    public ExpenseDtos.Expense create(Long freelanceId, ExpenseDtos.Draft draft) {
        Expense expense = new Expense();
        expense.setFreelanceId(freelanceId);
        write(expense, draft);
        ExpenseDtos.Receipt receipt = receiptFor(freelanceId, null, draft);
        Expense saved = expenses.save(expense);
        attach(saved.getId(), receipt);
        if (isDriven(saved)) {
            priceMileage(freelanceId, saved.getSpentOn().getYear());
        }
        return toDto(saved, receipt);
    }

    /** Restores an expense from a GDPR workspace export where binary receipt files are not embedded in JSON. */
    @Transactional
    ExpenseDtos.Expense importExpense(Long freelanceId, ExpenseDtos.Draft draft) {
        Expense expense = new Expense();
        expense.setFreelanceId(freelanceId);
        write(expense, draft);
        Expense saved = expenses.save(expense);
        if (isDriven(saved)) {
            priceMileage(freelanceId, saved.getSpentOn().getYear());
        }
        return toDto(saved, null);
    }

    /**
     * Restores an exported expense without requiring the destination profile to configure a vehicle or overwriting
     * historical mileage amounts, and drops the rebillable flag if its mission was not mapped.
     */
    @Transactional
    ExpenseDtos.Expense importExported(Long freelanceId, ExpenseDtos.Expense exported, Long mappedProject) {
        boolean safeRebillable = Boolean.TRUE.equals(exported.rebillable()) && mappedProject != null;
        if (exported.category() == ExpenseCategory.MILEAGE && exported.distanceKm() != null) {
            Expense expense = new Expense();
            expense.setFreelanceId(freelanceId);
            expense.setSpentOn(exported.spentOn());
            expense.setLabel(exported.label() == null || exported.label().isBlank() ? null : exported.label().strip());
            expense.setCategory(ExpenseCategory.MILEAGE);
            expense.setDistanceKm(exported.distanceKm());
            expense.setVehicleType(exported.vehicleType());
            expense.setVehicleHorsepower(exported.vehicleHorsepower());
            expense.setVehicleElectric(Boolean.TRUE.equals(exported.vehicleElectric()));
            expense.setAmount(exported.amount() != null ?
                exported.amount().setScale(2, RoundingMode.HALF_UP) : BigDecimal.ZERO.setScale(2));
            expense.setVat(BigDecimal.ZERO.setScale(2));
            expense.setVatRate(BigDecimal.ZERO.setScale(1));
            ExpenseDtos.Draft commonDraft = new ExpenseDtos.Draft(exported.spentOn(), exported.label(),
                exported.category(), exported.amount(), BigDecimal.ZERO, BigDecimal.ZERO, mappedProject,
                exported.notes(), null, safeRebillable, exported.distanceKm(), null);
            writeCommon(expense, commonDraft);
            return toDto(expenses.save(expense), null);
        }
        ExpenseDtos.Draft draft = new ExpenseDtos.Draft(exported.spentOn(), exported.label(), exported.category(),
            exported.amount(), exported.vat(), exported.vatRate(), mappedProject, exported.notes(), null,
            safeRebillable, exported.distanceKm(), null);
        return importExpense(freelanceId, draft);
    }

    @Transactional
    public ExpenseDtos.Expense update(Long freelanceId, Long id, ExpenseDtos.Draft draft) {
        Expense expense = unbilled(expense(freelanceId, id));
        OptimisticLocks.check(Expense.class, id, draft.version(), expense.getVersion());
        boolean wasDriven = isDriven(expense);
        int yearBefore = expense.getSpentOn().getYear();
        write(expense, draft);
        ExpenseDtos.Receipt receipt = receiptFor(freelanceId, id, draft);
        attach(id, receipt);
        // The year's allowances follow its distance, the year it left too.
        if (wasDriven && yearBefore != expense.getSpentOn().getYear()) {
            priceMileage(freelanceId, yearBefore);
        }
        if (wasDriven || isDriven(expense)) {
            priceMileage(freelanceId, expense.getSpentOn().getYear());
        }
        return toDto(expenses.saveAndFlush(expense), receipt);
    }

    @Transactional
    public void delete(Long freelanceId, Long id) {
        Expense expense = unbilled(expense(freelanceId, id));
        if (subcontractorEntries != null) {
            subcontractorEntries.clearExpenseId(id);
        }
        receipts.deleteOfExpense(id);
        expenses.delete(expense);
        if (isDriven(expense)) {
            priceMileage(freelanceId, expense.getSpentOn().getYear());
        }
    }

    /** A mileage allowance priced from its distance, rather than typed. */
    private static boolean isDriven(Expense expense) {
        return expense.getCategory() == ExpenseCategory.MILEAGE && expense.getDistanceKm() != null;
    }

    /**
     * Prices a year's mileage allowances from the kilometre scale, whose amount depends on the year's whole distance with
     * a car: in the order they were driven, each is what the scale gives for the distance up to it, less what it gives
     * for the distance before, so that they add up to the scale's amount for the year. The scale's rate per kilometre
     * falling past 5,000 km, an allowance written before others of the year lowers theirs. One rebilled on an invoice
     * keeps its amount; its distance still counts.
     */
    private void priceMileage(Long freelanceId, int year) {
        Map<String, BigDecimal> drivenByVehicle = new HashMap<>();
        for (Expense allowance : expenses.findDrivenBetween(freelanceId, LocalDate.of(year, Month.JANUARY, 1), LocalDate.of(year, Month.DECEMBER, 31))) {
            VehicleType type = allowance.vehicleTypeOrCar();
            Integer horsepower = allowance.getVehicleHorsepower();
            boolean electric = allowance.isVehicleElectric();
            // Each vehicle's distance counts apart.
            String vehicle = type + ":" + horsepower + ":" + electric;
            BigDecimal before = drivenByVehicle.getOrDefault(vehicle, BigDecimal.ZERO);
            BigDecimal after = before.add(BigDecimal.valueOf(allowance.getDistanceKm()));
            drivenByVehicle.put(vehicle, after);
            if (allowance.getInvoiceId() == null) {
                allowance.setAmount(KilometreScale.amount(type, horsepower, after, electric)
                    .subtract(KilometreScale.amount(type, horsepower, before, electric)));
            }
        }
    }

    /**
     * Keeps a receipt for an expense to be saved: a PDF, PNG, JPEG or WebP file of 10 MB at most, its type read from
     * its content, validated and scanned for malware outside any database transaction. It is the workspace's until an
     * expense takes it, at most {@value #MAX_UNATTACHED_RECEIPTS} waiting.
     */
    public ExpenseDtos.Receipt uploadReceipt(Long freelanceId, MultipartFile file) throws IOException {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException(ErrorMessages.ATTACHMENT_EMPTY);
        }
        if (file.getSize() > ExpenseReceipt.MAX_BYTES) {
            throw new IllegalArgumentException("A receipt is 10 MB at most");
        }
        byte[] content = file.getBytes();
        String name = ProjectAttachmentService.fileName(file.getOriginalFilename());
        AttachmentTypes.Type type = AttachmentTypes.detect(name, content).filter(found -> RECEIPT_TYPES.contains(found.contentType()))
            .orElseThrow(() -> new IllegalArgumentException("A receipt is a PDF, PNG, JPEG or WebP file"));
        if (type.contentType().startsWith("image/")) {
            ImageDimensions.checkMaxPixels(content, ImageDimensions.MAX_PIXELS);
        } else if ("application/pdf".equals(type.contentType())) {
            ProjectAttachmentService.rejectScriptedPdf(content);
        }
        MalwareScanner malware = this.scanner;
        if (malware != null) {
            malware.scan(content).ifPresent(signature -> {
                throw new IllegalArgumentException(MalwareScanner.refusal(signature));
            });
        }
        Transactions tx = this.transactions;
        return tx == null ? persistReceipt(freelanceId, name, type, content) :
            tx.write(() -> persistReceipt(freelanceId, name, type, content));
    }

    private ExpenseDtos.Receipt persistReceipt(Long freelanceId, String name, AttachmentTypes.Type type, byte[] content) {
        if (receipts.countByFreelanceIdAndExpenseIdIsNull(freelanceId) >= MAX_UNATTACHED_RECEIPTS) {
            throw new InvalidStateException("Save the expenses of the receipts already added first");
        }
        UserStorageQuotaService quota = this.storageQuota;
        if (quota != null) {
            quota.checkWorkspaceQuota(freelanceId, content.length, 0L);
        }
        ExpenseReceipt receipt = new ExpenseReceipt();
        receipt.setFreelanceId(freelanceId);
        receipt.setFileName(name);
        receipt.setContentType(type.contentType());
        receipt.setSizeBytes(content.length);
        receipt.setContent(content);
        ExpenseReceipt saved = receipts.save(receipt);
        return new ExpenseDtos.Receipt(saved.getId(), name, type.contentType(), content.length);
    }

    /** A receipt of the workspace, with its content. */
    @Transactional(readOnly = true)
    public ExpenseReceipt receipt(Long freelanceId, Long receiptId) {
        return receipts.findByIdAndFreelanceId(receiptId, freelanceId).orElseThrow(() -> new ResourceNotFoundException("Receipt not found"));
    }

    /** Drops every night the receipts uploaded more than a day ago that no expense took. */
    @Scheduled(cron = "0 35 3 * * *", zone = "Europe/Paris")
    @Transactional
    public void dropUnattachedReceipts() {
        receipts.deleteUnattachedBefore(LocalDateTime.now(clock.withZone(java.time.ZoneId.systemDefault())).minus(KEPT_UNATTACHED));
    }

    /**
     * The receipt a draft names, the workspace's and free or already this expense's; none only for a mileage allowance,
     * computed rather than paid.
     */
    private ExpenseDtos.Receipt receiptFor(Long freelanceId, Long expenseId, ExpenseDtos.Draft draft) {
        if (draft.receiptId() == null) {
            if (draft.category() != ExpenseCategory.MILEAGE) {
                throw new IllegalArgumentException("A receipt is required, except for a mileage allowance");
            }
            return null;
        }
        return receipts.findSummary(draft.receiptId(), freelanceId)
            .filter(found -> found.getExpenseId() == null || found.getExpenseId().equals(expenseId))
            .map(ExpenseService::toDto)
            .orElseThrow(() -> new ResourceNotFoundException("Receipt not found"));
    }

    /** The expense's receipt is this one, the one it replaces deleted. */
    private void attach(Long expenseId, ExpenseDtos.Receipt receipt) {
        if (receipt == null) {
            receipts.deleteOfExpense(expenseId);
            return;
        }
        receipts.deleteOthersOf(expenseId, receipt.id());
        if (receipts.attach(receipt.id(), expenseId) == 0) {
            throw new InvalidStateException("Receipt is already attached to another expense");
        }
    }

    /** The year's totals by month and category, and what they change in the net income under the workspace's status. */
    @Transactional(readOnly = true)
    public ExpenseDtos.Summary summary(Long freelanceId, int year) {
        Freelance freelance = freelances.findById(freelanceId).orElseThrow(() -> new ResourceNotFoundException("Workspace not found"));
        BillingIdentity billing = Objects.requireNonNullElseGet(freelance.getBilling(), BillingIdentity::new);
        LegalForm form = billing.getLegalForm();
        ExpenseTreatment treatment = ExpenseTreatment.of(form);
        boolean recoversVat = Boolean.FALSE.equals(billing.getVatExempt());
        double reversion = Objects.requireNonNullElse(freelance.getReversionRate(), DEFAULT_REVERSION_RATE);

        List<BigDecimal> months = new ArrayList<>();
        for (int month = 0; month < MONTHS; month++) {
            months.add(BigDecimal.ZERO.setScale(2));
        }
        Map<ExpenseCategory, BigDecimal> byCategory = new EnumMap<>(ExpenseCategory.class);
        BigDecimal total = BigDecimal.ZERO.setScale(2);
        BigDecimal vat = BigDecimal.ZERO.setScale(2);
        BigDecimal rebilled = BigDecimal.ZERO.setScale(2);
        BigDecimal rebilledVat = BigDecimal.ZERO.setScale(2);
        BigDecimal toRebill = BigDecimal.ZERO.setScale(2);
        for (Expense expense : expenses.findByFreelanceIdAndSpentOnBetweenOrderBySpentOnDescIdDesc(freelanceId, LocalDate.of(year, 1, 1),
                LocalDate.of(year, 12, 31))) {
            int month = expense.getSpentOn().getMonthValue() - 1;
            months.set(month, months.get(month).add(expense.getAmount()));
            byCategory.merge(expense.getCategory(), expense.getAmount(), BigDecimal::add);
            BigDecimal expVat = Objects.requireNonNullElse(expense.getVat(), BigDecimal.ZERO);
            total = total.add(expense.getAmount());
            vat = vat.add(expVat);
            if (expense.isRebillable()) {
                if (expense.getInvoiceId() != null) {
                    rebilled = rebilled.add(expense.getAmount());
                    rebilledVat = rebilledVat.add(expVat);
                } else {
                    toRebill = toRebill.add(expense.getAmount());
                }
            }
        }
        // Without VAT to charge, the VAT paid is not recovered: it is part of the cost.
        BigDecimal excludingRecovered = recoversVat ? total.subtract(vat) : total;
        BigDecimal deductible = switch (treatment) {
            case DEDUCTIBLE, REIMBURSED -> excludingRecovered;
            case FLAT_ALLOWANCE, RECORDED -> BigDecimal.ZERO.setScale(2);
        };
        // Only expenses already rebilled on an invoice are counted as paid back; unbilled rebillables still cost until invoiced.
        BigDecimal kept = excludingRecovered.subtract(recoversVat ? rebilled.subtract(rebilledVat) : rebilled);
        BigDecimal netCost = switch (treatment) {
            // What is deducted or reimbursed would otherwise have been paid out at the reversion rate.
            case DEDUCTIBLE, REIMBURSED -> kept.multiply(BigDecimal.valueOf(reversion)).divide(HUNDRED, 2, RoundingMode.HALF_UP);
            case FLAT_ALLOWANCE, RECORDED -> kept;
        };
        return new ExpenseDtos.Summary(year, form, treatment, total, vat, deductible, netCost, reversion, months, byCategory, rebilled, toRebill);
    }

    /** Exports a year's (or one month's) expenses as UTF-8 CSV with BOM, formula-safe for spreadsheets. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public ActivityReportService.PdfFile exportCsv(Long freelanceId, int year, Integer month,
                                                   dev.swirlit.indezy.model.enums.DocumentLanguage language) {
        LocalDate from = month == null ? LocalDate.of(year, 1, 1) : LocalDate.of(year, month, 1);
        LocalDate to = month == null ? LocalDate.of(year, 12, 31) : java.time.YearMonth.of(year, month).atEndOfMonth();
        Transactions tx = this.transactions != null ? this.transactions : Transactions.inline();
        List<Expense> rows = tx.read(() ->
            expenses.findByFreelanceIdAndSpentOnBetweenOrderBySpentOnDescIdDesc(freelanceId, from, to)
                .stream().sorted(java.util.Comparator.comparing(Expense::getSpentOn).thenComparing(Expense::getId)).toList());
        dev.swirlit.indezy.model.enums.DocumentLanguage lang = Objects.requireNonNullElse(
            language, dev.swirlit.indezy.model.enums.DocumentLanguage.FR);
        boolean french = lang != dev.swirlit.indezy.model.enums.DocumentLanguage.EN;
        String sep = french ? ";" : ",";
        java.time.format.DateTimeFormatter dateFmt = french ?
            java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy") :
            java.time.format.DateTimeFormatter.ISO_LOCAL_DATE;
        StringBuilder csv = new StringBuilder("\uFEFF");
        csv.append(String.join(sep, french ?
            List.of("Date", "Catégorie", "Libellé / Notes", "Mission", "Montant HT (EUR)", "TVA (EUR)", "Montant TTC (EUR)",
                "Taux TVA", "Refacturable", "Refacturé", "Distance (km)") :
            List.of("Date", "Category", "Label / Notes", "Mission", "Excl. VAT (EUR)", "VAT (EUR)", "Incl. VAT (EUR)",
                "VAT rate", "Rebillable", "Rebilled", "Distance (km)"))).append("\r\n");
        BigDecimal totalHt = BigDecimal.ZERO;
        BigDecimal totalVat = BigDecimal.ZERO;
        BigDecimal totalTtc = BigDecimal.ZERO;
        for (Expense expense : rows) {
            BigDecimal vatAmount = Objects.requireNonNullElse(expense.getVat(), BigDecimal.ZERO);
            BigDecimal ht = expense.getAmount().subtract(vatAmount);
            totalHt = totalHt.add(ht);
            totalVat = totalVat.add(vatAmount);
            totalTtc = totalTtc.add(expense.getAmount());
            String note = Stream.of(expense.getLabel(), expense.getNotes())
                .filter(s -> s != null && !s.isBlank()).map(String::strip).distinct().collect(Collectors.joining(" — "));
            csv.append(String.join(sep,
                csvCell(expense.getSpentOn().format(dateFmt), sep),
                csvCell(expense.getCategory().label(lang), sep),
                csvCell(note, sep),
                csvCell(expense.getProjectRole(), sep),
                csvAmount(ht, french),
                csvAmount(vatAmount, french),
                csvAmount(expense.getAmount(), french),
                expense.getVatRate() == null ? "" : csvAmount(expense.getVatRate(), french),
                expense.isRebillable() ? (french ? "Oui" : "Yes") : (french ? "Non" : "No"),
                expense.getInvoiceId() != null ? (french ? "Oui" : "Yes") : (french ? "Non" : "No"),
                expense.getDistanceKm() == null ? "" : expense.getDistanceKm().toString()
            )).append("\r\n");
        }
        csv.append(String.join(sep,
            "Total", "", "", "",
            csvAmount(totalHt, french),
            csvAmount(totalVat, french),
            csvAmount(totalTtc, french),
            "", "", "", "")).append("\r\n");
        String period = month == null ? String.valueOf(year) : String.format("%d-%02d", year, month);
        String name = (french ? "depenses-" : "expenses-") + period + ".csv";
        return new ActivityReportService.PdfFile(name, csv.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private static String csvAmount(BigDecimal value, boolean french) {
        String text = value.setScale(2, RoundingMode.HALF_UP).toPlainString();
        return french ? text.replace('.', ',') : text;
    }

    private static String csvCell(String value, String sep) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        String safe = dev.swirlit.indezy.util.CsvText.text(value.replace('\r', ' ').replace('\n', ' '));
        if (safe.contains(sep) || safe.contains("\"")) {
            return "\"" + safe.replace("\"", "\"\"") + "\"";
        }
        return safe;
    }

    /** An expense rebilled on an invoice stays as invoiced: deleting the draft frees it. */
    private static Expense unbilled(Expense expense) {
        if (expense.getInvoiceId() != null) {
            throw new InvalidStateException("This expense is rebilled on an invoice: delete its draft to change it");
        }
        return expense;
    }

    private Expense expense(Long freelanceId, Long id) {
        return expenses.findByIdAndFreelanceId(id, freelanceId).orElseThrow(() -> new ResourceNotFoundException("Expense not found"));
    }

    private void write(Expense expense, ExpenseDtos.Draft draft) {
        if (draft.category() == ExpenseCategory.MILEAGE && draft.distanceKm() != null) {
            drive(expense, draft);
            return;
        }
        if (draft.amount() == null) {
            throw new IllegalArgumentException("The amount is required, except for a mileage allowance with its distance");
        }
        expense.setDistanceKm(null);
        expense.setVehicleType(null);
        expense.setVehicleHorsepower(null);
        expense.setVehicleElectric(null);
        BigDecimal rate = draft.vatRate();
        if (rate != null && VAT_RATES.stream().noneMatch(known -> known.compareTo(rate) == 0)) {
            throw new IllegalArgumentException("The VAT rate is one of " + VAT_RATES);
        }
        BigDecimal vat = rate == null ? Objects.requireNonNullElse(draft.vat(), BigDecimal.ZERO) : vatOf(draft.amount(), rate);
        if (vat.compareTo(draft.amount()) > 0) {
            throw new IllegalArgumentException("The VAT cannot exceed the amount it is part of");
        }
        expense.setSpentOn(draft.spentOn());
        expense.setLabel(draft.label() == null || draft.label().isBlank() ? null : draft.label().strip());
        expense.setCategory(draft.category());
        expense.setAmount(draft.amount().setScale(2, RoundingMode.HALF_UP));
        expense.setVat(vat.setScale(2, RoundingMode.HALF_UP));
        expense.setVatRate(rate == null ? null : rate.setScale(1, RoundingMode.HALF_UP));
        writeCommon(expense, draft);
    }

    /**
     * A mileage allowance from its distance, with the profile's car (or keeping the vehicle already recorded on an
     * existing mileage allowance so editing a past trip after changing vehicles does not rewrite its history): without
     * VAT, its amount set once the year's allowances are priced.
     */
    private void drive(Expense expense, ExpenseDtos.Draft draft) {
        boolean keepRecordedVehicle = expense.getId() != null &&
            expense.getCategory() == ExpenseCategory.MILEAGE &&
            expense.getDistanceKm() != null &&
            (expense.getVehicleType() != null || expense.getVehicleHorsepower() != null);
        if (!keepRecordedVehicle) {
            User car = freelances.findById(expense.getFreelanceId()).map(Freelance::getEmail).flatMap(users::findByEmail)
                .filter(ExpenseService::hasVehicle)
                .orElseThrow(() -> new IllegalArgumentException("Set your vehicle in your profile to compute a mileage allowance"));
            VehicleType type = car.getVehicleType() == null ? VehicleType.CAR : car.getVehicleType();
            expense.setVehicleType(type);
            expense.setVehicleHorsepower(KilometreScale.horsepower(type, car.getVehicleHorsepower()));
            expense.setVehicleElectric(Boolean.TRUE.equals(car.getVehicleElectric()));
        }
        expense.setDistanceKm(draft.distanceKm());
        expense.setSpentOn(draft.spentOn());
        expense.setLabel(draft.label() == null || draft.label().isBlank() ? null : draft.label().strip());
        expense.setCategory(draft.category());
        if (expense.getAmount() == null) {
            expense.setAmount(BigDecimal.ZERO.setScale(2));
        }
        expense.setVat(BigDecimal.ZERO.setScale(2));
        expense.setVatRate(BigDecimal.ZERO.setScale(1));
        writeCommon(expense, draft);
    }

    /** Whether the profile gives the vehicle the scale needs: a moped, or a car or motorcycle with its horsepower. */
    public static boolean hasVehicle(User user) {
        return user.getVehicleType() == VehicleType.MOPED || user.getVehicleHorsepower() != null;
    }

    /** What every expense writes alike: its notes, its mission and whether it is rebilled. */
    private void writeCommon(Expense expense, ExpenseDtos.Draft draft) {
        expense.setNotes(draft.notes() == null || draft.notes().isBlank() ? null : draft.notes().strip());
        boolean rebillable = Boolean.TRUE.equals(draft.rebillable());
        if (rebillable && draft.projectId() == null) {
            throw new IllegalArgumentException("Only an expense of a mission is rebilled to its client");
        }
        expense.setRebillable(rebillable);
        if (draft.projectId() == null) {
            expense.setProjectId(null);
            expense.setProjectRole(null);
        } else {
            Project project = projects.findById(draft.projectId()).filter(found -> found.getFreelance() != null &&
                    expense.getFreelanceId().equals(found.getFreelance().getId()))
                .orElseThrow(() -> new ResourceNotFoundException("Project not found"));
            expense.setProjectId(project.getId());
            expense.setProjectRole(project.getRole());
        }
    }

    /** The VAT an amount including tax holds at a rate: amount × rate / (100 + rate), to the cent. */
    public static BigDecimal vatOf(BigDecimal amount, BigDecimal rate) {
        return amount.multiply(rate).divide(HUNDRED.add(rate), 2, RoundingMode.HALF_UP);
    }

    static ExpenseDtos.Expense toDto(Expense expense, ExpenseDtos.Receipt receipt) {
        return new ExpenseDtos.Expense(expense.getId(), expense.getSpentOn(), expense.getLabel(), expense.getCategory(), expense.getAmount(),
            expense.getVat(), expense.getVatRate(), expense.getProjectId(), expense.getProjectRole(), expense.getNotes(), receipt,
            expense.isRebillable(), expense.getInvoiceId(), expense.getDistanceKm(), expense.getVehicleHorsepower(), expense.isVehicleElectric(),
            expense.vehicleTypeOrCar(), expense.getVersion());
    }

    private static ExpenseDtos.Receipt toDto(ExpenseReceiptRepository.Summary receipt) {
        return new ExpenseDtos.Receipt(receipt.getId(), receipt.getFileName(), receipt.getContentType(), receipt.getSizeBytes());
    }
}
