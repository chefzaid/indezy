package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.ai.ProfileImportAiService;
import dev.swirlit.indezy.exception.FieldRejectedException;
import dev.swirlit.indezy.service.LinkedInProfileImport;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProfileImportControllerTest {

    private final ProfileImportController controller = new ProfileImportController(
        Clock.fixed(Instant.parse("2026-06-15T10:00:00Z"), ZoneOffset.UTC));

    @Test
    void validatesCvAndLinkedInFileSizesAndRoutesPdfVsZip() throws IOException {
        MockMultipartFile hugeCv = new MockMultipartFile("file", "cv.pdf", "application/pdf",
            new byte[ProfileImportAiService.FILE_MAX_BYTES + 1]);
        assertThatThrownBy(() -> controller.cv(hugeCv)).isInstanceOf(IllegalArgumentException.class);

        byte[] pdfBytes;
        try (PDDocument doc = new PDDocument()) {
            doc.addPage(new PDPage());
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.save(out);
            pdfBytes = out.toByteArray();
        }
        // Empty PDF fails text check inside ProfileImportAiService -> exercises cv() path past size guard
        MockMultipartFile smallPdf = new MockMultipartFile("file", "cv.pdf", "application/pdf", pdfBytes);
        assertThatThrownBy(() -> controller.cv(smallPdf)).isInstanceOf(FieldRejectedException.class);

        // LinkedIn: empty and > 20 MB rejected
        MockMultipartFile empty = new MockMultipartFile("file", "li.zip", "application/zip", new byte[0]);
        assertThatThrownBy(() -> controller.linkedin(empty)).isInstanceOf(IllegalArgumentException.class);

        MockMultipartFile hugeLi = new MockMultipartFile("file", "li.zip", "application/zip",
            new byte[LinkedInProfileImport.MAX_BYTES + 1]);
        assertThatThrownBy(() -> controller.linkedin(hugeLi)).isInstanceOf(IllegalArgumentException.class);

        // LinkedIn PDF magic bytes route to LinkedInProfilePdf (blank PDF rejected as non-LinkedIn)
        MockMultipartFile liPdf = new MockMultipartFile("file", "profile.pdf", "application/pdf", pdfBytes);
        assertThatThrownBy(() -> controller.linkedin(liPdf)).isInstanceOf(FieldRejectedException.class);

        // LinkedIn ZIP archive routes to LinkedInProfileImport
        ByteArrayOutputStream zipOut = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(zipOut)) {
            zos.putNextEntry(new ZipEntry("Profile.csv"));
            zos.write("First Name,Last Name,Headline,Summary\nAda,Lovelace,Architect,Bio\n".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        MockMultipartFile liZip = new MockMultipartFile("file", "export.zip", "application/zip", zipOut.toByteArray());
        ProfileImportAiService.Reading reading = controller.linkedin(liZip);
        assertThat(reading.position()).isEqualTo("Architect");

        // Short 3-byte non-PDF content and partial %PDF prefixes route to ZIP reader
        for (byte[] sample : new byte[][] {
            {'%', 'P', 'D'},
            {'%', 'X', 'X', 'X', 'X'},
            {'%', 'P', 'X', 'X', 'X'},
            {'%', 'P', 'D', 'X', 'X'}
        }) {
            MockMultipartFile nonPdf = new MockMultipartFile("file", "x.bin", "application/octet-stream", sample);
            assertThatThrownBy(() -> controller.linkedin(nonPdf))
                .isInstanceOfAny(IllegalArgumentException.class, FieldRejectedException.class);
        }
    }
}
