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

/** The French VAT rates, in percent: normal, intermediate, reduced, special and none. */
export const VAT_RATES = [20, 10, 5.5, 2.1, 0] as const;

/**
 * The rate a new expense of a category usually bears in France, when not the normal 20%: passenger transport, hotels and
 * restaurants at 10%, books at 5.5%, insurance, bank fees, stamps and mileage allowances without VAT. A suggestion: the
 * receipt says.
 */
export const USUAL_VAT_RATES: Partial<Record<ExpenseCategory, number>> = {
  TRAIN: 10, PLANE: 10, TAXI: 10, PUBLIC_TRANSPORT: 10, ACCOMMODATION: 10, MEALS: 10, CLIENT_MEALS: 10, BOOKS: 5.5,
  INSURANCE: 0, BANK_FEES: 0, POSTAGE: 0, MILEAGE: 0
};

/** The VAT an amount including tax holds at a rate, to the cent: amount × rate / (100 + rate). */
export function vatOf(amount: number, rate: number): number {
  return Math.round(amount * rate / (100 + rate) * 100) / 100;
}

/** What expenses change in the net income, by legal status. */
export type ExpenseTreatment = 'FLAT_ALLOWANCE' | 'DEDUCTIBLE' | 'REIMBURSED' | 'RECORDED';

/** An expense's receipt or invoice, a PDF or an image, without its content. */
export interface ExpenseReceipt {
  id: number;
  fileName: string;
  contentType: string;
  sizeBytes: number;
}

/** The receipt files the server takes, as the file picker offers them. */
export const RECEIPT_TYPES = 'application/pdf,image/png,image/jpeg,image/webp';

/** Every expense holds its receipt but a mileage allowance, computed rather than paid. */
export function needsReceipt(category: ExpenseCategory | null): boolean {
  return category !== 'MILEAGE';
}

export interface Expense {
  id: number;
  spentOn: string;
  /** What it was for, as expenses were once written; null for those the month and category organize. */
  label: string | null;
  category: ExpenseCategory;
  /** What was paid, VAT included. */
  amount: number;
  vat: number;
  /** The French rate its VAT was computed at; null when the VAT was typed (several rates, another country's, or older). */
  vatRate: number | null;
  projectId: number | null;
  projectRole: string | null;
  notes: string | null;
  /** Its receipt; none for a mileage allowance, or an expense written before receipts were asked. */
  receipt: ExpenseReceipt | null;
  /** Rebilled to the mission's client on the month's invoice; otherwise an internal cost. */
  rebillable: boolean;
  /** The invoice it was rebilled on: it stays as invoiced until that draft is deleted. */
  invoiceId: number | null;
}

export interface ExpenseDraft {
  spentOn: string;
  /** Kept as it was on an expense that has one; null otherwise. */
  label: string | null;
  category: ExpenseCategory;
  amount: number;
  /** The VAT typed, when no rate is given; with one, the server computes it. */
  vat: number | null;
  vatRate: number | null;
  projectId: number | null;
  notes: string | null;
  /** The receipt uploaded for it; required but for a mileage allowance. */
  receiptId: number | null;
  /** Rebilled to the mission's client: only with a mission. */
  rebillable: boolean;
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
  /** Rebilled to clients, VAT included: paid back, left out of the net cost. */
  rebilled: number;
}
