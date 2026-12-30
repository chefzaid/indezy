import { ChangeDetectionStrategy, Component, OnDestroy, OnInit, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { ActivatedRoute, Router, RouterModule } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatButtonToggleModule } from '@angular/material/button-toggle';
import { MatCardModule } from '@angular/material/card';
import { MatChipsModule } from '@angular/material/chips';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { Subject, takeUntil } from 'rxjs';

import { YearlyReview } from '../../models';
import { AuthService } from '../../services/auth/auth.service';
import { NotificationService } from '../../services/notification/notification.service';
import { NetworkShare, ShareToNetworkComponent } from '../network/share/share-to-network.component';
import { YearlyReviewService } from '../../services/review/yearly-review.service';
import { LoadingComponent } from '../../shared/components/loading/loading.component';
import { LoadFailedComponent } from '../../shared/components/load-failed/load-failed.component';
import { saveBlob } from '../../shared/utils/download-file';
import { PageHeaderComponent } from '../../shared/components/page-header/page-header.component';
import { SkillRoiCardComponent } from './skill-roi-card/skill-roi-card.component';

/** The first year a review can be asked for, as the server accepts. */
export const FIRST_REVIEW_YEAR = 2000;

/**
 * A freelancer's year in review: the missions won and worked in it, the revenue they brought against the year before,
 * actual billing/expenses/quotes/trainings/testimonials, the opportunities opened and how they ended, the skills most
 * asked for and the network built, exportable as a PDF in FR or EN.
 */
@Component({
  selector: 'app-yearly-review',
  imports: [ShareToNetworkComponent, PageHeaderComponent, SkillRoiCardComponent,
    CommonModule, RouterModule, MatButtonModule, MatButtonToggleModule, MatCardModule, MatChipsModule, MatIconModule, MatProgressSpinnerModule,
    TranslateModule, LoadingComponent, LoadFailedComponent
  ],
  templateUrl: './yearly-review.component.html',
  styleUrls: ['./yearly-review.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class YearlyReviewComponent implements OnInit, OnDestroy {
  readonly currentYear = new Date().getFullYear();
  readonly firstYear = FIRST_REVIEW_YEAR;
  year = this.currentYear;
  private pdfLanguageOverride: 'FR' | 'EN' | null = null;
  review?: YearlyReview;
  isLoading = false;
  loadFailed = false;
  isDownloading = false;

  private readonly route = inject(ActivatedRoute, { optional: true });
  private readonly router = inject(Router, { optional: true });
  private freelanceId?: number;
  /**
   * The year as a post, "Un an de freelance": the missions, the days worked and the skills most asked for as tags, never a
   * client nor the revenue, to read again before publishing.
   */
  readonly share = (): NetworkShare => {
    const review = this.review!;
    const tags = review.topSkills.slice(0, 3).map(skill => '#' + skill.skill.replace(/[^\p{L}\p{N}_-]/gu, '')).filter(tag => tag.length > 1);
    return { text: this.translate.instant('review.share', { year: review.year, missions: review.totals.missions, days: review.totals.days,
      skills: tags.join(' ') }).trim(), kind: 'EXPERIENCE', details: null };
  };

  private readonly destroy$ = new Subject<void>();
  private readonly cancel$ = new Subject<void>();

  constructor(
    private readonly reviews: YearlyReviewService,
    private readonly auth: AuthService,
    private readonly translate: TranslateService,
    private readonly notifications: NotificationService
  ) {}

  ngOnInit(): void {
    this.freelanceId = this.auth.getUser()?.id;
    const rawYear = Number(this.route?.snapshot?.queryParamMap?.get('year'));
    if (Number.isInteger(rawYear) && rawYear >= FIRST_REVIEW_YEAR && rawYear <= this.currentYear) {
      this.year = rawYear;
    }
    this.load();
  }

  get pdfLanguage(): 'FR' | 'EN' {
    return this.pdfLanguageOverride ?? (this.translate.getCurrentLang() === 'en' ? 'EN' : 'FR');
  }

  setPdfLanguage(language: 'FR' | 'EN'): void {
    this.pdfLanguageOverride = language;
  }

  ngOnDestroy(): void {
    this.cancel$.next();
    this.cancel$.complete();
    this.destroy$.next();
    this.destroy$.complete();
  }

  /** Moves to the year before or after, never past the current one, syncing `?year=` in the URL. */
  changeYear(step: number): void {
    const year = this.year + step;
    if (year < FIRST_REVIEW_YEAR || year > this.currentYear) {
      return;
    }
    this.year = year;
    if (this.router && this.route) {
      void this.router.navigate([], {
        relativeTo: this.route,
        queryParams: { year: year === this.currentYear ? null : year },
        queryParamsHandling: 'merge',
        replaceUrl: true
      });
    }
    this.load();
  }

  /** Revenue change on the year before, in whole percent; undefined when there was nothing to compare with. */
  get revenueChange(): number | undefined {
    const before = this.review?.previousYear.revenue ?? 0;
    return this.review && before > 0 ? Math.round((this.review.totals.revenue - before) * 100 / before) : undefined;
  }

  /** Share of the profile's annual billed-days target reached this year, in whole percents. */
  get billedDaysShare(): number | undefined {
    const target = this.review?.billedDaysTarget;
    return this.review && target && target > 0 ? Math.round(this.review.totals.days * 100 / target) : undefined;
  }

  get hasEstimates(): boolean {
    return !!this.review?.missions.some(mission => !mission.reported);
  }

  /** Whether the year holds anything at all to review. */
  get isEmpty(): boolean {
    const review = this.review;
    if (!review) {
      return false;
    }
    const network = review.network;
    const fin = review.financials;
    const hasFin = !!fin && (fin.invoicedHt > 0 || fin.expensesTtc > 0 || fin.quotesSent > 0 || fin.trainingsCount > 0 || fin.testimonialsReceived > 0);
    return !hasFin && review.missions.length === 0 && review.pipeline.opened === 0 &&
      network.clients + network.esns + network.contacts + network.exchanges === 0;
  }

  downloadPdf(): void {
    if (!this.freelanceId || this.isDownloading) {
      return;
    }
    const language = this.pdfLanguage;
    const year = this.year;
    this.isDownloading = true;
    this.reviews.downloadPdf(this.freelanceId, year, language).pipe(takeUntil(this.destroy$)).subscribe({
      next: blob => {
        this.isDownloading = false;
        saveBlob(blob, language === 'EN' ? `indezy-year-in-review-${year}.pdf` : `indezy-bilan-${year}.pdf`);
      },
      error: () => {
        this.isDownloading = false;
        this.notifications.error('review.pdfError');
      }
    });
  }

  load(): void {
    if (!this.freelanceId) {
      return;
    }
    // A year asked for before the previous one answered must not be overwritten by it.
    this.cancel$.next();
    this.isLoading = true;
    this.loadFailed = false;
    this.reviews.get(this.freelanceId, this.year).pipe(takeUntil(this.cancel$), takeUntil(this.destroy$)).subscribe({
      next: review => {
        this.review = review;
        this.isLoading = false;
        this.loadFailed = false;
      },
      error: () => {
        this.review = undefined;
        this.isLoading = false;
        this.loadFailed = true;
        this.notifications.error('review.loadError');
      }
    });
  }
}
