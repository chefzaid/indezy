package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.DocumentTemplateDto;
import dev.swirlit.indezy.exception.FieldRejectedException;
import dev.swirlit.indezy.media.MalwareScanner;
import dev.swirlit.indezy.model.DocumentTemplate;
import dev.swirlit.indezy.model.enums.DocumentTemplateKind;
import dev.swirlit.indezy.pdf.DocxTemplateTest;
import dev.swirlit.indezy.pdf.PdfFormTemplateTest;
import dev.swirlit.indezy.repository.DocumentTemplateRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A Word template or a fillable PDF form for invoices and quotes: read, scanned, kept in place of the kind's former one. */
class DocumentTemplateServiceTest {

    private final DocumentTemplateRepository templates = mock(DocumentTemplateRepository.class);
    private final MalwareScanner scanner = mock(MalwareScanner.class);
    private final DocumentTemplateService service = new DocumentTemplateService(templates, scanner, Transactions.inline());

    @BeforeEach
    void setUp() {
        when(scanner.scan(any())).thenReturn(Optional.empty());
        when(templates.findByFreelanceIdAndKind(any(), any())).thenReturn(Optional.empty());
        when(templates.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    private DocumentTemplate saved() {
        ArgumentCaptor<DocumentTemplate> saved = ArgumentCaptor.forClass(DocumentTemplate.class);
        verify(templates).saveAndFlush(saved.capture());
        return saved.getValue();
    }

    @Test
    void keepsAWordTemplateUnderItsNameMadeSafe() throws IOException {
        DocumentTemplateDto dto = service.upload(7L, DocumentTemplateKind.INVOICE, "C:\\Modèles\\fac\"ture.docx", DocxTemplateTest.template());

        assertThat(saved().getFileName()).isEqualTo("facture.docx");
        assertThat(saved().getFreelanceId()).isEqualTo(7L);
        assertThat(dto.kind()).isEqualTo(DocumentTemplateKind.INVOICE);
        assertThat(dto.found()).isNotEmpty();
    }

    @Test
    void namesATemplateWithoutANameForWhatItIs() throws IOException {
        service.upload(7L, DocumentTemplateKind.INVOICE, " ", DocxTemplateTest.template());
        assertThat(saved().getFileName()).isEqualTo("modele.docx");
    }

    @Test
    void namesAPdfFormWithoutANameAsAPdf() throws IOException {
        service.upload(7L, DocumentTemplateKind.QUOTE, "\"", PdfFormTemplateTest.form(List.of("quote.number", "client.name")));
        assertThat(saved().getFileName()).isEqualTo("modele.pdf");
    }

    @Test
    void replacesTheKindsFormerTemplate() throws IOException {
        DocumentTemplate former = new DocumentTemplate();
        former.setId(4L);
        former.setFileName("ancien.docx");
        former.setContent(new byte[] {1, 2, 3});
        when(templates.findByFreelanceIdAndKind(7L, DocumentTemplateKind.INVOICE)).thenReturn(Optional.of(former));

        service.upload(7L, DocumentTemplateKind.INVOICE, "nouveau.docx", DocxTemplateTest.template());

        assertThat(saved()).isSameAs(former);
        assertThat(former.getFileName()).isEqualTo("nouveau.docx");

        // Null fileName falls back to default; very long fileName (> 200 chars) is truncated from the right
        service.upload(7L, DocumentTemplateKind.INVOICE, null, DocxTemplateTest.template());
        assertThat(former.getFileName()).isEqualTo("modele.docx");
        service.upload(7L, DocumentTemplateKind.INVOICE, "a".repeat(220) + ".docx", DocxTemplateTest.template());
        assertThat(former.getFileName()).hasSize(200).endsWith(".docx");
    }

    @Test
    void refusesAnEmptyTooLargeUnreadableOrInfectedFile() throws IOException {
        assertThatThrownBy(() -> service.upload(7L, DocumentTemplateKind.INVOICE, "vide.docx", new byte[0]))
            .isInstanceOf(FieldRejectedException.class).hasMessage("A template holds 5 MB at most");
        assertThatThrownBy(() -> service.upload(7L, DocumentTemplateKind.INVOICE, "gros.docx", new byte[DocumentTemplate.MAX_BYTES + 1]))
            .isInstanceOf(FieldRejectedException.class);
        assertThatThrownBy(() -> service.upload(7L, DocumentTemplateKind.INVOICE, "texte.docx", "pas un document".getBytes()))
            .isInstanceOf(FieldRejectedException.class);
        when(scanner.scan(any())).thenReturn(Optional.of("Win.Test.EICAR_HDB-1"));
        byte[] template = DocxTemplateTest.template();
        assertThatThrownBy(() -> service.upload(7L, DocumentTemplateKind.INVOICE, "virus.docx", template))
            .isInstanceOf(FieldRejectedException.class).hasMessage(MalwareScanner.refusal("Win.Test.EICAR_HDB-1"));
        verify(templates, never()).saveAndFlush(any());
    }

    @Test
    void readsListsAndRemovesTheWorkspacesTemplates() throws IOException {
        DocumentTemplate quote = new DocumentTemplate();
        quote.setKind(DocumentTemplateKind.QUOTE);
        quote.setFileName("devis.docx");
        quote.setContent(DocxTemplateTest.template());
        DocumentTemplate invoice = new DocumentTemplate();
        invoice.setKind(DocumentTemplateKind.INVOICE);
        invoice.setFileName("facture.pdf");
        invoice.setContent(PdfFormTemplateTest.form(List.of("invoice.number")));
        when(templates.findByFreelanceId(7L)).thenReturn(List.of(quote, invoice));

        assertThat(service.list(7L)).extracting(DocumentTemplateDto::fileName).containsExactly("facture.pdf", "devis.docx");

        when(templates.findByFreelanceIdAndKind(7L, DocumentTemplateKind.QUOTE)).thenReturn(Optional.of(quote));
        assertThat(service.content(7L, DocumentTemplateKind.QUOTE)).contains(quote.getContent());
        assertThat(service.content(7L, DocumentTemplateKind.INVOICE)).isEmpty();
        service.remove(7L, DocumentTemplateKind.QUOTE);
        verify(templates).delete(quote);
        service.remove(7L, DocumentTemplateKind.INVOICE);
    }
}
