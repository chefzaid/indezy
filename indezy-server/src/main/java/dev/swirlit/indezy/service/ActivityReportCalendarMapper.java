package dev.swirlit.indezy.service;

import dev.swirlit.indezy.constants.ErrorMessages;
import dev.swirlit.indezy.dto.ActivityDayDto;
import dev.swirlit.indezy.dto.ActivityReportDto;
import dev.swirlit.indezy.dto.PublicActivityReportDto;
import dev.swirlit.indezy.dto.PublicHolidayDto;
import dev.swirlit.indezy.model.ActivityDay;
import dev.swirlit.indezy.model.ActivityReport;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.Invoice;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.ActivityDayPeriod;
import dev.swirlit.indezy.model.enums.ActivityDayType;
import dev.swirlit.indezy.model.enums.ActivityReportStatus;
import dev.swirlit.indezy.util.FrenchPublicHolidays;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * Maps monthly activity report day entries, French public-holiday calendars, freelance DTOs, and
 * public validation DTOs extracted from {@link ActivityReportService}.
 */
final class ActivityReportCalendarMapper {

    private ActivityReportCalendarMapper() {
    }

    /**
     * Converts requested day entries into normalized {@link ActivityDay} rows, validating month membership
     * and half-day slot uniqueness.
     */
    static List<ActivityDay> toDays(YearMonth month, List<ActivityDayDto> requested) {
        if (requested == null || requested.isEmpty()) {
            return List.of();
        }
        Map<LocalDate, List<ActivityDayDto>> byDate = new TreeMap<>();
        for (ActivityDayDto day : requested) {
            if (!YearMonth.from(day.getDate()).equals(month)) {
                throw new IllegalArgumentException(ErrorMessages.ACTIVITY_REPORT_DAY_OUTSIDE_MONTH);
            }
            byDate.computeIfAbsent(day.getDate(), date -> new ArrayList<>()).add(day);
        }
        List<ActivityDay> days = new ArrayList<>();
        byDate.forEach((date, entries) -> days.addAll(dayEntries(date, entries)));
        return days;
    }

    private static List<ActivityDay> dayEntries(LocalDate date, List<ActivityDayDto> entries) {
        if (entries.size() == 1 && !entries.getFirst().countsAsHalfDay()) {
            return List.of(new ActivityDay(date, entries.getFirst().getType(), false));
        }
        if (entries.size() > 2 || entries.stream().anyMatch(entry -> !entry.countsAsHalfDay())) {
            throw new IllegalArgumentException(ErrorMessages.ACTIVITY_REPORT_DUPLICATE_DAY);
        }
        EnumSet<ActivityDayPeriod> free = EnumSet.allOf(ActivityDayPeriod.class);
        entries.stream().map(ActivityDayDto::getPeriod).filter(Objects::nonNull).forEach(period -> {
            if (!free.remove(period)) {
                throw new IllegalArgumentException(ErrorMessages.ACTIVITY_REPORT_DUPLICATE_DAY);
            }
        });
        List<ActivityDay> halves = new ArrayList<>();
        for (ActivityDayDto entry : entries) {
            ActivityDayPeriod period = entry.getPeriod();
            if (period == null) {
                period = free.iterator().next();
                free.remove(period);
            }
            halves.add(new ActivityDay(date, entry.getType(), true, period));
        }
        halves.sort(ActivityDay.IN_ORDER);
        return halves;
    }

    /** The month's calendar for the mission: holidays, business days, mission dates and rate, without recorded days. */
    static ActivityReportDto calendar(Project project, YearMonth month, boolean forFreelance) {
        ActivityReportDto dto = new ActivityReportDto();
        dto.setYear(month.getYear());
        dto.setMonth(month.getMonthValue());
        dto.setStatus(ActivityReportStatus.DRAFT);
        dto.setDays(List.of());
        dto.setPublicHolidays(FrenchPublicHolidays.in(month).entrySet().stream()
            .map(entry -> new PublicHolidayDto(entry.getKey(), entry.getValue()))
            .toList());
        dto.setBusinessDays(FrenchPublicHolidays.businessDays(month));
        dto.setMissionStart(project.getStartDate());
        dto.setMissionEnd(project.lastDay());
        if (forFreelance) {
            dto.setProjectId(project.getId());
            Contact validator = project.getActivityValidator();
            dto.setValidatorContactId(validator != null ? validator.getId() : null);
            dto.setValidatorContactName(validator != null ? validator.getFullName() : null);
            Contact secondaryValidator = project.getSecondaryActivityValidator();
            dto.setSecondaryValidatorContactId(secondaryValidator != null ? secondaryValidator.getId() : null);
            dto.setSecondaryValidatorContactName(secondaryValidator != null ? secondaryValidator.getFullName() : null);
            dto.setDailyRate(project.getDailyRate());
            dto.setAmount(project.getDailyRate() != null ? 0.0 : null);
        }
        return dto;
    }

    static ActivityReportDto toDto(Project project, ActivityReport report, boolean forFreelance, Invoice linkedInvoice) {
        ActivityReportDto dto = calendar(project, report.getPeriod(), forFreelance);
        dto.setStatus(report.getStatus());
        dto.setComment(report.getComment());
        dto.setDays(report.getDays().stream().sorted(ActivityDay.IN_ORDER)
            .map(day -> new ActivityDayDto(day.getDate(), day.getType(), day.isHalfDay(), day.getHalf()))
            .toList());
        dto.setWorkedDays(report.getWorkedDays());
        dto.setOnsiteDays(report.getDaysOf(ActivityDayType.ONSITE));
        dto.setRemoteDays(report.getDaysOf(ActivityDayType.REMOTE));
        dto.setAbsenceDays(report.getDaysOf(ActivityDayType.ABSENCE));
        dto.setSubmittedAt(report.getSubmittedAt());
        dto.setValidatorName(report.getValidatorName());
        dto.setDecidedAt(report.getDecidedAt());
        dto.setDecisionComment(report.getDecisionComment());
        if (forFreelance) {
            dto.setId(report.getId());
            dto.setAmount(project.getDailyRate() != null ? report.getWorkedDays() * project.getDailyRate() : null);
            dto.setLinkExpiresAt(report.getValidationExpiresAt());
            if (linkedInvoice != null) {
                dto.setInvoiceId(linkedInvoice.getId());
                dto.setInvoiceNumber(linkedInvoice.getNumber());
            }
            dto.setUpdatedAt(report.getUpdatedAt());
            dto.setVersion(report.getVersion());
        }
        return dto;
    }

    static PublicActivityReportDto toPublicDto(ActivityReport report) {
        Project project = report.getProject();
        PublicActivityReportDto dto = new PublicActivityReportDto();
        dto.setConsultantName(ActivityReportNoticeService.fullName(project.getFreelance()));
        dto.setClientName(project.getClient() != null ? project.getClient().getCompanyName() : null);
        dto.setMiddlemanName(project.getMiddleman() != null ? project.getMiddleman().getCompanyName() : null);
        dto.setMissionRole(project.getRole());
        dto.setShowsLocation(ActivityReportNoticeService.templateOf(project).showsLocation());
        dto.setValidatorNames(Stream.of(project.getActivityValidator(), project.getSecondaryActivityValidator())
            .filter(Objects::nonNull)
            .map(Contact::getFullName)
            .filter(name -> name != null && !name.isBlank())
            .distinct()
            .toList());
        dto.setReport(toDto(project, report, false, null));
        return dto;
    }
}
