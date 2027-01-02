package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.ActivityReportDto;
import dev.swirlit.indezy.dto.PublicActivityReportDto;
import dev.swirlit.indezy.model.ActivityReport;
import dev.swirlit.indezy.model.Invoice;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.InvoiceStatus;
import dev.swirlit.indezy.pdf.ActivityReportPdfRenderer;
import dev.swirlit.indezy.repository.InvoiceRepository;

import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * PDF rendering, validator notice assembly, and read-side DTO projection helpers extracted from {@link ActivityReportService}.
 */
final class ActivityReportRenderingHelper {

    private ActivityReportRenderingHelper() {
    }

    static List<ActivityReportService.LinkNotice> linkNotices(
            Transactions tx, ActivityReportNoticeService notices, ActivityReportPdfRenderer pdfRenderer,
            MissionLogService missionLogService, Supplier<Project> projectLoader,
            Supplier<ActivityReport> reportLoader, YearMonth month) {
        ActivityReportNoticeService.PreparedLinkNotice prepared = tx.read(() ->
            notices.prepareLinkNotices(projectLoader.get(), reportLoader, month, missionLogService));
        return notices.attachPdf(prepared, pdfRenderer);
    }

    static ActivityReportService.PdfFile renderPdf(
            Transactions tx, ActivityReportNoticeService notices, ActivityReportPdfRenderer pdfRenderer,
            MissionLogService missionLogService, Runnable verifyProject,
            Supplier<ActivityReport> reportLoader, boolean includeMissionLog) {
        ActivityReportNoticeService.RenderInput input = tx.read(() -> {
            verifyProject.run();
            return notices.prepareRender(reportLoader.get(), includeMissionLog, missionLogService);
        });
        return notices.renderPrepared(input, pdfRenderer);
    }

    static ActivityReportService.PdfFile renderPublicPdf(
            Transactions tx, ActivityReportNoticeService notices, ActivityReportPdfRenderer pdfRenderer,
            MissionLogService missionLogService, Supplier<ActivityReport> reportLoader) {
        ActivityReportNoticeService.RenderInput input = tx.read(() ->
            notices.prepareRender(reportLoader.get(), false, missionLogService));
        return notices.renderPrepared(input, pdfRenderer);
    }

    static List<ActivityReportDto> toReportDtos(Project project, List<ActivityReport> found, InvoiceRepository invoiceRepository) {
        Map<Long, Invoice> invoices = ActivityReportValidationHelper.invoicesByReport(invoiceRepository, found);
        return found.stream().map(report -> ActivityReportCalendarMapper.toDto(
            project, report, true, report.getId() == null ? null : invoices.get(report.getId()))).toList();
    }

    static List<ActivityReportDto> toFreelanceDtos(List<ActivityReport> found, InvoiceRepository invoiceRepository) {
        Map<Long, Invoice> invoices = ActivityReportValidationHelper.invoicesByReport(invoiceRepository, found);
        return found.stream().map(report -> ActivityReportCalendarMapper.toDto(
            report.getProject(), report, true, report.getId() == null ? null : invoices.get(report.getId()))).toList();
    }

    static ActivityReportDto toDto(Project project, ActivityReport report, boolean forFreelance, InvoiceRepository invoiceRepository) {
        Invoice linked = null;
        if (forFreelance && report.getId() != null && invoiceRepository != null) {
            linked = invoiceRepository.findFirstByActivityReportIdAndStatusNot(report.getId(), InvoiceStatus.CREDITED).orElse(null);
        }
        return ActivityReportCalendarMapper.toDto(project, report, forFreelance, linked);
    }

    static ActivityReportDto reportOrCalendar(Project project, Optional<ActivityReport> found, YearMonth month,
                                              InvoiceRepository invoiceRepository) {
        return found.map(report -> toDto(project, report, true, invoiceRepository))
            .orElseGet(() -> ActivityReportCalendarMapper.calendar(project, month, true));
    }

    static PublicActivityReportDto toPublicDto(ActivityReport report) {
        return ActivityReportCalendarMapper.toPublicDto(report);
    }
}
