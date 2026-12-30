package dev.swirlit.indezy.service;

import dev.swirlit.indezy.media.MalwareScanner;
import dev.swirlit.indezy.model.BillingIdentity;
import dev.swirlit.indezy.model.DocumentLetterhead;
import dev.swirlit.indezy.model.DocumentLogo;
import dev.swirlit.indezy.model.DocumentTermsFile;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.repository.DocumentLetterheadRepository;
import dev.swirlit.indezy.repository.DocumentLogoRepository;
import dev.swirlit.indezy.repository.DocumentTermsFileRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.InvoiceRepository;
import dev.swirlit.indezy.repository.QuoteRepository;
import dev.swirlit.indezy.util.FrenchGeography;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Pass 12 targeted branch coverage for billing asset reclamation & FrenchGeography. */
class Pass12BranchCoverageTest {

    @Test
    void billingAssetServicesReclaimOnlyWhenUnreferencedByInvoicesAndQuotes() {
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        InvoiceRepository invoices = mock(InvoiceRepository.class);
        QuoteRepository quotes = mock(QuoteRepository.class);
        MalwareScanner scanner = mock(MalwareScanner.class);

        Freelance f = new Freelance();
        f.setId(1L);
        BillingIdentity b = new BillingIdentity();
        b.setLetterheadId(10L);
        b.setLogoId(20L);
        b.setQuoteTermsFileId(30L);
        f.setBilling(b);
        when(freelances.findById(1L)).thenReturn(Optional.of(f));
        when(freelances.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        // Letterhead: kept when referenced by invoice, deleted when unreferenced
        DocumentLetterheadRepository lhRepo = mock(DocumentLetterheadRepository.class);
        DocumentLetterheadService lhService = new DocumentLetterheadService(freelances, lhRepo, scanner, Transactions.inline());
        lhService.setDocumentReferences(invoices, quotes);
        when(invoices.existsBySellerLetterheadId(10L)).thenReturn(true);
        lhService.remove(1L);
        verify(lhRepo, never()).deleteById(10L);

        b.setLetterheadId(11L);
        when(invoices.existsBySellerLetterheadId(11L)).thenReturn(false);
        when(quotes.existsBySellerLetterheadId(11L)).thenReturn(true);
        lhService.remove(1L);
        verify(lhRepo, never()).deleteById(11L);

        b.setLetterheadId(12L);
        when(invoices.existsBySellerLetterheadId(12L)).thenReturn(false);
        when(quotes.existsBySellerLetterheadId(12L)).thenReturn(false);
        lhService.remove(1L);
        verify(lhRepo).deleteById(12L);

        // Logo: kept when referenced by quote, deleted when unreferenced
        DocumentLogoRepository logoRepo = mock(DocumentLogoRepository.class);
        DocumentLogoService logoService = new DocumentLogoService(freelances, logoRepo);
        logoService.setDocumentReferences(invoices, quotes);
        when(invoices.existsBySellerLogoId(20L)).thenReturn(false);
        when(quotes.existsBySellerLogoId(20L)).thenReturn(true);
        logoService.remove(1L);
        verify(logoRepo, never()).deleteById(20L);

        b.setLogoId(21L);
        when(invoices.existsBySellerLogoId(21L)).thenReturn(false);
        when(quotes.existsBySellerLogoId(21L)).thenReturn(false);
        logoService.remove(1L);
        verify(logoRepo).deleteById(21L);

        // Quote terms PDF: kept when referenced by quote, deleted when unreferenced
        DocumentTermsFileRepository termsRepo = mock(DocumentTermsFileRepository.class);
        DocumentTermsService termsService = new DocumentTermsService(freelances, termsRepo, scanner, Transactions.inline());
        termsService.setQuotes(quotes);
        when(quotes.existsByTermsFileId(30L)).thenReturn(true);
        termsService.remove(1L);
        verify(termsRepo, never()).deleteById(30L);

        b.setQuoteTermsFileId(31L);
        when(quotes.existsByTermsFileId(31L)).thenReturn(false);
        termsService.remove(1L);
        verify(termsRepo).deleteById(31L);

        // Null billing / null IDs handled gracefully
        f.setBilling(null);
        assertThat(lhService.remove(1L)).isNotNull();
        assertThat(logoService.remove(1L)).isNotNull();
        assertThat(termsService.remove(1L)).isNotNull();

        DocumentLetterhead lh = new DocumentLetterhead();
        lh.setContent(new byte[] {1, 2, 3});
        DocumentLogo logo = new DocumentLogo();
        logo.setContent(new byte[] {1, 2});
        DocumentTermsFile terms = new DocumentTermsFile();
        terms.setContent(new byte[] {1});
        assertThat(lh.getContent()).hasSize(3);
        assertThat(logo.getContent()).hasSize(2);
        assertThat(terms.getContent()).hasSize(1);
    }

    @Test
    void frenchGeographyHandlesOverseasCorsicaInvalidAndNameLookups() {
        assertThat(FrenchGeography.departmentOfPostalCode(null)).isEmpty();
        assertThat(FrenchGeography.departmentOfPostalCode("abc")).isEmpty();
        assertThat(FrenchGeography.departmentOfPostalCode("97100")).isPresent().get().extracting(FrenchGeography.Department::code).isEqualTo("971");
        assertThat(FrenchGeography.departmentOfPostalCode("20000")).isPresent().get().extracting(FrenchGeography.Department::code).isEqualTo("2A");
        assertThat(FrenchGeography.departmentOfPostalCode("20200")).isPresent().get().extracting(FrenchGeography.Department::code).isEqualTo("2B");
        assertThat(FrenchGeography.departmentOfPostalCode("69003")).isPresent().get().extracting(FrenchGeography.Department::code).isEqualTo("69");
        assertThat(FrenchGeography.region("84")).isPresent();
        assertThat(FrenchGeography.region(null)).isEmpty();
        assertThat(FrenchGeography.departmentsOf("84")).isNotEmpty();
        assertThat(FrenchGeography.regions()).isNotEmpty();
    }
}
