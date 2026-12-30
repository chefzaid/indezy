import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Subscription } from 'rxjs';
import { AbstractControl, FormArray, FormBuilder, FormGroup, ReactiveFormsModule, ValidationErrors, Validators } from '@angular/forms';
import { DecimalPipe } from '@angular/common';
import { TextFieldModule } from '@angular/cdk/text-field';
import { MatButtonModule } from '@angular/material/button';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { TranslateModule } from '@ngx-translate/core';

import {
  CURRENCY_SYMBOLS, ClientDto, DocumentLanguage, Expense, INVOICE_CURRENCIES, Invoice, InvoiceCurrency, InvoiceDraft, InvoiceLine, ProjectDto, Quote,
  QuoteDraft, VAT_TREATMENTS, VatTreatment
} from '../../../models';
import { InvoiceService } from '../../../services/invoice/invoice.service';
import { askBeforeClosing } from '../../../shared/guards/ask-before-closing';
import { roundHalfUp } from '../../../shared/utils/money';
import { trimmed } from '../../../shared/utils/trimmed-email';

export interface InvoiceDraftDialogData {
  clients: ClientDto[];
  projects: ProjectDto[];
  /** The draft to change; none for a new one. */
  invoice?: Invoice;
  /** What was written and could not be saved: the dialog opens with it again, so nothing typed is lost. */
  draft?: InvoiceDraft;
  /** The VAT rate new lines start with: 0 when exempt. */
  vatRate: number;
  /** Writes a quote rather than an invoice: how long it holds and the deposit it asks, instead of a period. */
  forQuote?: boolean;
  /** The quote draft to change. */
  quote?: Quote;
  /** The quote written and not saved: the dialog opens with it again. */
  quoteDraft?: QuoteDraft;
  /** Default billing notes prefilled visibly on a brand-new draft so the user can edit or intentionally clear them. */
  defaultNotes?: string | null;
  /** Unbilled rebillable expenses across any month/project available to attach to this draft invoice. */
  rebillableExpenses?: Expense[];
}

const MAX_LINES = 50;

/** A quantity of zero bills nothing: a negative one takes off, as a discount or a deposit already invoiced. */
function nonZero(control: AbstractControl): ValidationErrors | null {
  return Number(control.value) === 0 ? { zero: true } : null;
}

/**
 * Writes a draft invoice or quote: the client, optionally its mission, the language, notes and lines, with live totals; an
 * invoice's period, or a quote's validity and deposit.
 */
@Component({
  selector: 'app-invoice-draft-dialog',
  imports: [ReactiveFormsModule, DecimalPipe, TextFieldModule, MatButtonModule, MatDialogModule, MatFormFieldModule, MatIconModule, MatInputModule,
    MatSelectModule, TranslateModule],
  templateUrl: './invoice-draft-dialog.component.html',
  styleUrls: ['./invoice-draft-dialog.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class InvoiceDraftDialogComponent implements OnInit {
  readonly data = inject<InvoiceDraftDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject(MatDialogRef<InvoiceDraftDialogComponent, InvoiceDraft | QuoteDraft>);

  constructor() {
    // A click beside the window or Escape asks before losing what was typed.
    // Opened again after a save that failed, it holds what was written: asked about as if typed.
    askBeforeClosing(this.dialogRef, () => this.form.dirty || !!this.data.draft || !!this.data.quoteDraft);
  }

  private readonly fb = inject(FormBuilder);
  private readonly invoiceService = inject(InvoiceService, { optional: true });
  readonly languages: DocumentLanguage[] = ['FR', 'EN'];
  readonly currencies = INVOICE_CURRENCIES;
  readonly vatTreatments = VAT_TREATMENTS;
  readonly attachedExpenseIds = new Set<number>();
  private readonly lineExpenseIds = new WeakMap<FormGroup, number>();
  fetchingRate = false;

  readonly form = this.fb.group({
    clientId: [null as number | null, Validators.required],
    projectId: [null as number | null],
    periodStart: [''],
    periodEnd: [''],
    language: ['FR' as DocumentLanguage],
    currency: ['EUR' as InvoiceCurrency],
    exchangeRate: [null as number | null, [Validators.min(0.000001), Validators.max(99999999)]],
    vatTreatment: [null as VatTreatment | null],
    validityDays: [30, [Validators.required, Validators.min(1), Validators.max(365)]],
    depositPercent: [null as number | null, [Validators.min(1), Validators.max(100)]],
    notes: ['', Validators.maxLength(2000)],
    lines: this.fb.array<FormGroup>([])
  });

  get lines(): FormArray<FormGroup> {
    return this.form.controls.lines;
  }

  get canAddLine(): boolean {
    return this.lines.length < MAX_LINES;
  }

  /** Unbilled rebillable expenses not yet attached to this draft (filtered to selected project if one is chosen, or all). */
  get availableRebillableExpenses(): Expense[] {
    if (this.data.forQuote || this.data.invoice?.kind === 'CREDIT_NOTE') {
      return [];
    }
    const all = (this.data.rebillableExpenses ?? []).filter(e => e.rebillable && !e.invoiceId && !this.attachedExpenseIds.has(e.id));
    const projectId = this.form.controls.projectId.value;
    if (!projectId) {
      return all;
    }
    // Show matching project's expenses first, then any other mission's rebillable expenses.
    return [...all].sort((a, b) => (a.projectId === projectId ? 0 : 1) - (b.projectId === projectId ? 0 : 1));
  }

  /** Appends an unbilled rebillable expense as a line item and marks its ID for server linking. */
  attachExpense(expense: Expense): void {
    if (!this.canAddLine || this.attachedExpenseIds.has(expense.id)) {
      return;
    }
    const treatment = this.form.controls.vatTreatment.value;
    const zeroVat = treatment === 'EU_REVERSE_CHARGE' || treatment === 'NON_EU_EXPORT' || treatment === 'VAT_EXEMPT_FRANCHISE';
    const vatRate = zeroVat ? 0 : this.data.vatRate;
    const unitPrice = (this.data.vatRate === 0 || treatment === 'VAT_EXEMPT_FRANCHISE')
      ? expense.amount
      : Math.round((expense.amount - (expense.vat ?? 0)) * 100) / 100;
    const isEn = this.form.controls.language.value === 'EN';
    const detail = [expense.label, expense.notes, expense.projectRole].filter(Boolean).join(' · ');
    const description = `${isEn ? 'Expense rebilled' : 'Frais refacturés'} (${expense.spentOn})${detail ? ': ' + detail : ''}`.slice(0, 300);
    this.addLine({ description, quantity: 1, unitPrice, vatRate });
    this.lineExpenseIds.set(this.lines.at(this.lines.length - 1), expense.id);
    this.attachedExpenseIds.add(expense.id);
    this.form.markAsDirty();
  }

  /** The missions of the chosen client, as client or as ESN. */
  get projects(): ProjectDto[] {
    const clientId = this.form.controls.clientId.value;
    return this.data.projects.filter(project => project.clientId === clientId || project.middlemanId === clientId);
  }

  /** The symbol amounts are written with: the invoice's currency, the euro for a quote. */
  get symbol(): string {
    return CURRENCY_SYMBOLS[this.form.controls.currency.value ?? 'EUR'];
  }

  get foreign(): boolean {
    return !this.data.forQuote && (this.form.controls.currency.value ?? 'EUR') !== 'EUR';
  }

  /** The total in euros at the rate typed, once there is one. */
  get totalInEuros(): number | null {
    const rate = Number(this.form.controls.exchangeRate.value);
    return this.foreign && rate > 0 ? roundHalfUp(this.totals.total * 100 * rate) / 100 : null;
  }

  get titleKey(): string {
    if (this.data.forQuote) {
      return this.data.quote ? 'quotes.editTitle' : 'quotes.newTitle';
    }
    return this.data.invoice?.kind === 'CREDIT_NOTE' ? 'invoices.editCreditNote' : this.data.invoice ? 'invoices.editTitle' : 'invoices.newTitle';
  }

  ngOnInit(): void {
    const invoice = this.data.invoice;
    const quote = this.data.quote;
    if (quote || this.data.quoteDraft) {
      const written: QuoteDraft = this.data.quoteDraft ?? quote!;
      this.form.patchValue({
        clientId: written.clientId, projectId: written.projectId, language: written.language, notes: written.notes ?? '',
        validityDays: written.validityDays, depositPercent: written.depositPercent, currency: written.currency ?? 'EUR'
      });
      written.lines.forEach(line => this.addLine(line));
      if (!written.lines.length) {
        this.addLine();
      }
    } else if (invoice || this.data.draft) {
      const written: InvoiceDraft = this.data.draft ?? invoice!;
      this.form.patchValue({
        clientId: written.clientId, projectId: written.projectId, periodStart: written.periodStart ?? '',
        periodEnd: written.periodEnd ?? '', language: written.language, notes: written.notes ?? '',
        currency: written.currency ?? 'EUR', exchangeRate: written.exchangeRate ?? null,
        vatTreatment: written.vatTreatment ?? null
      });
      written.lines.forEach(line => this.addLine(line));
      if (!written.lines.length) {
        this.addLine();
      }
      if (invoice?.kind === 'CREDIT_NOTE') {
        // A credit note goes to the client of its invoice, in its currency and at its rate.
        this.form.controls.clientId.disable();
        this.form.controls.currency.disable();
        this.form.controls.exchangeRate.disable();
      }
    } else {
      if (this.data.defaultNotes) {
        this.form.controls.notes.setValue(this.data.defaultNotes);
      }
      this.addLine();
    }
  }

  addLine(line?: InvoiceLine): void {
    this.lines.push(this.fb.group({
      description: [line?.description ?? '', [trimmed(Validators.required), Validators.maxLength(300)]],
      quantity: [line?.quantity ?? 1, [Validators.required, Validators.min(-9999), Validators.max(9999), nonZero]],
      unitPrice: [line?.unitPrice ?? null, [Validators.required, Validators.min(0), Validators.max(999999)]],
      vatRate: [line?.vatRate ?? this.data.vatRate, [Validators.required, Validators.min(0), Validators.max(30)]]
    }));
  }

  removeLine(index: number): void {
    const removed = this.lines.at(index);
    const expenseId = removed ? this.lineExpenseIds.get(removed) : undefined;
    if (expenseId !== undefined) {
      this.attachedExpenseIds.delete(expenseId);
    }
    this.lines.removeAt(index);
  }

  /** Each line to the cent, its VAT to the cent, then summed, as the server counts: in cents, halves rounded up. */
  get totals(): { excludingVat: number; vat: number; total: number } {
    let excludingCents = 0;
    let vatCents = 0;
    for (const line of this.lines.getRawValue() as InvoiceLine[]) {
      const amount = roundHalfUp((Number(line.quantity) || 0) * (Number(line.unitPrice) || 0) * 100);
      excludingCents += amount;
      vatCents += roundHalfUp(amount * (Number(line.vatRate) || 0) / 100);
    }
    return { excludingVat: excludingCents / 100, vat: vatCents / 100, total: (excludingCents + vatCents) / 100 };
  }

  clientChanged(): void {
    if (!this.projects.some(project => project.id === this.form.controls.projectId.value)) {
      this.form.controls.projectId.setValue(null);
    }
  }

  private readonly destroyRef = inject(DestroyRef);
  private rateSub?: Subscription;
  private fetchingCurrency: string | null = null;

  fetchEcbRate(): void {
    const currency = this.form.controls.currency.value;
    if (!currency || currency === 'EUR' || !this.invoiceService || (this.fetchingRate && this.fetchingCurrency === currency)) { return; }
    this.rateSub?.unsubscribe();
    this.fetchingRate = true;
    this.fetchingCurrency = currency;
    this.rateSub = this.invoiceService.exchangeRate(currency).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: (quote) => {
        this.form.controls.exchangeRate.setValue(quote.rateToEur);
        this.form.markAsDirty();
        this.fetchingRate = false;
        this.fetchingCurrency = null;
      },
      error: () => {
        this.fetchingRate = false;
        this.fetchingCurrency = null;
      }
    });
  }

  onVatTreatmentChange(treatment: VatTreatment | null): void {
    if (treatment === 'EU_REVERSE_CHARGE' || treatment === 'NON_EU_EXPORT' || treatment === 'VAT_EXEMPT_FRANCHISE') {
      for (const line of this.lines.controls) {
        line.get('vatRate')?.setValue(0);
      }
    }
  }

  save(): void {
    if (this.form.invalid || this.lines.length === 0) {
      this.form.markAllAsTouched();
      return;
    }
    const value = this.form.getRawValue();
    const lines = (value.lines as InvoiceLine[]).map(line => ({
      description: line.description.trim(),
      quantity: Number(line.quantity),
      unitPrice: Number(line.unitPrice),
      vatRate: Number(line.vatRate),
      ...(line.unitCode ? { unitCode: line.unitCode } : {})
    }));
    const trimmedNotes = value.notes?.trim() ?? '';
    const notes = trimmedNotes || (this.data.defaultNotes ? '' : null);
    if (this.data.forQuote) {
      this.dialogRef.close({
        clientId: value.clientId!, projectId: value.projectId, language: value.language ?? 'FR', notes,
        validityDays: Number(value.validityDays), depositPercent: value.depositPercent ? Number(value.depositPercent) : null, lines,
        currency: value.currency ?? 'EUR'
      });
      return;
    }
    this.dialogRef.close({
      clientId: value.clientId!,
      projectId: value.projectId,
      periodStart: value.periodStart || null,
      periodEnd: value.periodEnd || null,
      language: value.language ?? 'FR',
      notes,
      lines,
      currency: value.currency ?? 'EUR',
      exchangeRate: value.currency && value.currency !== 'EUR' && value.exchangeRate ? Number(value.exchangeRate) : null,
      ...(value.vatTreatment ? { vatTreatment: value.vatTreatment } : {}),
      ...(this.attachedExpenseIds.size > 0 ? { expenseIds: [...this.attachedExpenseIds] } : {})
    });
  }
}
