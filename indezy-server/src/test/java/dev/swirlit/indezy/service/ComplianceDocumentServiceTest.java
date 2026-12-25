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
}
