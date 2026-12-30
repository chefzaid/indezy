package dev.swirlit.indezy.service;

import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.media.MalwareScanner;
import dev.swirlit.indezy.model.BillingIdentity;
import dev.swirlit.indezy.model.DocumentTermsFile;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.repository.DocumentTermsFileRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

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
 * The terms and conditions appended to quotes: only a PDF of 5 MB and 20 pages at most, clean and opened without a
 * password, its name cleaned of a path; taken off the quotes to come, and read back by its id.
 */
class DocumentTermsServiceTest {

    private final FreelanceRepository freelances = mock(FreelanceRepository.class);
    private final DocumentTermsFileRepository files = mock(DocumentTermsFileRepository.class);
    private final MalwareScanner scanner = mock(MalwareScanner.class);
    private final DocumentTermsService service = new DocumentTermsService(freelances, files, scanner, Transactions.inline());
    private final Freelance freelance = new Freelance();

    @BeforeEach
    void setUp() {
        freelance.setId(3L);
        when(freelances.findById(3L)).thenReturn(Optional.of(freelance));
        when(freelances.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(scanner.scan(any())).thenReturn(Optional.empty());
        when(files.save(any())).thenAnswer(invocation -> {
            DocumentTermsFile file = invocation.getArgument(0);
            file.setId(40L);
            return file;
        });
    }

    private static byte[] pdf(int pages, String ownerPassword) throws IOException {
        try (PDDocument document = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (int i = 0; i < pages; i++) {
                document.addPage(new PDPage());
            }
            if (ownerPassword != null) {
                StandardProtectionPolicy policy = new StandardProtectionPolicy(ownerPassword, ownerPassword, new AccessPermission());
                policy.setEncryptionKeyLength(128);
                document.protect(policy);
            }
            document.save(out);
            return out.toByteArray();
        }
    }

    @Test
    void keepsAPdfForTheQuotesToComeItsNameCleaned() throws IOException {
        var saved = service.upload(3L, "C:\\Users\\lea\\Documents\\CGV \"2027\".pdf", pdf(2, null));

        ArgumentCaptor<DocumentTermsFile> file = ArgumentCaptor.forClass(DocumentTermsFile.class);
        verify(files).save(file.capture());
        assertThat(file.getValue().getFileName()).isEqualTo("CGV 2027.pdf");
        assertThat(file.getValue().getPages()).isEqualTo(2);
        assertThat(saved.quoteTermsFileId()).isEqualTo(40L);
        assertThat(freelance.getBilling().getQuoteTermsFileId()).isEqualTo(40L);

        service.upload(3L, null, pdf(1, null));
        service.upload(3L, "   ", pdf(1, null));
        service.upload(3L, "dossier/", pdf(1, null));
        service.upload(3L, "x".repeat(300) + ".pdf", pdf(1, null));
        verify(files, org.mockito.Mockito.times(5)).save(file.capture());
        assertThat(file.getAllValues().subList(2, 6)).extracting(DocumentTermsFile::getFileName)
            .containsExactly("cgv.pdf", "cgv.pdf", "cgv.pdf", "x".repeat(196) + ".pdf");
    }

    @Test
    void refusesWhatIsNotACleanPdfOfTwentyPagesAtMostOpenedWithoutAPassword() throws IOException {
        assertThatThrownBy(() -> service.upload(3L, "cgv.pdf", new byte[0])).hasMessage("Terms and conditions hold 5 MB at most");
        assertThatThrownBy(() -> service.upload(3L, "cgv.pdf", new byte[DocumentTermsFile.MAX_BYTES + 1]))
            .hasMessage("Terms and conditions hold 5 MB at most");
        assertThatThrownBy(() -> service.upload(3L, "cgv.txt", "Conditions générales".getBytes(StandardCharsets.UTF_8)))
            .hasMessage("Send the terms and conditions as a PDF");
        // Non-PDF allowed document (DOCX) rejected as not a PDF
        ByteArrayOutputStream docx = new ByteArrayOutputStream();
        try (java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(docx)) {
            zip.putNextEntry(new java.util.zip.ZipEntry("[Content_Types].xml"));
            zip.write("<Types/>".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new java.util.zip.ZipEntry("word/document.xml"));
            zip.write("<w:document/>".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        assertThatThrownBy(() -> service.upload(3L, "cgv.docx", docx.toByteArray()))
            .hasMessage("Send the terms and conditions as a PDF");
        assertThatThrownBy(() -> service.upload(3L, "cgv.pdf", "%PDF-1.7 broken".getBytes(StandardCharsets.UTF_8)))
            .hasMessage("This PDF cannot be opened: send it without a password");
        assertThatThrownBy(() -> service.upload(3L, "cgv.pdf", pdf(1, "secret")))
            .hasMessage("This PDF cannot be opened: send it without a password");
        // Owner-password-only encrypted PDF (empty user password opens, then document.isEncrypted() triggers)
        ByteArrayOutputStream ownerEncrypted = new ByteArrayOutputStream();
        try (PDDocument enc = new PDDocument()) {
            enc.addPage(new PDPage());
            StandardProtectionPolicy policy = new StandardProtectionPolicy("owner", "", new AccessPermission());
            policy.setEncryptionKeyLength(128);
            enc.protect(policy);
            enc.save(ownerEncrypted);
        }
        assertThatThrownBy(() -> service.upload(3L, "cgv.pdf", ownerEncrypted.toByteArray()))
            .hasMessage("This PDF is protected: save it without a password");
        // Scripted PDF rejected
        ByteArrayOutputStream scripted = new ByteArrayOutputStream();
        try (PDDocument jsDoc = new PDDocument()) {
            jsDoc.addPage(new PDPage());
            jsDoc.getDocumentCatalog().setOpenAction(new org.apache.pdfbox.pdmodel.interactive.action.PDActionJavaScript("app.alert(1);"));
            jsDoc.save(scripted);
        }
        assertThatThrownBy(() -> service.upload(3L, "cgv.pdf", scripted.toByteArray()))
            .hasMessage("This PDF runs scripts or actions: save it without them");
        // 0-page PDF rejected
        assertThatThrownBy(() -> service.upload(3L, "cgv.pdf", pdf(0, null)))
            .hasMessage("Terms and conditions run 20 pages at most");
        assertThatThrownBy(() -> service.upload(3L, "cgv.pdf", pdf(DocumentTermsFile.MAX_PAGES + 1, null)))
            .hasMessage("Terms and conditions run 20 pages at most");

        byte[] infected = pdf(1, null);
        when(scanner.scan(infected)).thenReturn(Optional.of("Eicar-Test-Signature"));
        assertThatThrownBy(() -> service.upload(3L, "cgv.pdf", infected)).hasMessage(MalwareScanner.refusal("Eicar-Test-Signature"));
        verify(files, never()).save(any());
    }

    @Test
    void takesTheFileOffTheQuotesToComeAndReadsItBack() {
        assertThat(service.remove(3L).quoteTermsFileId()).isNull();
        BillingIdentity billing = new BillingIdentity();
        billing.setQuoteTermsFileId(40L);
        freelance.setBilling(billing);
        service.remove(3L);
        assertThat(billing.getQuoteTermsFileId()).isNull();
        when(freelances.findById(9L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.remove(9L)).isInstanceOf(ResourceNotFoundException.class);

        DocumentTermsFile file = new DocumentTermsFile();
        file.setContent(new byte[] {1, 2});
        when(files.findById(40L)).thenReturn(Optional.of(file));
        when(files.findByIdAndFreelanceId(40L, 3L)).thenReturn(Optional.of(file));
        assertThat(service.content(40L)).contains(new byte[] {1, 2});
        assertThat(service.content(null)).isEmpty();
        assertThat(service.content(41L)).isEmpty();
        assertThat(service.get(3L, 40L)).isSameAs(file);
        assertThatThrownBy(() -> service.get(4L, 40L)).isInstanceOf(ResourceNotFoundException.class).hasMessage("File not found");
    }
}
