import {
  ChangeDetectionStrategy,
  Component,
  Input,
  LOCALE_ID,
  OnChanges,
  OnDestroy,
  SimpleChanges,
  inject
} from '@angular/core';
import { DOCUMENT, DecimalPipe, Location, formatDate, formatNumber } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { MatCardModule } from '@angular/material/card';
import { MatButtonModule } from '@angular/material/button';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatDialog } from '@angular/material/dialog';
import { MatIconModule } from '@angular/material/icon';
import { MatMenuModule } from '@angular/material/menu';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatProgressBarModule } from '@angular/material/progress-bar';
import { MatTooltipModule } from '@angular/material/tooltip';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { documentLanguage } from '../../../shared/locale/app-locale';
import { Observable, Subject, Subscription, of, switchMap, takeUntil } from 'rxjs';
import { HttpErrorResponse } from '@angular/common/http';
import { Router, RouterLink } from '@angular/router';
import { InvoiceService } from '../../../services/invoice/invoice.service';
import { invoiceErrorKey } from '../../invoices/invoice-errors';

import {
  ACTIVITY_REPORT_STATUS_COLORS,
  ActivityReportDay,
  ActivityReport,
  ActivityReportLink,
  ProjectDto
} from '../../../models';
import { ActivityReportService } from '../../../services/activity-report/activity-report.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { ActivityCalendarComponent } from '../../../shared/components/activity-calendar/activity-calendar.component';
import {
  ABSENCE_BRUSHES,
  DayBrush,
  WORK_BRUSHES,
  applyBrush,
  fillBusinessDays,
  totals
} from '../../../shared/components/activity-calendar/activity-calendar.util';
import { saveBlob } from '../../../shared/utils/download-file';
import { ClientEmailDialogComponent, ClientEmailDialogData } from '../../../shared/components/client-email-dialog/client-email-dialog.component';
import { CopyService } from '../../../shared/services/copy.service';
import { missionLastDay } from '../../../services/project/project-filter.util';
import { countKey } from '../../../shared/utils/count-key';
import { keepTallestHeight } from '../../../shared/utils/keep-tallest-height';
import {
  ActivityValidatorChoice,
  ActivityValidatorDialogComponent,
  ActivityValidatorDialogData,
  ValidatorCompany
} from './activity-validator-dialog.component';

const BRUSH_ICONS: Record<DayBrush, string> = {
  WORKED: 'work',
  ONSITE: 'business',
  REMOTE: 'home',
  ABSENCE: 'event_busy',
  HALF_ABSENCE: 'event_busy',
  CLEAR: 'backspace'
};

/**
 * The monthly activity reports (CRA) of an accepted mission: record the month's days, send it to the client or ESN
 * through a validation link, follow its approval, and download it as PDF.
 */
@Component({
  selector: 'app-activity-report-card',
  imports: [
    DecimalPipe,
    FormsModule,
    MatCardModule,
    MatButtonModule,
    MatCheckboxModule,
    MatIconModule,
    MatMenuModule,
    MatFormFieldModule,
    MatInputModule,
    MatProgressBarModule,
    MatTooltipModule,
    RouterLink,
    TranslateModule,
    ActivityCalendarComponent
  ],
  templateUrl: './activity-report-card.component.html',
  styleUrls: ['./activity-report-card.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class ActivityReportCardComponent implements OnChanges, OnDestroy {
  @Input({ required: true }) project!: ProjectDto;

  private readonly reports = inject(ActivityReportService);
  private readonly invoices = inject(InvoiceService);
  private readonly router = inject(Router);
  private readonly notifications = inject(NotificationService);
  private readonly confirmDialog = inject(ConfirmDialogService);
  private readonly translate = inject(TranslateService);
  private readonly dialog = inject(MatDialog);
  private readonly copier = inject(CopyService);
  private readonly location = inject(Location);
  private readonly document = inject(DOCUMENT);
  private readonly locale = inject(LOCALE_ID);
  private readonly destroy$ = new Subject<void>();
  private loadMonthSub?: Subscription;

  readonly workBrushes = WORK_BRUSHES;
  readonly absenceBrushes = ABSENCE_BRUSHES;
  readonly brushIcons = BRUSH_ICONS;
  readonly statusColors = ACTIVITY_REPORT_STATUS_COLORS;

  year = 0;
  month = 0;
  report?: ActivityReport;
  /** The days being edited, saved with the comment. */
  days: ActivityReportDay[] = [];
  comment = '';
  includeMissionLogInPdf = false;
  savedReports: ActivityReport[] = [];
  /** A day worked without saying where, unless a place is picked. */
  brush: DayBrush = 'WORKED';
  dirty = false;
  isLoading = false;
  isBusy = false;
  /** The validation link, known only right after it was issued. */
  link?: string;
  /** The validator the link was just emailed to. */
  emailedTo?: string;
  linkExpiresAt?: string;

  constructor() {
    // Past the heights its styles hold for the tallest month, the card keeps the tallest it has been.
    keepTallestHeight();
  }

  ngOnChanges(changes: SimpleChanges): void {
    const previous = changes['project']?.previousValue as ProjectDto | undefined;
    if (!this.project?.id || previous?.id === this.project.id) {
      return;
    }
    this.brush = 'WORKED';
    const start = this.initialMonth();
    this.year = start.year;
    this.month = start.month;
    this.loadSavedReports();
    this.loadMonth();
  }

  ngOnDestroy(): void {
    this.destroy$.next();
    this.destroy$.complete();
  }

  /** Whether the brush records a day worked, saying where or not. */
  get workBrush(): boolean {
    return WORK_BRUSHES.includes(this.brush);
  }

  get absenceBrush(): boolean {
    return ABSENCE_BRUSHES.includes(this.brush);
  }

  get isInvoiced(): boolean {
    return !!this.report?.invoiceId;
  }

  get isForfaitWithoutRate(): boolean {
    return this.project.pricingKind === 'FORFAIT' && !this.project.dailyRate;
  }

  get editable(): boolean {
    return !this.isInvoiced && (this.report?.status === 'DRAFT' || this.report?.status === 'REJECTED');
  }

  get monthLabel(): string {
    return this.formatMonth(this.year, this.month);
  }

  /** Totals of the days on screen, saved or not. */
  get liveTotals(): ReturnType<typeof totals> {
    return totals(this.days);
  }

  get liveAmount(): number | undefined {
    return this.report?.dailyRate ? this.liveTotals.worked * this.report.dailyRate : undefined;
  }

  /** The client whose template prints the PDF: the ESN when the mission has one. */
  get templateOwner(): string | undefined {
    return this.project.middlemanName || this.project.clientName;
  }

  /** The email sending the month's validation link: its month, mission, days worked and the link. */
  linkEmail(): { subject: string; body: string } {
    const params = {
      month: this.monthLabel,
      role: this.project.role,
      days: formatNumber(this.liveTotals.worked, this.locale, '1.0-1'),
      link: this.link
    };
    return { subject: this.translate.instant('activityReports.link.emailSubject', params),
      body: this.translate.instant(countKey('activityReports.link.emailBody', this.liveTotals.worked), params) };
  }

  get mailtoHref(): string {
    const { subject, body } = this.linkEmail();
    return `mailto:?subject=${encodeURIComponent(subject)}&body=${encodeURIComponent(body)}`;
  }

  /** Who approves the month: the ESN when the mission has one, else the client. */
  get approverId(): number | undefined {
    return this.project.middlemanId ?? this.project.clientId;
  }

  /** Emails the validation link to one of the approver's contacts, greeted by name and signed. */
  emailLink(): void {
    const approverId = this.approverId;
    if (!approverId || !this.link) {
      return;
    }
    const { subject, body } = this.linkEmail();
    const data: ClientEmailDialogData = {
      title: this.translate.instant('activityReports.link.email'),
      clientId: approverId,
      projectId: this.project.id ?? null,
      language: documentLanguage(this.translate),
      write: (firstName, signature) => ({ subject,
        body: (firstName ? body.replace(/^([^,\n]+),/, `$1 ${firstName},`) : body) + (signature ? `\n${signature}` : '') })
    };
    this.dialog.open(ClientEmailDialogComponent, { data, width: '640px', maxWidth: '95vw', autoFocus: 'first-tabbable' });
  }

  formatMonth(year: number, month: number): string {
    const label = formatDate(new Date(year, month - 1, 1), 'MMMM y', this.locale);
    return label.charAt(0).toUpperCase() + label.slice(1);
  }

  formatDay(isoDateTime?: string): string {
    return isoDateTime ? formatDate(isoDateTime, 'mediumDate', this.locale) : '';
  }

  changeMonth(delta: number): void {
    const target = new Date(this.year, this.month - 1 + delta, 1);
    this.openMonth(target.getFullYear(), target.getMonth() + 1);
  }

  openMonth(year: number, month: number): void {
    if (year === this.year && month === this.month) {
      return;
    }
    this.confirmDiscard().subscribe(confirmed => {
      if (confirmed) {
        this.year = year;
        this.month = month;
        this.loadMonth();
      }
    });
  }

  onDayToggled(date: string): void {
    this.days = applyBrush(this.days, date, this.brush);
    this.dirty = true;
  }

  fill(): void {
    if (!this.report) {
      return;
    }
    // Days worked, saying nothing of where: only a place picked says it.
    this.days = fillBusinessDays(this.days, this.year, this.month, this.report.publicHolidays, 'WORKED',
      this.report.missionStart, this.report.missionEnd);
    this.dirty = true;
  }

  clearAll(): void {
    this.days = [];
    this.dirty = true;
  }

  save(): void {
    if (this.isBusy || this.isLoading) {
      return;
    }
    this.isBusy = true;
    this.saveChanges().pipe(takeUntil(this.destroy$)).subscribe({
      next: () => {
        this.isBusy = false;
        this.notifications.success('activityReports.saved', 2500);
      },
      error: (error: unknown) => this.fail('activityReports.saveError', error)
    });
  }

  /** Designated validator names for the card summary (1 or 2 contacts). */
  get validatorNames(): string {
    return [this.report?.validatorContactName, this.report?.secondaryValidatorContactName].filter(Boolean).join(', ');
  }

  /**
   * Sends the month for validation, to the mission's designated validator(s); a mission without one asks first, or to
   * send without an email, the link then shown to pass on.
   */
  submit(): void {
    if (this.isBusy || this.isLoading) {
      return;
    }
    if (this.report?.validatorContactId) {
      this.send();
      return;
    }
    this.askValidator(true).subscribe(choice => {
      if (choice) {
        this.send(choice.contactId ?? undefined, choice.secondaryContactId ?? undefined);
      }
    });
  }

  /** Chooses, changes or clears who validates the mission's reports (1 or 2 contacts), kept for the months to come. */
  chooseValidator(): void {
    this.askValidator(false).pipe(
      switchMap(choice => choice
        ? (choice.contactId === null
          ? this.reports.setValidator(this.project.id!, this.year, this.month, null, null)
          : (choice.secondaryContactId !== undefined
            ? this.reports.setValidator(this.project.id!, this.year, this.month, choice.contactId, choice.secondaryContactId)
            : this.reports.setValidator(this.project.id!, this.year, this.month, choice.contactId)))
        : of(null)),
      takeUntil(this.destroy$)
    ).subscribe({
      next: month => {
        if (month && this.report) {
          // The days being recorded stay as they are.
          this.report = {
            ...this.report,
            validatorContactId: month.validatorContactId,
            validatorContactName: month.validatorContactName,
            secondaryValidatorContactId: month.secondaryValidatorContactId,
            secondaryValidatorContactName: month.secondaryValidatorContactName
          };
          this.notifications.success('activityReports.validator.saved');
        }
      },
      error: () => this.notifications.error('activityReports.validator.saveError')
    });
  }

  private askValidator(sending: boolean): Observable<ActivityValidatorChoice | undefined> {
    // The ESN first, the one who validates when the mission has one.
    const companies: ValidatorCompany[] = [];
    if (this.project.middlemanId) {
      companies.push({ id: this.project.middlemanId, name: this.project.middlemanName ?? '' });
    }
    if (this.project.clientId) {
      companies.push({ id: this.project.clientId, name: this.project.clientName ?? '' });
    }
    const data: ActivityValidatorDialogData = {
      companies,
      contactId: this.report?.validatorContactId,
      ...(this.report?.secondaryValidatorContactId ? { secondaryContactId: this.report.secondaryValidatorContactId } : {}),
      sending
    };
    return this.dialog.open<ActivityValidatorDialogComponent, ActivityValidatorDialogData, ActivityValidatorChoice>(
      ActivityValidatorDialogComponent, { data, width: '600px', maxWidth: '95vw', autoFocus: 'first-tabbable' }).afterClosed();
  }

  private send(validatorContactId?: number, secondaryValidatorContactId?: number): void {
    this.isBusy = true;
    this.saveChanges()
      .pipe(
        switchMap(() => secondaryValidatorContactId
          ? this.reports.submit(this.project.id!, this.year, this.month, validatorContactId, secondaryValidatorContactId)
          : this.reports.submit(this.project.id!, this.year, this.month, validatorContactId)),
        takeUntil(this.destroy$)
      )
      .subscribe({
        next: link => {
          this.showLink(link);
          this.notifications.success('activityReports.submitted', 4000);
        },
        error: (error: unknown) => this.fail('activityReports.submitError', error)
      });
  }

  renewLink(): void {
    if (this.isBusy) {
      return;
    }
    this.isBusy = true;
    this.reports.renewLink(this.project.id!, this.year, this.month).pipe(takeUntil(this.destroy$)).subscribe({
      next: link => this.showLink(link),
      error: () => this.fail('activityReports.link.renewError')
    });
  }

  copyLink(): void {
    if (this.link) {
      this.copier.copy(this.link, 'activityReports.link.copied', 'activityReports.link.copyFailed');
    }
  }

  reopen(): void {
    const report = this.report;
    if (!report) {
      return;
    }
    const validated = report.status === 'VALIDATED';
    this.confirmDialog.confirm({
      messageKey: validated ? 'activityReports.reopenValidatedConfirm' : 'activityReports.reopenConfirm',
      messageParams: { name: report.validatorName },
      danger: validated
    }).pipe(takeUntil(this.destroy$)).subscribe(confirmed => {
      if (!confirmed) {
        return;
      }
      this.isBusy = true;
      this.reports.reopen(this.project.id!, this.year, this.month).pipe(takeUntil(this.destroy$)).subscribe({
        next: reopened => {
          this.applyReport(reopened);
          this.isBusy = false;
          this.loadSavedReports();
          this.notifications.success('activityReports.reopened', 2500);
        },
        error: () => this.fail('activityReports.reopenError')
      });
    });
  }

  /** Drafts the invoice of the month's days worked (saving dirty changes first), then opens the invoices. */
  invoice(): void {
    if (this.isBusy) {
      return;
    }
    this.isBusy = true;
    this.saveChanges()
      .pipe(
        switchMap(() => this.invoices.fromReport(this.project.id!, this.year, this.month)),
        takeUntil(this.destroy$)
      )
      .subscribe({
        next: () => {
          this.isBusy = false;
          this.notifications.success('activityReports.invoiced');
          void this.router.navigate(['/invoices']);
        },
        error: (error: HttpErrorResponse) => {
          this.isBusy = false;
          const key = invoiceErrorKey(error, 'activityReports.invoiceError');
          if (key === 'errors.recordChangedMeanwhile') {
            this.notifications.errorWithAction('errors.recordChangedMeanwhile', 'common.reload', 8000)
              .pipe(takeUntil(this.destroy$))
              .subscribe(() => this.loadMonth());
            return;
          }
          this.notifications.error(key);
          if (key === 'invoices.errors.alreadyInvoiced') {
            void this.router.navigate(['/invoices']);
          }
        }
      });
  }

  downloadPdf(): void {
    if (this.isBusy) {
      return;
    }
    const month = String(this.month).padStart(2, '0');
    this.isBusy = true;
    this.saveChanges()
      .pipe(
        switchMap(() => this.includeMissionLogInPdf
          ? this.reports.downloadPdf(this.project.id!, this.year, this.month, true)
          : this.reports.downloadPdf(this.project.id!, this.year, this.month)),
        takeUntil(this.destroy$)
      )
      .subscribe({
        next: blob => {
          this.isBusy = false;
          const slug = this.roleSlug(this.project.role);
          saveBlob(blob, `CRA-${this.year}-${month}${slug ? `-${slug}` : ''}.pdf`);
        },
        error: (error: unknown) => this.fail('activityReports.pdfError', error)
      });
  }

  private roleSlug(role?: string | null): string {
    const clean = (role ?? '').normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase()
      .replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '');
    if (clean.length <= 40) {
      return clean;
    }
    const cut = clean.lastIndexOf('-', 40);
    return cut > 0 ? clean.slice(0, cut) : clean.slice(0, 40);
  }

  private loadMonth(): void {
    this.loadMonthSub?.unsubscribe();
    this.isLoading = true;
    this.link = undefined;
    this.emailedTo = undefined;
    this.loadMonthSub = this.reports.getReport(this.project.id!, this.year, this.month).pipe(takeUntil(this.destroy$)).subscribe({
      next: report => {
        this.applyReport(report);
        this.isLoading = false;
      },
      error: () => {
        this.report = undefined;
        this.isLoading = false;
        this.notifications.error('activityReports.loadError');
      }
    });
  }

  private loadSavedReports(): void {
    this.reports.getReports(this.project.id!).pipe(takeUntil(this.destroy$)).subscribe({
      next: reports => this.savedReports = reports,
      error: () => this.savedReports = []
    });
  }

  /** Saves the month when it has unsaved changes, answering the saved report. */
  private saveChanges(): Observable<ActivityReport> {
    if (!this.dirty && this.report?.id) {
      return of(this.report);
    }
    const update = {
      comment: this.comment.trim() || undefined,
      days: this.days,
      ...(this.report?.version !== undefined ? { version: this.report.version } : {})
    };
    return this.reports.save(this.project.id!, this.year, this.month, update).pipe(
      switchMap(saved => {
        this.applyReport(saved);
        this.loadSavedReports();
        return of(saved);
      })
    );
  }

  private showLink(link: ActivityReportLink): void {
    this.applyReport(link.report);
    const path = this.location.prepareExternalUrl('/activity-report');
    this.link = `${new URL(path, this.document.baseURI).href}#${link.token}`;
    this.linkExpiresAt = link.expiresAt;
    this.emailedTo = link.emailedTo;
    this.isBusy = false;
    this.loadSavedReports();
  }

  private applyReport(report: ActivityReport): void {
    this.report = report;
    this.days = [...report.days];
    this.comment = report.comment ?? '';
    this.dirty = false;
  }

  private fail(messageKey: string, error?: unknown): void {
    this.isBusy = false;
    if (error instanceof HttpErrorResponse && error.status === 409) {
      this.notifications.errorWithAction('errors.recordChangedMeanwhile', 'common.reload', 8000)
        .pipe(takeUntil(this.destroy$))
        .subscribe(() => this.loadMonth());
      return;
    }
    this.notifications.error(messageKey);
  }

  private confirmDiscard(): Observable<boolean> {
    return this.dirty
      ? this.confirmDialog.confirm({ messageKey: 'activityReports.discardConfirm', danger: true })
      : of(true);
  }

  /** The current month, kept within the mission when its dates are known. */
  private initialMonth(): { year: number; month: number } {
    const today = new Date();
    let current = today.getFullYear() * 12 + today.getMonth();
    const start = monthIndex(this.project.startDate);
    if (start !== undefined && current < start) {
      current = start;
    }
    // The month of its last day: the day it ended, else the end of its duration (from 15 January, a month ends in February).
    const end = monthIndex(missionLastDay(this.project));
    if (end !== undefined && current > end) {
      current = end;
    }
    return { year: Math.floor(current / 12), month: (current % 12) + 1 };
  }
}

/** Months since year 0 of an ISO date, to compare months. */
function monthIndex(isoDate?: string): number | undefined {
  if (!isoDate) {
    return undefined;
  }
  const [year, month] = isoDate.split('-').map(Number);
  return year * 12 + month - 1;
}
