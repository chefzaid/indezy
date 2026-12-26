package dev.swirlit.indezy.ai;

import dev.swirlit.indezy.dto.ExpenseDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.model.enums.ExpenseCategory;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** What the AI reads from a receipt kept only where an expense could have it, and the image sent within the API's limits. */
class ReceiptReadingAiServiceTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 6);

    @Test
    void keepsWhatAnExpenseCouldHave() {
        ExpenseDtos.ReceiptReading reading = ReceiptReadingAiService.clean(new ReceiptReadingAiService.Reading("2026-11-03", 84.004, 99,
            10, "  SNCF Connect ", ExpenseCategory.TRAIN), TODAY);
        assertThat(reading.spentOn()).isEqualTo(LocalDate.of(2026, 11, 3));
        assertThat(reading.amount()).isEqualByComparingTo("84.00");
        // With a rate, the VAT is the one it gives, as an expense's is.
        assertThat(reading.vat()).isEqualByComparingTo("7.64");
        assertThat(reading.vatRate()).isEqualByComparingTo("10");
        assertThat(reading.merchant()).isEqualTo("SNCF Connect");
        assertThat(reading.category()).isEqualTo(ExpenseCategory.TRAIN);
    }

    @Test
    void leavesOutWhatNoExpenseCouldHave() {
        // A day after today or too old, no amount, another country's rate with its VAT kept, a mileage allowance.
        ExpenseDtos.ReceiptReading reading = ReceiptReadingAiService.clean(new ReceiptReadingAiService.Reading("2026-12-07", 0, 3.5, 19,
            " ", ExpenseCategory.MILEAGE), TODAY);
        assertThat(reading).isEqualTo(new ExpenseDtos.ReceiptReading(null, null, new java.math.BigDecimal("3.50"), null, null, null));
        assertThat(ReceiptReadingAiService.clean(new ReceiptReadingAiService.Reading("2020-01-01", 2_000_000, 0, -1, "x".repeat(300), null),
            TODAY)).satisfies(read -> {
                assertThat(read.spentOn()).isNull();
                assertThat(read.amount()).isNull();
                assertThat(read.vat()).isNull();
                assertThat(read.merchant()).hasSize(200);
            });
        // A day not written as one, a VAT larger than the amount.
        assertThat(ReceiptReadingAiService.clean(new ReceiptReadingAiService.Reading("3 novembre", 10, 12, -1, null, null), TODAY))
            .isEqualTo(new ExpenseDtos.ReceiptReading(null, new java.math.BigDecimal("10.00"), null, null, null, null));

        // Sub-cent amount rounds to 0.00 (dropped); valid French VAT rate with null amount; foreign VAT <= amount kept; null/blank date
        assertThat(ReceiptReadingAiService.clean(new ReceiptReadingAiService.Reading(null, 0.001, 5, 20, "Cafe", ExpenseCategory.TRAIN), TODAY))
            .satisfies(read -> {
                assertThat(read.spentOn()).isNull();
                assertThat(read.amount()).isNull();
                assertThat(read.vat()).isEqualByComparingTo("5.00");
            });
        assertThat(ReceiptReadingAiService.clean(new ReceiptReadingAiService.Reading("   ", 50, 5, 19, "Cafe", ExpenseCategory.TRAIN), TODAY))
            .satisfies(read -> {
                assertThat(read.spentOn()).isNull();
                assertThat(read.amount()).isEqualByComparingTo("50.00");
                assertThat(read.vat()).isEqualByComparingTo("5.00");
            });
    }

    @Test
    void scalesDownAPhotoTooLargeForTheApi() throws IOException {
        AiClient.File pdf = new AiClient.File("application/pdf", new byte[5_000_000]);
        assertThat(ReceiptReadingAiService.fitted(pdf)).isSameAs(pdf);
        AiClient.File small = new AiClient.File("image/png", new byte[1_000]);
        assertThat(ReceiptReadingAiService.fitted(small)).isSameAs(small);

        // Noise does not compress: a 1,800 × 1,800 PNG of it weighs about 9 MB.
        BufferedImage noise = new BufferedImage(1_800, 1_800, BufferedImage.TYPE_INT_RGB);
        Random random = new Random(7);
        for (int y = 0; y < noise.getHeight(); y++) {
            for (int x = 0; x < noise.getWidth(); x++) {
                noise.setRGB(x, y, random.nextInt());
            }
        }
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        ImageIO.write(noise, "png", png);
        assertThat(png.size()).isGreaterThan(ReceiptReadingAiService.IMAGE_MAX_BYTES);
        AiClient.File fitted = ReceiptReadingAiService.fitted(new AiClient.File("image/png", png.toByteArray()));
        assertThat(fitted.contentType()).isEqualTo("image/jpeg");
        BufferedImage read = ImageIO.read(new ByteArrayInputStream(fitted.content()));
        assertThat(read.getWidth()).isEqualTo(ReceiptReadingAiService.IMAGE_MAX_SIDE);
        assertThat(fitted.content().length).isLessThan(ReceiptReadingAiService.IMAGE_MAX_BYTES);

        // One the server cannot open (a WebP) is too large to be read.
        assertThatThrownBy(() -> ReceiptReadingAiService.fitted(new AiClient.File("image/webp", new byte[4_000_000])))
            .isInstanceOf(InvalidStateException.class);
    }
}
