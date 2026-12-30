import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, Input, OnChanges, OnInit, SimpleChanges, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DatePipe, DecimalPipe } from '@angular/common';
import { RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatIconModule } from '@angular/material/icon';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { Subscription } from 'rxjs';

import { ContributionEstimate, ContributionPeriod } from '../../../models';
import { InvoiceService } from '../../../services/invoice/invoice.service';

/**
 * The year's URSSAF contributions on the revenue received (see docs/features.md#urssaf-contributions): for a
 * micro-entreprise, each month or quarter to declare with its deadline, the next one first; for another legal form, the
 * estimate at the member's own rate. Shown for a micro-entreprise, or when an own rate is set.
 */
@Component({
  selector: 'app-contributions',
  imports: [DatePipe, DecimalPipe, RouterLink, MatButtonModule, MatCardModule, MatIconModule, TranslateModule],
  templateUrl: './contributions.component.html',
  styleUrls: ['./contributions.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class ContributionsComponent implements OnInit, OnChanges {
  private readonly invoices = inject(InvoiceService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly translate = inject(TranslateService);
  private readonly destroyRef = inject(DestroyRef);
  private loadSub: Subscription | null = null;

  /** Incremented by the parent page when invoices change so figures refresh immediately. */
  @Input() refreshKey = 0;

  readonly currentYear = new Date().getFullYear();
  selectedYear: number | undefined = undefined;
  estimate: ContributionEstimate | null = null;
  private initialized = false;

  ngOnInit(): void {
    this.initialized = true;
    this.load();
  }

  ngOnChanges(changes: SimpleChanges): void {
    if (this.initialized && changes['refreshKey']) {
      this.load();
    }
  }

  selectYear(year: number): void {
    this.selectedYear = year;
    this.load();
  }

  private load(): void {
    this.loadSub?.unsubscribe();
    const req = this.selectedYear !== undefined ? this.invoices.contributions(this.selectedYear) : this.invoices.contributions();
    this.loadSub = req.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: estimate => {
        // A micro-entreprise always, another form with a rate, or an EI past the official table (asked for its own rate).
        this.estimate = estimate.legalForm === 'MICRO_ENTREPRISE' || estimate.rate !== null || (estimate.profit !== null && estimate.profit !== undefined) ? estimate : null;
        this.changes.markForCheck();
      },
      error: () => undefined
    });
  }

  /** The periods, latest first: the one to declare now leads. */
  get periods(): ContributionPeriod[] {
    return [...(this.estimate?.periods ?? [])].reverse();
  }

  /** Localized quarter label ("Q3" in EN, "T3" in FR), else null (a month is written by the date pipe). */
  quarter(period: ContributionPeriod): string | null {
    if (this.estimate?.frequency !== 'QUARTERLY') {
      return null;
    }
    const number = Math.floor((Number(period.from.substring(5, 7)) - 1) / 3) + 1;
    const translated = this.translate.instant('invoices.contributions.quarter', { number });
    return translated === 'invoices.contributions.quarter' ? `Q${number}` : translated;
  }
}
