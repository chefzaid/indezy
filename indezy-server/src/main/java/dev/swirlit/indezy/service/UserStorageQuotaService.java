package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.StorageUsageDto;
import dev.swirlit.indezy.exception.StorageQuotaExceededException;
import dev.swirlit.indezy.repository.ComplianceDocumentRepository;
import dev.swirlit.indezy.repository.DocumentFontFileRepository;
import dev.swirlit.indezy.repository.DocumentLetterheadRepository;
import dev.swirlit.indezy.repository.DocumentLogoRepository;
import dev.swirlit.indezy.repository.DocumentTemplateRepository;
import dev.swirlit.indezy.repository.DocumentTermsFileRepository;
import dev.swirlit.indezy.repository.ExpenseReceiptRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.NetworkFileRepository;
import dev.swirlit.indezy.repository.ProfileCvRepository;
import dev.swirlit.indezy.repository.ProjectAttachmentRepository;
import dev.swirlit.indezy.repository.SupportAttachmentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Enforces a per-user total storage quota across every database-backed file surface (opportunity attachments, compliance
 * vault, expense receipts, profile CV, billing templates/logos/fonts/letterheads/terms, member network files and support
 * attachments), preventing storage exhaustion DoS from a single account.
 */
@Service
@RequiredArgsConstructor
public class UserStorageQuotaService {

    /** Default per-user storage quota: 500 MB across all file surfaces. */
    public static final long DEFAULT_QUOTA_BYTES = 500L * 1024 * 1024;

    private final FreelanceRepository freelances;
    private final ProjectAttachmentRepository projectAttachments;
    private final ComplianceDocumentRepository complianceDocuments;
    private final ExpenseReceiptRepository expenseReceipts;
    private final ProfileCvRepository profileCvs;
    private final DocumentTemplateRepository documentTemplates;
    private final DocumentLogoRepository documentLogos;
    private final DocumentFontFileRepository documentFonts;
    private final DocumentLetterheadRepository documentLetterheads;
    private final DocumentTermsFileRepository documentTerms;
    private final NetworkFileRepository networkFiles;
    private final SupportAttachmentRepository supportAttachments;

    private long quotaBytes = DEFAULT_QUOTA_BYTES;

    @Value("${indezy.storage.quota-bytes:" + DEFAULT_QUOTA_BYTES + "}")
    void setQuotaBytes(long quotaBytes) {
        this.quotaBytes = quotaBytes;
    }

    /** Computes current storage usage and breakdown for the given account and/or workspace. */
    @Transactional(readOnly = true)
    public StorageUsageDto usage(Long freelanceId, Long userId) {
        Long resolvedFreelanceId = freelanceId != null ? freelanceId :
            (userId == null ? null : freelances.findWorkspaceIdByUserId(userId).orElse(null));
        Long resolvedUserId = userId != null ? userId :
            (resolvedFreelanceId == null ? null : freelances.findOwnerUserId(resolvedFreelanceId).orElse(null));

        long projectBytes = 0L;
        long complianceBytes = 0L;
        long receiptBytes = 0L;
        long cvBytes = 0L;
        long billingBytes = 0L;
        if (resolvedFreelanceId != null) {
            projectBytes = projectAttachments.sumSizeBytesByFreelanceId(resolvedFreelanceId);
            complianceBytes = complianceDocuments.sumSizeBytesByFreelanceId(resolvedFreelanceId);
            receiptBytes = expenseReceipts.sumSizeBytesByFreelanceId(resolvedFreelanceId);
            cvBytes = profileCvs.sumSizeBytesByFreelanceId(resolvedFreelanceId);
            billingBytes = documentTemplates.sumSizeBytesByFreelanceId(resolvedFreelanceId) +
                documentLogos.sumSizeBytesByFreelanceId(resolvedFreelanceId) +
                documentFonts.sumSizeBytesByFreelanceId(resolvedFreelanceId) +
                documentLetterheads.sumSizeBytesByFreelanceId(resolvedFreelanceId) +
                documentTerms.sumSizeBytesByFreelanceId(resolvedFreelanceId);
        }

        long networkBytes = 0L;
        long supportBytes = 0L;
        if (resolvedUserId != null) {
            networkBytes = networkFiles.sumSizeBytesByOwnerId(resolvedUserId);
            supportBytes = supportAttachments.sumSizeBytesByUserId(resolvedUserId);
        }

        long used = projectBytes + complianceBytes + receiptBytes + cvBytes + billingBytes + networkBytes + supportBytes;
        long remaining = Math.max(0L, quotaBytes - used);
        double percent = quotaBytes <= 0 ? 0.0 : Math.min(100.0, Math.round((used * 1000.0) / quotaBytes) / 10.0);

        return new StorageUsageDto(
            used,
            quotaBytes,
            remaining,
            percent,
            new StorageUsageDto.Breakdown(projectBytes, complianceBytes, receiptBytes, cvBytes, billingBytes, networkBytes, supportBytes)
        );
    }

    /** Verifies a workspace upload fits inside the owner's total storage quota. */
    @Transactional(readOnly = true)
    public void checkWorkspaceQuota(Long freelanceId, long incomingBytes, long replacedBytes) {
        enforce(freelanceId, null, incomingBytes, replacedBytes);
    }

    /** Verifies an account-scoped upload (network file, support attachment) fits inside the user's total storage quota. */
    @Transactional(readOnly = true)
    public void checkAccountQuota(Long userId, long incomingBytes, long replacedBytes) {
        enforce(null, userId, incomingBytes, replacedBytes);
    }

    private void enforce(Long freelanceId, Long userId, long incomingBytes, long replacedBytes) {
        if (quotaBytes <= 0 || incomingBytes <= 0) {
            return;
        }
        long used = usage(freelanceId, userId).usedBytes();
        long projected = Math.max(0L, used - Math.max(0L, replacedBytes)) + incomingBytes;
        if (projected > quotaBytes) {
            throw new StorageQuotaExceededException(used, quotaBytes, incomingBytes);
        }
    }
}
