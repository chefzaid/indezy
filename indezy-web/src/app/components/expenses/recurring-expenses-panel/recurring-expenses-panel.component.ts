import { DecimalPipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, DestroyRef, EventEmitter, OnInit, Output, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { TranslateModule } from '@ngx-translate/core';
import { Subscription } from 'rxjs';
import {
  ExpenseCategory, ExpenseFrequency, ForwardedExpenseDraft, ForwardingAddress, RecurringExpense
} from '../../../models';
import { BillingService } from '../../../services/billing/billing.service';
import { RecurringExpenseService } from '../../../services/expense/recurring-expense.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { CopyService } from '../../../shared/services/copy.service';
import {
  COMMON_EXPENSE_CATEGORIES,
  VAT_RATES,
  buildRecurringExpensePayload,
  defaultExpenseVatRate,
  effectiveForwardedDraftAmount,
  handleRecurringConflictOrError,
  resolveConfirmForwardedRequest,
  resolveConfirmRecurringRequest,
  resolveDismissForwardedRequest
} from './forwarded-expense-drafts.helper';

@Component({
  selector: 'app-recurring-expenses-panel',
  standalone: true,
  imports: [
    DecimalPipe, FormsModule, MatButtonModule, MatCardModule, MatFormFieldModule,
    MatIconModule, MatInputModule, MatSelectModule, TranslateModule
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './recurring-expenses-panel.component.html',
  styleUrl: './recurring-expenses-panel.component.scss'
})
export class RecurringExpensesPanelComponent implements OnInit {
  @Output() expenseConfirmed = new EventEmitter<void>();

  private readonly service = inject(RecurringExpenseService);
  private readonly billing = inject(BillingService, { optional: true });
  private readonly notifications = inject(NotificationService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly copier = inject(CopyService);
  private readonly destroyRef = inject(DestroyRef);
  private loadRecurringSub?: Subscription;
  private loadForwardedSub?: Subscription;

  readonly busy = signal(false);
  readonly expanded = signal(false);
  readonly recurring = signal<RecurringExpense[]>([]);
  readonly forwarded = signal<ForwardedExpenseDraft[]>([]);
  readonly forwarding = signal<ForwardingAddress | null>(null);
  readonly vatExempt = signal(false);
  readonly editingId = signal<number | null>(null);
  readonly forwardedAmounts = signal<Record<number, number | null>>({});

  readonly label = signal('');
  readonly amountTtc = signal<number | null>(null);
  readonly category = signal<ExpenseCategory>('SOFTWARE');
  readonly vatRate = signal<number>(20);
  readonly frequency = signal<ExpenseFrequency>('MONTHLY');
  readonly dayOfMonth = signal<number>(1);

  readonly vatRates = VAT_RATES;
  readonly commonCategories: ExpenseCategory[] = COMMON_EXPENSE_CATEGORIES;

  ngOnInit(): void {
    this.billing?.identity?.().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: id => {
        this.vatExempt.set(Boolean(id?.vatExempt));
        if (this.editingId() === null) {
          this.vatRate.set(this.defaultVatFor(this.category()));
        }
      },
      error: () => undefined
    });
    this.service.forwardingAddress().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({ next: addr => this.forwarding.set(addr), error: () => undefined });
    this.load();
  }

  defaultVatFor(cat: ExpenseCategory): number {
    return defaultExpenseVatRate(this.vatExempt(), cat);
  }

  onCategoryChange(cat: ExpenseCategory): void {
    this.category.set(cat);
    if (this.editingId() === null) {
      this.vatRate.set(this.defaultVatFor(cat));
    }
  }

  load(): void {
    this.loadRecurringSub?.unsubscribe();
    this.loadForwardedSub?.unsubscribe();
    this.loadRecurringSub = this.service.listRecurring().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({ next: rows => this.recurring.set(rows), error: () => undefined });
    this.loadForwardedSub = this.service.listForwarded().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({ next: rows => this.forwarded.set(rows), error: () => undefined });
  }

  addRecurring(): void {
    const lbl = this.label().trim();
    const amt = this.amountTtc();
    if (this.busy() || !lbl || !amt || amt <= 0) { return; }
    this.busy.set(true);
    this.service.createRecurring(buildRecurringExpensePayload(
      lbl, this.category(), amt, this.vatRate(), this.frequency(), this.dayOfMonth()
    )).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: created => {
        this.busy.set(false);
        this.recurring.set([created, ...this.recurring()]);
        this.resetForm();
        this.notifications.success('expenses.recurring.saved');
      },
      error: () => {
        this.busy.set(false);
        this.notifications.error('expenses.recurring.saveError');
      }
    });
  }

  private editingVersion: number | undefined;

  startEdit(item: RecurringExpense): void {
    this.editingId.set(item.id);
    this.editingVersion = item.version;
    this.label.set(item.label);
    this.amountTtc.set(item.amountTtc);
    this.category.set(item.category);
    this.vatRate.set(item.vatRate ?? this.defaultVatFor(item.category));
    this.frequency.set(item.frequency);
    this.dayOfMonth.set(item.dayOfMonth || 1);
  }

  cancelEdit(): void {
    this.resetForm();
  }

  saveEdit(): void {
    const id = this.editingId();
    const lbl = this.label().trim();
    const amt = this.amountTtc();
    if (this.busy() || id === null || !lbl || !amt || amt <= 0) { return; }
    this.busy.set(true);
    this.service.updateRecurring(id, buildRecurringExpensePayload(
      lbl, this.category(), amt, this.vatRate(), this.frequency(), this.dayOfMonth(), this.editingVersion
    )).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: updated => {
        this.busy.set(false);
        this.recurring.set(this.recurring().map(r => r.id === id ? updated : r));
        this.resetForm();
        this.notifications.success('expenses.recurring.saved');
      },
      error: (error: { status?: number }) => {
        this.busy.set(false);
        handleRecurringConflictOrError(error, this.notifications, this.destroyRef, 'expenses.recurring.saveError', () => this.load());
      }
    });
  }

  private resetForm(): void {
    this.editingId.set(null);
    this.editingVersion = undefined;
    this.label.set('');
    this.amountTtc.set(null);
    this.vatRate.set(this.defaultVatFor(this.category()));
    this.dayOfMonth.set(1);
  }

  confirmRecurring(item: RecurringExpense): void {
    if (this.busy()) { return; }
    this.busy.set(true);
    resolveConfirmRecurringRequest(this.service, item).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.busy.set(false);
        this.notifications.success('expenses.recurring.confirmed');
        this.load();
        this.expenseConfirmed.emit();
      },
      error: (error: { status?: number }) => {
        this.busy.set(false);
        handleRecurringConflictOrError(error, this.notifications, this.destroyRef, 'expenses.recurring.confirmError', () => this.load());
      }
    });
  }

  deleteRecurring(item: RecurringExpense): void {
    if (this.busy()) { return; }
    this.confirm.confirm({
      messageKey: 'expenses.recurring.deleteConfirm',
      messageParams: { label: item.label },
      confirmKey: 'common.delete',
      danger: true
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (!confirmed || this.busy()) { return; }
      this.busy.set(true);
      this.service.deleteRecurring(item.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: () => {
          this.busy.set(false);
          this.recurring.set(this.recurring().filter(r => r.id !== item.id));
          if (this.editingId() === item.id) {
            this.resetForm();
          }
        },
        error: () => {
          this.busy.set(false);
          this.notifications.error('expenses.recurring.deleteError');
        }
      });
    });
  }

  setForwardedAmount(id: number, value: number | null): void {
    this.forwardedAmounts.set({ ...this.forwardedAmounts(), [id]: value });
  }

  effectiveForwardedAmount(draft: ForwardedExpenseDraft): number | undefined {
    return effectiveForwardedDraftAmount(draft, this.forwardedAmounts());
  }

  confirmForwarded(draft: ForwardedExpenseDraft): void {
    if (this.busy()) { return; }
    const amount = this.effectiveForwardedAmount(draft);
    this.busy.set(true);
    resolveConfirmForwardedRequest(this.service, draft, amount).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.busy.set(false);
        this.forwarded.set(this.forwarded().filter(d => d.id !== draft.id));
        this.notifications.success('expenses.forwarded.confirmed');
        this.expenseConfirmed.emit();
      },
      error: (error: { status?: number }) => {
        this.busy.set(false);
        handleRecurringConflictOrError(error, this.notifications, this.destroyRef, 'expenses.forwarded.confirmError', () => this.load());
      }
    });
  }

  dismissForwarded(draft: ForwardedExpenseDraft): void {
    if (this.busy()) { return; }
    this.confirm.confirm({
      messageKey: 'expenses.forwarded.dismissConfirm',
      confirmKey: 'expenses.forwarded.dismiss',
      danger: true
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (!confirmed || this.busy()) { return; }
      this.busy.set(true);
      resolveDismissForwardedRequest(this.service, draft).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: () => {
          this.busy.set(false);
          this.forwarded.set(this.forwarded().filter(d => d.id !== draft.id));
        },
        error: (error: { status?: number }) => {
          this.busy.set(false);
          handleRecurringConflictOrError(error, this.notifications, this.destroyRef, 'expenses.forwarded.dismissError', () => this.load());
        }
      });
    });
  }

  copyAddress(addr: string): void {
    this.copier.copy(addr, 'expenses.forwarded.copied', 'expenses.forwarded.copyFailed');
  }

  rotateAddress(): void {
    if (this.busy()) { return; }
    this.confirm.confirm({
      messageKey: 'expenses.forwarded.rotateConfirm',
      confirmKey: 'expenses.forwarded.rotate',
      danger: true
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (!confirmed || this.busy()) { return; }
      this.busy.set(true);
      this.service.rotateForwardingAddress().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: addr => {
          this.busy.set(false);
          this.forwarding.set(addr);
          this.notifications.success('expenses.forwarded.rotated');
        },
        error: (error: { status?: number }) => {
          this.busy.set(false);
          handleRecurringConflictOrError(error, this.notifications, this.destroyRef, 'expenses.forwarded.rotateError', () => this.load());
        }
      });
    });
  }
}
