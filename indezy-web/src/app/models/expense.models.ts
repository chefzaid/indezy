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

/** What the AI read on a receipt just added, to prefill a new expense: null where it read nothing it could keep. */
export interface ExpenseReceiptReading {
  spentOn: string | null;
  amount: number | null;
  vat: number | null;
  /** One of the French rates when the receipt shows a single one. */
  vatRate: number | null;
  merchant: string | null;
  category: ExpenseCategory | null;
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
  /** A mileage allowance's distance in kilometres, its amount from the kilometre scale; null otherwise, or when its amount was typed. */
  distanceKm: number | null;
  /** The car it was driven with: its fiscal horsepower (3 to 7) and whether it is electric. */
  vehicleHorsepower: number | null;
  vehicleElectric: boolean;
  /** The vehicle a mileage allowance was driven with; a car when absent. */
  vehicleType?: VehicleType;
  version?: number;
}

export interface ExpenseDraft {
  spentOn: string;
  /** Kept as it was on an expense that has one; null otherwise. */
  label: string | null;
  category: ExpenseCategory;
  /** VAT included; none for a mileage allowance written by its distance, which the server prices. */
  amount: number | null;
  /** The VAT typed, when no rate is given; with one, the server computes it. */
  vat: number | null;
  vatRate: number | null;
  projectId: number | null;
  notes: string | null;
  /** The receipt uploaded for it; required but for a mileage allowance. */
  receiptId: number | null;
  /** Rebilled to the mission's client: only with a mission. */
  rebillable: boolean;
  /** A mileage allowance's distance in kilometres, priced from the kilometre scale for the profile's car. */
  distanceKm?: number | null;
  version?: number;
}

/** The vehicle driven to missions, each with its kilometre scale. */
export type VehicleType = 'CAR' | 'MOTORCYCLE' | 'MOPED';

export const VEHICLE_TYPES: VehicleType[] = ['CAR', 'MOTORCYCLE', 'MOPED'];

/** The horsepowers the profile offers per vehicle: a car's 3 to 7, a motorcycle's bands (1 or 2 CV, 3 to 5, more), none for a moped. */
export const VEHICLE_HORSEPOWERS: Record<VehicleType, number[]> = { CAR: [3, 4, 5, 6, 7], MOTORCYCLE: [2, 5, 6], MOPED: [] };

/** The vehicle of the profile, for the kilometre scale: a car when no type is given. */
export interface ScaleCar {
  type?: VehicleType;
  /** Its fiscal horsepower: a car's 3 (and less) to 7 (and more), a motorcycle's band 2, 5 or 6; none for a moped. */
  horsepower: number | null;
  electric: boolean;
}

/** The horsepower the scale reads for a vehicle, as the server's KilometreScale does; null for a moped. */
export function scaleHorsepower(type: VehicleType | undefined, horsepower: number | null): number | null {
  if (type === 'MOPED') {
    return null;
  }
  if (type === 'MOTORCYCLE') {
    const value = horsepower ?? 1;
    if (value <= 2) {
      return 2;
    }
    return value <= 5 ? 5 : 6;
  }
  return Math.max(3, Math.min(7, horsepower ?? 3));
}

/** The distance past which the scale's rate per kilometre falls: 5,000 km for a car, 3,000 for a two-wheeler. */
export function scaleFirstBand(type: VehicleType | undefined): number {
  return !type || type === 'CAR' ? 5000 : 3000;
}

/** Whether the profile gives the vehicle the scale needs: a moped, or a car or motorcycle with its horsepower. */
export function hasVehicle(type: VehicleType | null | undefined, horsepower: number | null | undefined): boolean {
  return type === 'MOPED' || !!horsepower;
}

/** The longest distance a mileage allowance covers, in kilometres. */
export const MAX_DISTANCE_KM = 99999;

/**
 * Per horsepower, from 3 CV: the rate up to 5,000 km, the rate and the fixed amount up to 20,000 km, the rate beyond, as
 * the server's KilometreScale has them (the tax administration's scale, unchanged for the 2025 incomes).
 */
const KILOMETRE_SCALE: readonly (readonly [number, number, number, number])[] = [
  [0.529, 0.316, 1065, 0.370],
  [0.606, 0.340, 1330, 0.407],
  [0.636, 0.357, 1395, 0.427],
  [0.665, 0.374, 1457, 0.447],
  [0.697, 0.394, 1515, 0.470]
];

/** Per motorcycle band, 1 or 2 CV, 3 to 5, more than 5: the rate up to 3,000 km, the rate and the fixed amount up to 6,000, the rate beyond. */
const MOTORCYCLE_SCALE: Record<number, readonly [number, number, number, number]> = {
  2: [0.395, 0.099, 891, 0.248],
  5: [0.468, 0.082, 1158, 0.275],
  6: [0.606, 0.079, 1583, 0.343]
};
const MOPED_SCALE = [0.315, 0.079, 711, 0.198] as const;

/** The scale's rates and fixed amount for a vehicle, from the horsepower the scale reads for it. */
function scaleRates(type: VehicleType | undefined, horsepower: number | null): readonly [number, number, number, number] {
  if (type === 'MOPED') {
    return MOPED_SCALE;
  }
  return type === 'MOTORCYCLE' ? MOTORCYCLE_SCALE[horsepower!] : KILOMETRE_SCALE[horsepower! - 3];
}

/** What the kilometre scale gives, to the cent, for a year's distance with a vehicle; 20 % more for an electric one. */
export function kilometreScale(car: ScaleCar, kilometres: number): number {
  const horsepower = scaleHorsepower(car.type, car.horsepower);
  const twoWheels = car.type === 'MOTORCYCLE' || car.type === 'MOPED';
  const [first, second, fixed, beyond] = scaleRates(car.type, horsepower);
  const [firstBand, secondBand] = twoWheels ? [3000, 6000] : [5000, 20000];
  let amount = kilometres * beyond;
  if (kilometres <= firstBand) {
    amount = kilometres * first;
  } else if (kilometres <= secondBand) {
    amount = kilometres * second + fixed;
  }
  return Math.round((car.electric ? amount * 1.2 : amount) * 100) / 100;
}

/**
 * A mileage allowance's amount: what the scale gives for the year's distance up to it, less what it gives for the distance
 * before, as the server prices the year's allowances in the order they were driven.
 */
export function mileageAmount(car: ScaleCar, before: number, kilometres: number): number {
  return Math.round((kilometreScale(car, before + kilometres) - kilometreScale(car, before)) * 100) / 100;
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
  /** Rebilled to clients on an invoice, VAT included: paid back, left out of the net cost. */
  rebilled: number;
  /** Marked rebillable but not yet attached to any invoice, VAT included. */
  toRebill?: number;
}
