package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.dto.BillingIdentityDto;
import dev.swirlit.indezy.dto.DocumentTemplateDto;
import dev.swirlit.indezy.model.DocumentFontFile;
import dev.swirlit.indezy.model.DocumentLetterhead;
import dev.swirlit.indezy.model.DocumentLogo;
import dev.swirlit.indezy.model.DocumentTermsFile;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.DocumentTemplateKind;
import dev.swirlit.indezy.model.enums.DocumentTheme;
import dev.swirlit.indezy.pdf.DocxTemplate;
import dev.swirlit.indezy.service.AccessGuard;
import dev.swirlit.indezy.service.BillingIdentityService;
import dev.swirlit.indezy.service.DocumentFontService;
import dev.swirlit.indezy.service.DocumentLetterheadService;
import dev.swirlit.indezy.service.DocumentLogoService;
import dev.swirlit.indezy.service.DocumentTemplateService;
import dev.swirlit.indezy.service.DocumentTermsService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BillingControllerTest {

    @Mock private BillingIdentityService billing;
    @Mock private DocumentLogoService logos;
    @Mock private DocumentTermsService termsFiles;
    @Mock private DocumentFontService fonts;
    @Mock private DocumentTemplateService templates;
    @Mock private DocumentLetterheadService letterheads;
    @Mock private AccessGuard accessGuard;

    private BillingController controller;

    @BeforeEach
    void setUp() {
        controller = new BillingController(billing, logos, termsFiles, fonts, templates, letterheads, accessGuard);
    }

    @Test
    void coversUploadsSizeLimitsStarterTemplatesLogosAndWorkspaceGuard() throws Exception {
        when(accessGuard.currentFreelanceId()).thenReturn(Optional.of(7L));
        BillingIdentityDto dto = mock(BillingIdentityDto.class);
        when(billing.get(7L)).thenReturn(dto);
        when(billing.update(7L, dto)).thenReturn(dto);
        assertThat(controller.get()).isSameAs(dto);
        assertThat(controller.update(dto)).isSameAs(dto);
        assertThat(controller.placeholders()).isEqualTo(DocxTemplate.PLACEHOLDERS);
        when(templates.list(7L)).thenReturn(List.of());
        assertThat(controller.templates()).isEmpty();

        // Font upload: regular too large, bold too large, bold null, bold empty, bold non-empty
        MultipartFile bigFont = mock(MultipartFile.class);
        when(bigFont.getSize()).thenReturn((long) DocumentFontFile.MAX_BYTES + 1);
        assertThatThrownBy(() -> controller.uploadFont(bigFont, null, null)).isInstanceOf(IllegalArgumentException.class);
        MockMultipartFile smallFont = new MockMultipartFile("file", "reg.ttf", "font/ttf", new byte[] {1, 2});
        assertThatThrownBy(() -> controller.uploadFont(smallFont, bigFont, null)).isInstanceOf(IllegalArgumentException.class);

        when(fonts.upload(eq(7L), any(), any(), eq(null))).thenReturn(dto);
        assertThat(controller.uploadFont(smallFont, null, null)).isSameAs(dto);
        assertThat(controller.uploadFont(smallFont, new MockMultipartFile("bold", new byte[0]), null)).isSameAs(dto);
        assertThat(controller.uploadFont(smallFont, new MockMultipartFile("bold", new byte[] {3, 4}), null)).isSameAs(dto);

        // Starter template & starter example in all 4 (kind x language) combinations
        when(billing.starterTemplate(eq(7L), any(), any(), any())).thenReturn(new byte[] {1});
        when(billing.starterExample(eq(7L), any(), any(), any())).thenReturn(new byte[] {2});
        assertThat(controller.starterTemplate(DocumentTemplateKind.QUOTE, DocumentLanguage.FR, DocumentTheme.SIMPLE)
            .getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION)).contains("modele-devis.docx");
        assertThat(controller.starterTemplate(DocumentTemplateKind.QUOTE, DocumentLanguage.EN, null)
            .getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION)).contains("quote-template.docx");
        assertThat(controller.starterTemplate(DocumentTemplateKind.INVOICE, DocumentLanguage.FR, null)
            .getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION)).contains("modele-facture.docx");
        assertThat(controller.starterTemplate(DocumentTemplateKind.INVOICE, DocumentLanguage.EN, null)
            .getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION)).contains("invoice-template.docx");

        assertThat(controller.starterExample(DocumentTemplateKind.QUOTE, DocumentLanguage.FR, null)
            .getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION)).contains("exemple-devis.docx");
        assertThat(controller.starterExample(DocumentTemplateKind.QUOTE, DocumentLanguage.EN, null)
            .getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION)).contains("quote-example.docx");
        assertThat(controller.starterExample(DocumentTemplateKind.INVOICE, DocumentLanguage.FR, null)
            .getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION)).contains("exemple-facture.docx");
        assertThat(controller.starterExample(DocumentTemplateKind.INVOICE, DocumentLanguage.EN, null)
            .getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION)).contains("invoice-example.docx");

        // Logo PNG vs JPEG
        DocumentLogo pngLogo = new DocumentLogo();
        pngLogo.setContentType("image/png");
        pngLogo.setContent(new byte[] {1});
        when(logos.get(7L, 1L)).thenReturn(pngLogo);
        ResponseEntity<byte[]> pngResp = controller.logo(1L);
        assertThat(pngResp.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION)).contains("logo.png");

        DocumentLogo jpgLogo = new DocumentLogo();
        jpgLogo.setContentType("image/jpeg");
        jpgLogo.setContent(new byte[] {2});
        when(logos.get(7L, 2L)).thenReturn(jpgLogo);
        ResponseEntity<byte[]> jpgResp = controller.logo(2L);
        assertThat(jpgResp.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION)).contains("logo.jpg");

        // Remaining upload size guards & delegations
        MultipartFile huge = mock(MultipartFile.class);
        when(huge.getSize()).thenReturn(10L * 1024 * 1024);
        assertThatThrownBy(() -> controller.uploadLogo(huge, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> controller.uploadTemplate(DocumentTemplateKind.INVOICE, huge, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> controller.uploadLetterhead(huge, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> controller.uploadTermsFile(huge, null)).isInstanceOf(IllegalArgumentException.class);

        MockMultipartFile ok = new MockMultipartFile("file", "doc.pdf", "application/pdf", new byte[] {9});
        when(logos.upload(eq(7L), any(), eq(null))).thenReturn(dto);
        assertThat(controller.uploadLogo(ok, null)).isSameAs(dto);
        DocumentTemplateDto tplDto = mock(DocumentTemplateDto.class);
        when(templates.upload(eq(7L), eq(DocumentTemplateKind.INVOICE), eq("doc.pdf"), any(), eq(null))).thenReturn(tplDto);
        assertThat(controller.uploadTemplate(DocumentTemplateKind.INVOICE, ok, null)).isSameAs(tplDto);
        controller.removeTemplate(DocumentTemplateKind.INVOICE, null);
        verify(templates).remove(7L, DocumentTemplateKind.INVOICE, null);

        when(letterheads.upload(eq(7L), eq("doc.pdf"), any(), eq(null))).thenReturn(dto);
        assertThat(controller.uploadLetterhead(ok, null)).isSameAs(dto);
        when(letterheads.remove(7L, null)).thenReturn(dto);
        assertThat(controller.removeLetterhead(null)).isSameAs(dto);
        DocumentLetterhead lh = new DocumentLetterhead();
        lh.setFileName("lh.pdf");
        lh.setContent(new byte[] {5});
        when(letterheads.get(7L, 3L)).thenReturn(lh);
        assertThat(controller.letterhead(3L).getBody()).containsExactly(5);

        when(fonts.remove(7L, null)).thenReturn(dto);
        assertThat(controller.removeFont(null)).isSameAs(dto);
        when(logos.remove(7L, null)).thenReturn(dto);
        assertThat(controller.removeLogo(null)).isSameAs(dto);

        when(termsFiles.upload(eq(7L), eq("doc.pdf"), any(), eq(null))).thenReturn(dto);
        assertThat(controller.uploadTermsFile(ok, null)).isSameAs(dto);
        when(termsFiles.remove(7L, null)).thenReturn(dto);
        assertThat(controller.removeTermsFile(null)).isSameAs(dto);
        DocumentTermsFile tf = new DocumentTermsFile();
        tf.setFileName("cgv.pdf");
        tf.setContent(new byte[] {6});
        when(termsFiles.get(7L, 4L)).thenReturn(tf);
        assertThat(controller.termsFile(4L).getBody()).containsExactly(6);

        // Missing workspace throws AccessDeniedException
        when(accessGuard.currentFreelanceId()).thenReturn(Optional.empty());
        assertThatThrownBy(() -> controller.get()).isInstanceOf(AccessDeniedException.class);
    }
}
