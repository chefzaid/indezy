package dev.swirlit.indezy.service;

import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.media.MalwareScanner;
import dev.swirlit.indezy.model.BillingIdentity;
import dev.swirlit.indezy.model.DocumentLetterhead;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.pdf.LetterheadTest;
import dev.swirlit.indezy.repository.DocumentLetterheadRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The letterhead under invoices and quotes: checked and scanned before it is kept, its file name made safe. */
class DocumentLetterheadServiceTest {

    private final FreelanceRepository freelances = mock(FreelanceRepository.class);
    private final DocumentLetterheadRepository letterheads = mock(DocumentLetterheadRepository.class);
    private final MalwareScanner scanner = mock(MalwareScanner.class);
    private final DocumentLetterheadService service = new DocumentLetterheadService(freelances, letterheads, scanner, Transactions.inline());
    private final Freelance freelance = new Freelance();
    private byte[] pdf;

    @BeforeEach
    void setUp() throws IOException {
        freelance.setId(7L);
        when(freelances.findById(7L)).thenReturn(Optional.of(freelance));
        when(scanner.scan(any())).thenReturn(Optional.empty());
        when(letterheads.save(any())).thenAnswer(invocation -> {
            DocumentLetterhead saved = invocation.getArgument(0);
            saved.setId(31L);
            return saved;
        });
        pdf = LetterheadTest.letterhead(PDRectangle.A4, true, "Martin Conseil", "Pages suivantes");
    }

    @ParameterizedTest(name = "[{0}] is kept as [{1}]")
    @CsvSource(delimiter = '|', nullValues = "NULL", value = {
        "papier.pdf                     | papier.pdf",
        "C:\\Users\\ada\\papier.pdf     | papier.pdf",
        "/home/ada/en-tête.pdf          | en-tête.pdf",
        "'pa\"pier.pdf'                 | papier.pdf",
        "NULL                           | papier-en-tete.pdf",
        "'   '                          | papier-en-tete.pdf",
        "'\"'                           | papier-en-tete.pdf",
    })
    void keepsTheLetterheadUnderASafeName(String typed, String kept) {
        service.upload(7L, typed, pdf);

        ArgumentCaptor<DocumentLetterhead> saved = ArgumentCaptor.forClass(DocumentLetterhead.class);
        verify(letterheads).save(saved.capture());
        assertThat(saved.getValue().getFileName()).isEqualTo(kept);
        assertThat(saved.getValue().getPages()).isEqualTo(2);
        assertThat(saved.getValue().getFreelanceId()).isEqualTo(7L);
        assertThat(freelance.getBilling().getLetterheadId()).isEqualTo(31L);
    }

    @Test
    void keepsTheEndOfAVeryLongName() {
        service.upload(7L, "a".repeat(300) + ".pdf", pdf);

        ArgumentCaptor<DocumentLetterhead> saved = ArgumentCaptor.forClass(DocumentLetterhead.class);
        verify(letterheads).save(saved.capture());
        assertThat(saved.getValue().getFileName()).hasSize(200).endsWith("a.pdf");
    }

    @Test
    void refusesAnEmptyOrTooLargeFileOrOneHoldingMalware() {
        assertThatThrownBy(() -> service.upload(7L, "vide.pdf", new byte[0])).hasMessage("A letterhead holds 5 MB at most");
        assertThatThrownBy(() -> service.upload(7L, "gros.pdf", new byte[DocumentLetterhead.MAX_BYTES + 1]))
            .hasMessage("A letterhead holds 5 MB at most");
        when(scanner.scan(any())).thenReturn(Optional.of("Win.Test.EICAR_HDB-1"));
        assertThatThrownBy(() -> service.upload(7L, "virus.pdf", pdf)).isInstanceOf(IllegalArgumentException.class)
            .hasMessage(MalwareScanner.refusal("Win.Test.EICAR_HDB-1"));
        verify(letterheads, never()).save(any());
    }

    @Test
    void stopsDrawingTheLetterheadAndReadsOnlyTheWorkspacesOwn() {
        BillingIdentity billing = new BillingIdentity();
        billing.setLetterheadId(31L);
        freelance.setBilling(billing);
        service.remove(7L);
        assertThat(billing.getLetterheadId()).isNull();
        // A workspace without billing settings yet: nothing to stop.
        freelance.setBilling(null);
        service.remove(7L);

        when(letterheads.findByIdAndFreelanceId(31L, 8L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.get(8L, 31L)).isInstanceOf(ResourceNotFoundException.class);
        when(freelances.findById(9L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.remove(9L)).isInstanceOf(ResourceNotFoundException.class);
    }
}
