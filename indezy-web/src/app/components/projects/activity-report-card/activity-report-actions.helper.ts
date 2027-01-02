import { Observable } from 'rxjs';
import { HttpErrorResponse } from '@angular/common/http';
import { Router } from '@angular/router';
import { ActivityReport, ActivityReportDay, ActivityReportLink } from '../../../models';
import { ActivityReportService } from '../../../services/activity-report/activity-report.service';
import { InvoiceService } from '../../../services/invoice/invoice.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { saveBlob } from '../../../shared/utils/download-file';
import { invoiceErrorKey } from '../../invoices/invoice-errors';
import { buildActivityReportPdfFilename } from './activity-report-lifecycle.helper';
import { ActivityValidatorChoice } from './activity-validator-dialog.component';

export function requestSubmitActivityReport(
  reports: ActivityReportService,
  projectId: number,
  year: number,
  month: number,
  validatorContactId?: number,
  secondaryValidatorContactId?: number,
  version?: number
): Observable<ActivityReportLink> {
  if (version !== undefined) {
    return reports.submit(projectId, year, month, validatorContactId, secondaryValidatorContactId, version);
  }
  return secondaryValidatorContactId
    ? reports.submit(projectId, year, month, validatorContactId, secondaryValidatorContactId)
    : reports.submit(projectId, year, month, validatorContactId);
}

export function requestSetActivityValidator(
  reports: ActivityReportService,
  projectId: number,
  year: number,
  month: number,
  choice: ActivityValidatorChoice,
  version?: number
): Observable<ActivityReport> {
  if (choice.contactId === null) {
    return version !== undefined
      ? reports.setValidator(projectId, year, month, null, null, version)
      : reports.setValidator(projectId, year, month, null, null);
  }
  if (version !== undefined) {
    return reports.setValidator(projectId, year, month, choice.contactId, choice.secondaryContactId, version);
  }
  return choice.secondaryContactId !== undefined
    ? reports.setValidator(projectId, year, month, choice.contactId, choice.secondaryContactId)
    : reports.setValidator(projectId, year, month, choice.contactId);
}

export function requestReopenActivityReport(
  reports: ActivityReportService,
  projectId: number,
  year: number,
  month: number,
  version?: number
): Observable<ActivityReport> {
  return version !== undefined
    ? reports.reopen(projectId, year, month, version)
    : reports.reopen(projectId, year, month);
}

export function requestDownloadActivityReportPdf(
  reports: ActivityReportService,
  projectId: number,
  year: number,
  month: number,
  includeMissionLog: boolean
): Observable<Blob> {
  return includeMissionLog
    ? reports.downloadPdf(projectId, year, month, true)
    : reports.downloadPdf(projectId, year, month);
}

export function buildReopenConfirmDialogConfig(report: ActivityReport): {
  messageKey: string;
  messageParams: { name: string | undefined };
  danger: boolean;
} {
  const validated = report.status === 'VALIDATED';
  return {
    messageKey: validated ? 'activityReports.reopenValidatedConfirm' : 'activityReports.reopenConfirm',
    messageParams: { name: report.validatorName },
    danger: validated
  };
}

export function handleActivityInvoiceError(
  error: HttpErrorResponse,
  notifications: NotificationService,
  router: Router,
  onConflictReload: () => void
): void {
  const key = invoiceErrorKey(error, 'activityReports.invoiceError');
  if (key === 'errors.recordChangedMeanwhile') {
    onConflictReload();
    return;
  }
  notifications.error(key);
  if (key === 'invoices.errors.alreadyInvoiced') {
    void router.navigate(['/invoices']);
  }
}

export function saveActivityPdfBlob(blob: Blob, year: number, month: number, role?: string | null): void {
  saveBlob(blob, buildActivityReportPdfFilename(year, month, role));
}

export function requestInvoiceFromReport(
  invoices: InvoiceService,
  projectId: number,
  year: number,
  month: number
): Observable<unknown> {
  return invoices.fromReport(projectId, year, month);
}

export function confirmDiscardActivityChanges(
  dirty: boolean,
  confirmDialog: ConfirmDialogService
): Observable<boolean> | null {
  return dirty ? confirmDialog.confirm({ messageKey: 'activityReports.discardConfirm', danger: true }) : null;
}

export function applyReportToState(
  state: { report?: ActivityReport; days: ActivityReportDay[]; comment: string; dirty: boolean },
  report: ActivityReport
): void {
  state.report = report;
  state.days = [...report.days];
  state.comment = report.comment ?? '';
  state.dirty = false;
}
