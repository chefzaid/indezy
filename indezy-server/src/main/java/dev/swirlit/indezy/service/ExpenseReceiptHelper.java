package dev.swirlit.indezy.service;

import dev.swirlit.indezy.constants.ErrorMessages;
import dev.swirlit.indezy.dto.ExpenseDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.media.ImageDimensions;
import dev.swirlit.indezy.media.MalwareScanner;
import dev.swirlit.indezy.model.ExpenseReceipt;
import dev.swirlit.indezy.model.enums.ExpenseCategory;
import dev.swirlit.indezy.repository.ExpenseReceiptRepository;
import dev.swirlit.indezy.util.AttachmentTypes;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Set;

/**
 * Expense receipt validation, scanning, persistence, lookup, and attachment helpers extracted from
 * {@link ExpenseService}.
 */
final class ExpenseReceiptHelper {

    private static final Set<String> RECEIPT_TYPES = Set.of("application/pdf", "image/png", "image/jpeg", "image/webp");

    private ExpenseReceiptHelper() {
    }

    static ExpenseDtos.Receipt uploadReceipt(
        Long freelanceId,
        MultipartFile file,
        ExpenseReceiptRepository receipts,
        MalwareScanner scanner,
        Transactions transactions,
        UserStorageQuotaService storageQuota
    ) throws IOException {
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
        if (scanner != null) {
            scanner.scan(content).ifPresent(signature -> {
                throw new IllegalArgumentException(MalwareScanner.refusal(signature));
            });
        }
        return transactions == null ? persistReceipt(freelanceId, name, type, content, receipts, storageQuota) :
            transactions.write(() -> persistReceipt(freelanceId, name, type, content, receipts, storageQuota));
    }

    private static ExpenseDtos.Receipt persistReceipt(
        Long freelanceId,
        String name,
        AttachmentTypes.Type type,
        byte[] content,
        ExpenseReceiptRepository receipts,
        UserStorageQuotaService storageQuota
    ) {
        if (receipts.countByFreelanceIdAndExpenseIdIsNull(freelanceId) >= ExpenseService.MAX_UNATTACHED_RECEIPTS) {
            throw new InvalidStateException("Save the expenses of the receipts already added first");
        }
        if (storageQuota != null) {
            storageQuota.checkWorkspaceQuota(freelanceId, content.length, 0L);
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

    static ExpenseDtos.Receipt receiptFor(ExpenseReceiptRepository receipts, Long freelanceId, Long expenseId, ExpenseDtos.Draft draft) {
        if (draft.receiptId() == null) {
            if (draft.category() != ExpenseCategory.MILEAGE) {
                throw new IllegalArgumentException("A receipt is required, except for a mileage allowance");
            }
            return null;
        }
        return receipts.findSummary(draft.receiptId(), freelanceId)
            .filter(found -> found.getExpenseId() == null || found.getExpenseId().equals(expenseId))
            .map(ExpenseReceiptHelper::toDto)
            .orElseThrow(() -> new ResourceNotFoundException("Receipt not found"));
    }

    static void attach(ExpenseReceiptRepository receipts, Long expenseId, ExpenseDtos.Receipt receipt) {
        if (receipt == null) {
            receipts.deleteOfExpense(expenseId);
            return;
        }
        receipts.deleteOthersOf(expenseId, receipt.id());
        if (receipts.attach(receipt.id(), expenseId) == 0) {
            throw new InvalidStateException("Receipt is already attached to another expense");
        }
    }

    static ExpenseDtos.Receipt toDto(ExpenseReceiptRepository.Summary receipt) {
        return new ExpenseDtos.Receipt(receipt.getId(), receipt.getFileName(), receipt.getContentType(), receipt.getSizeBytes());
    }
}
