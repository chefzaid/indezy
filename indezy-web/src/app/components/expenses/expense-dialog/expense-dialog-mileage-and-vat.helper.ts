import { DestroyRef } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { TranslateService } from '@ngx-translate/core';
import { Subscription, catchError, forkJoin, of } from 'rxjs';

import {
  Expense, ExpenseCategory, ExpenseReceiptReading, MAX_DISTANCE_KM, ScaleCar, VAT_RATES, mileageAmount, vatOf
} from '../../../models';
import { ActivityReportService } from '../../../services/activity-report/activity-report.service';
import { CommuteService } from '../../../services/commute/commute.service';
import type { VatRateChoice } from './expense-dialog.component';

export interface MissionTripInfo {
  projectId: number;
  roundTripKm: number;
  estimated: boolean;
  onsiteDays: Record<string, number>;
}

export interface ExpensePrefillControls {
  spentOn: FormControl<string | null>;
  category: FormControl<ExpenseCategory | null>;
  amount: FormControl<number | null>;
  vatRate: FormControl<VatRateChoice | null>;
  vat: FormControl<number | null>;
  notes: FormControl<string | null>;
}

/** Resolves the vehicle used to price a mileage allowance (existing expense vehicle when editing, else profile car). */
export function resolveEffectiveCar(existing: Expense | undefined, profileCar: ScaleCar | null | undefined): ScaleCar | null {
  if (existing?.category === 'MILEAGE' && existing.distanceKm !== null &&
      (existing.vehicleType !== undefined || existing.vehicleHorsepower !== null)) {
    return { type: existing.vehicleType ?? 'CAR', horsepower: existing.vehicleHorsepower, electric: existing.vehicleElectric };
  }
  return profileCar ?? null;
}

/** Formats the vehicle hint translation key and interpolation params for the mileage allowance helper. */
export function resolveCarLabel(
  car: ScaleCar | null,
  carHorsepower: number | null,
  translate: TranslateService
): { key: string; params?: Record<string, string> } | null {
  if (!car) {
    return null;
  }
  if (car.type === 'MOPED') {
    return { key: 'profile.vehicleTypes.MOPED' };
  }
  return car.type === 'MOTORCYCLE'
    ? { key: 'expenses.mileageMotorcycle', params: { power: translate.instant('profile.motorcycleHorsepower.' + carHorsepower) } }
    : { key: 'profile.horsepower.' + carHorsepower };
}

/** Computes the estimated mileage allowance for a distance after prior same-year distance driven with the same vehicle. */
export function computeMileageEstimate(
  car: ScaleCar | null,
  carHorsepower: number | null,
  distance: number,
  spentOn: string,
  expenseId: number | undefined,
  yearExpenses: Expense[]
): number | null {
  if (!car || !distance || distance < 1 || distance > MAX_DISTANCE_KM) {
    return null;
  }
  const before = yearExpenses
    .filter(other => other.id !== expenseId && other.category === 'MILEAGE' && other.distanceKm !== null &&
      (other.vehicleType ?? 'CAR') === (car.type ?? 'CAR') &&
      other.vehicleHorsepower === carHorsepower &&
      other.vehicleElectric === car.electric && other.spentOn.slice(0, 4) === spentOn.slice(0, 4) &&
      (other.spentOn < spentOn || (other.spentOn === spentOn && (expenseId === undefined || other.id < expenseId))))
    .reduce((sum, other) => sum + other.distanceKm!, 0);
  return mileageAmount(car, before, Math.round(distance));
}

/** Loads driving round-trip distance and monthly onsite days for a mission mileage suggestion. */
export function loadMissionTripInfo(
  commutes: CommuteService,
  activityReports: ActivityReportService,
  projectId: number,
  destroyRef: DestroyRef,
  isStillCurrent: () => boolean,
  onLoaded: (trip: MissionTripInfo) => void
): Subscription {
  return forkJoin({
    commute: commutes.getProjectCommute(projectId).pipe(catchError(() => of([]))),
    reports: activityReports.getReports(projectId).pipe(catchError(() => of([])))
  }).pipe(takeUntilDestroyed(destroyRef)).subscribe(({ commute, reports }) => {
    const byCar = commute.find(trip => trip.travelMode === 'DRIVING');
    const metres = byCar?.distanceInMeters;
    if (!isStillCurrent() || !metres || metres <= 0) {
      return;
    }
    const onsiteDays: Record<string, number> = {};
    for (const report of reports) {
      onsiteDays[`${report.year}-${String(report.month).padStart(2, '0')}`] = report.onsiteDays;
    }
    onLoaded({ projectId, roundTripKm: Math.max(1, Math.round(2 * metres / 1000)), estimated: !!byCar.estimated, onsiteDays });
  });
}

/** Transcodes a WebP receipt image to PNG in the browser so PDF reports can always embed it. */
export async function transcodeWebpReceiptToPng(file: File): Promise<File> {
  try {
    const bitmap = await createImageBitmap(file);
    const canvas = document.createElement('canvas');
    canvas.width = bitmap.width;
    canvas.height = bitmap.height;
    const ctx = canvas.getContext('2d');
    if (!ctx) {
      bitmap.close();
      return file;
    }
    ctx.drawImage(bitmap, 0, 0);
    bitmap.close();
    const blob = await new Promise<Blob | null>(resolve => canvas.toBlob(resolve, 'image/png'));
    if (!blob) {
      return file;
    }
    const pngName = file.name.replace(/\.webp$/i, '.png') || 'receipt.png';
    return new File([blob], pngName, { type: 'image/png' });
  } catch {
    return file;
  }
}

/** Fills untouched expense form fields from an AI receipt reading. */
export function prefillExpenseFromReading(controls: ExpensePrefillControls, reading: ExpenseReceiptReading, isDriven: () => boolean): boolean {
  const { spentOn, category, amount, vatRate, vat, notes } = controls;
  let filled = false;
  if (typeof reading.spentOn === 'string' && /^\d{4}-\d{2}-\d{2}$/.test(reading.spentOn) && !spentOn.dirty) {
    spentOn.setValue(reading.spentOn);
    filled = true;
  }
  if (typeof reading.category === 'string' && category.value === null) {
    category.setValue(reading.category);
    filled = true;
  }
  if (isDriven()) {
    return filled;
  }
  if (typeof reading.amount === 'number' && reading.amount > 0 && amount.value === null) {
    amount.setValue(reading.amount);
    filled = true;
  }
  const rate = typeof reading.vatRate === 'number' && (VAT_RATES as readonly number[]).includes(reading.vatRate) ? reading.vatRate : null;
  if (!vatRate.dirty && rate !== null) {
    vatRate.setValue(rate);
    filled = true;
  } else if (!vatRate.dirty && typeof reading.vat === 'number' && typeof reading.vatRate !== 'number') {
    vatRate.setValue('other');
    vat.setValue(reading.vat);
    filled = true;
  }
  if (typeof reading.merchant === 'string' && reading.merchant.trim() && !notes.value?.trim()) {
    notes.setValue(reading.merchant.slice(0, 500));
    filled = true;
  }
  return filled;
}

/** Finds the standard French VAT rate matching an existing amount/VAT pair, or 'other'. */
export function matchingVatRate(amount: number, vat: number | null): VatRateChoice {
  return VAT_RATES.find(rate => vatOf(amount, rate) === (vat ?? 0)) ?? 'other';
}

/** Computes the VAT amount to persist for either a selected rate or a manually typed value. */
export function resolveSavedVat(typed: boolean, vat: number | null | undefined, computedVat: number | null): number | null {
  if (!typed) {
    return computedVat;
  }
  return vat === null || vat === undefined ? null : Number(vat);
}
