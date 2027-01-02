import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DatePipe, DecimalPipe } from '@angular/common';
import { MatButtonModule } from '@angular/material/button';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatSelectModule } from '@angular/material/select';
import { TranslateModule } from '@ngx-translate/core';
import { Subscription, concatMap, filter, from, tap, toArray } from 'rxjs';

import { BankMatch, Invoice } from '../../../models';
import { InvoiceService } from '../../../services/invoice/invoice.service';
import { countKey } from '../../../shared/utils/count-key';

/** A statement this large at most is read (the server takes 2 MB). */
export const STATEMENT_MAX_BYTES = 2_000_000;

export interface InvoiceBankDialogData {
  openInvoices?: Invoice[];
}

/**
 * Matches a bank statement, the CSV the bank exports, with the invoices awaiting payment: each credit with the invoice
 * it pays and why, the matches ticked, the others listed (with an optional manual invoice selector); **Mark N invoices
 * paid** records each kept one paid on its credit's day, then closes with the invoices updated.
 */
@Component({
  selector: 'app-invoice-bank-dialog',
  imports: [DatePipe, DecimalPipe, MatButtonModule, MatCheckboxModule, MatDialogModule, MatFormFieldModule, MatIconModule,
    MatProgressSpinnerModule, MatSelectModule, TranslateModule],
  template: `
    <h2 mat-dialog-title>{{ 'invoices.bank.title' | translate }}</h2>
    <mat-dialog-content>
      <p class="intro">{{ 'invoices.bank.intro' | translate }}</p>
      <label class="file">
        <span>{{ 'invoices.bank.file' | translate }}</span>
        <input type="file" accept=".csv,text/csv,text/plain" (change)="read($event)" data-bank-file>
      </label>
      @if (reading) {
        <mat-spinner diameter="24" [attr.aria-label]="'common.loading' | translate"></mat-spinner>
      }
      @if (error) {
        <p class="error" role="alert" data-bank-error>{{ error | translate }}</p>
      }
      @if (matches) {
        @if (!matches.length) {
          <p data-bank-none>{{ 'invoices.bank.none' | translate }}</p>
        } @else {
          <p role="status" data-bank-summary>{{ 'invoices.bank.summary' | translate:{ credits: matches.length, matched: matched().length } }}</p>
          <ul class="credits">
            @for (match of matches; track $index) {
              <li [class.unmatched]="!match.invoiceId" [attr.data-bank-credit]="$index">
                @if (match.invoiceId) {
                  <mat-checkbox [checked]="kept.has($index)" (change)="toggle($index)" [attr.data-bank-keep]="match.invoiceId">
                    <span class="invoice">{{ match.invoiceNumber }} · {{ match.clientName }}</span>
                  </mat-checkbox>
                  <span class="reason">{{ (match.reason ? 'invoices.bank.reasons.' + match.reason : 'invoices.bank.manualMatch') | translate }}</span>
                } @else {
                  <span class="invoice">{{ 'invoices.bank.unmatched' | translate }}</span>
                  @if (openInvoices.length > 0) {
                    <mat-form-field appearance="outline" subscriptSizing="dynamic" class="manual-pick">
                      <mat-label>{{ 'invoices.bank.pickInvoice' | translate }}</mat-label>
                      <mat-select [value]="null" (selectionChange)="assignInvoice($index, $event.value)" [attr.data-bank-manual-pick]="$index">
                        <mat-option [value]="null">—</mat-option>
                        @for (inv of availableInvoices($index); track inv.id) {
                          <mat-option [value]="inv.id">{{ inv.number }} · {{ inv.clientName }} ({{ (inv.remainingAmount ?? inv.total) | number:'1.2-2' }} €)</mat-option>
                        }
                      </mat-select>
                    </mat-form-field>
                  }
                }
                <span class="credit">{{ match.date | date:'mediumDate' }} · {{ match.amount | number:'1.2-2' }} € · {{ match.label }}</span>
              </li>
            }
          </ul>
        }
      }
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <button mat-button type="button" [mat-dialog-close]="updated">{{ 'common.close' | translate }}</button>
      <button mat-flat-button color="primary" type="button" [disabled]="!kept.size || saving" (click)="markPaid()" data-bank-mark-paid>
        {{ countKey('invoices.bank.markPaid', kept.size) | translate:{ count: kept.size } }}
      </button>
    </mat-dialog-actions>
  `,
  styles: [`
    .intro, .reason, .credit { color: var(--app-text-muted); }
    .file { display: flex; flex-direction: column; gap: 4px; margin: 8px 0 12px; }
    .file input { max-width: 100%; }
    .error { color: var(--app-danger); }
    .credits { list-style: none; margin: 0; padding: 0; }
    .credits li { display: flex; flex-direction: column; gap: 4px; padding: 8px 0;
      border-bottom: 1px solid var(--app-border, rgba(0, 0, 0, 0.12)); }
    .credits li:last-child { border-bottom: none; }
    .unmatched .invoice { color: var(--app-text-muted); }
    .manual-pick { max-width: 380px; margin-top: 4px; }
    .reason, .credit { font-size: 0.875rem; overflow-wrap: anywhere; }
  `],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class InvoiceBankDialogComponent {
  /** The translation key for a count: its singular for one ({@link countKey}). */
  readonly countKey = countKey;

  private readonly invoices = inject(InvoiceService);
  private readonly dialog = inject(MatDialogRef<InvoiceBankDialogComponent, Invoice[]>);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);
  private readonly data = inject<InvoiceBankDialogData | null>(MAT_DIALOG_DATA, { optional: true });
  private matchSub?: Subscription;

  readonly openInvoices: Invoice[] = this.data?.openInvoices ?? [];
  matches: BankMatch[] | null = null;
  /** The indexes of the matches ticked. */
  readonly kept = new Set<number>();
  /** The invoices marked paid so far, handed back on closing. */
  updated: Invoice[] = [];
  reading = false;
  saving = false;
  error: string | null = null;

  constructor() {
    this.dialog.disableClose = true;
    this.dialog.backdropClick?.().pipe(takeUntilDestroyed(this.destroyRef)).subscribe(() => {
      if (!this.saving) {
        this.dialog.close(this.updated);
      }
    });
    this.dialog.keydownEvents?.().pipe(
      filter(event => event.key === 'Escape' && !this.saving),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe(() => this.dialog.close(this.updated));
  }

  matched(): BankMatch[] {
    return (this.matches ?? []).filter(match => match.invoiceId);
  }

  /** Open invoices not already assigned to another credit row. */
  availableInvoices(rowIndex: number): Invoice[] {
    const taken = new Set(
      (this.matches ?? [])
        .filter((match, idx) => idx !== rowIndex && match.invoiceId !== null)
        .map(match => match.invoiceId!)
    );
    return this.openInvoices.filter(inv => !taken.has(inv.id));
  }

  /** Manually assigns an open invoice to an unmatched credit row and ticks it for payment. */
  assignInvoice(rowIndex: number, invoiceId: number | null): void {
    if (!this.matches || !invoiceId) {
      return;
    }
    const chosen = this.openInvoices.find(inv => inv.id === invoiceId);
    if (!chosen) {
      return;
    }
    const current = this.matches[rowIndex];
    this.matches = this.matches.map((match, idx) => idx === rowIndex ? {
      ...current,
      invoiceId: chosen.id,
      invoiceNumber: chosen.number,
      clientName: chosen.clientName,
      reason: null
    } : match);
    this.kept.add(rowIndex);
    this.changes.markForCheck();
  }

  /** Reads the chosen file and matches its credits, the matches ticked. */
  read(event: Event): void {
    const file = (event.target as HTMLInputElement).files?.[0];
    if (!file) {
      return;
    }
    this.error = null;
    this.matches = null;
    this.kept.clear();
    if (file.size > STATEMENT_MAX_BYTES) {
      this.error = 'invoices.bank.tooLarge';
      return;
    }
    this.reading = true;
    file.text().then(content => this.match(content), () => this.failed('invoices.bank.readError'));
  }

  match(content: string): void {
    this.matchSub?.unsubscribe();
    this.reading = true;
    this.matchSub = this.invoices.reconcile(content).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: matches => {
        this.reading = false;
        this.matches = matches;
        matches.forEach((match, index) => match.invoiceId && this.kept.add(index));
        this.changes.markForCheck();
      },
      error: () => this.failed('invoices.bank.readError')
    });
  }

  toggle(index: number): void {
    if (this.kept.has(index)) {
      this.kept.delete(index);
    } else {
      this.kept.add(index);
    }
  }

  /**
   * Marks each ticked invoice paid on its credit's day, one after the other, then closes with them. Each one paid is
   * kept at once and unticked: when another fails, closing still shows it paid, and trying again pays only the others.
   */
  markPaid(): void {
    if (this.saving || !this.kept.size) {
      return;
    }
    const chosen = [...this.kept];
    this.saving = true;
    from(chosen).pipe(concatMap(index => this.invoices.setPaid(this.matches![index].invoiceId!, this.matches![index].date).pipe(tap(invoice => {
      this.updated = [...this.updated, invoice];
      this.kept.delete(index);
    }))), toArray(), takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.saving = false;
        this.dialog.close(this.updated);
      },
      error: (error: { status?: number }) => {
        this.saving = false;
        this.failed(error?.status === 409 ? 'errors.recordChangedMeanwhile' : 'invoices.bank.saveError');
      }
    });
  }

  private failed(key: string): void {
    this.reading = false;
    this.error = key;
    this.changes.markForCheck();
  }
}
