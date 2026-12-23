import { ExpenseCategory } from './expense.models';

export type ExpenseFrequency = 'MONTHLY' | 'QUARTERLY' | 'ANNUAL';

export interface RecurringExpense {
  id: number;
  label: string;
  category: ExpenseCategory;
  amountTtc: number;
  vatRate: number | null;
  frequency: ExpenseFrequency;
  dayOfMonth: number;
  projectId: number | null;
  rebillable: boolean;
  active: boolean;
  lastGeneratedMonth: string | null;
  dueThisMonth: boolean;
  version?: number;
}

export interface RecurringExpenseWrite {
  label: string;
  category: ExpenseCategory;
  amountTtc: number;
  vatRate: number | null;
  frequency: ExpenseFrequency;
  dayOfMonth: number;
  projectId?: number | null;
  rebillable?: boolean;
  active?: boolean;
  version?: number;
}

export interface ForwardingAddress {
  enabled: boolean;
  address: string;
}

export interface ForwardedExpenseDraft {
  id: number;
  senderEmail: string | null;
  subject: string | null;
  spentOn: string;
  label: string | null;
  category: ExpenseCategory;
  amountTtc: number | null;
  vatRate: number | null;
  receiptId: number | null;
  status: 'PENDING_REVIEW' | 'CONFIRMED' | 'DISMISSED';
  version?: number;
}

export const MEAL_HOME_VALUE_2026 = 5.45;
export const MEAL_DAILY_CAP_2026 = 21.10;

export function mealDeductible2026(amountTtc: number | null | undefined): number {
  if (!amountTtc || amountTtc <= MEAL_HOME_VALUE_2026) {
    return 0;
  }
  const capped = Math.min(amountTtc, MEAL_DAILY_CAP_2026);
  return Math.round((capped - MEAL_HOME_VALUE_2026) * 100) / 100;
}
