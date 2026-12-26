package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.ComplianceDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.BillingIdentity;
import dev.swirlit.indezy.model.CompliancePack;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.repository.ComplianceDocumentRepository;
import dev.swirlit.indezy.repository.CompliancePackRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CompliancePackServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-27T10:00:00Z");

    private final CompliancePackRepository packs = mock(CompliancePackRepository.class);
    private final ComplianceDocumentRepository documents = mock(ComplianceDocumentRepository.class);
    private final FreelanceRepository freelances = mock(FreelanceRepository.class);
    private final CompliancePackService service = new CompliancePackService(packs, documents, freelances, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void opensForFourteenDaysWhenNotSaid() {
        ComplianceDocumentRepository.Summary summary = mock(ComplianceDocumentRepository.Summary.class);
        when(documents.findSummaries(eq(7L), anyCollection())).thenReturn(List.of(summary));
        when(packs.save(any())).thenAnswer(call -> call.getArgument(0));

        ComplianceDtos.CreatedPack created = service.create(7L, new ComplianceDtos.PackRequest(" ESN ", List.of(4L, 4L), null));

        assertThat(created.pack().expiresAt()).isEqualTo(NOW.plus(Duration.ofDays(14)));
        assertThat(created.pack().documentIds()).containsExactly(4L);
        assertThat(created.token()).hasSize(43);
        assertThat(created.toString()).doesNotContain(created.token());
    }

    @Test
    void keepsTwentyLinksOpenAtMost() {
        ComplianceDocumentRepository.Summary summary = mock(ComplianceDocumentRepository.Summary.class);
        when(documents.findSummaries(eq(7L), anyCollection())).thenReturn(List.of(summary));
        List<CompliancePack> open = IntStream.range(0, 20).mapToObj(index -> pack(NOW.plusSeconds(60), null)).toList();
        when(packs.findByFreelanceIdOrderByCreatedAtDesc(7L)).thenReturn(open);

        assertThatThrownBy(() -> service.create(7L, new ComplianceDtos.PackRequest("ESN", List.of(4L), 7)))
            .isInstanceOf(InvalidStateException.class);
    }

    @Test
    void revokesOnceAndKeepsTheFirstTime() {
        Instant first = NOW.minusSeconds(3600);
        CompliancePack revoked = pack(NOW.plusSeconds(60), first);
        when(packs.findByIdAndFreelanceId(3L, 7L)).thenReturn(Optional.of(revoked));

        assertThat(service.revoke(7L, 3L).revokedAt()).isEqualTo(first);
    }

    @Test
    void opensNoLinkWithoutAToken_expiredOrRevoked() {
        assertThatThrownBy(() -> service.open(" ")).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.open(null)).isInstanceOf(ResourceNotFoundException.class);
        when(packs.findByTokenHash(anyString())).thenReturn(Optional.of(pack(NOW, null)));
        assertThatThrownBy(() -> service.open("expired")).isInstanceOf(ResourceNotFoundException.class);
        when(packs.findByTokenHash(anyString())).thenReturn(Optional.of(pack(NOW.plusSeconds(60), NOW.minusSeconds(1))));
        assertThatThrownBy(() -> service.open("revoked")).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void namesWhoSharesByTheBillingIdentityOrElseTheWorkspace() {
        CompliancePack pack = pack(NOW.plusSeconds(60), null);
        when(packs.findByTokenHash(anyString())).thenReturn(Optional.of(pack));
        when(documents.findSummaries(eq(7L), anyCollection())).thenReturn(List.of());
        Freelance freelance = new Freelance();
        freelance.setFirstName("Alice");
        freelance.setLastName(" ");
        when(freelances.findById(7L)).thenReturn(Optional.of(freelance));
        assertThat(service.open("token").sharedBy()).isEqualTo("Alice");

        BillingIdentity billing = new BillingIdentity();
        billing.setLegalName("   ");
        freelance.setBilling(billing);
        assertThat(service.open("token").sharedBy()).isEqualTo("Alice");
        billing.setLegalName("Alice Martin Conseil");
        assertThat(service.open("token").sharedBy()).isEqualTo("Alice Martin Conseil");
        verify(packs, times(3)).opened(eq(pack.getId()), any());

        // ZIP sanitizes "." / ".." and deduplicates filenames cleanly
        dev.swirlit.indezy.model.ComplianceDocument d1 = new dev.swirlit.indezy.model.ComplianceDocument();
        d1.setId(4L);
        d1.setFileName("..");
        d1.setContent(new byte[]{1, 2});
        dev.swirlit.indezy.model.ComplianceDocument d2 = new dev.swirlit.indezy.model.ComplianceDocument();
        d2.setId(5L);
        d2.setFileName("document");
        d2.setContent(new byte[]{3, 4});
        pack.setDocumentIds(Set.of(4L, 5L));
        when(documents.findByIdAndFreelanceId(4L, 7L)).thenReturn(Optional.of(d1));
        when(documents.findByIdAndFreelanceId(5L, 7L)).thenReturn(Optional.of(d2));
        ComplianceDocumentService.StoredFile zipFile = service.zip("token");
        assertThat(zipFile.fileName()).isEqualTo("compliance-pack.zip");
        assertThat(zipFile.content()).isNotEmpty();

        when(freelances.findById(7L)).thenReturn(Optional.empty());
        assertThat(service.open("token").sharedBy()).isEmpty();
    }

    @Test
    void coversZipFilenameSanitizationEmptyPackAndOwnerActiveChecks() {
        CompliancePack emptyPack = pack(NOW.plusSeconds(60), null);
        emptyPack.setDocumentIds(Set.of());
        when(packs.findByTokenHash(anyString())).thenReturn(Optional.of(emptyPack));
        when(freelances.findById(7L)).thenReturn(Optional.empty());
        assertThat(service.open("tok").documents()).isEmpty();

        // ZIP with null, blank, ".", and duplicate extension filenames (kbis.pdf x3)
        dev.swirlit.indezy.model.ComplianceDocument dNull = new dev.swirlit.indezy.model.ComplianceDocument();
        dNull.setId(1L);
        dNull.setFileName(null);
        dNull.setContent(new byte[]{1});
        dev.swirlit.indezy.model.ComplianceDocument dDot = new dev.swirlit.indezy.model.ComplianceDocument();
        dDot.setId(2L);
        dDot.setFileName(".");
        dDot.setContent(new byte[]{2});
        dev.swirlit.indezy.model.ComplianceDocument dPdf1 = new dev.swirlit.indezy.model.ComplianceDocument();
        dPdf1.setId(3L);
        dPdf1.setFileName("kbis.pdf");
        dPdf1.setContent(new byte[]{3});
        dev.swirlit.indezy.model.ComplianceDocument dPdf2 = new dev.swirlit.indezy.model.ComplianceDocument();
        dPdf2.setId(4L);
        dPdf2.setFileName("kbis.pdf");
        dPdf2.setContent(new byte[]{4});
        dev.swirlit.indezy.model.ComplianceDocument dPdf3 = new dev.swirlit.indezy.model.ComplianceDocument();
        dPdf3.setId(5L);
        dPdf3.setFileName("kbis.pdf");
        dPdf3.setContent(new byte[]{5});
        emptyPack.setDocumentIds(Set.of(1L, 2L, 3L, 4L, 5L));
        when(documents.findByIdAndFreelanceId(1L, 7L)).thenReturn(Optional.of(dNull));
        when(documents.findByIdAndFreelanceId(2L, 7L)).thenReturn(Optional.of(dDot));
        when(documents.findByIdAndFreelanceId(3L, 7L)).thenReturn(Optional.of(dPdf1));
        when(documents.findByIdAndFreelanceId(4L, 7L)).thenReturn(Optional.of(dPdf2));
        when(documents.findByIdAndFreelanceId(5L, 7L)).thenReturn(Optional.of(dPdf3));
        assertThat(service.zip("tok").content()).isNotEmpty();

        // Owner active check with UserRepository wired: inactive or missing user rejects pack
        dev.swirlit.indezy.repository.UserRepository userRepo = mock(dev.swirlit.indezy.repository.UserRepository.class);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "users", userRepo);
        Freelance fl = new Freelance();
        fl.setEmail("owner@example.com");
        dev.swirlit.indezy.model.User activeUser = new dev.swirlit.indezy.model.User();
        activeUser.setEmail("owner@example.com");
        when(freelances.findById(7L)).thenReturn(Optional.of(fl));
        when(userRepo.findByEmail("owner@example.com")).thenReturn(Optional.of(activeUser));
        assertThat(service.open("tok")).isNotNull();

        activeUser.setDeletedAt(java.time.LocalDateTime.now());
        assertThatThrownBy(() -> service.open("tok")).isInstanceOf(ResourceNotFoundException.class);

        // Blank filename, expired/revoked pack in list(), and billing with null legalName
        activeUser.setDeletedAt(null);
        dev.swirlit.indezy.model.ComplianceDocument dBlank = new dev.swirlit.indezy.model.ComplianceDocument();
        dBlank.setId(6L);
        dBlank.setFileName("   ");
        dBlank.setContent(new byte[] {6});
        emptyPack.setDocumentIds(Set.of(6L));
        when(documents.findByIdAndFreelanceId(6L, 7L)).thenReturn(Optional.of(dBlank));
        assertThat(service.zip("tok").content()).isNotEmpty();

        BillingIdentity nullNameBilling = new BillingIdentity();
        nullNameBilling.setLegalName(null);
        fl.setBilling(nullNameBilling);
        fl.setFirstName("Ada");
        assertThat(service.open("tok").sharedBy()).isEqualTo("Ada");

        CompliancePack expired = pack(NOW.minusSeconds(60), null);
        when(packs.findByFreelanceIdOrderByCreatedAtDesc(7L)).thenReturn(List.of(expired));
        assertThat(service.list(7L)).singleElement().satisfies(p -> assertThat(p.active()).isFalse());
    }

    private static CompliancePack pack(Instant expiresAt, Instant revokedAt) {
        CompliancePack pack = new CompliancePack();
        pack.setFreelanceId(7L);
        pack.setRecipient("ESN");
        pack.setExpiresAt(expiresAt);
        pack.setRevokedAt(revokedAt);
        pack.setDocumentIds(Set.copyOf(Collections.singleton(4L)));
        return pack;
    }
}
