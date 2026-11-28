package dev.swirlit.indezy.service;

import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.BillingIdentity;
import dev.swirlit.indezy.model.DocumentLogo;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.repository.DocumentLogoRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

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
 * The logo on invoices and quotes: a picture of 2 MB at most, drawn anew 600 pixels at most on its longest side; taken
 * off the documents to come, and read back by its id.
 */
class DocumentLogoServiceTest {

    private final FreelanceRepository freelances = mock(FreelanceRepository.class);
    private final DocumentLogoRepository logos = mock(DocumentLogoRepository.class);
    private final DocumentLogoService service = new DocumentLogoService(freelances, logos);
    private final Freelance freelance = new Freelance();

    @BeforeEach
    void setUp() {
        freelance.setId(3L);
        when(freelances.findById(3L)).thenReturn(Optional.of(freelance));
        when(logos.save(any())).thenAnswer(invocation -> {
            DocumentLogo logo = invocation.getArgument(0);
            logo.setId(50L);
            return logo;
        });
    }

    private static byte[] png(int width, int height) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB), "png", out);
        return out.toByteArray();
    }

    @Test
    void drawsTheLogoAnewAtMostSixHundredPixelsOnItsLongestSide() throws IOException {
        assertThat(service.upload(3L, png(1200, 300)).logoId()).isEqualTo(50L);

        ArgumentCaptor<DocumentLogo> logo = ArgumentCaptor.forClass(DocumentLogo.class);
        verify(logos).save(logo.capture());
        assertThat(logo.getValue().getWidth()).isEqualTo(DocumentLogo.LONGEST_SIDE);
        assertThat(logo.getValue().getHeight()).isEqualTo(150);
        assertThat(logo.getValue().getFreelanceId()).isEqualTo(3L);
        assertThat(freelance.getBilling().getLogoId()).isEqualTo(50L);

        // A small logo keeps its size, the billing identity already there kept.
        BillingIdentity billing = freelance.getBilling();
        service.upload(3L, png(120, 80));
        verify(logos, org.mockito.Mockito.times(2)).save(logo.capture());
        assertThat(logo.getValue().getWidth()).isEqualTo(120);
        assertThat(freelance.getBilling()).isSameAs(billing);
    }

    @Test
    void refusesAnEmptyOrTooLargeFileAndWhatIsNotAPicture() {
        assertThatThrownBy(() -> service.upload(3L, new byte[0])).hasMessage("A logo holds 2 MB at most");
        assertThatThrownBy(() -> service.upload(3L, new byte[DocumentLogo.UPLOAD_MAX_BYTES + 1])).hasMessage("A logo holds 2 MB at most");
        assertThatThrownBy(() -> service.upload(3L, "not a picture".getBytes(StandardCharsets.UTF_8)))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("This image cannot be read");
        verify(logos, never()).save(any());
    }

    @Test
    void takesTheLogoOffTheDocumentsToComeAndReadsItBack() {
        assertThat(service.remove(3L).logoId()).isNull();
        BillingIdentity billing = new BillingIdentity();
        billing.setLogoId(50L);
        freelance.setBilling(billing);
        service.remove(3L);
        assertThat(billing.getLogoId()).isNull();
        when(freelances.findById(9L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.remove(9L)).isInstanceOf(ResourceNotFoundException.class).hasMessage("Workspace not found");

        DocumentLogo logo = new DocumentLogo();
        when(logos.findById(50L)).thenReturn(Optional.of(logo));
        when(logos.findByIdAndFreelanceId(50L, 3L)).thenReturn(Optional.of(logo));
        assertThat(service.find(50L)).containsSame(logo);
        assertThat(service.find(null)).isEmpty();
        assertThat(service.get(3L, 50L)).isSameAs(logo);
        assertThatThrownBy(() -> service.get(4L, 50L)).isInstanceOf(ResourceNotFoundException.class).hasMessage("Logo not found");
    }
}
