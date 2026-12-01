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

    private NetworkFile file(long id, long owner, NetworkFileKind kind) {
        NetworkFile file = new NetworkFile();
        file.setId(id);
        file.setOwnerId(owner);
        file.setKind(kind);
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
}
