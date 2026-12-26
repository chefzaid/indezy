package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.ComplianceDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.media.MalwareScanner;
import dev.swirlit.indezy.model.ComplianceDocument;
import dev.swirlit.indezy.model.enums.ComplianceDocumentType;
import dev.swirlit.indezy.repository.ComplianceDocumentRepository;
import dev.swirlit.indezy.repository.CompliancePackRepository;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ComplianceDocumentServiceTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 10, 27);

    private final ComplianceDocumentRepository documents = mock(ComplianceDocumentRepository.class);
    private final MalwareScanner scanner = mock(MalwareScanner.class);
    private final ComplianceDocumentService service = new ComplianceDocumentService(documents, mock(CompliancePackRepository.class),
        Clock.fixed(TODAY.atTime(10, 0).toInstant(ZoneOffset.UTC), ZoneOffset.UTC), scanner, Transactions.inline());
    private final ComplianceDtos.Details urssaf = new ComplianceDtos.Details(ComplianceDocumentType.URSSAF_VIGILANCE, null, TODAY, null);

    @Test
    void refusesAnEmptyFileATooLargeOneAndAFullVault() {
        assertThatThrownBy(() -> service.upload(7L, null, urssaf)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.upload(7L, new MockMultipartFile("file", new byte[0]), urssaf))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.upload(7L, new MockMultipartFile("file", "big.pdf", "application/pdf", new byte[ComplianceDocument.MAX_BYTES + 1]),
            urssaf)).isInstanceOf(IllegalArgumentException.class).hasMessage("A document is 50 MB at most");
        when(documents.countByFreelanceId(7L)).thenReturn(30L);
        assertThatThrownBy(() -> service.upload(7L, new MockMultipartFile("file", "a.pdf", "application/pdf", "%PDF-1.7".getBytes()), urssaf))
            .isInstanceOf(InvalidStateException.class);
    }

    @Test
    void refusesADocumentHoldingMalwareBeforeKeepingIt() {
        byte[] pdf = "%PDF-1.7".getBytes();
        when(scanner.scan(pdf)).thenReturn(Optional.of("Win.Test.EICAR_HDB-1"));

        assertThatThrownBy(() -> service.upload(7L, new MockMultipartFile("file", "kbis.pdf", "application/pdf", pdf), urssaf))
            .isInstanceOf(IllegalArgumentException.class).hasMessage(MalwareScanner.refusal("Win.Test.EICAR_HDB-1"));
        verify(documents, never()).save(any());
        verify(documents, never()).countByFreelanceId(any());
    }

    @Test
    void tellsEachValidity() {
        assertThat(ComplianceDocumentService.validity(null, TODAY)).isEqualTo(ComplianceDtos.Validity.NO_EXPIRY);
        assertThat(ComplianceDocumentService.validity(TODAY.minusDays(1), TODAY)).isEqualTo(ComplianceDtos.Validity.EXPIRED);
        assertThat(ComplianceDocumentService.validity(TODAY, TODAY)).isEqualTo(ComplianceDtos.Validity.EXPIRING);
        assertThat(ComplianceDocumentService.validity(TODAY.plusDays(30), TODAY)).isEqualTo(ComplianceDtos.Validity.EXPIRING);
        assertThat(ComplianceDocumentService.validity(TODAY.plusDays(31), TODAY)).isEqualTo(ComplianceDtos.Validity.VALID);
    }

    @Test
    void keepsAStoredFileApartFromItsCaller() {
        byte[] content = {1, 2};
        ComplianceDocumentService.StoredFile file = new ComplianceDocumentService.StoredFile("a.pdf", "application/pdf", content);
        content[0] = 9;
        file.content()[1] = 9;
        assertThat(file.content()).containsExactly(1, 2);
    }

    @Test
    void uploadReplaceUpdateDeleteContentAndExpiringCoverLifecycleAndGuards() throws Exception {
        CompliancePackRepository packs = mock(CompliancePackRepository.class);
        ComplianceDocumentService svc = new ComplianceDocumentService(documents, packs,
            Clock.fixed(TODAY.atTime(10, 0).toInstant(ZoneOffset.UTC), ZoneOffset.UTC), scanner, Transactions.inline());
        when(scanner.scan(any())).thenReturn(Optional.empty());

        // Unsupported file type rejected
        assertThatThrownBy(() -> svc.upload(7L, new MockMultipartFile("file", "a.txt", "text/plain", "hi".getBytes()), urssaf))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("PDF, PNG or JPEG");

        // Valid PDF upload & summary DTO
        byte[] pdfBytes;
        try (org.apache.pdfbox.pdmodel.PDDocument doc = new org.apache.pdfbox.pdmodel.PDDocument();
             java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
            doc.addPage(new org.apache.pdfbox.pdmodel.PDPage());
            doc.save(out);
            pdfBytes = out.toByteArray();
        }
        when(documents.countByFreelanceId(7L)).thenReturn(0L);
        when(documents.save(any())).thenAnswer(inv -> {
            ComplianceDocument d = inv.getArgument(0);
            d.setId(12L);
            return d;
        });
        ComplianceDocumentRepository.Summary summary = mock(ComplianceDocumentRepository.Summary.class);
        when(summary.getId()).thenReturn(12L);
        when(summary.getType()).thenReturn(ComplianceDocumentType.URSSAF_VIGILANCE);
        when(summary.getFileName()).thenReturn("urssaf.pdf");
        when(summary.getContentType()).thenReturn("application/pdf");
        when(summary.getIssuedOn()).thenReturn(TODAY);
        when(summary.getExpiresOn()).thenReturn(TODAY.plusMonths(6));
        when(summary.getCreatedAt()).thenReturn(TODAY.atStartOfDay());
        when(documents.findSummaries(7L, List.of(12L))).thenReturn(List.of(summary));
        when(documents.findSummaries(7L)).thenReturn(List.of(summary));

        ComplianceDtos.Document created = svc.upload(7L, new MockMultipartFile("file", "urssaf.pdf", "application/pdf", pdfBytes), urssaf);
        assertThat(created.id()).isEqualTo(12L);
        assertThat(svc.list(7L)).hasSize(1);

        // replaceFile with renewal dates + expiresOn < issuedOn rejection
        ComplianceDocument stored = new ComplianceDocument();
        stored.setId(12L);
        stored.setFreelanceId(7L);
        stored.setType(ComplianceDocumentType.URSSAF_VIGILANCE);
        stored.setFileName("urssaf.pdf");
        stored.setContentType("application/pdf");
        stored.setContent(pdfBytes);
        stored.setVersion(2L);
        when(documents.findByIdAndFreelanceId(12L, 7L)).thenReturn(Optional.of(stored));

        assertThatThrownBy(() -> svc.replaceFile(7L, 12L,
            new MockMultipartFile("file", "new.pdf", "application/pdf", pdfBytes), 2L, TODAY, TODAY.minusDays(1)))
            .isInstanceOf(dev.swirlit.indezy.exception.FieldRejectedException.class);
        svc.replaceFile(7L, 12L, new MockMultipartFile("file", "new.pdf", "application/pdf", pdfBytes), 2L, TODAY, null);
        assertThat(stored.getExpiresOn()).isEqualTo(TODAY.plusMonths(6));

        // update(): OTHER without label rejected; expiresOn < issuedOn rejected; valid update succeeds
        assertThatThrownBy(() -> svc.update(7L, 12L, new ComplianceDtos.Details(ComplianceDocumentType.OTHER, "  ", TODAY, null)))
            .isInstanceOf(dev.swirlit.indezy.exception.FieldRejectedException.class);
        assertThatThrownBy(() -> svc.update(7L, 12L, new ComplianceDtos.Details(ComplianceDocumentType.OTHER, "Attest", TODAY, TODAY.minusDays(1))))
            .isInstanceOf(dev.swirlit.indezy.exception.FieldRejectedException.class);
        svc.update(7L, 12L, new ComplianceDtos.Details(ComplianceDocumentType.OTHER, "  Attestation  ", TODAY, TODAY.plusDays(10)));
        assertThat(stored.getLabel()).isEqualTo("Attestation");

        // content(), expiring(), delete() removing from sharing packs, StoredFile equals/hashCode/toString
        ComplianceDocumentService.StoredFile sf = svc.content(7L, 12L);
        assertThat(sf).isEqualTo(new ComplianceDocumentService.StoredFile("new.pdf", "application/pdf", pdfBytes));
        assertThat(sf.hashCode()).isEqualTo(new ComplianceDocumentService.StoredFile("new.pdf", "application/pdf", pdfBytes).hashCode());
        assertThat(sf.toString()).contains("new.pdf");

        when(documents.findExpiringBy(7L, TODAY.plusDays(30))).thenReturn(List.of(summary));
        assertThat(svc.expiring(7L)).hasSize(1);

        dev.swirlit.indezy.model.CompliancePack pack = new dev.swirlit.indezy.model.CompliancePack();
        pack.setDocumentIds(new java.util.LinkedHashSet<>(List.of(12L, 13L)));
        when(packs.findSharing(12L)).thenReturn(List.of(pack));
        svc.delete(7L, 12L);
        assertThat(pack.getDocumentIds()).containsExactly(13L);
        verify(documents).delete(stored);
    }

    @Test
    void coversImageUploadStorageQuotaOverloadsReplaceDateVariantsAndStoredFileEquals() throws Exception {
        CompliancePackRepository packs = mock(CompliancePackRepository.class);
        UserStorageQuotaService quota = mock(UserStorageQuotaService.class);
        ComplianceDocumentService svc = new ComplianceDocumentService(documents, packs,
            Clock.fixed(TODAY.atTime(10, 0).toInstant(ZoneOffset.UTC), ZoneOffset.UTC), scanner, Transactions.inline());
        svc.setStorageQuota(quota);
        when(scanner.scan(any())).thenReturn(Optional.empty());

        // Valid PNG upload checks image dimensions & storage quota
        java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(16, 16, java.awt.image.BufferedImage.TYPE_INT_RGB);
        java.io.ByteArrayOutputStream pngOut = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(img, "png", pngOut);
        byte[] png = pngOut.toByteArray();

        when(documents.countByFreelanceId(7L)).thenReturn(0L);
        when(documents.save(any())).thenAnswer(inv -> {
            ComplianceDocument d = inv.getArgument(0);
            d.setId(20L);
            return d;
        });
        ComplianceDocumentRepository.Summary sum = mock(ComplianceDocumentRepository.Summary.class);
        when(sum.getId()).thenReturn(20L);
        when(sum.getType()).thenReturn(ComplianceDocumentType.OTHER);
        when(sum.getCreatedAt()).thenReturn(TODAY.atStartOfDay());
        when(documents.findSummaries(7L, List.of(20L))).thenReturn(List.of(sum));

        // OTHER with null label rejected; valid OTHER with null issuedOn succeeds
        assertThatThrownBy(() -> svc.upload(7L, new MockMultipartFile("file", "img.png", "image/png", png),
            new ComplianceDtos.Details(ComplianceDocumentType.OTHER, null, null, null)))
            .isInstanceOf(dev.swirlit.indezy.exception.FieldRejectedException.class);
        svc.upload(7L, new MockMultipartFile("file", "img.png", "image/png", png),
            new ComplianceDtos.Details(ComplianceDocumentType.OTHER, "RIB", null, TODAY.plusDays(10)));
        verify(quota, org.mockito.Mockito.times(2)).checkWorkspaceQuota(7L, png.length, 0L);

        // replaceFile 3-arg and 4-arg overloads + expiresOn only + null type + OTHER type (no validityMonths) + missing doc 404
        ComplianceDocument stored = new ComplianceDocument();
        stored.setId(20L);
        stored.setFreelanceId(7L);
        stored.setType(ComplianceDocumentType.OTHER);
        stored.setSizeBytes(50L);
        stored.setIssuedOn(null);
        when(documents.findByIdAndFreelanceId(20L, 7L)).thenReturn(Optional.of(stored));
        svc.replaceFile(7L, 20L, new MockMultipartFile("file", "img2.png", "image/png", png));
        verify(quota).checkWorkspaceQuota(7L, png.length, 50L);
        svc.replaceFile(7L, 20L, new MockMultipartFile("file", "img3.png", "image/png", png), null);
        // expiresOn only (issuedOn null, stored.issuedOn null)
        svc.replaceFile(7L, 20L, new MockMultipartFile("file", "img4.png", "image/png", png), null, null, TODAY.plusDays(5));
        // issuedOn only with null type
        stored.setType(null);
        svc.replaceFile(7L, 20L, new MockMultipartFile("file", "img5.png", "image/png", png), null, TODAY, null);
        // issuedOn only with OTHER type (validityMonths == null)
        stored.setType(ComplianceDocumentType.OTHER);
        svc.replaceFile(7L, 20L, new MockMultipartFile("file", "img6.png", "image/png", png), null, TODAY, null);

        // Missing document & missing summary throw ResourceNotFoundException
        when(documents.findByIdAndFreelanceId(99L, 7L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> svc.content(7L, 99L)).isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);
        when(documents.findSummaries(7L, List.of(20L))).thenReturn(List.of());
        assertThatThrownBy(() -> svc.update(7L, 20L, new ComplianceDtos.Details(ComplianceDocumentType.OTHER, "RIB", null, null)))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);

        // StoredFile equals negative branches
        ComplianceDocumentService.StoredFile a = new ComplianceDocumentService.StoredFile("a.png", "image/png", new byte[] {1, 2});
        assertThat(a).isNotEqualTo("str")
            .isNotEqualTo(new ComplianceDocumentService.StoredFile("b.png", "image/png", new byte[] {1, 2}))
            .isNotEqualTo(new ComplianceDocumentService.StoredFile("a.png", "image/jpeg", new byte[] {1, 2}))
            .isNotEqualTo(new ComplianceDocumentService.StoredFile("a.png", "image/png", new byte[] {9, 9}));
    }

    @Test
    void leavesExpiresOnNullWhenCertificateHasNoIssueDate() {
        ComplianceDocument stored = new ComplianceDocument();
        stored.setId(30L);
        stored.setFreelanceId(7L);
        stored.setType(ComplianceDocumentType.URSSAF_VIGILANCE);
        when(documents.findByIdAndFreelanceId(30L, 7L)).thenReturn(Optional.of(stored));
        ComplianceDocumentRepository.Summary sum = mock(ComplianceDocumentRepository.Summary.class);
        when(sum.getId()).thenReturn(30L);
        when(sum.getType()).thenReturn(ComplianceDocumentType.URSSAF_VIGILANCE);
        when(sum.getCreatedAt()).thenReturn(TODAY.atStartOfDay());
        when(documents.findSummaries(7L, List.of(30L))).thenReturn(List.of(sum));

        service.update(7L, 30L, new ComplianceDtos.Details(ComplianceDocumentType.URSSAF_VIGILANCE, null, null, null));
        assertThat(stored.getIssuedOn()).isNull();
        assertThat(stored.getExpiresOn()).isNull();
    }
}
