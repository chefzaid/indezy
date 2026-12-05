import { ChangeDetectionStrategy, Component, OnInit, inject } from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { TranslateModule } from '@ngx-translate/core';

import { EXPENSE_CATEGORY_GROUPS, Expense, ExpenseCategory, ExpenseDraft, ProjectDto } from '../../../models';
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

/**
 * Writes an expense: when, its category, how much VAT included, its VAT, optionally its mission and notes. The month and
 * the category organize them; an expense written with a label keeps it.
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
  readonly categoryGroups = EXPENSE_CATEGORY_GROUPS;

  readonly form = this.fb.group({
    spentOn: [this.data.spentOn ?? new Date().toLocaleDateString('sv'), Validators.required],
    category: [null as ExpenseCategory | null, Validators.required],
    amount: [null as number | null, [Validators.required, Validators.min(0.01), Validators.max(999999.99)]],
    vat: [null as number | null, [Validators.min(0)]],
    projectId: [null as number | null],
    notes: ['', Validators.maxLength(500)]
  });

  ngOnInit(): void {
    const expense: ExpenseDraft | undefined = this.data.draft ?? this.data.expense;
    if (expense) {
      this.form.patchValue({ spentOn: expense.spentOn, category: expense.category, amount: expense.amount,
        vat: expense.vat || null, projectId: expense.projectId, notes: expense.notes ?? '' });
    }
  }

  /** The VAT is part of the amount, never more. */
  get vatTooHigh(): boolean {
    const { amount, vat } = this.form.getRawValue();
    return amount !== null && vat !== null && Number(vat) > Number(amount);
  }

  save(): void {
    if (this.form.invalid || this.vatTooHigh) {
      this.form.markAllAsTouched();
      return;
    }
    const value = this.form.getRawValue();
    this.dialogRef.close({
      spentOn: value.spentOn!, label: (this.data.draft ?? this.data.expense)?.label ?? null, category: value.category!,
      amount: Number(value.amount),
      vat: value.vat === null || value.vat === undefined ? null : Number(value.vat), projectId: value.projectId ?? null,
      notes: value.notes?.trim() || null
    });
  }
}
