package dev.swirlit.indezy.ai;

import com.anthropic.models.messages.OutputConfig;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import dev.swirlit.indezy.dto.ExpenseDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.ExpenseReceipt;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.ExpenseCategory;
import dev.swirlit.indezy.repository.ExpenseReceiptRepository;
import dev.swirlit.indezy.service.ExpenseService;
import dev.swirlit.indezy.service.Transactions;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.stream.Collectors;

/**
 * An expense's receipt read as soon as it is uploaded (see docs/features.md#expense-reports): its photo or PDF given to
 * the AI, which answers the day, the amount and VAT, the VAT rate, the merchant and a likely category, for the member to
 * check before saving. Only what passes the expense's own rules is kept: a day of the last five years, an amount an
 * expense may have, one of the French rates, and the VAT computed from it as the server would.
 */
@Service
@RequiredArgsConstructor
public class ReceiptReadingAiService {

    private static final long MAX_TOKENS = 1_000;
    /** The largest image sent as it is: its base64 stays under the API's 5 MB per image. */
    static final int IMAGE_MAX_BYTES = 3_700_000;
    /** The longest side an image larger than that is scaled down to, as the API would anyway. */
    static final int IMAGE_MAX_SIDE = 1_568;
    private static final BigDecimal AMOUNT_MAX = new BigDecimal("999999.99");
    private static final int MERCHANT_MAX = 200;
    private static final int YEARS_BACK = 5;
    private static final String SYSTEM = """
        You read a receipt or an invoice that a French freelancer paid as a business expense, from its photo or PDF, and
        answer what it shows: the day it was paid or issued, the total paid VAT included in euros, the VAT it includes in
        euros, the French VAT rate it was charged at when there is a single one, the merchant's name, and the category it
        most likely belongs to. Read only what the document shows and never guess a figure: answer an empty day, 0 for an
        amount or VAT not shown, and -1 for the rate when the document shows several rates, another country's VAT or none.
        The categories:
        """ + Arrays.stream(ExpenseCategory.values()).filter(category -> category != ExpenseCategory.MILEAGE)
            .map(category -> "- " + category.name() + ": " + category.label(DocumentLanguage.EN)).collect(Collectors.joining("\n"));

    private final AiService ai;
    private final Transactions transactions;
    private final ExpenseReceiptRepository receipts;
    private final Clock clock;

    /** What the AI answers. */
    public record Reading(
        @JsonPropertyDescription("The day it was paid or issued, as YYYY-MM-DD; empty when it shows none") String spentOn,
        @JsonPropertyDescription("The total paid, VAT included, in euros; 0 when not shown") double amount,
        @JsonPropertyDescription("The VAT it includes, in euros; 0 when none or not shown") double vat,
        @JsonPropertyDescription("The French VAT rate in percent (20, 10, 5.5, 2.1 or 0) when it is a single one; -1 otherwise") double vatRate,
        @JsonPropertyDescription("The merchant's or supplier's name; empty when none") String merchant,
        @JsonPropertyDescription("The category it most likely belongs to") ExpenseCategory category) {
    }

    /** Reads one of the workspace's receipts for the member. */
    public ExpenseDtos.ReceiptReading read(Long userId, Long freelanceId, Long receiptId) {
        AiClient.File file = transactions.read(() -> {
            ExpenseReceipt receipt = receipts.findByIdAndFreelanceId(receiptId, freelanceId)
                .orElseThrow(() -> new ResourceNotFoundException("Receipt not found"));
            return new AiClient.File(receipt.getContentType(), receipt.getContent());
        });
        Reading reading = ai.structuredAbout(userId, AiFeature.RECEIPT, SYSTEM, fitted(file), Reading.class, MAX_TOKENS,
            OutputConfig.Effort.LOW);
        return clean(reading, LocalDate.now(clock.withZone(java.time.ZoneId.of("Europe/Paris"))));
    }

    /** An image too large for the API scaled down, as a JPEG; a PDF, or an image small enough, as it is. */
    static AiClient.File fitted(AiClient.File file) {
        if ("application/pdf".equals(file.contentType()) || file.content().length <= IMAGE_MAX_BYTES) {
            return file;
        }
        try {
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(file.content()));
            if (image == null) {
                throw new InvalidStateException("This receipt is too large to be read: add a smaller photo");
            }
            double scale = Math.min(1, (double) IMAGE_MAX_SIDE / Math.max(image.getWidth(), image.getHeight()));
            int width = Math.max(1, (int) Math.round(image.getWidth() * scale));
            int height = Math.max(1, (int) Math.round(image.getHeight() * scale));
            BufferedImage scaled = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
            Graphics2D graphics = scaled.createGraphics();
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.drawImage(image, 0, 0, width, height, java.awt.Color.WHITE, null);
            graphics.dispose();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(scaled, "jpg", out);
            return new AiClient.File("image/jpeg", out.toByteArray());
        } catch (IOException e) {
            throw new InvalidStateException("This receipt is too large to be read: add a smaller photo");
        }
    }

    /** What was read, kept only where an expense could have it; null where not. */
    static ExpenseDtos.ReceiptReading clean(Reading reading, LocalDate today) {
        BigDecimal amount = amount(reading.amount());
        BigDecimal rate = BigDecimal.valueOf(reading.vatRate());
        BigDecimal vatRate = ExpenseService.VAT_RATES.stream().filter(known -> known.compareTo(rate) == 0).findFirst().orElse(null);
        ExpenseCategory category = reading.category() == ExpenseCategory.MILEAGE ? null : reading.category();
        return new ExpenseDtos.ReceiptReading(day(reading.spentOn(), today), amount, vat(reading.vat(), amount, vatRate), vatRate,
            merchant(reading.merchant()), category);
    }

    /** The amount read, rounded to the cent, when it is above zero and not past the most an expense holds. */
    private static BigDecimal amount(double read) {
        BigDecimal amount = read > 0 ? BigDecimal.valueOf(read).setScale(2, RoundingMode.HALF_UP) : null;
        return amount == null || amount.signum() <= 0 || amount.compareTo(AMOUNT_MAX) > 0 ? null : amount;
    }

    /** The VAT the known rate gives on the amount; otherwise the VAT read, when it does not exceed the amount. */
    private static BigDecimal vat(double read, BigDecimal amount, BigDecimal vatRate) {
        if (vatRate != null && amount != null) {
            return ExpenseService.vatOf(amount, vatRate);
        }
        BigDecimal vat = read > 0 ? BigDecimal.valueOf(read).setScale(2, RoundingMode.HALF_UP) : null;
        return vat != null && amount != null && vat.compareTo(amount) > 0 ? null : vat;
    }

    /** The merchant's name read, trimmed and cut to the length an expense keeps; null for none. */
    private static String merchant(String read) {
        if (read == null || read.isBlank()) {
            return null;
        }
        String merchant = read.strip();
        return merchant.length() > MERCHANT_MAX ? merchant.substring(0, MERCHANT_MAX).strip() : merchant;
    }

    /** The day read, when it is one of the last five years and not after today. */
    private static LocalDate day(String value, LocalDate today) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            LocalDate day = LocalDate.parse(value.strip());
            return day.isAfter(today) || day.isBefore(today.minusYears(YEARS_BACK)) ? null : day;
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
