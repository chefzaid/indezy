package dev.swirlit.indezy.service;

import dev.swirlit.indezy.constants.ErrorMessages;
import dev.swirlit.indezy.dto.ActivityReportDecisionRequest;
import dev.swirlit.indezy.dto.ActivityReportLinkDto;
import dev.swirlit.indezy.dto.PublicActivityReportDto;
import dev.swirlit.indezy.exception.FieldRejectedException;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.ActivityReport;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.Invoice;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.ActivityReportStatus;
import dev.swirlit.indezy.model.enums.InvoiceStatus;
import dev.swirlit.indezy.model.enums.WebhookEvent;
import dev.swirlit.indezy.repository.ActivityReportRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.InvoiceRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.util.Tokens;
import lombok.extern.slf4j.Slf4j;

import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Package-private validator resolution, link token issuance, public decision and invoice lookup helper for {@link ActivityReportService}. */
@Slf4j
final class ActivityReportValidationHelper {

    private static final int MAX_TOKEN_LENGTH = 128;

    private ActivityReportValidationHelper() {
    }

    static void applyValidators(ContactRepository contactRepository, Project project, Long primaryId, Long secondaryId) {
        if (primaryId == null) {
            project.setActivityValidator(null);
            project.setSecondaryActivityValidator(null);
            return;
        }
        Contact primary = validatorContact(contactRepository, project, primaryId);
        Contact secondary = secondaryId != null && !Objects.equals(secondaryId, primaryId) ?
            validatorContact(contactRepository, project, secondaryId) : null;
        project.setActivityValidator(primary);
        project.setSecondaryActivityValidator(secondary);
    }

    private static Contact validatorContact(ContactRepository contactRepository, Project project, Long contactId) {
        Contact contact = contactRepository.findById(contactId)
            .filter(found -> found.getFreelance() != null && Objects.equals(found.getFreelance().getId(), project.getFreelance().getId()))
            .orElseThrow(() -> new FieldRejectedException("validatorContactId", ErrorMessages.ACTIVITY_REPORT_VALIDATOR_UNKNOWN));
        if (contact.getEmail() == null || contact.getEmail().isBlank()) {
            throw new FieldRejectedException("validatorContactId", ErrorMessages.ACTIVITY_REPORT_VALIDATOR_WITHOUT_EMAIL);
        }
        return contact;
    }

    static ActivityReportLinkDto issueLink(ActivityReportRepository repository, Clock clock, Project project, ActivityReport report,
                                           java.util.function.BiFunction<Project, ActivityReport, dev.swirlit.indezy.dto.ActivityReportDto> mapper) {
        String token = Tokens.random();
        Instant expiresAt = clock.instant().plus(ActivityReportService.LINK_VALIDITY);
        report.setValidationTokenHash(Tokens.sha256Hex(token));
        report.setValidationExpiresAt(expiresAt);
        ActivityReport saved = repository.saveAndFlush(report);
        log.info("Issued a validation link for activity report {} of project {}", saved.getId(), project.getId());
        return new ActivityReportLinkDto(token, expiresAt, mapper.apply(project, saved));
    }

    static ActivityReport findByToken(ActivityReportRepository repository, UserRepository users, Clock clock, String token) {
        if (token == null || token.isBlank() || token.length() > MAX_TOKEN_LENGTH) {
            throw new ResourceNotFoundException(ErrorMessages.ACTIVITY_REPORT_LINK_INVALID);
        }
        return repository.findByValidationTokenHash(Tokens.sha256Hex(token.trim()))
            .filter(report -> report.getValidationExpiresAt() != null && report.getValidationExpiresAt().isAfter(clock.instant()))
            .filter(report -> ownerActive(users, report))
            .orElseThrow(() -> new ResourceNotFoundException(ErrorMessages.ACTIVITY_REPORT_LINK_INVALID));
    }

    private static boolean ownerActive(UserRepository userRepo, ActivityReport report) {
        if (userRepo == null) {
            return true;
        }
        if (report.getProject() == null || report.getProject().getFreelance() == null) {
            return false;
        }
        return userRepo.findByEmail(report.getProject().getFreelance().getEmail())
            .map(User::isActive)
            .orElse(false);
    }

    static PublicActivityReportDto decide(ActivityReportService service, String token, ActivityReportDecisionRequest request) {
        ActivityReport report = findByToken(service.activityReportRepository, service.users, service.clock, token);
        if (report.getStatus() != ActivityReportStatus.SUBMITTED) {
            throw new InvalidStateException(ErrorMessages.ACTIVITY_REPORT_NOT_SUBMITTED);
        }
        boolean approved = Boolean.TRUE.equals(request.getApproved());
        String comment = trimToNull(request.getComment());
        if (!approved && comment == null) {
            throw new IllegalArgumentException(ErrorMessages.ACTIVITY_REPORT_REJECTION_REASON_REQUIRED);
        }
        report.setStatus(approved ? ActivityReportStatus.VALIDATED : ActivityReportStatus.REJECTED);
        report.setValidatorName(request.getValidatorName() == null ? "" : request.getValidatorName().trim());
        report.setDecidedAt(service.clock.instant());
        report.setDecisionComment(comment);
        ActivityReport saved = service.activityReportRepository.saveAndFlush(report);
        Long workspace = saved.getProject().getFreelance() == null ? null : saved.getProject().getFreelance().getId();
        service.webhooks.publish(workspace, approved ? WebhookEvent.ACTIVITY_REPORT_APPROVED : WebhookEvent.ACTIVITY_REPORT_REJECTED,
            WebhookPayloads.report(saved));
        service.notices.pushReportDecision(saved, approved, service.pushService, service.users);
        log.info("Activity report {} {} through its validation link", saved.getId(), saved.getStatus());
        return ActivityReportCalendarMapper.toPublicDto(saved);
    }

    static Map<Long, Invoice> invoicesByReport(InvoiceRepository invRepo, List<ActivityReport> reports) {
        if (invRepo == null || reports.isEmpty()) {
            return Map.of();
        }
        List<Long> ids = reports.stream().map(ActivityReport::getId).filter(Objects::nonNull).toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<Long, Invoice> map = new HashMap<>();
        for (Invoice inv : invRepo.findByActivityReportIdInAndStatusNot(ids, InvoiceStatus.CREDITED)) {
            if (inv.getActivityReportId() != null) {
                map.putIfAbsent(inv.getActivityReportId(), inv);
            }
        }
        return map;
    }

    static String trimToNull(String text) {
        return text == null || text.isBlank() ? null : text.trim();
    }
}
