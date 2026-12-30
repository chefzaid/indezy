import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, Input, OnChanges, OnInit, SimpleChanges, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DatePipe, DecimalPipe } from '@angular/common';
import { Subscription } from 'rxjs';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatIconModule } from '@angular/material/icon';
import { TranslateModule } from '@ngx-translate/core';

import { Ceiling, RevenueCeilings } from '../../../models';
import { InvoiceService } from '../../../services/invoice/invoice.service';

/** When a franchise ends, as the message says it: already this year, on the day it was passed, or next 1 January. */
export type EndKind = 'past' | 'day' | 'next';

/**
 * The year's revenue received against the micro-entreprise ceiling and the VAT franchise thresholds for services
 * (see docs/features.md#revenue-ceilings), with a warning when near or past one and the day the regime or the franchise
 * ends; shown only when one applies.
 */
@Component({
  selector: 'app-revenue-ceilings',
  imports: [DatePipe, DecimalPipe, MatButtonModule, MatCardModule, MatIconModule, TranslateModule],
  templateUrl: './revenue-ceilings.component.html',
  styleUrls: ['./revenue-ceilings.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class RevenueCeilingsComponent implements OnInit, OnChanges {
  private readonly invoices = inject(InvoiceService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);
  private loadSub: Subscription | null = null;

  /** Incremented by the parent page when invoices change so figures refresh immediately. */
  @Input() refreshKey = 0;

  readonly currentYear = new Date().getFullYear();
  selectedYear: number | undefined = undefined;
  ceilings: RevenueCeilings | null = null;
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
    const req = this.selectedYear !== undefined ? this.invoices.ceilings(this.selectedYear) : this.invoices.ceilings();
    this.loadSub = req.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: ceilings => {
        this.ceilings = ceilings.micro || ceilings.vat ? ceilings : null;
        this.changes.markForCheck();
      },
      error: () => undefined
    });
  }

  /** The share drawn on the bar, at most the whole bar. */
  width(ceiling: Ceiling): number {
    return Math.min(100, ceiling.percent);
  }

  /** Whether the franchise ended on 1 January of the year, ends on the day it was passed, or on the next 1 January. */
  endKind(ceiling: Ceiling, year: number): EndKind {
    if (ceiling.endsOn === `${year}-01-01`) {
      return 'past';
    }
    return ceiling.endsOn && ceiling.endsOn.startsWith(String(year)) ? 'day' : 'next';
  }
}
