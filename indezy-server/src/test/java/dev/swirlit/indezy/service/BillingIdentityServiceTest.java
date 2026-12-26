package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.BillingIdentityDto;
import dev.swirlit.indezy.exception.FieldRejectedException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.BillingIdentity;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.enums.DocumentFont;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.DocumentTemplateKind;
import dev.swirlit.indezy.model.enums.DocumentTheme;
import dev.swirlit.indezy.model.enums.LegalForm;
import dev.swirlit.indezy.pdf.InvoicePdfRenderer;
import dev.swirlit.indezy.pdf.QuotePdfRenderer;
import dev.swirlit.indezy.repository.FreelanceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BillingIdentityServiceTest {

    private static final String VALID_IBAN = "FR7630006000011234567890189";

    @Mock
    private FreelanceRepository freelances;
    @Mock
    private InvoicePdfRenderer invoicePdf;
    @Mock
    private QuotePdfRenderer quotePdf;

    private BillingIdentityService service;
    private Freelance freelance;

    @BeforeEach
    void setUp() {
        service = new BillingIdentityService(freelances, invoicePdf, quotePdf,
            Clock.fixed(Instant.parse("2026-11-15T10:00:00Z"), ZoneOffset.UTC));
        freelance = new Freelance();
        freelance.setId(1L);
        freelance.setFirstName("Ada");
        freelance.setLastName("Lovelace");
        freelance.setVersion(1L);
        lenient().when(freelances.findById(1L)).thenReturn(Optional.of(freelance));
        lenient().when(freelances.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    private static BillingIdentityDto dto(String iban, Boolean vatExempt, String vatNumber, LegalForm form, DocumentFont font) {
        return new BillingIdentityDto(
            "Ada SASU", form, "55210055400012", vatNumber, vatExempt, 20.0, null, null,
            "1 rue A\n75001 Paris", iban, "AGRIFRPP", 30, "F", null, null, null, null,
            null, null, null, null, null, null, null, null, null, null, null,
            font, DocumentTheme.SIMPLE, null, null, null, null, null, null, null,
            List.of(), Map.of(), null, false, null, null, null, null, null, null, null, null, 1L);
    }

    @Test
    void coversImportIdentityUpdateIbanValidationCustomFontPreviewAndStarterExamples() {
        // importIdentity rejects bad IBAN and accepts null / valid IBAN without version check
        assertThatThrownBy(() -> service.importIdentity(1L, dto("BADIBAN", true, null, LegalForm.SASU, DocumentFont.SANS)))
            .isInstanceOf(FieldRejectedException.class);
        assertThat(service.importIdentity(1L, dto(null, true, null, LegalForm.SASU, DocumentFont.CUSTOM)).font())
            .isEqualTo(DocumentFont.SANS);
        assertThat(service.importIdentity(1L, dto(VALID_IBAN, true, null, LegalForm.SASU, DocumentFont.SANS)).complete())
            .isTrue();

        // update rejects bad IBAN and preserves uploaded fontFileId when CUSTOM font is chosen
        assertThatThrownBy(() -> service.update(1L, dto("BADIBAN", true, null, LegalForm.SASU, DocumentFont.SANS)))
            .isInstanceOf(FieldRejectedException.class);
        freelance.getBilling().setFontFileId(99L);
        assertThat(service.update(1L, dto(VALID_IBAN, false, "FR12552100554", LegalForm.SASU, DocumentFont.CUSTOM)).font())
            .isEqualTo(DocumentFont.CUSTOM);
        assertThat(service.previewed(1L, dto(VALID_IBAN, false, null, LegalForm.SASU, DocumentFont.SANS)).complete())
            .isFalse();

        // starterTemplate & starterExample for INVOICE and QUOTE in FR and EN, VAT-charged and VAT-exempt
        when(invoicePdf.renderDocx(any(), any(), any(), any())).thenReturn(new byte[] {1});
        when(quotePdf.renderDocx(any(), any(), any(), any(), any(), anyBoolean(), any())).thenReturn(new byte[] {2});
        assertThat(service.starterTemplate(1L, DocumentTemplateKind.INVOICE, DocumentLanguage.FR, DocumentTheme.SIMPLE)).isNotEmpty();
        assertThat(service.starterTemplate(1L, DocumentTemplateKind.QUOTE, DocumentLanguage.EN, DocumentTheme.CLASSIC)).isNotEmpty();
        assertThat(service.starterExample(1L, DocumentTemplateKind.INVOICE, DocumentLanguage.EN, DocumentTheme.SIMPLE)).containsExactly(1);
        assertThat(service.starterExample(1L, DocumentTemplateKind.QUOTE, DocumentLanguage.FR, DocumentTheme.MODERN)).containsExactly(2);

        freelance.getBilling().setVatExempt(true);
        assertThat(service.starterExample(1L, DocumentTemplateKind.INVOICE, DocumentLanguage.FR, DocumentTheme.SIMPLE)).containsExactly(1);

        // toDto completeness & blank freelance address/city branches + missing workspace 404
        Freelance blank = new Freelance();
        blank.setFirstName("Ada");
        blank.setAddress("   ");
        blank.setCity("");
        assertThat(BillingIdentityService.toDto(blank).address()).isNull();
        assertThat(BillingIdentityService.toDto(blank).complete()).isFalse();

        BillingIdentity portage = new BillingIdentity();
        portage.setSiret("55210055400012");
        portage.setAddress("Paris");
        portage.setIban(VALID_IBAN);
        portage.setVatExempt(true);
        portage.setLegalForm(LegalForm.PORTAGE);
        blank.setBilling(portage);
        assertThat(BillingIdentityService.toDto(blank).complete()).isFalse();

        when(freelances.findById(999L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.get(999L)).isInstanceOf(ResourceNotFoundException.class);
    }
}
