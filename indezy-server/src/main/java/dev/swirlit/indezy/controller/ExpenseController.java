package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.ai.ReceiptReadingAiService;
import dev.swirlit.indezy.dto.ExpenseDtos;
import dev.swirlit.indezy.model.ExpenseReceipt;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.service.AccessGuard;
import dev.swirlit.indezy.service.ExpenseReportService;
import dev.swirlit.indezy.service.ExpenseService;
import dev.swirlit.indezy.util.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.YearMonth;
import java.util.List;

/** A workspace's business expenses and what they change in its net income. Each one answers 404 to another workspace. */
@RestController
@RequestMapping("/expenses")
@RequiredArgsConstructor
@org.springframework.validation.annotation.Validated
@Tag(name = "Expenses", description = "Business expenses, by month and category, and their effect by legal status")
public class ExpenseController {

    private final ExpenseService expenses;
    private final AccessGuard accessGuard;
    private final ReceiptReadingAiService receiptReading;
    private final ExpenseReportService reports;

    @Operation(summary = "The workspace's expenses of a year, or all of them, the latest first")
    @GetMapping
    public ResponseEntity<List<ExpenseDtos.Expense>> list(@RequestParam(required = false) @Min(2000) @Max(2100) Integer year,
                                                          @RequestParam(required = false) @Min(0) @Max(10_000) Integer page,
                                                          @RequestParam(required = false) @Min(1) @Max(OptionalPagination.MAX_SIZE) Integer size) {
        return OptionalPagination.slice(expenses.list(workspace(), year), page, size);
    }

    @Operation(summary = "A year's totals and what they change in the net income under the workspace's status")
    @GetMapping("/summary/{year}")
    public ExpenseDtos.Summary summary(@PathVariable @Min(2000) @Max(2100) int year) {
        return expenses.summary(workspace(), year);
    }

    @Operation(summary = "A month's expense report as a PDF, its receipts appended",
        description = "The month's expenses, or one mission's (projectId), with their totals, in French or English")
    @GetMapping("/report/{year}/{month}")
    public ResponseEntity<byte[]> report(@PathVariable @Min(2000) @Max(2100) int year, @PathVariable @Min(1) @Max(12) int month,
                                         @RequestParam(defaultValue = "FR") DocumentLanguage language,
                                         @RequestParam(required = false) Long projectId) {
        accessGuard.requireProjectIfPresent(projectId);
        return PdfResponses.attachment(reports.report(workspace(), YearMonth.of(year, month), language, projectId));
    }

    @Operation(summary = "A year's or month's expenses exported as a spreadsheet-safe CSV register")
    @GetMapping("/export/csv")
    public ResponseEntity<byte[]> exportCsv(@RequestParam @Min(2000) @Max(2100) int year,
                                            @RequestParam(required = false) @Min(1) @Max(12) Integer month,
                                            @RequestParam(defaultValue = "FR") DocumentLanguage language) {
        var file = expenses.exportCsv(workspace(), year, month, language);
        return DocumentResponses.of(file.fileName(), "text/csv;charset=UTF-8", file.content(), false);
    }

    @Operation(summary = "Record an expense")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ExpenseDtos.Expense create(@Valid @RequestBody ExpenseDtos.Draft draft) {
        return expenses.create(workspace(), draft);
    }

    @Operation(summary = "Change an expense")
    @PutMapping("/{id}")
    public ExpenseDtos.Expense update(@PathVariable Long id, @Valid @RequestBody ExpenseDtos.Draft draft) {
        return expenses.update(workspace(), id, draft);
    }

    @Operation(summary = "Add a receipt, a PDF, PNG, JPEG or WebP file of up to 10 MB, for an expense to be saved with it")
    @PostMapping(value = "/receipts", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public ExpenseDtos.Receipt uploadReceipt(@RequestParam("file") MultipartFile file) throws IOException {
        return expenses.uploadReceipt(workspace(), file);
    }

    /** Read by the AI to prefill its expense, for the member to check; refused (409) when the member's AI is not available. */
    @Operation(summary = "What a receipt shows, read by the AI: the day, amount, VAT, rate, merchant and a likely category")
    @PostMapping("/receipts/{receiptId}/reading")
    public ExpenseDtos.ReceiptReading readReceipt(@PathVariable Long receiptId) {
        return receiptReading.read(SecurityUtils.getCurrentUserId(), workspace(), receiptId);
    }

    /** A receipt's content, shown in the page; its type is the one read from its content, and it may run nothing. */
    @Operation(summary = "A receipt's content")
    @GetMapping("/receipts/{receiptId}/content")
    public ResponseEntity<byte[]> receipt(@PathVariable Long receiptId) {
        ExpenseReceipt receipt = expenses.receipt(workspace(), receiptId);
        return DocumentResponses.of(receipt.getFileName(), receipt.getContentType(), receipt.getContent(), true);
    }

    @Operation(summary = "Delete an expense")
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable Long id, @RequestParam(required = false) Long version) {
        expenses.delete(workspace(), id, version);
    }

    private Long workspace() {
        return accessGuard.requireWorkspace(null);
    }
}
