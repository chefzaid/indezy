import { HttpErrorResponse } from '@angular/common/http';
import { Router } from '@angular/router';
import { Observable, Subject, of, switchMap, takeUntil } from 'rxjs';
import { ActivityReport, ActivityReportLink, ProjectDto } from '../../../models';
import { ActivityReportService } from '../../../services/activity-report/activity-report.service';
import { InvoiceService } from '../../../services/invoice/invoice.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import * as lifecycle from './activity-report-lifecycle.helper';
import * as reportActions from './activity-report-actions.helper';
import { ActivityValidatorChoice } from './activity-validator-dialog.component';

export interface ActivityReportWorkflowHost {
  project: ProjectDto;
  year: number;
  month: number;
  report?: ActivityReport;
  includeMissionLogInPdf: boolean;
  isBusy: boolean;
  isLoading: boolean;
  saveChanges(): Observable<ActivityReport>;
  applyReport(report: ActivityReport): void;
  showLink(link: ActivityReportLink): void;
  loadMonth(): void;
  loadSavedReports(): void;
  emitProjectChanged(): void;
  fail(messageKey: string, error?: unknown): void;
}

export function runChooseActivityValidator(
  host: ActivityReportWorkflowHost,
  askValidator$: Observable<ActivityValidatorChoice | undefined>,
  reports: ActivityReportService,
  notifications: NotificationService,
  destroy$: Subject<void>
): void {
  askValidator$.pipe(
    switchMap(choice => choice
      ? reportActions.requestSetActivityValidator(reports, host.project.id!, host.year, host.month, choice, host.project.version)
      : of(null)),
    takeUntil(destroy$)
  ).subscribe({
    next: month => {
      if (month && host.report) {
        host.report = lifecycle.mergeActivityReportValidator(host.report, month);
        notifications.success('activityReports.validator.saved');
        host.emitProjectChanged();
      }
    },
    error: (error: unknown) => {
      if (error instanceof HttpErrorResponse && error.status === 409) {
        notifications.errorWithAction('errors.recordChangedMeanwhile', 'common.reload', 8000)
          .pipe(takeUntil(destroy$))
          .subscribe(() => {
            host.emitProjectChanged();
            host.loadMonth();
          });
        return;
      }
      notifications.error('activityReports.validator.saveError');
    }
  });
}

export function runSendActivityReport(
  host: ActivityReportWorkflowHost,
  reports: ActivityReportService,
  notifications: NotificationService,
  destroy$: Subject<void>,
  validatorContactId?: number,
  secondaryValidatorContactId?: number
): void {
  host.isBusy = true;
  host.saveChanges()
    .pipe(
      switchMap(saved => reportActions.requestSubmitActivityReport(
        reports, host.project.id!, host.year, host.month,
        validatorContactId, secondaryValidatorContactId, saved?.version ?? host.report?.version
      )),
      takeUntil(destroy$)
    )
    .subscribe({
      next: link => {
        host.showLink(link);
        notifications.success('activityReports.submitted', 4000);
      },
      error: (error: unknown) => host.fail('activityReports.submitError', error)
    });
}

export function runRenewActivityReportLink(
  host: ActivityReportWorkflowHost,
  reports: ActivityReportService,
  destroy$: Subject<void>
): void {
  if (host.isBusy) {
    return;
  }
  host.isBusy = true;
  const req$ = host.report?.version !== undefined
    ? reports.renewLink(host.project.id!, host.year, host.month, host.report.version)
    : reports.renewLink(host.project.id!, host.year, host.month);
  req$.pipe(takeUntil(destroy$)).subscribe({
    next: link => host.showLink(link),
    error: (error: unknown) => host.fail('activityReports.link.renewError', error)
  });
}

export function runReopenActivityReport(
  host: ActivityReportWorkflowHost,
  confirmDialog: ConfirmDialogService,
  reports: ActivityReportService,
  notifications: NotificationService,
  destroy$: Subject<void>
): void {
  const report = host.report;
  if (!report || host.isBusy) {
    return;
  }
  confirmDialog.confirm(reportActions.buildReopenConfirmDialogConfig(report)).pipe(takeUntil(destroy$)).subscribe(confirmed => {
    if (!confirmed || host.isBusy) {
      return;
    }
    host.isBusy = true;
    reportActions.requestReopenActivityReport(reports, host.project.id!, host.year, host.month, report.version)
      .pipe(takeUntil(destroy$))
      .subscribe({
        next: reopened => {
          host.applyReport(reopened);
          host.isBusy = false;
          host.loadSavedReports();
          notifications.success('activityReports.reopened', 2500);
        },
        error: (error: unknown) => host.fail('activityReports.reopenError', error)
      });
  });
}

export function runInvoiceActivityReport(
  host: ActivityReportWorkflowHost,
  invoices: InvoiceService,
  notifications: NotificationService,
  router: Router,
  destroy$: Subject<void>
): void {
  if (host.isBusy) {
    return;
  }
  host.isBusy = true;
  host.saveChanges()
    .pipe(
      switchMap(() => reportActions.requestInvoiceFromReport(invoices, host.project.id!, host.year, host.month)),
      takeUntil(destroy$)
    )
    .subscribe({
      next: () => {
        host.isBusy = false;
        notifications.success('activityReports.invoiced');
        void router.navigate(['/invoices']);
      },
      error: (error: HttpErrorResponse) => {
        host.isBusy = false;
        reportActions.handleActivityInvoiceError(error, notifications, router, () => {
          notifications.errorWithAction('errors.recordChangedMeanwhile', 'common.reload', 8000)
            .pipe(takeUntil(destroy$))
            .subscribe(() => host.loadMonth());
        });
      }
    });
}

export function runDownloadActivityReportPdf(
  host: ActivityReportWorkflowHost,
  reports: ActivityReportService,
  destroy$: Subject<void>
): void {
  if (host.isBusy) {
    return;
  }
  host.isBusy = true;
  host.saveChanges()
    .pipe(
      switchMap(() => reportActions.requestDownloadActivityReportPdf(
        reports, host.project.id!, host.year, host.month, host.includeMissionLogInPdf
      )),
      takeUntil(destroy$)
    )
    .subscribe({
      next: blob => {
        host.isBusy = false;
        reportActions.saveActivityPdfBlob(blob, host.year, host.month, host.project.role);
      },
      error: (error: unknown) => host.fail('activityReports.pdfError', error)
    });
}
