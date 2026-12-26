package dev.swirlit.indezy.service;

import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.media.MalwareScanner;
import dev.swirlit.indezy.model.BillingIdentity;
import dev.swirlit.indezy.model.DocumentFontFile;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.enums.DocumentFont;
import dev.swirlit.indezy.pdf.FontCheckTest;
import dev.swirlit.indezy.repository.DocumentFontFileRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Optional;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** The workspace's own font for invoices and quotes: checked and scanned before it is kept, and chosen once kept. */
class DocumentFontServiceTest {

    private final FreelanceRepository freelances = mock(FreelanceRepository.class);
    private final DocumentFontFileRepository fonts = mock(DocumentFontFileRepository.class);
    private final MalwareScanner scanner = mock(MalwareScanner.class);
    private final Transactions transactions = mock(Transactions.class);
    private final DocumentFontService service = new DocumentFontService(freelances, fonts, scanner, transactions);
    private final Freelance freelance = new Freelance();

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        freelance.setId(7L);
        when(freelances.findById(7L)).thenReturn(Optional.of(freelance));
        when(scanner.scan(any())).thenReturn(Optional.empty());
        when(fonts.save(any())).thenAnswer(invocation -> {
            DocumentFontFile saved = invocation.getArgument(0);
            saved.setId(12L);
            return saved;
        });
        when(transactions.write(any())).thenAnswer(invocation -> ((Supplier<Object>) invocation.getArgument(0)).get());
    }

    @Test
    void keepsTheFacesScannedAndChoosesTheFont() {
        byte[] regular = FontCheckTest.serif();
        byte[] bold = FontCheckTest.serifBold();

        service.upload(7L, regular, bold);

        // Both faces scanned before anything is kept, the work kept in a write transaction of its own.
        verify(scanner).scan(regular);
        verify(scanner).scan(bold);
        verify(transactions).write(any());
        ArgumentCaptor<DocumentFontFile> saved = ArgumentCaptor.forClass(DocumentFontFile.class);
        verify(fonts).save(saved.capture());
        assertThat(saved.getValue().getFamily()).isNotBlank();
        assertThat(saved.getValue().getBold()).isEqualTo(bold);
        assertThat(freelance.getBilling().getFont()).isEqualTo(DocumentFont.CUSTOM);
        assertThat(freelance.getBilling().getFontFileId()).isEqualTo(12L);
        assertThat(freelance.getBilling().getFontFamily()).isEqualTo(saved.getValue().getFamily());

        // Uploading regular face alone (bold == null) succeeds cleanly; storageQuota exercised with both null and non-null bold
        UserStorageQuotaService quota = mock(UserStorageQuotaService.class);
        service.setStorageQuota(quota);
        service.upload(7L, regular, null);
        service.upload(7L, regular, bold);
        verify(quota).checkWorkspaceQuota(7L, regular.length, 0L);
        verify(quota).checkWorkspaceQuota(7L, (long) regular.length + bold.length, 0L);
        assertThat(freelance.getBilling().getFont()).isEqualTo(DocumentFont.CUSTOM);
    }

    @Test
    void refusesAFontHoldingMalwareBeforeAnyTransaction() {
        byte[] regular = FontCheckTest.serif();
        byte[] bold = FontCheckTest.serifBold();
        when(scanner.scan(bold)).thenReturn(Optional.of("Win.Test.EICAR_HDB-1"));

        assertThatThrownBy(() -> service.upload(7L, regular, bold)).isInstanceOf(IllegalArgumentException.class)
            .hasMessage(MalwareScanner.refusal("Win.Test.EICAR_HDB-1"));
        verifyNoInteractions(transactions);
        verify(fonts, never()).save(any());
    }

    @Test
    void refusesAnEmptyOrTooLargeFaceOrOneThatIsNotAFontUnscanned() {
        assertThatThrownBy(() -> service.upload(7L, new byte[0], null)).hasMessage("A font file holds 5 MB at most");
        assertThatThrownBy(() -> service.upload(7L, FontCheckTest.serif(), new byte[DocumentFontFile.MAX_BYTES + 1]))
            .hasMessage("A font file holds 5 MB at most");
        assertThatThrownBy(() -> service.upload(7L, "pas une police".getBytes(), null)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(scanner, transactions);
    }

    @Test
    void goesBackToTheSansSerifFontOnRemovalKeepingAChosenBuiltInOne() {
        BillingIdentity billing = new BillingIdentity();
        billing.setFont(DocumentFont.CUSTOM);
        billing.setFontFileId(12L);
        billing.setFontFamily("Gelasio");
        freelance.setBilling(billing);
        service.remove(7L);
        assertThat(billing.getFont()).isEqualTo(DocumentFont.SANS);
        assertThat(billing.getFontFileId()).isNull();
        assertThat(billing.getFontFamily()).isNull();

        billing.setFont(DocumentFont.SERIF);
        service.remove(7L);
        assertThat(billing.getFont()).isEqualTo(DocumentFont.SERIF);
        freelance.setBilling(null);
        service.remove(7L);
        when(freelances.findById(9L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.remove(9L)).isInstanceOf(ResourceNotFoundException.class);
    }
}
