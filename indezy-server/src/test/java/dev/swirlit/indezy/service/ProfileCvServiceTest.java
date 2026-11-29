package dev.swirlit.indezy.service;

import dev.swirlit.indezy.exception.FieldRejectedException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.media.MalwareScanner;
import dev.swirlit.indezy.model.ProfileCv;
import dev.swirlit.indezy.repository.ProfileCvRepository;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The CV kept in the profile: a PDF, Word or OpenDocument file of 10 MB at most, clean, its name cleaned of a path; one per
 * workspace, replaced by the next, read back and removed.
 */
class ProfileCvServiceTest {

    private final ProfileCvRepository cvs = mock(ProfileCvRepository.class);
    private final MalwareScanner scanner = mock(MalwareScanner.class);
    private final ProfileCvService service = new ProfileCvService(cvs, scanner, Transactions.inline());

    @BeforeEach
    void setUp() {
        when(scanner.scan(any())).thenReturn(Optional.empty());
        when(cvs.findByFreelanceId(3L)).thenReturn(Optional.empty());
        when(cvs.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    private static byte[] pdf() throws IOException {
        try (PDDocument document = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            document.addPage(new PDPage());
            document.save(out);
            return out.toByteArray();
        }
    }

    @Test
    void keepsAPdfItsNameCleanedAndReplacesTheOneKept() throws IOException {
        assertThat(service.keep(3L, "C:\\Users\\lea\\CV \"Léa\".pdf", pdf()).fileName()).isEqualTo("CV Léa.pdf");
        assertThat(service.keep(3L, null, pdf()).fileName()).isEqualTo("cv.pdf");
        assertThat(service.keep(3L, "dossier/", pdf()).fileName()).isEqualTo("cv.pdf");
        assertThat(service.keep(3L, "x".repeat(300) + ".pdf", pdf()).fileName()).isEqualTo("x".repeat(196) + ".pdf");

        ProfileCv kept = new ProfileCv();
        kept.setFreelanceId(4L);
        kept.setFileName("ancien.pdf");
        when(cvs.findByFreelanceId(4L)).thenReturn(Optional.of(kept));
        assertThat(service.keep(4L, "nouveau.pdf", pdf()).fileName()).isEqualTo("nouveau.pdf");
        assertThat(kept.getFileName()).isEqualTo("nouveau.pdf");
        assertThat(kept.getContentType()).isEqualTo("application/pdf");
        assertThat(service.info(4L)).hasValueSatisfying(info -> assertThat(info.fileName()).isEqualTo("nouveau.pdf"));
        assertThat(service.file(4L)).isSameAs(kept);
        service.remove(4L);
        verify(cvs).delete(kept);
    }

    @Test
    void refusesAnEmptyOrTooLargeFileWhatIsNotADocumentAndMalware() throws IOException {
        assertThatThrownBy(() -> service.keep(3L, "cv.pdf", new byte[0])).isInstanceOf(FieldRejectedException.class)
            .hasMessageContaining("10 MB");
        assertThatThrownBy(() -> service.keep(3L, "cv.pdf", new byte[ProfileCv.MAX_BYTES + 1])).hasMessageContaining("10 MB");
        assertThatThrownBy(() -> service.keep(3L, "cv.txt", "Léa Martin, développeuse".getBytes(StandardCharsets.UTF_8)))
            .hasMessageContaining("PDF, Word");
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB), "png", png);
        assertThatThrownBy(() -> service.keep(3L, "photo.png", png.toByteArray())).hasMessageContaining("PDF, Word");

        byte[] infected = pdf();
        when(scanner.scan(infected)).thenReturn(Optional.of("Eicar-Test-Signature"));
        assertThatThrownBy(() -> service.keep(3L, "cv.pdf", infected)).hasMessage(MalwareScanner.refusal("Eicar-Test-Signature"));
        verify(cvs, never()).saveAndFlush(any());

        assertThat(service.info(3L)).isEmpty();
        assertThatThrownBy(() -> service.file(3L)).isInstanceOf(ResourceNotFoundException.class).hasMessage("No CV kept");
        service.remove(3L);
        verify(cvs, never()).delete(any());
    }
}
