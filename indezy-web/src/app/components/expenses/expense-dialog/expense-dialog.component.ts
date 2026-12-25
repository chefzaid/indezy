import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { catchError, forkJoin, merge, of } from 'rxjs';
import { DecimalPipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MAT_DIALOG_DATA, MatDialog, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatSelectModule } from '@angular/material/select';
import { RouterLink } from '@angular/router';
import { TranslateModule, TranslateService } from '@ngx-translate/core';

import {
  EXPENSE_CATEGORY_GROUPS, Expense, ExpenseCategory, ExpenseDraft, ExpenseReceipt, ExpenseReceiptReading, MAX_DISTANCE_KM,
  MEAL_DAILY_CAP_2026, MEAL_HOME_VALUE_2026, ProjectDto, RECEIPT_TYPES, ScaleCar, USUAL_VAT_RATES,
  VAT_RATES, mealDeductible2026, mileageAmount, needsReceipt, scaleFirstBand, scaleHorsepower, vatOf
} from '../../../models';
import { ActivityReportService } from '../../../services/activity-report/activity-report.service';
import { CommuteService } from '../../../services/commute/commute.service';
import { ExpenseService } from '../../../services/expense/expense.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { AttachmentPreviewDialogComponent } from '../../projects/project-attachments/attachment-preview-dialog.component';
import { askBeforeClosing } from '../../../shared/guards/ask-before-closing';

export interface ExpenseDialogData {
  projects: ProjectDto[];
  /** The expense to change; none for a new one. */
  expense?: Expense;
  /** What was written and could not be saved: the dialog opens with it again. */
  draft?: ExpenseDraft;
  /** The day a new expense starts on: within the month shown; today when none. */
  spentOn?: string;
  /** The receipt of what was written and not saved. */
  receipt?: ExpenseReceipt | null;
  /** The profile's car, which prices a mileage allowance from its distance; null when none is set. */
  car?: ScaleCar | null;
  /** The year's expenses shown: the distance driven before a mileage allowance lowers its rate past 5,000 km. */
  yearExpenses?: Expense[];
}

/** Shows a receipt in the page, read with the session's credentials; says so when it cannot be read. */
export function showReceipt(receipt: ExpenseReceipt, expenses: ExpenseService, dialog: MatDialog, notifications: NotificationService): void {
  expenses.receiptContent(receipt.id).subscribe({
    next: blob => dialog.open(AttachmentPreviewDialogComponent, {
      data: { fileName: receipt.fileName, contentType: receipt.contentType || blob.type, blob }, maxWidth: '95vw'
    }),
    error: () => notifications.error('expenses.receiptLoadError')
  });
}

/** A French VAT rate, or the VAT typed: several rates on one receipt, or another country's. */
export type VatRateChoice = number | 'other';

/**
 * Writes an expense: its receipt first (required but for a mileage allowance), when, its category, how much VAT included, its VAT rate and the VAT it computes (or the VAT typed),
 * optionally its mission and notes. The month and the category organize them; an expense written with a label keeps it. A mileage allowance
 * is written by its distance instead, its amount from the kilometre scale for the profile's car.
 */
@Component({
  selector: 'app-expense-dialog',
  imports: [DecimalPipe, ReactiveFormsModule, RouterLink, MatButtonModule, MatCheckboxModule, MatDialogModule, MatFormFieldModule, MatIconModule, MatInputModule,
    MatProgressSpinnerModule, MatSelectModule, TranslateModule],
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
  private readonly translate = inject(TranslateService);
  private readonly destroyRef = inject(DestroyRef);
  private readonly expenses = inject(ExpenseService);
  private readonly dialog = inject(MatDialog);
  private readonly notifications = inject(NotificationService);
  private readonly commutes = inject(CommuteService);
  private readonly activityReports = inject(ActivityReportService);
  readonly categoryGroups = EXPENSE_CATEGORY_GROUPS;
  readonly vatRates = VAT_RATES;
  readonly mealHomeValue = MEAL_HOME_VALUE_2026;
  readonly mealDailyCap = MEAL_DAILY_CAP_2026;

  get isSoloMeal(): boolean {
    return this.form.controls.category.value === 'MEALS';
  }

  get soloMealDeductible(): number {
    return mealDeductible2026(Number(this.form.controls.amount.value));
  }
  readonly receiptTypes = RECEIPT_TYPES;
  readonly maxDistance = MAX_DISTANCE_KM;

  /** The receipt added, or the expense's; null until one is. */
  receipt: ExpenseReceipt | null = null;
  isUploading = false;
  /** Why the file picked was not added, as a translation key. */
  receiptError: string | null = null;
  /** The receipt just added to a new expense is being read. */
  isReading = false;
  /** Fields were filled from the receipt read: to check before saving. */
  receiptRead = false;
  /**
   * The mission picked for a mileage allowance: its round trip by car in kilometres (estimated without a road looked up),
   * and its days on site per month of its activity reports, to offer as the distance. Null until read, or without a trip.
   */
  missionTrip: { projectId: number; roundTripKm: number; estimated: boolean; onsiteDays: Record<string, number> } | null = null;
  /** Saving was tried: a receipt still missing is said. */
  triedSaving = false;

  readonly form = this.fb.group({
    spentOn: [this.data.spentOn ?? new Date().toLocaleDateString('sv'), Validators.required],
    category: [null as ExpenseCategory | null, Validators.required],
    amount: [null as number | null, [Validators.required, Validators.min(0.01), Validators.max(999999.99)]],
    vatRate: [20 as VatRateChoice, Validators.required],
    vat: [null as number | null, [Validators.min(0)]],
    distanceKm: [null as number | null, [Validators.min(1), Validators.max(MAX_DISTANCE_KM)]],
    projectId: [null as number | null],
    rebillable: [false],
    notes: ['', Validators.maxLength(500)]
  });

  ngOnInit(): void {
    this.receipt = this.data.draft ? this.data.receipt ?? null : this.data.expense?.receipt ?? null;
    const expense: Omit<ExpenseDraft, 'receiptId'> | undefined = this.data.draft ?? this.data.expense;
    if (expense) {
      this.form.patchValue({ spentOn: expense.spentOn, category: expense.category, amount: expense.amount,
        vatRate: expense.vatRate ?? this.rateMatching(expense.amount ?? 0, expense.vat), vat: expense.vat || null,
        distanceKm: expense.distanceKm ?? null, projectId: expense.projectId, rebillable: expense.rebillable, notes: expense.notes ?? '' });
    } else {
      // A new expense takes its category's usual rate, until a rate is picked.
      this.form.controls.category.valueChanges.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(category => {
        if (category && !this.form.controls.vatRate.dirty) {
          this.form.controls.vatRate.setValue(USUAL_VAT_RATES[category] ?? 20);
        }
      });
    }
    // A mileage allowance is written by its distance, its amount from the scale; any other expense by its amount.
    this.applyCategory();
    this.form.controls.category.valueChanges.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(() => this.applyCategory());
    // A mileage allowance of a mission offers the mission's round trip as its distance.
    merge(this.form.controls.category.valueChanges, this.form.controls.projectId.valueChanges)
      .pipe(takeUntilDestroyed(this.destroyRef)).subscribe(() => this.readMissionTrip());
    this.readMissionTrip();
    // With a rate, the VAT follows the amount; typed, it starts from the last one computed.
    merge(this.form.controls.amount.valueChanges, this.form.controls.vatRate.valueChanges)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(() => {
        if (!this.vatTyped) {
          this.form.controls.vat.setValue(this.computedVat);
        }
      });
  }

  /** A mileage allowance: written by its distance, priced from the kilometre scale for the profile's car. */
  get driven(): boolean {
    return this.form.controls.category.value === 'MILEAGE';
  }

  private applyCategory(): void {
    const { amount, vatRate, distanceKm } = this.form.controls;
    if (this.driven) {
      amount.disable({ emitEvent: false });
      vatRate.disable({ emitEvent: false });
      distanceKm.setValidators([Validators.required, Validators.min(1), Validators.max(MAX_DISTANCE_KM)]);
    } else {
      amount.enable({ emitEvent: false });
      vatRate.enable({ emitEvent: false });
      distanceKm.setValidators([Validators.min(1), Validators.max(MAX_DISTANCE_KM)]);
    }
    distanceKm.updateValueAndValidity({ emitEvent: false });
  }

  /** Reads the round trip and days on site of the mission picked for a mileage allowance, once per mission. */
  private readMissionTrip(): void {
    const projectId = this.form.controls.projectId.value;
    if (!this.driven || !projectId || this.missionTrip?.projectId === projectId) {
      if (!projectId) {
        this.missionTrip = null;
      }
      return;
    }
    this.missionTrip = null;
    forkJoin({
      commute: this.commutes.getProjectCommute(projectId).pipe(catchError(() => of([]))),
      reports: this.activityReports.getReports(projectId).pipe(catchError(() => of([])))
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(({ commute, reports }) => {
      const byCar = commute.find(trip => trip.travelMode === 'DRIVING');
      const metres = byCar?.distanceInMeters;
      if (this.form.controls.projectId.value !== projectId || !metres || metres <= 0) {
        return;
      }
      const onsiteDays: Record<string, number> = {};
      for (const report of reports) {
        onsiteDays[`${report.year}-${String(report.month).padStart(2, '0')}`] = report.onsiteDays;
      }
      this.missionTrip = { projectId, roundTripKm: Math.max(1, Math.round(2 * metres / 1000)), estimated: !!byCar.estimated, onsiteDays };
    });
  }

  /** The days on site of the allowance's month in the mission's activity report; 0 without one. */
  get missionMonthDays(): number {
    const month = (this.form.controls.spentOn.value ?? '').slice(0, 7);
    return this.missionTrip?.onsiteDays[month] ?? 0;
  }

  /** The allowance's month, as the language names it. */
  get missionMonth(): string {
    const spentOn = this.form.controls.spentOn.value ?? '';
    const day = new Date(`${spentOn.slice(0, 7)}-01T00:00:00`);
    return Number.isNaN(day.getTime()) ? '' : day.toLocaleDateString(this.locale, { month: 'long' });
  }

  /** Takes the distance offered from the mission. */
  useDistance(kilometres: number): void {
    this.form.controls.distanceKm.setValue(Math.min(MAX_DISTANCE_KM, kilometres));
    this.form.controls.distanceKm.markAsDirty();
  }

  /** The vehicle used for pricing: the expense's recorded vehicle when editing an existing mileage allowance, else the profile's vehicle. */
  get effectiveCar(): ScaleCar | null {
    const existing = this.data.expense;
    if (existing?.category === 'MILEAGE' && existing.distanceKm !== null &&
        (existing.vehicleType !== undefined || existing.vehicleHorsepower !== null)) {
      return { type: existing.vehicleType ?? 'CAR', horsepower: existing.vehicleHorsepower, electric: existing.vehicleElectric };
    }
    return this.data.car ?? null;
  }

  /** The vehicle's horsepower as the scale reads it: a car's 3 to 7, a motorcycle's band; null for a moped or without a vehicle. */
  get carHorsepower(): number | null {
    const car = this.effectiveCar;
    return car ? scaleHorsepower(car.type, car.horsepower) : null;
  }

  /** The vehicle as the hint names it, as a translation key and its parameters. */
  get carLabel(): { key: string; params?: Record<string, string> } | null {
    const car = this.effectiveCar;
    if (!car) {
      return null;
    }
    if (car.type === 'MOPED') {
      return { key: 'profile.vehicleTypes.MOPED' };
    }
    return car.type === 'MOTORCYCLE' ?
      { key: 'expenses.mileageMotorcycle', params: { power: this.translate.instant('profile.motorcycleHorsepower.' + this.carHorsepower) } } :
      { key: 'profile.horsepower.' + this.carHorsepower };
  }

  /** The distance past which the vehicle's rate per kilometre falls, as the language writes it. */
  get carBand(): string {
    return scaleFirstBand(this.effectiveCar?.type).toLocaleString(this.locale);
  }

  /**
   * The allowance the distance comes to, after the year's distance driven before it with the same car; the server
   * prices it again on saving, with the year's other allowances. Null without a car or a distance.
   */
  get mileageEstimate(): number | null {
    const car = this.effectiveCar;
    const distance = Number(this.form.controls.distanceKm.value);
    if (!car || !distance || distance < 1 || distance > MAX_DISTANCE_KM) {
      return null;
    }
    const spentOn = this.form.controls.spentOn.value ?? '';
    const id = this.data.expense?.id;
    const before = (this.data.yearExpenses ?? [])
      .filter(other => other.id !== id && other.category === 'MILEAGE' && other.distanceKm !== null && (other.vehicleType ?? 'CAR') === (car.type ?? 'CAR') &&
        other.vehicleHorsepower === this.carHorsepower &&
        other.vehicleElectric === car.electric && other.spentOn.slice(0, 4) === spentOn.slice(0, 4) &&
        (other.spentOn < spentOn || (other.spentOn === spentOn && (id === undefined || other.id < id))))
      .reduce((sum, other) => sum + (other.distanceKm ?? 0), 0);
    return mileageAmount(car, before, Math.round(distance));
  }

  /** Whether the category asks for a receipt: every one but a mileage allowance. */
  get needsReceipt(): boolean {
    return needsReceipt(this.form.controls.category.value);
  }

  get receiptMissing(): boolean {
    return this.needsReceipt && !this.receipt;
  }

  /** Adds the file picked as the receipt, transcoding WebP to PNG when possible so PDF reports always embed it. */
  pickReceipt(event: Event): void {
    const input = event.target as HTMLInputElement;
    const file = input.files?.[0];
    input.value = '';
    if (!file || this.isUploading) {
      return;
    }
    this.isUploading = true;
    this.receiptError = null;
    const isWebp = file.type === 'image/webp' || /\.webp$/i.test(file.name);
    if (isWebp && typeof createImageBitmap === 'function') {
      void this.transcodeWebp(file).then(converted => this.sendReceipt(converted));
      return;
    }
    this.sendReceipt(file);
  }

  private sendReceipt(file: File): void {
    this.expenses.uploadReceipt(file).subscribe({
      next: receipt => {
        this.receipt = receipt;
        this.isUploading = false;
        this.form.markAsDirty();
        this.readReceipt(receipt);
      },
      error: (error: HttpErrorResponse) => {
        this.isUploading = false;
        this.receiptError = error.status === 409 ? 'expenses.receiptTooMany' : 'expenses.receiptRefused';
      }
    });
  }

  private async transcodeWebp(file: File): Promise<File> {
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

  /**
   * A new expense's receipt read by the AI, filling what is still empty or untouched: the day, the category, the amount,
   * the VAT rate (or the VAT read, when it shows several rates) and the merchant as its notes. Without AI, or when nothing
   * could be read, the expense is typed as before.
   */
  private readReceipt(receipt: ExpenseReceipt): void {
    if (this.data.expense || this.data.draft) {
      return;
    }
    this.isReading = true;
    this.expenses.readReceipt(receipt.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: reading => {
        this.isReading = false;
        if (this.receipt?.id === receipt.id) {
          this.receiptRead = !!reading && this.prefill(reading);
        }
      },
      error: () => this.isReading = false
    });
  }

  private prefill(reading: ExpenseReceiptReading): boolean {
    const { spentOn, category, amount, vatRate, vat, notes } = this.form.controls;
    let filled = false;
    if (typeof reading.spentOn === 'string' && /^\d{4}-\d{2}-\d{2}$/.test(reading.spentOn) && !spentOn.dirty) {
      spentOn.setValue(reading.spentOn);
      filled = true;
    }
    if (typeof reading.category === 'string' && category.value === null) {
      category.setValue(reading.category);
      filled = true;
    }
    if (this.driven) {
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

  viewReceipt(): void {
    if (this.receipt) {
      showReceipt(this.receipt, this.expenses, this.dialog, this.notifications);
    }
  }

  /** An expense written before the rates: the rate its VAT was computed at, when one gives it to the cent; else typed. */
  private rateMatching(amount: number, vat: number | null): VatRateChoice {
    return VAT_RATES.find(rate => vatOf(amount, rate) === (vat ?? 0)) ?? 'other';
  }

  /** The VAT typed rather than computed from a rate. */
  get vatTyped(): boolean {
    return this.form.controls.vatRate.value === 'other';
  }

  /** The VAT the amount holds at the rate picked; null until there is an amount. */
  /** The VAT saved: the amount typed when the rate is another one, otherwise the VAT the rate gives. */
  private savedVat(typed: boolean, vat: number | null | undefined): number | null {
    if (!typed) {
      return this.computedVat;
    }
    return vat === null || vat === undefined ? null : Number(vat);
  }

  get computedVat(): number | null {
    const { amount, vatRate } = this.form.getRawValue();
    return amount === null || vatRate === null || vatRate === 'other' || Number(amount) <= 0 ? null : vatOf(Number(amount), vatRate);
  }

  /** A rate as the language writes it: 5,5 % in French, 5.5% in English. */
  rateLabel(rate: number): string {
    const value = rate.toLocaleString(this.locale);
    return this.locale === 'fr' ? `${value} %` : `${value}%`;
  }

  private get locale(): string {
    return this.translate.getCurrentLang() === 'en' ? 'en' : 'fr';
  }

  /** The VAT typed is part of the amount, never more. */
  get vatTooHigh(): boolean {
    const { amount, vat } = this.form.getRawValue();
    return !this.driven && this.vatTyped && amount !== null && vat !== null && Number(vat) > Number(amount);
  }

  save(): void {
    this.triedSaving = true;
    if (this.form.invalid || this.vatTooHigh || this.isUploading || this.receiptMissing || (this.driven && !this.effectiveCar)) {
      this.form.markAllAsTouched();
      return;
    }
    const value = this.form.getRawValue();
    const typed = value.vatRate === 'other';
    const driven = this.driven;
    this.dialogRef.close({
      spentOn: value.spentOn!, label: (this.data.draft ?? this.data.expense)?.label ?? null, category: value.category!,
      // The server prices a mileage allowance from its distance.
      amount: driven ? null : Number(value.amount),
      vat: driven ? null : this.savedVat(typed, value.vat),
      vatRate: driven || typed ? null : value.vatRate as number, distanceKm: driven ? Math.round(Number(value.distanceKm)) : null,
      projectId: value.projectId ?? null,
      notes: value.notes?.trim() || null, receiptId: this.receipt?.id ?? null,
      // Rebilled only to a mission's client.
      rebillable: !!value.projectId && !!value.rebillable
    });
  }
}
