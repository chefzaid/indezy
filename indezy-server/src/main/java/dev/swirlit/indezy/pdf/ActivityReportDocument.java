package dev.swirlit.indezy.pdf;

import dev.swirlit.indezy.model.ActivityDay;
import dev.swirlit.indezy.model.InvoiceSeller;
import dev.swirlit.indezy.model.enums.ActivityDayType;
import dev.swirlit.indezy.model.enums.ActivityReportStatus;
import dev.swirlit.indezy.model.enums.DocumentLanguage;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Everything an activity report PDF prints, read from the report, its mission and the client's template, and the
 * freelancer's company as the invoices print it.
 */
public record ActivityReportDocument(
        ActivityReportTemplate template,
        String consultantName,
        String clientName,
        String middlemanName,
        String missionRole,
        YearMonth month,
        List<ActivityDay> days,
        String comment,
        ActivityReportStatus status,
        String validatorName,
        Instant decidedAt,
        String decisionComment,
        Company company) {

    public ActivityReportDocument {
        days = List.copyOf(days);
    }

    @Override
    public String toString() {
        return "ActivityReportDocument[month=" + month + ", status=" + status + ", days=" + days.size() + "]";
    }

    /** The same report with the freelancer's company at its top. */
    public ActivityReportDocument withCompany(Company printed) {
        return new ActivityReportDocument(template, consultantName, clientName, middlemanName, missionRole, month, days, comment,
            status, validatorName, decidedAt, decisionComment, printed);
    }

    /**
     * The freelancer's company on the report, as the invoices print their seller from the same company settings: its
     * name, its header line and address, its legal mentions (legal form and capital, registration, SIRET, VAT number),
     * its logo ({@code DocumentLogo}, null for none) and how to reach the freelancer (null for nothing).
     */
    public record Company(String name, List<String> addressLines, List<String> legalLines, Long logoId, String contact,
                          String accentColor, dev.swirlit.indezy.model.enums.DocumentFont font, Long fontFileId,
                          dev.swirlit.indezy.model.enums.DocumentTheme theme, Long letterheadId,
                          Integer letterheadTopMm, Integer letterheadBottomMm) {

        public Company {
            addressLines = List.copyOf(addressLines);
            legalLines = List.copyOf(legalLines);
        }

        @Override
        public String toString() {
            return "Company[logoId=" + logoId + ", font=" + font + ", theme=" + theme + "]";
        }

        public Company(String name, List<String> addressLines, List<String> legalLines, Long logoId, String contact) {
            this(name, addressLines, legalLines, logoId, contact, null, null, null, null, null, null, null);
        }

        /** The seller's name and lines as the invoices print them in this language. */
        public static Company of(InvoiceSeller seller, String contact, DocumentLanguage language) {
            return new Company(BillingPage.sellerName(seller, language), BillingPage.sellerAddressLines(seller),
                BillingPage.sellerLegalLines(seller, language), seller.getLogoId(), contact,
                seller.getAccentColor(), seller.getFont(), seller.getFontFileId(), seller.getTheme(),
                seller.getLetterheadId(), seller.getLetterheadTopMm(), seller.getLetterheadBottomMm());
        }
    }

    /** Each recorded date's entries: its full day, or its morning before its afternoon. */
    public Map<LocalDate, List<ActivityDay>> daysByDate() {
        return days.stream().sorted(ActivityDay.IN_ORDER).collect(Collectors.groupingBy(ActivityDay::getDate, Collectors.toList()));
    }

    public double workedDays() {
        return ActivityDay.workedDays(days);
    }

    public double daysOf(ActivityDayType type) {
        return ActivityDay.daysOf(days, type);
    }
}
