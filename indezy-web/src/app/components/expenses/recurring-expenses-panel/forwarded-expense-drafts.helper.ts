import { DestroyRef } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Observable } from 'rxjs';
import { ExpenseCategory, ExpenseFrequency, ForwardedExpenseDraft, RecurringExpense } from '../../../models';
import { RecurringExpenseService } from '../../../services/expense/recurring-expense.service';
import { NotificationService } from '../../../services/notification/notification.service';

export const VAT_RATES = [0, 5.5, 10, 20];

export const COMMON_EXPENSE_CATEGORIES: ExpenseCategory[] = [
  'SOFTWARE', 'PHONE_INTERNET', 'COWORKING', 'BANK_FEES', 'INSURANCE', 'FEES', 'PUBLIC_TRANSPORT', 'OTHER'
];

export function defaultExpenseVatRate(vatExempt: boolean, cat: ExpenseCategory): number {
  if (vatExempt || cat === 'BANK_FEES' || cat === 'INSURANCE') {
    return 0;
  }
  if (cat === 'PUBLIC_TRANSPORT') {
    return 10;
  }
  return 20;
}

export function normalizeExpenseDayOfMonth(rawValue: number): number {
  const raw = Number(rawValue);
  if (!Number.isFinite(raw)) {
    return 1;
  }
  return Math.min(28, Math.max(1, Math.round(raw)));
}

export function effectiveForwardedDraftAmount(
  draft: ForwardedExpenseDraft,
  overrides: Record<number, number | null>
): number | undefined {
  const val = draft.amountTtc ?? overrides[draft.id] ?? null;
  return val && val > 0 ? val : undefined;
}

export function buildRecurringExpensePayload(
  label: string,
  category: ExpenseCategory,
  amountTtc: number,
  vatRate: number,
  frequency: ExpenseFrequency,
  dayOfMonth: number,
  version?: number
): {
  label: string;
  category: ExpenseCategory;
  amountTtc: number;
  vatRate: number;
  frequency: ExpenseFrequency;
  dayOfMonth: number;
  version?: number;
} {
  return {
    label,
    category,
    amountTtc,
    vatRate,
    frequency,
    dayOfMonth: normalizeExpenseDayOfMonth(dayOfMonth),
    ...(version !== undefined ? { version } : {})
  };
}

export function resolveConfirmRecurringRequest(
  service: RecurringExpenseService,
  item: RecurringExpense
): Observable<unknown> {
  return item.version !== undefined
    ? service.confirmRecurring(item.id, undefined, item.version)
    : service.confirmRecurring(item.id);
}

export function resolveConfirmForwardedRequest(
  service: RecurringExpenseService,
  draft: ForwardedExpenseDraft,
  amount: number | undefined
): Observable<unknown> {
  return draft.version !== undefined
    ? service.confirmForwarded(draft.id, amount, draft.version)
    : service.confirmForwarded(draft.id, amount);
}

export function resolveDismissForwardedRequest(
  service: RecurringExpenseService,
  draft: ForwardedExpenseDraft
): Observable<unknown> {
  return draft.version !== undefined
    ? service.dismissForwarded(draft.id, draft.version)
    : service.dismissForwarded(draft.id);
}

export function handleRecurringConflictOrError(
  error: { status?: number },
  notifications: NotificationService,
  destroyRef: DestroyRef,
  fallbackErrorKey: string,
  onReload: () => void
): void {
  if (error?.status === 409) {
    notifications.errorWithAction('errors.recordChangedMeanwhile', 'common.reload', 8000)
      .pipe(takeUntilDestroyed(destroyRef))
      .subscribe(() => onReload());
    return;
  }
  notifications.error(fallbackErrorKey);
}
