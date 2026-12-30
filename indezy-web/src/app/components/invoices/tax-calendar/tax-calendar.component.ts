import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, Input, OnChanges, OnInit, SimpleChanges, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DatePipe, DecimalPipe } from '@angular/common';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { TranslateModule } from '@ngx-translate/core';
import { Subscription } from 'rxjs';

import { DesSummary, TaxDeadline } from '../../../models';
import { InvoiceService } from '../../../services/invoice/invoice.service';

/**
 * The tax deadlines of the next twelve months beside the URSSAF declarations (see docs/features.md#tax-calendar): the
 * CFE, and while charging VAT the simplified regime's instalments and annual return, the VAT estimated from the payments
 * received.
 */
@Component({
  selector: 'app-tax-calendar',
  imports: [DatePipe, DecimalPipe, MatButtonModule, MatCardModule, TranslateModule],
  template: `
    @if (deadlines.length) {
      <mat-card class="tax-calendar" data-tax-calendar>
        <mat-card-header>
          <mat-card-title>{{ 'invoices.taxCalendar.title' | translate }}</mat-card-title>
        </mat-card-header>
        <mat-card-content>
          <ul>
            @for (deadline of deadlines; track deadline.kind + deadline.dueOn) {
              <li [attr.data-tax-deadline]="deadline.kind">
                <span class="when">{{ deadline.monthOnly ? (deadline.dueOn | date:'MMMM y') : (deadline.dueOn | date:'d MMMM y') }}</span>
                @if (deadline.kind === 'DES' && deadline.covers) {
                  <span class="what">
                    {{ 'invoices.taxCalendar.desReturn' | translate:{ month: (deadline.covers + '-01' | date:'MMMM y') } }}
                    <button mat-button type="button" (click)="openDes(deadline.covers!)" data-open-des>
                      {{ 'invoices.taxCalendar.desView' | translate }}
                    </button>
                  </span>
                } @else if (deadline.covers) {
                  <span class="what">{{ (deadline.months === 3 ? 'invoices.taxCalendar.quarterReturn' : 'invoices.taxCalendar.monthReturn') |
                    translate:{ month: (deadline.covers + '-01' | date:'MMMM y') } }}</span>
                } @else {
                  <span class="what">{{ 'invoices.taxCalendar.kinds.' + deadline.kind | translate }}</span>
                }
                @if (deadline.amount !== null) {
                  <span class="amount">≈ {{ deadline.amount | number:'1.0-0' }} €</span>
                }
              </li>
            }
          </ul>
          @if (desSummary; as des) {
            <div class="des-box" data-des-summary>
              <strong>{{ 'invoices.taxCalendar.desTitle' | translate:{ year: des.year, month: des.month } }}</strong>
              <ul>
                @for (row of des.lines; track row.buyerVatNumber) {
                  <li>
                    <span>{{ row.buyerVatNumber }} ({{ row.buyerName }})</span>
                    <span>{{ row.amountEur | number:'1.2-2' }} €</span>
                  </li>
                }
              </ul>
            </div>
          }
          <p class="note">{{ 'invoices.taxCalendar.basis' | translate }}</p>
        </mat-card-content>
      </mat-card>
    }
  `,
  styles: [`
    .tax-calendar {
      margin-bottom: 16px;
    }

    ul {
      margin: 0;
      padding: 0;
      list-style: none;
    }

    li {
      display: grid;
      grid-template-columns: minmax(110px, 1fr) minmax(0, 2fr) auto;
      gap: 12px;
      align-items: center;
      padding: 4px 0;
      border-top: 1px solid var(--app-border);
    }

    .when::first-letter {
      text-transform: uppercase;
    }

    .amount {
      white-space: nowrap;
      font-variant-numeric: tabular-nums;
    }

    .note {
      margin: 12px 0 0;
      color: var(--app-text-muted);
      font-size: 0.875rem;
    }

    @media (max-width: 599.98px) {
      li {
        grid-template-columns: minmax(0, 1fr) auto;

        .what {
          grid-column: 1 / -1;
          grid-row: 2;
        }
      }
    }
  `],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class TaxCalendarComponent implements OnInit, OnChanges {
  private readonly invoices = inject(InvoiceService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);
  private loadSub?: Subscription;
  private desSub?: Subscription;

  /** Incremented by the parent page when invoices change so deadlines refresh immediately. */
  @Input() refreshKey = 0;

  deadlines: TaxDeadline[] = [];
  desSummary: DesSummary | null = null;
  private initialized = false;

  openDes(covers: string): void {
    const [y, m] = covers.split('-').map(Number);
    if (!y || !m || !this.invoices.desSummary) { return; }
    this.desSub?.unsubscribe();
    this.desSub = this.invoices.desSummary(y, m).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: (summary) => {
        this.desSummary = summary;
        this.changes.markForCheck();
      },
      error: () => undefined
    });
  }

  ngOnInit(): void {
    this.initialized = true;
    this.load();
  }

  ngOnChanges(changes: SimpleChanges): void {
    if (this.initialized && changes['refreshKey']) {
      this.load();
    }
  }

  private load(): void {
    this.loadSub?.unsubscribe();
    this.loadSub = this.invoices.taxCalendar().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: deadlines => {
        this.deadlines = Array.isArray(deadlines) ? deadlines : [];
        this.changes.markForCheck();
      },
      error: () => undefined
    });
  }
}
