export type UnavailabilityKind = 'VACATION' | 'TRAINING' | 'PERSONAL';

export const UNAVAILABILITY_KINDS: UnavailabilityKind[] = ['VACATION', 'TRAINING', 'PERSONAL'];

export interface UnavailabilityPeriod {
  id: number;
  startDate: string;
  endDate: string;
  kind: UnavailabilityKind;
  label: string | null;
  blockBooking: boolean;
  prefillCraAbsence: boolean;
  workingDays: number;
  version: number | null;
}

export interface UnavailabilityPeriodWrite {
  startDate: string;
  endDate: string;
  kind: UnavailabilityKind;
  label?: string | null;
  blockBooking?: boolean;
  prefillCraAbsence?: boolean;
  version?: number | null;
}
