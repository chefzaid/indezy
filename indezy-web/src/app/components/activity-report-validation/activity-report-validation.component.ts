import {
  ChangeDetectionStrategy, Component, ElementRef, Injector, LOCALE_ID, OnDestroy, OnInit, afterNextRender, inject, viewChild
} from '@angular/core';
import { DecimalPipe, formatDate } from '@angular/common';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { ActivatedRoute } from '@angular/router';
import { HttpErrorResponse } from '@angular/common/http';
import { MatCardModule } from '@angular/material/card';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { currentLanguage, getAppLocale } from '../../shared/locale/app-locale';
import { Subject, Subscription, takeUntil } from 'rxjs';

import { PublicActivityReport } from '../../models';
import { ActivityReportService } from '../../services/activity-report/activity-report.service';
import { NotificationService } from '../../services/notification/notification.service';
import { ActivityCalendarComponent } from '../../shared/components/activity-calendar/activity-calendar.component';
import { PublicPageHeaderComponent } from '../../shared/components/public-page-header/public-page-header.component';
import { LoadFailedComponent } from '../../shared/components/load-failed/load-failed.component';
import { saveBlob } from '../../shared/utils/download-file';

/**
 * The page a client or ESN opens from an activity report's validation link, without an account: the month as the
 * consultant recorded it, the PDF, and the approval or the corrections asked, signed with the validator's name. The link
 * token comes after the # of the link, so it never reaches a server log. The email's two links open it with
 * `?decision=approve` or `?decision=corrections`: the page then starts at the name, or at the corrections to describe;
 * the answer is given here, so a link followed by a mail scanner decides nothing.
 */
@Component({
  selector: 'app-activity-report-validation',
  imports: [
    DecimalPipe,
    ReactiveFormsModule,
    MatCardModule,
    MatButtonModule,
    MatIconModule,
    MatFormFieldModule,
    MatInputModule,
    MatProgressSpinnerModule,
    TranslateModule,
    ActivityCalendarComponent,
    PublicPageHeaderComponent,
    LoadFailedComponent
  ],
  templateUrl: './activity-report-validation.component.html',
  styleUrls: ['./activity-report-validation.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class ActivityReportValidationComponent implements OnInit, OnDestroy {
  private readonly route = inject(ActivatedRoute);
  private readonly reports = inject(ActivityReportService);
  private readonly notifications = inject(NotificationService);
  private readonly translate = inject(TranslateService);
  private readonly locale = inject(LOCALE_ID);

  get activeLocale(): string {
    const lang = this.translate?.getCurrentLang?.() || this.translate?.currentLang;
    return lang === 'en' || lang === 'fr' ? getAppLocale(currentLanguage(this.translate)) : this.locale;
  }
  private readonly injector = inject(Injector);
  private readonly nameInput = viewChild<ElementRef<HTMLInputElement>>('nameInput');
  private readonly commentInput = viewChild<ElementRef<HTMLTextAreaElement>>('commentInput');

  /** What the validator chose in the email, the page starting there. */
  readonly intent = this.route.snapshot.queryParamMap.get('decision');
  private readonly destroy$ = new Subject<void>();
  private loadSub?: Subscription;

  readonly form = inject(FormBuilder).nonNullable.group({
    validatorName: ['', [Validators.required, Validators.maxLength(120)]],
    comment: ['', [Validators.maxLength(1000)]]
  });

  view?: PublicActivityReport;
  isLoading = true;
  invalidLink = false;
  /** The link could not be read (offline, a server error), not that it leads nowhere: worth trying again. */
  loadFailed = false;
  isSending = false;
  downloadingPdf = false;
  /** Set once the validator answered on this page. */
  answered = false;
  private token = '';

  ngOnInit(): void {
    const applyFragment = (fragment: string | null): void => {
      const next = (fragment ?? '').trim();
      if (next === this.token && (this.view || this.invalidLink)) {
        return;
      }
      this.token = next;
      this.view = undefined;
      this.invalidLink = false;
      this.loadFailed = false;
      this.answered = false;
      this.form.reset({ validatorName: '', comment: '' });
      if (!this.token) {
        this.isLoading = false;
        this.invalidLink = true;
        return;
      }
      this.load();
    };
    if (this.route.fragment) {
      this.route.fragment.pipe(takeUntil(this.destroy$)).subscribe(applyFragment);
    } else {
      applyFragment(this.route.snapshot.fragment);
    }
  }

  load(): void {
    this.isLoading = true;
    this.loadFailed = false;
    this.loadSub?.unsubscribe();
    this.loadSub = this.reports.getPublicReport(this.token).pipe(takeUntil(this.destroy$)).subscribe({
      next: view => {
        this.view = view;
        this.isLoading = false;
        const names = view.validatorNames ?? [];
        if (view.report.status === 'SUBMITTED' && names.length === 1 && !this.form.controls.validatorName.value.trim()) {
          this.form.controls.validatorName.setValue(names[0]);
        }
        if (view.report.status === 'SUBMITTED' && (this.intent === 'approve' || this.intent === 'corrections')) {
          afterNextRender(() => (this.intent === 'corrections' ? this.commentInput() : this.nameInput())?.nativeElement.focus(),
            { injector: this.injector });
        }
      },
      error: (error: HttpErrorResponse) => {
        this.isLoading = false;
        this.invalidLink = error.status === 404;
        this.loadFailed = !this.invalidLink;
      }
    });
  }

  selectValidatorName(name: string): void {
    this.form.controls.validatorName.setValue(name);
    this.form.controls.validatorName.markAsDirty();
  }

  ngOnDestroy(): void {
    this.destroy$.next();
    this.destroy$.complete();
  }

  get monthLabel(): string {
    if (!this.view) {
      return '';
    }
    const label = formatDate(new Date(this.view.report.year, this.view.report.month - 1, 1), 'MMMM y', this.activeLocale);
    return label.charAt(0).toUpperCase() + label.slice(1);
  }

  get decidedAt(): string {
    const decided = this.view?.report.decidedAt;
    return decided ? `${formatDate(decided, 'mediumDate', this.activeLocale)} ${formatDate(decided, 'shortTime', this.activeLocale)}` : '';
  }

  approve(): void {
    this.decide(true);
  }

  /** A request for corrections says which, in the comment field. */
  reject(): void {
    const comment = this.form.controls.comment;
    if (!comment.value.trim()) {
      comment.setErrors({ reasonRequired: true });
      comment.markAsTouched();
      return;
    }
    this.decide(false);
  }

  downloadPdf(): void {
    if (this.downloadingPdf) {
      return;
    }
    this.downloadingPdf = true;
    const month = String(this.view?.report.month ?? '').padStart(2, '0');
    this.reports.downloadPublicPdf(this.token).pipe(takeUntil(this.destroy$)).subscribe({
      next: blob => {
        this.downloadingPdf = false;
        const clean = (this.view?.missionRole ?? '').normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase()
          .replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '');
        const cut = clean.length > 40 ? clean.lastIndexOf('-', 40) : -1;
        const slug = clean.length > 40 ? (cut > 0 ? clean.slice(0, cut) : clean.slice(0, 40)) : clean;
        saveBlob(blob, `CRA-${this.view?.report.year}-${month}${slug ? `-${slug}` : ''}.pdf`);
      },
      error: () => {
        this.downloadingPdf = false;
        this.notifications.error('activityReports.pdfError');
      }
    });
  }

  private decide(approved: boolean): void {
    if (this.isSending) {
      return;
    }
    const name = this.form.controls.validatorName;
    if (name.invalid || !name.value.trim()) {
      name.setErrors({ required: true });
      name.markAsTouched();
      return;
    }
    this.isSending = true;
    const { validatorName, comment } = this.form.getRawValue();
    this.reports.decide(this.token, { approved, validatorName: validatorName.trim(), comment: comment.trim() || undefined })
      .pipe(takeUntil(this.destroy$))
      .subscribe({
        next: view => {
          this.view = view;
          this.answered = true;
          this.isSending = false;
        },
        error: (error: HttpErrorResponse) => {
          this.isSending = false;
          if (error.status === 409) {
            this.notifications.error('activityReports.validation.alreadyDecided', 5000);
            this.load();
          } else {
            this.notifications.error('activityReports.validation.decisionError', 5000);
          }
        }
      });
  }
}
