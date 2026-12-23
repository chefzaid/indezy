import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MAT_DIALOG_DATA, MatDialogModule } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { TranslateModule } from '@ngx-translate/core';

export interface InvoiceDateDialogData {
  titleKey: string;
  messageKey: string;
  messageParams?: Record<string, unknown>;
  labelKey: string;
  confirmKey: string;
  /** The date offered, as YYYY-MM-DD. */
  date: string;
  /** The latest date allowed, as YYYY-MM-DD. */
  max?: string;
  /** When set, shows an optional payment amount input supporting partial payments. */
  amountLabelKey?: string;
  amountHintKey?: string;
  amount?: number | null;
  maxAmount?: number | null;
  currencySymbol?: string;
}

export interface InvoicePaymentDialogResult {
  date: string;
  amount: number | null;
}

/** Asks for one date (and optional partial amount when recording a payment); closes with it, or with nothing when cancelled. */
@Component({
  selector: 'app-invoice-date-dialog',
  imports: [FormsModule, MatButtonModule, MatDialogModule, MatFormFieldModule, MatInputModule, TranslateModule],
  template: `
    <h2 mat-dialog-title>{{ data.titleKey | translate }}</h2>
    <mat-dialog-content>
      <p>{{ data.messageKey | translate: data.messageParams }}</p>
      <mat-form-field appearance="outline" class="full-width">
        <mat-label>{{ data.labelKey | translate }}</mat-label>
        <input matInput type="date" [(ngModel)]="date" [max]="data.max ?? ''" required data-invoice-date>
      </mat-form-field>
      @if (data.amountLabelKey) {
        <mat-form-field appearance="outline" class="full-width">
          <mat-label>{{ data.amountLabelKey | translate }}</mat-label>
          <input matInput type="number" [(ngModel)]="amount" min="0.01" [max]="data.maxAmount ?? null" step="0.01" data-invoice-payment-amount>
          @if (data.currencySymbol) {
            <span matTextSuffix>{{ data.currencySymbol }}</span>
          }
          @if (data.amountHintKey) {
            <mat-hint>{{ data.amountHintKey | translate }}</mat-hint>
          }
        </mat-form-field>
      }
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <button mat-button type="button" [mat-dialog-close]="undefined">{{ 'common.cancel' | translate }}</button>
      <button mat-flat-button color="primary" type="button" [disabled]="!valid"
        [mat-dialog-close]="result" data-invoice-date-confirm>{{ data.confirmKey | translate }}</button>
    </mat-dialog-actions>
  `,
  styles: ['.full-width { width: 100%; }'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class InvoiceDateDialogComponent {
  readonly data = inject<InvoiceDateDialogData>(MAT_DIALOG_DATA);
  date = this.data.date;
  amount: number | null = this.data.amount ?? null;

  get valid(): boolean {
    if (!this.date || (!!this.data.max && this.date > this.data.max)) {
      return false;
    }
    if (!this.data.amountLabelKey || this.amount === null || this.amount === undefined || String(this.amount) === '') {
      return true;
    }
    const parsed = Number(this.amount);
    if (!Number.isFinite(parsed) || parsed <= 0) {
      return false;
    }
    return this.data.maxAmount === null || this.data.maxAmount === undefined || parsed <= this.data.maxAmount + 0.001;
  }

  get result(): string | InvoicePaymentDialogResult {
    if (!this.data.amountLabelKey) {
      return this.date;
    }
    const parsed = this.amount === null || this.amount === undefined || String(this.amount) === '' ? null : Number(this.amount);
    const full = parsed === null || (this.data.maxAmount !== null && this.data.maxAmount !== undefined && Math.abs(parsed - this.data.maxAmount) < 0.005);
    return { date: this.date, amount: full ? null : parsed };
  }
}
