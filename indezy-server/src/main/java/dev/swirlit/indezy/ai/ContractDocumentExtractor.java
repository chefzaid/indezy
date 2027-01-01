package dev.swirlit.indezy.ai;

import dev.swirlit.indezy.dto.ContractAnalysisDtos.AnalysisResult;
import dev.swirlit.indezy.dto.ContractAnalysisDtos.ExtractedPo;
import dev.swirlit.indezy.dto.ContractAnalysisDtos.Finding;
import dev.swirlit.indezy.exception.FieldRejectedException;
import dev.swirlit.indezy.pdf.DocxParagraphs;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.text.PDFTextStripper;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PDF/DOCX extraction, magic-byte validation, text/date/number parsing and AI reading mapping
 * extracted from {@link ContractAnalysisAiService}.
 */
final class ContractDocumentExtractor {

    private static final int MAX_PDF_PAGES = 30;
    private static final Pattern FR_DATE = Pattern.compile("\\b(\\d{2})/(\\d{2})/((?:20)\\d{2})\\b");
    private static final Pattern ISO_DATE = Pattern.compile("\\b((?:20)\\d{2}-\\d{2}-\\d{2})\\b");

    private ContractDocumentExtractor() {
    }

    static String extractPdf(byte[] content) {
        try (PDDocument doc = Loader.loadPDF(content)) {
            if (doc.isEncrypted()) {
                throw new FieldRejectedException("file", "This PDF is password-protected: upload an unlocked copy");
            }
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setEndPage(MAX_PDF_PAGES);
            String text = stripper.getText(doc).replace("\r", "").strip();
            if (text.isBlank()) {
                throw new FieldRejectedException("file", "This PDF contains no extractable text (it appears to be a scanned image)");
            }
            return text;
        } catch (InvalidPasswordException e) {
            throw new FieldRejectedException("file", "This PDF is password-protected: upload an unlocked copy");
        } catch (IOException e) {
            throw new FieldRejectedException("file", "Could not read PDF content");
        }
    }

    static String extractDocx(byte[] content) {
        try {
            String text = DocxParagraphs.read(content).stream()
                .map(String::strip)
                .filter(s -> !s.isEmpty())
                .reduce((a, b) -> a + "\n" + b)
                .orElse("");
            if (text.isBlank()) {
                throw new FieldRejectedException("file", "This DOCX document contains no readable text");
            }
            return text;
        } catch (RuntimeException e) {
            if (e instanceof FieldRejectedException fre) {
                throw fre;
            }
            throw new FieldRejectedException("file", "Could not read DOCX content");
        }
    }

    static String sanitizeForXml(String raw) {
        return raw.replace("</contract>", "[/contract]");
    }

    static AnalysisResult mapAiReading(String fileName, ContractAnalysisAiService.AiReading r) {
        LocalDate periodStart = parseIso(r.periodStart());
        LocalDate periodEnd = parseIso(r.periodEnd());
        if (periodStart != null && periodEnd != null && periodEnd.isBefore(periodStart)) {
            LocalDate tmp = periodStart;
            periodStart = periodEnd;
            periodEnd = tmp;
        }
        ExtractedPo po = r.poNumber() != null || r.dayCeiling() != null || r.amountCeiling() != null ||
                r.dailyRate() != null || r.paymentTermDays() != null || periodStart != null ?
            new ExtractedPo(r.poNumber(), periodStart, periodEnd,
                r.dayCeiling(), r.amountCeiling(), r.dailyRate(), r.paymentTermDays()) : null;
        List<Finding> findings = r.findings() == null ? List.of() : r.findings().stream()
            .filter(f -> f.point() != null && f.severity() != null)
            .toList();
        return new AnalysisResult(fileName, true, po, r.nonSolicitationMonths(), parseIso(r.missionEndDate()),
            findings, r.summary() != null ? r.summary() : "");
    }

    static String firstGroup(Pattern pattern, String text) {
        Matcher m = pattern.matcher(text);
        return m.find() ? m.group(1).strip() : null;
    }

    static Integer parseInt(String raw) {
        if (raw == null) {
            return null;
        }
        try {
            return Integer.parseInt(raw.replaceAll("\\s+", ""));
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    static BigDecimal parseDecimal(String raw) {
        if (raw == null) {
            return null;
        }
        try {
            return new BigDecimal(raw.strip().replace(',', '.'));
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    static LocalDate parseIso(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(raw.strip());
        } catch (RuntimeException ex) {
            return null;
        }
    }

    static List<LocalDate> extractDates(String text) {
        List<LocalDate> out = new ArrayList<>();
        Matcher iso = ISO_DATE.matcher(text);
        while (iso.find() && out.size() < 4) {
            LocalDate d = parseIso(iso.group(1));
            if (d != null) {
                out.add(d);
            }
        }
        if (out.isEmpty()) {
            DateTimeFormatter fr = DateTimeFormatter.ofPattern("dd/MM/uuuu")
                .withResolverStyle(ResolverStyle.STRICT);
            Matcher m = FR_DATE.matcher(text);
            while (m.find() && out.size() < 4) {
                try {
                    out.add(LocalDate.parse(m.group(0), fr));
                } catch (RuntimeException ignored) {
                    // skip invalid calendar dates
                }
            }
        }
        return out;
    }

    static boolean hasPdfMagic(byte[] content) {
        return content.length >= 5 && content[0] == '%' && content[1] == 'P' &&
            content[2] == 'D' && content[3] == 'F' && content[4] == '-';
    }

    static boolean hasZipMagic(byte[] content) {
        return content.length >= 4 && content[0] == 'P' && content[1] == 'K' &&
            content[2] == 0x03 && content[3] == 0x04;
    }

    static String snippetAround(String text, String needle) {
        int idx = text.toLowerCase(Locale.ROOT).indexOf(needle.toLowerCase(Locale.ROOT));
        if (idx < 0) {
            return "";
        }
        int from = Math.max(0, idx - 60);
        int to = Math.min(text.length(), idx + needle.length() + 100);
        return text.substring(from, to).replaceAll("\\s+", " ").strip();
    }
}
