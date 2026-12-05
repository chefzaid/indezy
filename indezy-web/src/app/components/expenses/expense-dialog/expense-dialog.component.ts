import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { merge } from 'rxjs';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { TranslateModule, TranslateService } from '@ngx-translate/core';

import { EXPENSE_CATEGORY_GROUPS, Expense, ExpenseCategory, ExpenseDraft, ProjectDto, USUAL_VAT_RATES, VAT_RATES, vatOf } from '../../../models';
import { askBeforeClosing } from '../../../shared/guards/ask-before-closing';

export interface ExpenseDialogData {
  projects: ProjectDto[];
  /** The expense to change; none for a new one. */
  expense?: Expense;
  /** What was written and could not be saved: the dialog opens with it again. */
  draft?: ExpenseDraft;
  /** The day a new expense starts on: within the month shown; today when none. */
  spentOn?: string;
}

/** A French VAT rate, or the VAT typed: several rates on one receipt, or another country's. */
export type VatRateChoice = number | 'other';

/**
 * Writes an expense: when, its category, how much VAT included, its VAT rate and the VAT it computes (or the VAT typed),
 * optionally its mission and notes. The month and the category organize them; an expense written with a label keeps it.
 */
@Component({
  selector: 'app-expense-dialog',
  imports: [ReactiveFormsModule, MatButtonModule, MatDialogModule, MatFormFieldModule, MatInputModule, MatSelectModule, TranslateModule],
  templateUrl: './expense-dialog.component.html',
  styleUrls: ['./expense-dialog.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class ExpenseDialogComponent implements OnInit {
  readonly data = inject<ExpenseDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject(MatDialogRef<ExpenseDialogComponent, ExpenseDraft>);

  constructor() {
    // A click beside the window or Escape asks before losing what was typed.
    // Opened again after a save that failed, it holds what was written: asked about as if typed.
    askBeforeClosing(this.dialogRef, () => this.form.dirty || !!this.data.draft);
  }

  private readonly fb = inject(FormBuilder);
  private readonly translate = inject(TranslateService);
  private readonly destroyRef = inject(DestroyRef);
  readonly categoryGroups = EXPENSE_CATEGORY_GROUPS;
  readonly vatRates = VAT_RATES;

  readonly form = this.fb.group({
    spentOn: [this.data.spentOn ?? new Date().toLocaleDateString('sv'), Validators.required],
    category: [null as ExpenseCategory | null, Validators.required],
    amount: [null as number | null, [Validators.required, Validators.min(0.01), Validators.max(999999.99)]],
    vatRate: [20 as VatRateChoice, Validators.required],
    vat: [null as number | null, [Validators.min(0)]],
    projectId: [null as number | null],
    notes: ['', Validators.maxLength(500)]
  });

  ngOnInit(): void {
    const expense: ExpenseDraft | undefined = this.data.draft ?? this.data.expense;
    if (expense) {
      this.form.patchValue({ spentOn: expense.spentOn, category: expense.category, amount: expense.amount,
        vatRate: expense.vatRate ?? this.rateMatching(expense.amount, expense.vat), vat: expense.vat || null,
        projectId: expense.projectId, notes: expense.notes ?? '' });
    } else {
      // A new expense takes its category's usual rate, until a rate is picked.
      this.form.controls.category.valueChanges.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(category => {
        if (category && !this.form.controls.vatRate.dirty) {
          this.form.controls.vatRate.setValue(USUAL_VAT_RATES[category] ?? 20);
        }
      });
    }
    // With a rate, the VAT follows the amount; typed, it starts from the last one computed.
    merge(this.form.controls.amount.valueChanges, this.form.controls.vatRate.valueChanges)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(() => {
        if (!this.vatTyped) {
          this.form.controls.vat.setValue(this.computedVat);
        }
      });
  }

  /** An expense written before the rates: the rate its VAT was computed at, when one gives it to the cent; else typed. */
  private rateMatching(amount: number, vat: number | null): VatRateChoice {
    return VAT_RATES.find(rate => vatOf(amount, rate) === (vat ?? 0)) ?? 'other';
  }

  /** The VAT typed rather than computed from a rate. */
  get vatTyped(): boolean {
    return this.form.controls.vatRate.value === 'other';
  }

  /** The VAT the amount holds at the rate picked; null until there is an amount. */
  get computedVat(): number | null {
    const { amount, vatRate } = this.form.getRawValue();
    return amount === null || vatRate === null || vatRate === 'other' || Number(amount) <= 0 ? null : vatOf(Number(amount), vatRate);
  }

  /** A rate as the language writes it: 5,5 % in French, 5.5% in English. */
  rateLabel(rate: number): string {
    const value = rate.toLocaleString(this.locale);
    return this.locale === 'fr' ? `${value} %` : `${value}%`;
  }

  private get locale(): string {
    return this.translate.getCurrentLang() === 'en' ? 'en' : 'fr';
  }

  /** The VAT typed is part of the amount, never more. */
  get vatTooHigh(): boolean {
    const { amount, vat } = this.form.getRawValue();
    return this.vatTyped && amount !== null && vat !== null && Number(vat) > Number(amount);
  }

  save(): void {
    if (this.form.invalid || this.vatTooHigh) {
      this.form.markAllAsTouched();
      return;
    }
    const value = this.form.getRawValue();
    const typed = value.vatRate === 'other';
    this.dialogRef.close({
      spentOn: value.spentOn!, label: (this.data.draft ?? this.data.expense)?.label ?? null, category: value.category!,
      amount: Number(value.amount),
      vat: typed ? (value.vat === null || value.vat === undefined ? null : Number(value.vat)) : this.computedVat,
      vatRate: typed ? null : value.vatRate as number, projectId: value.projectId ?? null,
      notes: value.notes?.trim() || null
    });
  }
}
