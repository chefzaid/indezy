package dev.swirlit.indezy.dto;

/**
 * Storage quota and live byte usage of an account and its workspace across all uploaded files.
 */
public record StorageUsageDto(
    long usedBytes,
    long quotaBytes,
    long remainingBytes,
    double percentUsed,
    Breakdown breakdown
) {

    /** Bytes stored per functional area so the user can see what consumes space. */
    public record Breakdown(
        long projectAttachments,
        long complianceDocuments,
        long expenseReceipts,
        long profileCv,
        long billingDocuments,
        long networkFiles,
        long supportAttachments
    ) {
    }
}
