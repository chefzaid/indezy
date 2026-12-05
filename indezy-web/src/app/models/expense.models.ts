import { LegalForm } from './billing.models';

/** What a business expense paid for; TRAVEL is a trip none of the transport values names. */
export type ExpenseCategory = 'TRAIN' | 'PLANE' | 'TAXI' | 'PUBLIC_TRANSPORT' | 'CAR_RENTAL' | 'FUEL' | 'TOLLS' | 'PARKING' | 'TRAVEL'
  | 'ACCOMMODATION' | 'MEALS' | 'CLIENT_MEALS' | 'MILEAGE' | 'TELEWORK' | 'EQUIPMENT' | 'SOFTWARE' | 'OFFICE' | 'COWORKING'
  | 'PHONE_INTERNET' | 'TRAINING' | 'BOOKS' | 'INSURANCE' | 'BANK_FEES' | 'FEES' | 'POSTAGE' | 'OTHER';

/** The categories as the expense dialog lists them, by group. */
export const EXPENSE_CATEGORY_GROUPS: { group: string; categories: ExpenseCategory[] }[] = [
  { group: 'transport', categories: ['TRAIN', 'PLANE', 'TAXI', 'PUBLIC_TRANSPORT', 'CAR_RENTAL', 'FUEL', 'TOLLS', 'PARKING', 'TRAVEL'] },
  { group: 'stay', categories: ['ACCOMMODATION', 'MEALS', 'CLIENT_MEALS', 'MILEAGE'] },
  { group: 'workplace', categories: ['TELEWORK', 'COWORKING', 'EQUIPMENT', 'SOFTWARE', 'OFFICE', 'PHONE_INTERNET'] },
  { group: 'services', categories: ['TRAINING', 'BOOKS', 'INSURANCE', 'BANK_FEES', 'FEES', 'POSTAGE'] },
  { group: 'other', categories: ['OTHER'] }
];

export const EXPENSE_CATEGORIES: ExpenseCategory[] = EXPENSE_CATEGORY_GROUPS.flatMap(group => group.categories);

/** What expenses change in the net income, by legal status. */
export type ExpenseTreatment = 'FLAT_ALLOWANCE' | 'DEDUCTIBLE' | 'REIMBURSED' | 'RECORDED';

export interface Expense {
  id: number;
  spentOn: string;
  /** What it was for, as expenses were once written; null for those the month and category organize. */
  label: string | null;
  category: ExpenseCategory;
  /** What was paid, VAT included. */
  amount: number;
  vat: number;
  projectId: number | null;
  projectRole: string | null;
  notes: string | null;
}

export interface ExpenseDraft {
  spentOn: string;
  /** Kept as it was on an expense that has one; null otherwise. */
  label: string | null;
  category: ExpenseCategory;
  amount: number;
  vat: number | null;
  projectId: number | null;
  notes: string | null;
}

/** A year's expenses and what they change in the net income under the workspace's status. */
export interface ExpenseSummary {
  year: number;
  legalForm: LegalForm | null;
  treatment: ExpenseTreatment;
  total: number;
  vat: number;
  /** What lowers the taxable profit or is reimbursed. */
  deductible: number;
  /** What they cost once charges and tax are counted. */
  netCost: number;
  reversionRate: number;
  months: number[];
  byCategory: Partial<Record<ExpenseCategory, number>>;
}
