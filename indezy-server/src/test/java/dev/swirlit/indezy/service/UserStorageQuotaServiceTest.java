package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.StorageUsageDto;
import dev.swirlit.indezy.exception.GlobalExceptionHandler;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserStorageQuotaServiceTest {

    @Mock private FreelanceRepository freelances;
    @Mock private ProjectAttachmentRepository projectAttachments;
    @Mock private ComplianceDocumentRepository complianceDocuments;
    @Mock private ExpenseReceiptRepository expenseReceipts;
    @Mock private ProfileCvRepository profileCvs;
    @Mock private DocumentTemplateRepository documentTemplates;
    @Mock private DocumentLogoRepository documentLogos;
    @Mock private DocumentFontFileRepository documentFonts;
    @Mock private DocumentLetterheadRepository documentLetterheads;
    @Mock private DocumentTermsFileRepository documentTerms;
    @Mock private NetworkFileRepository networkFiles;
    @Mock private SupportAttachmentRepository supportAttachments;

    private UserStorageQuotaService service;

    @BeforeEach
    void setUp() {
        service = new UserStorageQuotaService(
            freelances, projectAttachments, complianceDocuments, expenseReceipts, profileCvs,
            documentTemplates, documentLogos, documentFonts, documentLetterheads, documentTerms,
            networkFiles, supportAttachments);
        service.setQuotaBytes(10_000_000L);
    }

    @Test
    void aggregatesUsageAcrossAllWorkspaceAndAccountSurfaces() {
        when(freelances.findOwnerUserId(7L)).thenReturn(Optional.of(42L));
        when(projectAttachments.sumSizeBytesByFreelanceId(7L)).thenReturn(1_000_000L);
        when(complianceDocuments.sumSizeBytesByFreelanceId(7L)).thenReturn(500_000L);
        when(expenseReceipts.sumSizeBytesByFreelanceId(7L)).thenReturn(250_000L);
        when(profileCvs.sumSizeBytesByFreelanceId(7L)).thenReturn(100_000L);
        when(documentTemplates.sumSizeBytesByFreelanceId(7L)).thenReturn(50_000L);
        when(documentLogos.sumSizeBytesByFreelanceId(7L)).thenReturn(20_000L);
        when(documentFonts.sumSizeBytesByFreelanceId(7L)).thenReturn(30_000L);
        when(documentLetterheads.sumSizeBytesByFreelanceId(7L)).thenReturn(40_000L);
        when(documentTerms.sumSizeBytesByFreelanceId(7L)).thenReturn(10_000L);
        when(networkFiles.sumSizeBytesByOwnerId(42L)).thenReturn(2_000_000L);
        when(supportAttachments.sumSizeBytesByUserId(42L)).thenReturn(1_000_000L);

        StorageUsageDto usage = service.usage(7L, null);

        assertThat(usage.usedBytes()).isEqualTo(5_000_000L);
        assertThat(usage.quotaBytes()).isEqualTo(10_000_000L);
        assertThat(usage.remainingBytes()).isEqualTo(5_000_000L);
        assertThat(usage.percentUsed()).isEqualTo(50.0);
        assertThat(usage.breakdown().billingDocuments()).isEqualTo(150_000L);
        assertThat(usage.breakdown().networkFiles()).isEqualTo(2_000_000L);
        assertThat(usage.breakdown().supportAttachments()).isEqualTo(1_000_000L);
    }

    @Test
    void enforcesQuotaAndCreditsReplacedBytesOnInPlaceReplacement() {
        when(freelances.findOwnerUserId(7L)).thenReturn(Optional.of(42L));
        when(projectAttachments.sumSizeBytesByFreelanceId(7L)).thenReturn(9_000_000L);

        // 9 MB + 2 MB > 10 MB -> rejected
        assertThatThrownBy(() -> service.checkWorkspaceQuota(7L, 2_000_000L, 0L))
            .isInstanceOf(StorageQuotaExceededException.class)
            .satisfies(ex -> {
                StorageQuotaExceededException quotaEx = (StorageQuotaExceededException) ex;
                assertThat(quotaEx.getUsedBytes()).isEqualTo(9_000_000L);
                assertThat(quotaEx.getQuotaBytes()).isEqualTo(10_000_000L);
                assertThat(quotaEx.getIncomingBytes()).isEqualTo(2_000_000L);
                var resp = new GlobalExceptionHandler().handleStorageQuotaExceeded(quotaEx);
                assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.CONTENT_TOO_LARGE);
                assertThat(resp.getBody()).isNotNull();
                assertThat(resp.getBody().getError()).isEqualTo("Storage Quota Exceeded");
            });

        // Replacing a 1.5 MB file with a 2 MB file fits inside 10 MB (9 - 1.5 + 2 = 9.5 MB)
        assertThatCode(() -> service.checkWorkspaceQuota(7L, 2_000_000L, 1_500_000L)).doesNotThrowAnyException();
    }

    @Test
    void resolvesWorkspaceFromAccountIdAndHandlesDisabledOrZeroQuota() {
        when(freelances.findWorkspaceIdByUserId(42L)).thenReturn(Optional.of(7L));
        when(networkFiles.sumSizeBytesByOwnerId(42L)).thenReturn(9_500_000L);

        assertThatThrownBy(() -> service.checkAccountQuota(42L, 1_000_000L, 0L))
            .isInstanceOf(StorageQuotaExceededException.class);
        assertThatCode(() -> service.checkAccountQuota(42L, 0L, 0L)).doesNotThrowAnyException();

        UserStorageQuotaService unlimited = new UserStorageQuotaService(
            freelances, projectAttachments, complianceDocuments, expenseReceipts, profileCvs,
            documentTemplates, documentLogos, documentFonts, documentLetterheads, documentTerms,
            networkFiles, supportAttachments);
        unlimited.setQuotaBytes(0L);
        assertThatCode(() -> unlimited.checkAccountQuota(42L, 999_999_999L, 0L)).doesNotThrowAnyException();
        assertThat(unlimited.usage(null, null).percentUsed()).isEqualTo(0.0);
    }
}
