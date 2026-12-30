package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.NetworkFileDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.media.MalwareScanner;
import dev.swirlit.indezy.model.NetworkFile;
import dev.swirlit.indezy.model.enums.NetworkFileKind;
import dev.swirlit.indezy.repository.NetworkFileContentRepository;
import dev.swirlit.indezy.repository.NetworkFileRepository;
import org.junit.jupiter.api.Test;
import org.springframework.web.multipart.MultipartFile;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A network file's limits: 60 uploads a day, 50 MB each; attached once each, the member's own, 4 images and 3 documents at most. */
class NetworkFileServiceTest {

    private final NetworkFileRepository files = mock(NetworkFileRepository.class);
    private final MalwareScanner scanner = mock(MalwareScanner.class);
    private final NetworkFileService service = new NetworkFileService(mock(NetworkService.class), files, mock(NetworkFileContentRepository.class),
        mock(NetworkFileLinks.class), mock(NetworkConfidentialityService.class), scanner,
        Clock.fixed(Instant.parse("2026-12-01T10:00:00Z"), ZoneOffset.UTC), Transactions.inline());

    @Test
    void refusesAnUploadPastSixtyADayOrAnEmptyOrTooLargeFileBeforeReadingIt() throws Exception {
        MultipartFile upload = mock(MultipartFile.class);
        when(files.countByOwnerIdAndCreatedAtAfter(eq(7L), any())).thenReturn(60L);
        assertThatThrownBy(() -> service.upload(7L, upload)).isInstanceOf(InvalidStateException.class)
            .hasMessage("60 files a day at most: try again tomorrow");

        when(files.countByOwnerIdAndCreatedAtAfter(eq(7L), any())).thenReturn(59L);
        when(upload.isEmpty()).thenReturn(true);
        assertThatThrownBy(() -> service.upload(7L, upload)).hasMessage("A file holds 50 MB at most");
        when(upload.isEmpty()).thenReturn(false);
        when(upload.getSize()).thenReturn(NetworkFile.MAX_BYTES + 1L);
        assertThatThrownBy(() -> service.upload(7L, upload)).hasMessage("A file holds 50 MB at most");
        verify(upload, never()).getBytes();
        verify(scanner, never()).scan(any());
    }

    private final java.util.Map<Long, NetworkFile> storedFiles = new java.util.HashMap<>();

    @org.junit.jupiter.api.BeforeEach
    void stubBatchFindAllById() {
        when(files.findAllById(any())).thenAnswer(inv -> {
            Iterable<Long> ids = inv.getArgument(0);
            if (ids == null) {
                return List.of();
            }
            List<NetworkFile> found = new ArrayList<>();
            for (Long reqId : ids) {
                NetworkFile match = storedFiles.get(reqId);
                if (match != null) {
                    found.add(match);
                }
            }
            return found;
        });
    }

    private NetworkFile file(long id, long owner, NetworkFileKind kind) {
        NetworkFile file = new NetworkFile();
        file.setId(id);
        file.setOwnerId(owner);
        file.setKind(kind);
        storedFiles.put(id, file);
        when(files.findById(id)).thenReturn(Optional.of(file));
        return file;
    }

    @Test
    void attachesEachFileOnceInTheOrderGivenEachImageDescribed() {
        file(1L, 7L, NetworkFileKind.IMAGE);
        file(2L, 7L, NetworkFileKind.DOCUMENT);
        // The same image listed twice is attached once.
        service.attachToPost(7L, List.of(new NetworkFileDtos.Ref(1L, " Le schéma "), new NetworkFileDtos.Ref(2L, "ignoré"),
            new NetworkFileDtos.Ref(1L, "encore")), 30L);

        assertThat(files.findById(1L).orElseThrow().getPostId()).isEqualTo(30L);
        assertThat(files.findById(1L).orElseThrow().getAltText()).isEqualTo("Le schéma");
        assertThat(files.findById(1L).orElseThrow().getPosition()).isZero();
        assertThat(files.findById(2L).orElseThrow().getAltText()).isNull();
        assertThat(files.findById(2L).orElseThrow().getPosition()).isEqualTo(1);
    }

    @Test
    void refusesAnotherMembersFileAnUndescribedImageAndTooManyFiles() {
        file(3L, 8L, NetworkFileKind.DOCUMENT);
        assertThatThrownBy(() -> service.attachToPost(7L, List.of(new NetworkFileDtos.Ref(3L, null)), 30L))
            .isInstanceOf(ResourceNotFoundException.class);
        file(4L, 7L, NetworkFileKind.IMAGE);
        assertThatThrownBy(() -> service.attachToMessage(7L, List.of(new NetworkFileDtos.Ref(4L, "  ")), 40L))
            .hasMessage("Each image needs a description, for those who cannot see it");
        List<NetworkFileDtos.Ref> documents = new ArrayList<>();
        for (long id = 10; id < 14; id++) {
            file(id, 7L, NetworkFileKind.DOCUMENT);
            documents.add(new NetworkFileDtos.Ref(id, null));
        }
        assertThatThrownBy(() -> service.attachToPost(7L, documents, 30L)).hasMessage("4 images and 3 documents at most");
        // None given: nothing to attach.
        service.attachToPost(7L, List.of(), 30L);
        service.attachToHeld(7L, null, 50L);
    }

    @Test
    void uploadDiscardDraftLifecycleServeAndCleanupCoverRemainingBranches() throws Exception {
        NetworkFileContentRepository contents = mock(NetworkFileContentRepository.class);
        NetworkFileLinks links = mock(NetworkFileLinks.class);
        NetworkConfidentialityService conf = mock(NetworkConfidentialityService.class);
        Instant now = Instant.parse("2026-12-01T10:00:00Z");
        NetworkFileService svc = new NetworkFileService(mock(NetworkService.class), files, contents, links, conf,
            scanner, Clock.fixed(now, ZoneOffset.UTC), Transactions.inline());
        when(files.save(any())).thenAnswer(inv -> {
            NetworkFile f = inv.getArgument(0);
            if (f.getId() == null) {
                f.setId(55L);
            }
            return f;
        });
        when(links.url(any(), any(), any())).thenReturn("/signed/url");

        // 1. Upload valid PNG image with Windows path, long name, and quotes
        java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(4, 4, java.awt.image.BufferedImage.TYPE_INT_RGB);
        java.io.ByteArrayOutputStream png = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(img, "png", png);
        byte[] pngBytes = png.toByteArray();
        MultipartFile imgUpload = mock(MultipartFile.class);
        when(imgUpload.isEmpty()).thenReturn(false);
        when(imgUpload.getSize()).thenReturn((long) pngBytes.length);
        when(imgUpload.getBytes()).thenReturn(pngBytes);
        when(imgUpload.getOriginalFilename()).thenReturn("C:\\dir\\" + "a".repeat(210) + "\".png");
        NetworkFileDtos.Uploaded uploadedImg = svc.upload(7L, imgUpload);
        assertThat(uploadedImg.file().kind()).isEqualTo(NetworkFileKind.IMAGE);

        // 2. Upload valid PDF document (malware check -> refused vs clean with confidentiality check)
        byte[] pdfBytes;
        try (org.apache.pdfbox.pdmodel.PDDocument doc = new org.apache.pdfbox.pdmodel.PDDocument();
             java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
            doc.addPage(new org.apache.pdfbox.pdmodel.PDPage());
            doc.save(out);
            pdfBytes = out.toByteArray();
        }
        MultipartFile pdfUpload = mock(MultipartFile.class);
        when(pdfUpload.isEmpty()).thenReturn(false);
        when(pdfUpload.getSize()).thenReturn((long) pdfBytes.length);
        when(pdfUpload.getBytes()).thenReturn(pdfBytes);
        when(pdfUpload.getOriginalFilename()).thenReturn("  ");
        when(scanner.scan(pdfBytes)).thenReturn(Optional.of("EICAR"), Optional.empty());
        assertThatThrownBy(() -> svc.upload(7L, pdfUpload)).isInstanceOf(IllegalArgumentException.class);
        NetworkFileDtos.Uploaded uploadedPdf = svc.upload(7L, pdfUpload);
        assertThat(uploadedPdf.file().kind()).isEqualTo(NetworkFileKind.DOCUMENT);

        // IOException on getBytes
        MultipartFile broken = mock(MultipartFile.class);
        when(broken.isEmpty()).thenReturn(false);
        when(broken.getSize()).thenReturn(10L);
        when(broken.getBytes()).thenThrow(new java.io.IOException("io fail"));
        assertThatThrownBy(() -> svc.upload(7L, broken)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void discardDraftLifecycleServeAndCleanupCoverRemainingBranches() throws Exception {
        NetworkFileContentRepository contents = mock(NetworkFileContentRepository.class);
        NetworkFileLinks links = mock(NetworkFileLinks.class);
        NetworkConfidentialityService conf = mock(NetworkConfidentialityService.class);
        Instant now = Instant.parse("2026-12-01T10:00:00Z");
        NetworkFileService svc = new NetworkFileService(mock(NetworkService.class), files, contents, links, conf,
            scanner, Clock.fixed(now, ZoneOffset.UTC), Transactions.inline());
        when(links.url(any(), any(), any())).thenReturn("/signed/url");

        java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(4, 4, java.awt.image.BufferedImage.TYPE_INT_RGB);
        java.io.ByteArrayOutputStream png = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(img, "png", png);
        byte[] pngBytes = png.toByteArray();

        // 3. discard, attachToDraft, detachForDraft, syncDraftFiles, release, deleteFor*, for*, dropUnattached
        NetworkFile f1 = file(71L, 7L, NetworkFileKind.DOCUMENT);
        f1.setFileName("doc.pdf");
        f1.setContentType("application/pdf");
        svc.discard(7L, 71L);
        verify(contents).deleteByFileIdIn(List.of(71L));

        NetworkFile f2 = file(72L, 7L, NetworkFileKind.DOCUMENT);
        NetworkFile f3 = file(73L, 7L, NetworkFileKind.DOCUMENT);
        svc.attachToDraft(7L, List.of(new NetworkFileDtos.Ref(72L, null)), 100L);
        assertThat(f2.getDraftId()).isEqualTo(100L);
        when(files.findByDraftIdOrderByPositionAscIdAsc(100L)).thenReturn(List.of(f2, f3));
        f3.setDraftId(100L);
        svc.syncDraftFiles(7L, List.of(new NetworkFileDtos.Ref(72L, null)), 100L);
        verify(files).deleteByIdIn(List.of(73L));
        when(files.findByDraftIdOrderByPositionAscIdAsc(100L)).thenReturn(List.of(f2));
        assertThat(svc.detachForDraft(100L)).hasSize(1);
        assertThat(f2.getDraftId()).isNull();

        f2.setHeldId(200L);
        when(files.findByHeldIdOrderByPositionAscIdAsc(200L)).thenReturn(List.of(f2));
        svc.release(200L, 300L);
        assertThat(f2.getPostId()).isEqualTo(300L);
        svc.deleteForPost(300L);
        svc.deleteForMessage(400L);
        svc.deleteForHeld(200L);
        svc.deleteForDraft(100L);
        assertThat(svc.forDrafts(List.of())).isEmpty();
        assertThat(svc.forPosts(List.of())).isEmpty();
        assertThat(svc.forMessages(List.of())).isEmpty();
        when(files.findByPostIdInOrderByPositionAscIdAsc(List.of(300L))).thenReturn(List.of(f2));
        assertThat(svc.forPosts(List.of(300L))).containsKey(300L);
        assertThat(svc.view(f2).id()).isEqualTo(72L);

        when(files.unattachedBefore(any())).thenReturn(List.of(), List.of(99L));
        svc.dropUnattached();
        svc.dropUnattached();
        verify(files).deleteByIdIn(List.of(99L));

        // 4. serve(): invalid variant/sig, inactive user, preview PNG/JPEG/missing, full, Served value semantics
        long exp = now.getEpochSecond() + 300;
        assertThatThrownBy(() -> svc.serve(71L, "other", exp, "sig")).isInstanceOf(ResourceNotFoundException.class);
        when(links.valid(71L, NetworkFileLinks.FULL, exp, "bad", now)).thenReturn(false);
        assertThatThrownBy(() -> svc.serve(71L, NetworkFileLinks.FULL, exp, "bad")).isInstanceOf(ResourceNotFoundException.class);

        when(links.valid(eq(71L), any(), eq(exp), eq("ok"), eq(now))).thenReturn(true);
        dev.swirlit.indezy.repository.UserRepository userRepo = mock(dev.swirlit.indezy.repository.UserRepository.class);
        svc.setUsers(userRepo);
        when(userRepo.findById(7L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> svc.serve(71L, NetworkFileLinks.FULL, exp, "ok")).isInstanceOf(ResourceNotFoundException.class);

        dev.swirlit.indezy.model.User active = new dev.swirlit.indezy.model.User();
        active.setId(7L);
        when(userRepo.findById(7L)).thenReturn(Optional.of(active));
        dev.swirlit.indezy.model.NetworkFileContent fc = new dev.swirlit.indezy.model.NetworkFileContent();
        fc.setContent(new byte[] {1, 2});
        when(contents.findById(71L)).thenReturn(Optional.of(fc));
        assertThatThrownBy(() -> svc.serve(71L, NetworkFileLinks.PREVIEW, exp, "ok")).isInstanceOf(ResourceNotFoundException.class);

        fc.setPreview(pngBytes);
        NetworkFileService.Served pngPrev = svc.serve(71L, NetworkFileLinks.PREVIEW, exp, "ok");
        assertThat(pngPrev.contentType()).isEqualTo("image/png");
        fc.setPreview(new byte[] {(byte) 0xFF, (byte) 0xD8, 1, 2, 3});
        assertThat(svc.serve(71L, NetworkFileLinks.PREVIEW, exp, "ok").contentType()).isEqualTo("image/jpeg");

        NetworkFileService.Served full = svc.serve(71L, NetworkFileLinks.FULL, exp, "ok");
        assertThat(full).isEqualTo(new NetworkFileService.Served("doc.pdf", "application/pdf", new byte[] {1, 2}, true, 300));
        assertThat(full.hashCode()).isEqualTo(new NetworkFileService.Served("doc.pdf", "application/pdf", new byte[] {1, 2}, true, 300).hashCode());
        assertThat(full.toString()).contains("doc.pdf");
    }

    @Test
    void coversServedEqualsDiscardAttachGuardsSyncDraftNullAndPngMagicEdgeCases() throws Exception {
        NetworkFileContentRepository contents = mock(NetworkFileContentRepository.class);
        NetworkFileLinks links = mock(NetworkFileLinks.class);
        NetworkConfidentialityService conf = mock(NetworkConfidentialityService.class);
        Instant now = Instant.parse("2026-12-01T10:00:00Z");
        NetworkFileService svc = new NetworkFileService(mock(NetworkService.class), files, contents, links, conf,
            scanner, Clock.fixed(now, ZoneOffset.UTC), Transactions.inline());
        when(links.url(any(), any(), any())).thenReturn("/signed/url");

        // 1. Served.equals every field mismatch
        NetworkFileService.Served base = new NetworkFileService.Served("a.pdf", "application/pdf", new byte[] {1, 2}, true, 60);
        assertThat(base).isNotEqualTo("other");
        assertThat(base).isNotEqualTo(new NetworkFileService.Served("a.pdf", "application/pdf", new byte[] {1, 2}, false, 60));
        assertThat(base).isNotEqualTo(new NetworkFileService.Served("a.pdf", "application/pdf", new byte[] {1, 2}, true, 99));
        assertThat(base).isNotEqualTo(new NetworkFileService.Served("b.pdf", "application/pdf", new byte[] {1, 2}, true, 60));
        assertThat(base).isNotEqualTo(new NetworkFileService.Served("a.pdf", "text/plain", new byte[] {1, 2}, true, 60));
        assertThat(base).isNotEqualTo(new NetworkFileService.Served("a.pdf", "application/pdf", new byte[] {9, 9}, true, 60));

        // 2. discard rejects foreign owner & already-attached; attach rejects already-attached owned file
        NetworkFile foreign = file(80L, 99L, NetworkFileKind.DOCUMENT);
        assertThatThrownBy(() -> svc.discard(7L, foreign.getId())).isInstanceOf(ResourceNotFoundException.class);
        NetworkFile attached = file(81L, 7L, NetworkFileKind.DOCUMENT);
        attached.setPostId(10L);
        assertThatThrownBy(() -> svc.discard(7L, attached.getId())).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> svc.attachToPost(7L, List.of(new NetworkFileDtos.Ref(81L, null)), 20L))
            .isInstanceOf(ResourceNotFoundException.class);

        // 3. syncDraftFiles with null refs (drops all) and with all existing kept (toDrop empty)
        NetworkFile fKeep = file(82L, 7L, NetworkFileKind.DOCUMENT);
        fKeep.setDraftId(50L);
        when(files.findByDraftIdOrderByPositionAscIdAsc(50L)).thenReturn(List.of(fKeep));
        svc.syncDraftFiles(7L, List.of(new NetworkFileDtos.Ref(82L, null)), 50L);
        assertThat(fKeep.getDraftId()).isEqualTo(50L);
        svc.syncDraftFiles(7L, null, 50L);
        verify(files).deleteByIdIn(List.of(82L));

        // 4. upload with null filename & dot-only filename (".pdf" -> "file.pdf")
        byte[] pdfBytes;
        try (org.apache.pdfbox.pdmodel.PDDocument doc = new org.apache.pdfbox.pdmodel.PDDocument();
             java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
            doc.addPage(new org.apache.pdfbox.pdmodel.PDPage());
            doc.save(out);
            pdfBytes = out.toByteArray();
        }
        when(files.save(any())).thenAnswer(inv -> {
            NetworkFile saved = inv.getArgument(0);
            saved.setId(85L);
            return saved;
        });
        when(scanner.scan(pdfBytes)).thenReturn(Optional.empty());
        MultipartFile nullNamePdf = mock(MultipartFile.class);
        when(nullNamePdf.isEmpty()).thenReturn(false);
        when(nullNamePdf.getSize()).thenReturn((long) pdfBytes.length);
        when(nullNamePdf.getBytes()).thenReturn(pdfBytes);
        when(nullNamePdf.getOriginalFilename()).thenReturn(null, ".pdf");
        assertThat(svc.upload(7L, nullNamePdf).file().name()).isEqualTo("file.pdf");
        assertThat(svc.upload(7L, nullNamePdf).file().name()).isEqualTo("file.pdf");

        // 5. serve() with users==null and isPng() partial magic byte mismatches (short, bad byte 1/2/3)
        NetworkFile fPrev = file(86L, 7L, NetworkFileKind.DOCUMENT);
        fPrev.setFileName("doc.pdf");
        fPrev.setContentType("application/pdf");
        long exp = now.getEpochSecond() + 120;
        when(links.valid(86L, NetworkFileLinks.PREVIEW, exp, "sig", now)).thenReturn(true);
        dev.swirlit.indezy.model.NetworkFileContent fc = new dev.swirlit.indezy.model.NetworkFileContent();
        fc.setContent(new byte[] {1});
        when(contents.findById(86L)).thenReturn(Optional.of(fc));
        for (byte[] nonPng : new byte[][] {
            {1, 2},
            {(byte) 0x89, 'X', 'N', 'G', 0},
            {(byte) 0x89, 'P', 'X', 'G', 0},
            {(byte) 0x89, 'P', 'N', 'X', 0}
        }) {
            fc.setPreview(nonPng);
            assertThat(svc.serve(86L, NetworkFileLinks.PREVIEW, exp, "sig").contentType()).isEqualTo("image/jpeg");
        }
    }
}
