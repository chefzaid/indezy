package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.CvProfileDtos;
import dev.swirlit.indezy.dto.CvShareDtos;
import dev.swirlit.indezy.dto.DossierDto;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.CvShare;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.DossierFormat;
import dev.swirlit.indezy.model.enums.DossierLayout;
import dev.swirlit.indezy.repository.CvShareRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.util.Tokens;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CvShareServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-20T12:00:00Z");

    private final CvShareRepository shares = mock(CvShareRepository.class);
    private final CvProfileService profiles = mock(CvProfileService.class);
    private final CvAuditService audits = mock(CvAuditService.class);
    private final CvVersionService versions = mock(CvVersionService.class);
    private final Transactions transactions = mock(Transactions.class);
    private final UserRepository users = mock(UserRepository.class);

    private CvShareService service;

    @BeforeEach
    void setUp() {
        service = new CvShareService(shares, profiles, audits, versions, Clock.fixed(NOW, ZoneOffset.UTC), transactions);
        service.setUsers(users);
        when(transactions.read(any())).thenAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get());
        when(transactions.write(any())).thenAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get());
    }

    private static CvProfileDtos.Profile profile(Long id, String name, boolean archived) {
        return new CvProfileDtos.Profile(id, name, false, DocumentLanguage.FR, null, null, null, null, null,
            null, null, archived, null, null, false, List.of(), null, null, 0L, true, true, true, true, 0);
    }

    @Test
    void createValidatesExclusiveTargetArchivedLimitAndAnonymousLeaks() {
        // Both null or both non-null rejected
        assertThatThrownBy(() -> service.create(1L, 7L,
            new CvShareDtos.ShareRequest(null, "Recruiter", DossierLayout.NAMED, 7, null)))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.create(1L, 7L,
            new CvShareDtos.ShareRequest(1L, "Recruiter", DossierLayout.NAMED, 7, 2L)))
            .isInstanceOf(IllegalArgumentException.class);

        // Archived profile rejected
        when(profiles.list(7L)).thenReturn(List.of(profile(10L, "Old", true)));
        assertThatThrownBy(() -> service.create(1L, 7L,
            new CvShareDtos.ShareRequest(10L, "Recruiter", DossierLayout.NAMED, 7, null)))
            .isInstanceOf(InvalidStateException.class);

        // Version share with anonymous leak rejected
        CvVersionService.Version ver = new CvVersionService.Version(20L, 5L, "Tailored", DocumentLanguage.EN, null, null, List.of());
        when(versions.find(7L, 20L)).thenReturn(ver);
        when(shares.findByFreelanceIdOrderByCreatedAtDescIdDesc(7L)).thenReturn(List.of());
        DossierDto dossier = mock(DossierDto.class);
        when(versions.shapedDossier(1L, 7L, 20L, DossierLayout.ANONYMOUS)).thenReturn(dossier);
        when(audits.leaks(1L, 7L, dossier)).thenReturn(List.of("Alice"));
        assertThatThrownBy(() -> service.create(1L, 7L,
            new CvShareDtos.ShareRequest(null, "Recruiter", DossierLayout.ANONYMOUS, null, 20L)))
            .isInstanceOf(InvalidStateException.class);

        // Clean version share succeeds with default layout & days
        when(shares.save(any())).thenAnswer(inv -> {
            CvShare s = inv.getArgument(0);
            s.setId(99L);
            return s;
        });
        CvShareDtos.CreatedShare created = service.create(1L, 7L,
            new CvShareDtos.ShareRequest(null, "  Acme  ", null, null, 20L));
        assertThat(created.share().versionId()).isEqualTo(20L);
        assertThat(created.share().layout()).isEqualTo(DossierLayout.NAMED);
        assertThat(created.token()).isNotBlank();
    }

    @Test
    void revokeAndDeleteCoverAlreadyRevokedVersionNamesAndActiveGuard() {
        CvShare versionShare = new CvShare();
        versionShare.setId(5L);
        versionShare.setVersionId(20L);
        versionShare.setExpiresAt(NOW.plusSeconds(3600));
        versionShare.setRevokedAt(NOW.minusSeconds(60));
        when(shares.findByIdAndFreelanceId(5L, 7L)).thenReturn(Optional.of(versionShare));
        when(versions.named(7L)).thenReturn(Map.of(20L, new CvVersionService.Named("Tailored", 9L)));

        // Already revoked stays at original revokedAt and resolves version name
        CvShareDtos.Share revoked = service.revoke(7L, 5L);
        assertThat(revoked.revokedAt()).isEqualTo(NOW.minusSeconds(60));
        assertThat(revoked.profileName()).isEqualTo("Tailored");
        assertThat(revoked.projectId()).isEqualTo(9L);

        // Delete active non-archived profile share rejected
        CvShare activeProfileShare = new CvShare();
        activeProfileShare.setId(6L);
        activeProfileShare.setProfileId(10L);
        activeProfileShare.setExpiresAt(NOW.plusSeconds(3600));
        when(shares.findByIdAndFreelanceId(6L, 7L)).thenReturn(Optional.of(activeProfileShare));
        when(profiles.list(7L)).thenReturn(List.of(profile(10L, "Main", false)));
        assertThatThrownBy(() -> service.delete(7L, 6L)).isInstanceOf(InvalidStateException.class);

        // Delete expired profile share succeeds
        activeProfileShare.setExpiresAt(NOW.minusSeconds(10));
        service.delete(7L, 6L);
        verify(shares).delete(activeProfileShare);

        // Delete share whose profile was archived (or missing) succeeds even if unrevoked & unexpired
        CvShare archivedShare = new CvShare();
        archivedShare.setId(7L);
        archivedShare.setProfileId(11L);
        archivedShare.setExpiresAt(NOW.plusSeconds(3600));
        when(shares.findByIdAndFreelanceId(7L, 7L)).thenReturn(Optional.of(archivedShare));
        when(profiles.list(7L)).thenReturn(List.of(profile(11L, "Archived", true)));
        service.delete(7L, 7L);
        verify(shares).delete(archivedShare);

        // Delete revoked version share succeeds (profileId == null)
        service.delete(7L, 5L);
        verify(shares).delete(versionShare);
    }

    @Test
    void openFileAndListCoverPreviewDownloadGoneVersionOwnerActiveAndNullMetadata() {
        String token = "raw-token-123";
        String hash = Tokens.sha256Hex(token);

        // Blank/null tokens rejected
        assertThatThrownBy(() -> service.open(null)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.open("   ")).isInstanceOf(ResourceNotFoundException.class);

        User activeUser = new User();
        activeUser.setId(1L);
        User disabledUser = new User();
        disabledUser.setId(2L);
        disabledUser.setDisabledAt(LocalDateTime.of(2026, 1, 1, 0, 0));
        when(users.findById(1L)).thenReturn(Optional.of(activeUser));
        when(users.findById(2L)).thenReturn(Optional.of(disabledUser));

        // Inactive owner or null userId rejected
        CvShare inactiveOwnerShare = new CvShare();
        inactiveOwnerShare.setId(1L);
        inactiveOwnerShare.setUserId(2L);
        inactiveOwnerShare.setExpiresAt(NOW.plusSeconds(3600));
        when(shares.findByTokenHash(hash)).thenReturn(Optional.of(inactiveOwnerShare));
        assertThatThrownBy(() -> service.open(token)).isInstanceOf(ResourceNotFoundException.class);

        inactiveOwnerShare.setUserId(null);
        assertThatThrownBy(() -> service.open(token)).isInstanceOf(ResourceNotFoundException.class);

        // Gone version maps ResourceNotFoundException to generic "Link invalid or expired"
        CvShare verShare = new CvShare();
        verShare.setId(2L);
        verShare.setUserId(1L);
        verShare.setFreelanceId(7L);
        verShare.setVersionId(20L);
        verShare.setLayout(DossierLayout.NAMED);
        verShare.setExpiresAt(NOW.plusSeconds(3600));
        when(shares.findByTokenHash(hash)).thenReturn(Optional.of(verShare));
        when(versions.find(7L, 20L)).thenThrow(new ResourceNotFoundException("gone"));
        assertThatThrownBy(() -> service.open(token)).isInstanceOf(ResourceNotFoundException.class)
            .hasMessage("Link invalid or expired");

        // Preview=true on version share does not call shares.downloaded
        CvVersionService.Version ver = new CvVersionService.Version(20L, 5L, "Tailored", DocumentLanguage.EN, null, null, List.of());
        doReturn(ver).when(versions).find(7L, 20L);
        ActivityReportService.PdfFile pdf = new ActivityReportService.PdfFile("cv.pdf", new byte[] {1});
        when(versions.file(1L, 7L, 20L, DossierLayout.NAMED, DossierFormat.PDF)).thenReturn(pdf);
        assertThat(service.file(token, DossierFormat.PDF, true)).isEqualTo(pdf);
        verify(shares, never()).downloaded(2L);

        // 2-arg file(token, format) delegates with preview=false and increments download count
        assertThat(service.file(token, DossierFormat.PDF)).isEqualTo(pdf);
        verify(shares).downloaded(2L);

        // Preview=true on profile share uses publicFile; preview=false uses file; archived/non-matching profile -> 404
        CvShare profShare = new CvShare();
        profShare.setId(3L);
        profShare.setUserId(1L);
        profShare.setFreelanceId(7L);
        profShare.setProfileId(10L);
        profShare.setLayout(DossierLayout.NAMED);
        profShare.setExpiresAt(NOW.plusSeconds(3600));
        when(shares.findByTokenHash(hash)).thenReturn(Optional.of(profShare));
        when(profiles.list(7L)).thenReturn(List.of(profile(999L, "Other", false), profile(10L, "Main", false)));
        when(profiles.publicFile(1L, 7L, 10L, DossierLayout.NAMED, null, DossierFormat.PDF)).thenReturn(pdf);
        when(profiles.file(1L, 7L, 10L, DossierLayout.NAMED, null, DossierFormat.DOCX)).thenReturn(pdf);
        assertThat(service.file(token, DossierFormat.PDF, true)).isEqualTo(pdf);
        assertThat(service.file(token, DossierFormat.DOCX, false)).isEqualTo(pdf);

        // Revoked & expired shares rejected by valid()
        profShare.setRevokedAt(NOW.minusSeconds(10));
        assertThatThrownBy(() -> service.open(token)).isInstanceOf(ResourceNotFoundException.class);
        profShare.setRevokedAt(null);
        profShare.setExpiresAt(NOW.minusSeconds(10));
        assertThatThrownBy(() -> service.open(token)).isInstanceOf(ResourceNotFoundException.class);
        profShare.setExpiresAt(NOW.plusSeconds(3600));

        when(profiles.list(7L)).thenReturn(List.of(profile(10L, "Main", true)));
        assertThatThrownBy(() -> service.open(token)).isInstanceOf(ResourceNotFoundException.class);

        // ownerActive returns true when UserRepository is not injected
        service.setUsers(null);
        when(profiles.list(7L)).thenReturn(List.of(profile(10L, "Main", false)));
        DossierDto dossier = mock(DossierDto.class);
        when(profiles.shapedDossier(1L, 7L, 10L, DossierLayout.NAMED)).thenReturn(dossier);
        assertThat(service.open(token).language()).isEqualTo(DocumentLanguage.FR);

        // list with missing version entry + archived profile share
        CvShare orphanVersion = new CvShare();
        orphanVersion.setId(4L);
        orphanVersion.setVersionId(999L);
        orphanVersion.setExpiresAt(NOW.minusSeconds(10));
        when(shares.findByFreelanceIdOrderByCreatedAtDescIdDesc(7L)).thenReturn(List.of(orphanVersion, profShare));
        when(versions.named(7L)).thenReturn(Map.of());
        when(profiles.list(7L)).thenReturn(List.of(profile(10L, "Main", true)));
        List<CvShareDtos.Share> listed = service.list(7L);
        assertThat(listed).hasSize(2);
        assertThat(listed.get(0).profileName()).isNull();
        assertThat(listed.get(1).active()).isFalse();
    }
}
