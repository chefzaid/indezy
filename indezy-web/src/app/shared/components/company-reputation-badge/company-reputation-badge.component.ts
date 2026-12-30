import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, EventEmitter, Input, OnChanges, Output, inject } from '@angular/core';
import { DecimalPipe } from '@angular/common';
import { RouterModule } from '@angular/router';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Subscription } from 'rxjs';
import { MatIconModule } from '@angular/material/icon';
import { MatTooltipModule } from '@angular/material/tooltip';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { CompanyReputationService, CompanyReputationSummary } from '../../../services/company-reputation/company-reputation.service';

/**
 * Compact Indezy freelancer reputation chip surfaced on offers, publishers,
 * cluster comparison tables, and opportunity detail headers.
 */
@Component({
  selector: 'app-company-reputation-badge',
  imports: [DecimalPipe, RouterModule, MatIconModule, MatTooltipModule, TranslateModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (hasSignals && summary; as s) {
      <a class="rep-badge" [class.compact]="compact" [class]="toneClass"
        [routerLink]="['/network/companies', s.companyKey]"
        [matTooltip]="tooltipText"
        (click)="clicked.emit()"
        data-company-reputation-badge>
        @if (displayRating !== null) {
          <span class="rep-score">
            <mat-icon aria-hidden="true">star</mat-icon>
            <strong>{{ displayRating | number:'1.1-1' }}</strong>
            @if (s.reviewCount > 0) {
              <span class="rep-count">({{ s.reviewCount }})</span>
            }
          </span>
        }
        @if (s.paymentDays !== null) {
          <span class="rep-pay" [class.fast]="s.paymentDays <= 35" [class.slow]="s.paymentDays > 55">
            <mat-icon aria-hidden="true">schedule</mat-icon>{{ s.paymentDays }}{{ 'network.companies.badgeDaysUnit' | translate }}
          </span>
        }
        @if (showMargin && s.marginLow !== null && s.marginHigh !== null) {
          <span class="rep-margin">
            <mat-icon aria-hidden="true">percent</mat-icon>{{ s.marginLow }}–{{ s.marginHigh }}%
          </span>
        }
        @if (s.negativeSignalCount > 0) {
          <mat-icon class="rep-flag" aria-hidden="true">flag</mat-icon>
        }
      </a>
    }
  `,
  styles: [`
    :host { display: inline-flex; vertical-align: middle; }
    .rep-badge {
      display: inline-flex;
      align-items: center;
      gap: 6px;
      padding: 2px 8px;
      border-radius: 999px;
      font-size: 0.75rem;
      line-height: 1.4;
      text-decoration: none;
      color: var(--app-text-primary, inherit);
      background: var(--app-chip-neutral-bg, rgba(100, 116, 139, 0.14));
      border: 1px solid var(--app-border-subtle, rgba(128, 128, 128, 0.2));
      transition: background-color 140ms ease, border-color 140ms ease;
      white-space: nowrap;
    }
    .rep-badge:hover {
      border-color: var(--app-accent, #4f46e5);
    }
    .rep-badge.compact {
      padding: 1px 6px;
      font-size: 0.72rem;
      gap: 5px;
    }
    .rep-badge.good {
      background: rgba(16, 185, 129, 0.13);
      border-color: rgba(16, 185, 129, 0.35);
    }
    .rep-badge.mid {
      background: rgba(245, 158, 11, 0.13);
      border-color: rgba(245, 158, 11, 0.35);
    }
    .rep-badge.low {
      background: rgba(239, 68, 68, 0.13);
      border-color: rgba(239, 68, 68, 0.35);
    }
    .rep-score, .rep-pay, .rep-margin {
      display: inline-flex;
      align-items: center;
      gap: 2px;
      font-variant-numeric: tabular-nums;
    }
    .rep-badge mat-icon {
      font-size: 13px;
      width: 13px;
      height: 13px;
    }
    .rep-score mat-icon { color: #b45309; }
    .rep-count { opacity: 0.72; }
    .rep-pay.fast { color: #047857; font-weight: 600; }
    .rep-pay.slow { color: #dc2626; font-weight: 600; }
    .rep-flag { color: #dc2626; }
    :host-context(.dark-theme) .rep-score mat-icon { color: #fbbf24; }
    :host-context(.dark-theme) .rep-pay.fast { color: #34d399; }
    :host-context(.dark-theme) .rep-pay.slow,
    :host-context(.dark-theme) .rep-flag { color: #f87171; }
  `]
})
export class CompanyReputationBadgeComponent implements OnChanges {
  @Input() name?: string | null;
  @Input() siren?: string | null;
  @Input() compact = false;
  @Input() showMargin = false;
  @Output() readonly clicked = new EventEmitter<void>();

  summary: CompanyReputationSummary | null = null;

  private readonly reputation = inject(CompanyReputationService, { optional: true });
  private readonly translate = inject(TranslateService);
  private readonly cdr = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);
  private sub?: Subscription;

  ngOnChanges(): void {
    this.sub?.unsubscribe();
    this.summary = null;
    if (!this.reputation || (!this.name?.trim() && !this.siren?.trim())) {
      this.cdr.markForCheck();
      return;
    }
    this.sub = this.reputation.lookupCached(this.name, this.siren)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(result => {
        this.summary = result;
        this.cdr.markForCheck();
      });
  }

  get displayRating(): number | null {
    if (!this.summary) {
      return null;
    }
    const rating = this.summary.missionOverall ?? this.summary.interviewOverall;
    return typeof rating === 'number' ? rating : null;
  }

  get hasSignals(): boolean {
    const s = this.summary;
    if (!s || typeof s !== 'object' || Array.isArray(s)) {
      return false;
    }
    const hasPayment = typeof s.paymentDays === 'number';
    const hasMargin = this.showMargin && typeof s.marginLow === 'number' && typeof s.marginHigh === 'number';
    return (s.reviewCount ?? 0) > 0 || hasPayment || hasMargin;
  }

  get toneClass(): string {
    const rating = this.displayRating;
    if (rating === null) {
      return 'neutral';
    }
    if (rating >= 4) {
      return 'good';
    }
    if (rating >= 3) {
      return 'mid';
    }
    return 'low';
  }

  get tooltipText(): string {
    const s = this.summary;
    if (!s) {
      return '';
    }
    const parts: string[] = [s.companyName];
    if (this.displayRating !== null) {
      parts.push(this.translate.instant('network.companies.badgeTooltipRating', {
        rating: this.displayRating.toFixed(1),
        count: s.reviewCount
      }));
    }
    if (typeof s.wouldWorkAgainPercent === 'number') {
      parts.push(this.translate.instant('network.companies.badgeTooltipRecommend', {
        percent: s.wouldWorkAgainPercent
      }));
    }
    if (typeof s.paymentDays === 'number') {
      parts.push(this.translate.instant('network.companies.badgeTooltipPayment', {
        days: s.paymentDays
      }));
    }
    if (typeof s.marginLow === 'number' && typeof s.marginHigh === 'number') {
      parts.push(this.translate.instant('network.companies.badgeTooltipMargin', {
        low: s.marginLow,
        high: s.marginHigh
      }));
    }
    if ((s.negativeSignalCount ?? 0) > 0) {
      parts.push(this.translate.instant('network.companies.badgeTooltipFlags', {
        count: s.negativeSignalCount
      }));
    }
    return parts.join(' · ');
  }
}
