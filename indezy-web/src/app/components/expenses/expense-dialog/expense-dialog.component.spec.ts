import { HttpErrorResponse } from '@angular/common/http';
import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MAT_DIALOG_DATA, MatDialog, MatDialogRef } from '@angular/material/dialog';
import { provideRouter } from '@angular/router';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { Subject, of, throwError } from 'rxjs';

import { ActivityReport, CommuteInfoDto, Expense, ExpenseCategory, ExpenseReceipt, ExpenseReceiptReading, ProjectDto, ExpenseDraft } from '../../../models';
import { ActivityReportService } from '../../../services/activity-report/activity-report.service';
import { CommuteService } from '../../../services/commute/commute.service';
import { ExpenseService } from '../../../services/expense/expense.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { AttachmentPreviewDialogComponent } from '../../projects/project-attachments/attachment-preview-dialog.component';
import { ExpenseDialogComponent, ExpenseDialogData, showReceipt } from './expense-dialog.component';

describe('ExpenseDialogComponent', () => {
  let close: jasmine.Spy;
  let expenses: jasmine.SpyObj<ExpenseService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  let commutes: jasmine.SpyObj<CommuteService>;
  let reports: jasmine.SpyObj<ActivityReportService>;
  let fixture: ComponentFixture<ExpenseDialogComponent>;
  const projects = [{ id: 8, role: 'Java lead' }] as ProjectDto[];
  const ticket: ExpenseReceipt = { id: 4, fileName: 'ticket.pdf', contentType: 'application/pdf', sizeBytes: 900 };

  function create(data: Partial<ExpenseDialogData> = {}): ExpenseDialogComponent {
    TestBed.resetTestingModule();
    close = jasmine.createSpy('close');
    expenses = jasmine.createSpyObj('ExpenseService', ['uploadReceipt', 'receiptContent', 'readReceipt']);
    // Without AI the receipt is not read.
    expenses.readReceipt.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    notifications = jasmine.createSpyObj('NotificationService', ['error']);
    // No mission's trip known unless a test gives one.
    commutes = jasmine.createSpyObj('CommuteService', ['getProjectCommute']);
    commutes.getProjectCommute.and.returnValue(of([]));
    reports = jasmine.createSpyObj('ActivityReportService', ['getReports']);
    reports.getReports.and.returnValue(of([]));
    TestBed.configureTestingModule({
      imports: [ExpenseDialogComponent, TranslateModule.forRoot()],
      providers: [provideRouter([]), { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: MAT_DIALOG_DATA, useValue: { projects, ...data } }, { provide: MatDialogRef, useValue: { close } },
        { provide: ExpenseService, useValue: expenses }, { provide: NotificationService, useValue: notifications },
        { provide: CommuteService, useValue: commutes }, { provide: ActivityReportService, useValue: reports }]
    });
    fixture = TestBed.createComponent(ExpenseDialogComponent);
    fixture.detectChanges();
    return fixture.componentInstance;
  }

  /** Picks a file as the receipt, as the file input does. */
  function pick(component: ExpenseDialogComponent, file?: File): void {
    component.pickReceipt({ target: { files: file ? [file] : [], value: 'C:\\fakepath\\x' } } as unknown as Event);
  }

  it('writes a new expense without a label, dated today by default', () => {
    const component = create();
    expect(component.form.value.spentOn).toBe(new Date().toLocaleDateString('sv'));
    expect(component.form.contains('label')).toBeFalse();
    component.save();
    expect(close).not.toHaveBeenCalled();
    component.form.patchValue({ spentOn: '2026-03-12', amount: 120, projectId: 8, notes: ' ' });
    component.save();
    // No category until one is picked among the groups.
    expect(close).not.toHaveBeenCalled();
    component.form.patchValue({ category: 'TRAVEL' });
    component.save();
    // Not without its receipt, which comes first.
    expect(close).not.toHaveBeenCalled();
    fixture.detectChanges();
    const element: HTMLElement = fixture.nativeElement;
    expect(element.querySelector('[data-expense-receipt-missing]')).not.toBeNull();
    expect(element.querySelector('form')?.firstElementChild?.hasAttribute('data-expense-receipt-field')).toBeTrue();
    expenses.uploadReceipt.and.returnValue(of(ticket));
    pick(component, new File(['%PDF'], 'ticket.pdf'));
    expect(component.form.dirty).toBeTrue();
    fixture.detectChanges();
    expect(element.querySelector('[data-expense-receipt-name]')?.textContent).toContain('ticket.pdf');
    expect(element.querySelector('[data-expense-receipt-missing]')).toBeNull();
    component.save();
    // The VAT follows from the normal rate.
    expect(close).toHaveBeenCalledWith({ spentOn: '2026-03-12', label: null, category: 'TRAVEL', amount: 120, vat: 20, vatRate: 20,
      projectId: 8, notes: null, receiptId: 4, rebillable: false, distanceKm: null });
  });

  const reading: ExpenseReceiptReading = { spentOn: '2026-11-03', amount: 84, vat: 7.64, vatRate: 10, merchant: 'SNCF Connect', category: 'TRAIN' };

  it('fills a new expense from its receipt as soon as it is added, to check before saving', () => {
    const component = create();
    expenses.uploadReceipt.and.returnValue(of(ticket));
    const read = new Subject<ExpenseReceiptReading>();
    expenses.readReceipt.and.returnValue(read);
    pick(component, new File(['%PDF'], 'ticket.pdf'));
    expect(expenses.readReceipt).toHaveBeenCalledWith(4);
    fixture.detectChanges();
    const element: HTMLElement = fixture.nativeElement;
    expect(element.querySelector('[data-expense-receipt-reading]')).not.toBeNull();
    read.next(reading);
    fixture.detectChanges();
    expect(component.isReading).toBeFalse();
    expect(element.querySelector('[data-expense-receipt-reading]')).toBeNull();
    expect(element.querySelector('[data-expense-receipt-read]')).not.toBeNull();
    expect(component.form.getRawValue()).toEqual(jasmine.objectContaining({ spentOn: '2026-11-03', category: 'TRAIN', amount: 84, vatRate: 10,
      vat: 7.64, notes: 'SNCF Connect' }));
    component.save();
    expect(close).toHaveBeenCalledWith(jasmine.objectContaining({ spentOn: '2026-11-03', category: 'TRAIN', amount: 84, vat: 7.64, vatRate: 10,
      notes: 'SNCF Connect', receiptId: 4 }));
  });

  it('keeps what was typed before the receipt was read, and takes the VAT read when it shows several rates', () => {
    const component = create();
    component.form.controls.spentOn.setValue('2026-11-04');
    component.form.controls.spentOn.markAsDirty();
    component.form.patchValue({ amount: 90, notes: 'Lyon' });
    expenses.uploadReceipt.and.returnValue(of(ticket));
    expenses.readReceipt.and.returnValue(of({ ...reading, vatRate: null, vat: 12.5, category: 'MEALS' }));
    pick(component, new File(['%PDF'], 'ticket.pdf'));
    expect(component.form.getRawValue()).toEqual(jasmine.objectContaining({ spentOn: '2026-11-04', category: 'MEALS', amount: 90, vatRate: 'other',
      vat: 12.5, notes: 'Lyon' }));
    expect(component.receiptRead).toBeTrue();

    // A rate picked stays; nothing read, nothing said.
    const other = create();
    other.form.controls.vatRate.setValue(20);
    other.form.controls.vatRate.markAsDirty();
    expenses.uploadReceipt.and.returnValue(of(ticket));
    expenses.readReceipt.and.returnValue(of({ ...reading, spentOn: null, amount: null, merchant: null, category: null }));
    pick(other, new File(['%PDF'], 'ticket.pdf'));
    expect(other.form.controls.vatRate.value).toBe(20);
    expect(other.receiptRead).toBeFalse();
  });

  it('types the expense as before when its receipt cannot be read, and reads not the receipt of an expense saved', () => {
    const component = create();
    expenses.uploadReceipt.and.returnValue(of(ticket));
    pick(component, new File(['%PDF'], 'ticket.pdf'));
    expect(expenses.readReceipt).toHaveBeenCalled();
    expect(component.isReading).toBeFalse();
    expect(component.receiptRead).toBeFalse();
    expect(component.form.controls.amount.value).toBeNull();

    create({ draft: { spentOn: '2026-02-01', label: null, category: 'TRAIN', amount: 84, vat: 7.64, vatRate: 10, projectId: null, notes: null,
      receiptId: null, rebillable: false } });
    expenses.uploadReceipt.and.returnValue(of(ticket));
    pick(fixture.componentInstance, new File(['%PDF'], 'ticket.pdf'));
    expect(expenses.readReceipt).not.toHaveBeenCalled();
  });

  it('rebills an expense to the client of its mission only', () => {
    const component = create();
    component.receipt = ticket;
    component.form.patchValue({ category: 'TRAIN', amount: 84 });
    fixture.detectChanges();
    const element: HTMLElement = fixture.nativeElement;
    expect(element.querySelector('[data-expense-rebillable]')).toBeNull();
    component.form.patchValue({ projectId: 8, rebillable: true });
    fixture.detectChanges();
    expect(element.querySelector('[data-expense-rebillable]')).not.toBeNull();
    component.save();
    expect(close).toHaveBeenCalledWith(jasmine.objectContaining({ projectId: 8, rebillable: true }));
    // Its mission taken off, it is not rebilled.
    component.form.patchValue({ projectId: null });
    component.save();
    expect(close).toHaveBeenCalledWith(jasmine.objectContaining({ projectId: null, rebillable: false }));
  });

  it('says why a file was not added as the receipt, and keeps the one before', () => {
    const component = create({ expense: { id: 4, spentOn: '2026-02-01', label: null, category: 'TRAIN', amount: 84, vat: 7.64, vatRate: 10,
      projectId: null, projectRole: null, notes: null, receipt: ticket, rebillable: false, invoiceId: null, distanceKm: null, vehicleHorsepower: null, vehicleElectric: false } });
    pick(component);
    expect(expenses.uploadReceipt).not.toHaveBeenCalled();
    expenses.uploadReceipt.and.returnValue(throwError(() => new HttpErrorResponse({ status: 400 })));
    pick(component, new File(['x'], 'notes.txt'));
    expect(component.receiptError).toBe('expenses.receiptRefused');
    expect(component.isUploading).toBeFalse();
    expenses.uploadReceipt.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    pick(component, new File(['%PDF'], 'one-more.pdf'));
    expect(component.receiptError).toBe('expenses.receiptTooMany');
    expect(component.receipt).toEqual(ticket);
    component.save();
    expect(close).toHaveBeenCalledWith(jasmine.objectContaining({ receiptId: 4 }));
  });

  /** A mileage allowance of the profile's 5 CV car, driven on a day of 2026. */
  function trip(id: number, spentOn: string, distanceKm: number, vehicleHorsepower = 5, vehicleElectric = false): Expense {
    return { id, spentOn, label: null, category: 'MILEAGE', amount: 0, vat: 0, vatRate: 0, projectId: null, projectRole: null, notes: null,
      receipt: null, rebillable: false, invoiceId: null, distanceKm, vehicleHorsepower, vehicleElectric };
  }

  it('writes a mileage allowance by its distance, without a receipt, priced from the scale after the year\'s distance before it', () => {
    const car = { horsepower: 5, electric: false };
    // 4,000 km driven before it this year with this car; the year's later trips, another car's and another year's count not.
    const component = create({ car, spentOn: '2026-03-12', yearExpenses: [trip(1, '2026-01-10', 4000), trip(2, '2026-06-01', 9000),
      trip(3, '2026-02-01', 1000, 4), trip(5, '2026-02-02', 1000, 5, true), trip(6, '2025-12-30', 3000)] });
    component.form.patchValue({ category: 'MILEAGE' });
    expect(component.needsReceipt).toBeFalse();
    expect(component.form.controls.amount.disabled).toBeTrue();
    fixture.detectChanges();
    const element: HTMLElement = fixture.nativeElement;
    expect(element.querySelector('.receipt-label')?.textContent).toContain('expenses.receiptOptional');
    expect(element.querySelector('[data-expense-amount]')).toBeNull();
    expect(element.querySelector('[data-expense-no-car]')).toBeNull();
    // Not without its distance.
    component.save();
    expect(close).not.toHaveBeenCalled();
    component.form.patchValue({ distanceKm: 2000 });
    fixture.detectChanges();
    // 6,000 km at d × 0.357 + 1,395 come to 3,537 €, the 4,000 before to 2,544 €.
    expect(component.mileageEstimate).toBe(993);
    expect((element.querySelector('[data-expense-mileage-amount]') as HTMLInputElement).value).toBe('993.00');
    expect(element.querySelector('[data-expense-mileage-car]')?.textContent).toContain('expenses.mileageScale');
    component.save();
    expect(close).toHaveBeenCalledWith(jasmine.objectContaining({ category: 'MILEAGE', amount: null, vat: null, vatRate: null, distanceKm: 2000,
      receiptId: null }));
  });

  it('counts an allowance\'s own day in the order written, without itself, and an electric car\'s 20 % more', () => {
    const own = trip(4, '2026-03-01', 400, 5, true);
    const component = create({ car: { horsepower: 5, electric: true }, expense: own, yearExpenses: [trip(3, '2026-03-01', 300, 5, true), own,
      trip(6, '2026-03-01', 200, 5, true)] });
    expect(component.form.value.distanceKm).toBe(400);
    // 700 km less 300 at 0.636 € a kilometre, 20 % more.
    expect(component.mileageEstimate).toBe(305.28);
    component.form.patchValue({ distanceKm: 0 });
    expect(component.mileageEstimate).toBeNull();
  });

  it('prices a motorcycle\'s or a moped\'s allowance from its own scale, past 3,000 km, apart from the car\'s', () => {
    const motorcycleTrip = { ...trip(1, '2026-01-10', 2000, 5), vehicleType: 'MOTORCYCLE' as const };
    const component = create({ car: { type: 'MOTORCYCLE', horsepower: 5, electric: false }, spentOn: '2026-03-12',
      yearExpenses: [motorcycleTrip, trip(2, '2026-01-11', 2000, 5)] });
    component.form.patchValue({ category: 'MILEAGE', distanceKm: 2000 });
    fixture.detectChanges();
    // 4,000 km at d × 0.082 + 1,158 come to 1,486 €, the motorcycle's 2,000 before to 936 €; the car's count not.
    expect(component.mileageEstimate).toBe(550);
    const element: HTMLElement = fixture.nativeElement;
    expect(element.querySelector('[data-expense-mileage-car]')?.textContent).toContain('expenses.mileageScale');
    expect(component.carLabel?.key).toBe('expenses.mileageMotorcycle');
    expect(component.carBand.replace(/\D/g, '')).toBe('3000');

    const moped = create({ car: { type: 'MOPED', horsepower: null, electric: false }, spentOn: '2026-03-12' });
    moped.form.patchValue({ category: 'MILEAGE', distanceKm: 1000 });
    expect(moped.mileageEstimate).toBe(315);
    expect(moped.carLabel?.key).toBe('profile.vehicleTypes.MOPED');
  });

  it('offers a mileage allowance its mission\'s round trip, and the month\'s days on site of its activity report', () => {
    const component = create({ car: { horsepower: 5, electric: false }, spentOn: '2026-11-12' });
    commutes.getProjectCommute.and.returnValue(of([
      { travelMode: 'TRANSIT', distanceInMeters: 30000 } as CommuteInfoDto,
      { travelMode: 'DRIVING', distanceInMeters: 22800, estimated: false } as CommuteInfoDto
    ]));
    reports.getReports.and.returnValue(of([{ year: 2026, month: 11, onsiteDays: 12 } as ActivityReport,
      { year: 2026, month: 10, onsiteDays: 9 } as ActivityReport]));
    // Not for another category.
    component.form.patchValue({ category: 'TRAIN', projectId: 8 });
    expect(commutes.getProjectCommute).not.toHaveBeenCalled();
    component.form.patchValue({ category: 'MILEAGE' });
    expect(commutes.getProjectCommute).toHaveBeenCalledOnceWith(8);
    fixture.detectChanges();
    const element: HTMLElement = fixture.nativeElement;
    // 22.8 km one way: 46 km there and back; 12 days on site in November, 552 km.
    expect(component.missionTrip?.roundTripKm).toBe(46);
    (element.querySelector('[data-expense-distance-month]') as HTMLButtonElement).click();
    expect(component.form.controls.distanceKm.value).toBe(552);
    (element.querySelector('[data-expense-distance-trip]') as HTMLButtonElement).click();
    expect(component.form.controls.distanceKm.value).toBe(46);
    // Another month counts its own days; a month without a report offers the round trip alone.
    component.form.patchValue({ spentOn: '2026-10-03' });
    expect(component.missionMonthDays).toBe(9);
    component.form.patchValue({ spentOn: '2026-09-03' });
    fixture.detectChanges();
    expect(element.querySelector('[data-expense-distance-month]')).toBeNull();
    expect(element.querySelector('[data-expense-distance-trip]')).not.toBeNull();
    // Read once per mission; none without a mission, or without a trip by car.
    component.form.patchValue({ notes: 'x' });
    expect(commutes.getProjectCommute).toHaveBeenCalledTimes(1);
    component.form.patchValue({ projectId: null });
    expect(component.missionTrip).toBeNull();
    commutes.getProjectCommute.and.returnValue(of([{ travelMode: 'DRIVING', unavailable: 'NO_HOME_ADDRESS' } as CommuteInfoDto]));
    component.form.patchValue({ projectId: 8 });
    expect(component.missionTrip).toBeNull();
  });

  it('asks for the car in the profile before a mileage allowance, and the amount again for another category', () => {
    const component = create();
    component.form.patchValue({ category: 'MILEAGE', distanceKm: 120 });
    fixture.detectChanges();
    const element: HTMLElement = fixture.nativeElement;
    expect(component.mileageEstimate).toBeNull();
    expect(element.querySelector('[data-expense-no-car]')?.textContent).toContain('expenses.mileageNoCar');
    expect(element.querySelector('[data-expense-no-car] a')?.getAttribute('href')).toBe('/profile?tab=preferences');
    component.save();
    expect(close).not.toHaveBeenCalled();
    // Another category asks for its amount, its distance no more.
    component.form.patchValue({ category: 'TRAIN', distanceKm: null });
    expect(component.form.controls.amount.enabled).toBeTrue();
    expect(component.form.controls.distanceKm.valid).toBeTrue();
  });

  it('shows the receipt added, or says it could not be read', () => {
    const component = create({ expense: { id: 4, spentOn: '2026-02-01', label: null, category: 'TRAIN', amount: 84, vat: 7.64, vatRate: 10,
      projectId: null, projectRole: null, notes: null, receipt: ticket, rebillable: false, invoiceId: null, distanceKm: null, vehicleHorsepower: null, vehicleElectric: false } });
    expenses.receiptContent.and.returnValue(throwError(() => new Error('down')));
    component.viewReceipt();
    expect(expenses.receiptContent).toHaveBeenCalledWith(4);
    expect(notifications.error).toHaveBeenCalledWith('expenses.receiptLoadError');

    const dialog = jasmine.createSpyObj<MatDialog>('MatDialog', ['open']);
    expenses.receiptContent.and.returnValue(of(new Blob(['png'], { type: 'image/png' })));
    showReceipt({ ...ticket, contentType: '' }, expenses, dialog, notifications);
    expect(dialog.open).toHaveBeenCalledWith(AttachmentPreviewDialogComponent, jasmine.objectContaining({
      data: jasmine.objectContaining({ fileName: 'ticket.pdf', contentType: 'image/png' }) }));
  });

  it('computes the VAT from the rate, the category suggesting it until one is picked', () => {
    const component = create();
    expect(component.form.value.vatRate).toBe(20);
    component.form.patchValue({ category: 'TRAIN', amount: 84 });
    expect(component.form.value.vatRate).toBe(10);
    expect(component.computedVat).toBe(7.64);
    expect(component.form.value.vat).toBe(7.64);
    component.form.patchValue({ category: 'BOOKS' });
    expect(component.form.value.vatRate).toBe(5.5);
    expect(component.computedVat).toBe(4.38);
    component.form.patchValue({ category: 'INSURANCE' });
    expect(component.computedVat).toBe(0);

    // Picked by hand, the rate stays whatever the category.
    component.form.controls.vatRate.setValue(2.1);
    component.form.controls.vatRate.markAsDirty();
    component.form.patchValue({ category: 'MEALS' });
    component.receipt = ticket;
    expect(component.form.value.vatRate).toBe(2.1);
    component.save();
    expect(close).toHaveBeenCalledWith(jasmine.objectContaining({ category: 'MEALS', amount: 84, vat: 1.73, vatRate: 2.1 }));
  });

  it('writes the rates as the language does', () => {
    const component = create();
    expect(component.rateLabel(5.5)).toBe('5,5 %');
    TestBed.inject(TranslateService).use('en');
    expect(component.rateLabel(5.5)).toBe('5.5%');
  });

  it('starts a new expense on the day it is given, in the month shown', () => {
    expect(create({ spentOn: '2026-03-01' }).form.value.spentOn).toBe('2026-03-01');
  });

  it('takes the VAT typed with several rates or another, never more than the amount it is part of', () => {
    const component = create();
    component.receipt = ticket;
    component.form.patchValue({ category: 'TELEWORK', amount: 100, vatRate: 'other' });
    // Typed, the VAT starts from the one computed last.
    expect(component.form.value.vat).toBe(16.67);
    component.form.patchValue({ vat: 150 });
    expect(component.vatTyped).toBeTrue();
    expect(component.computedVat).toBeNull();
    expect(component.vatTooHigh).toBeTrue();
    component.save();
    expect(close).not.toHaveBeenCalled();
    component.form.patchValue({ vat: 12.5 });
    component.save();
    expect(close).toHaveBeenCalledWith(jasmine.objectContaining({ vat: 12.5, vatRate: null, amount: 100 }));
    component.form.patchValue({ vat: null });
    component.save();
    expect(close).toHaveBeenCalledWith(jasmine.objectContaining({ vat: null, vatRate: null }));
  });

  it('changes an expense, keeping the label it was written with and its rate', () => {
    const expense: Expense = { id: 4, spentOn: '2026-02-01', label: 'Coworking', category: 'OFFICE', amount: 250, vat: 41.67, vatRate: 20,
      projectId: null, projectRole: null, notes: 'February', receipt: ticket,
      rebillable: false, invoiceId: null, distanceKm: null, vehicleHorsepower: null, vehicleElectric: false };
    const component = create({ expense });
    expect(component.form.value.vatRate).toBe(20);
    // Its category changed, the rate stays.
    component.form.patchValue({ category: 'BOOKS' });
    expect(component.form.value.vatRate).toBe(20);
    component.save();
    expect(close).toHaveBeenCalledWith(jasmine.objectContaining({ label: 'Coworking', category: 'BOOKS', notes: 'February', vat: 41.67,
      vatRate: 20, receiptId: 4 }));
  });

  it('finds the rate of an expense written before the rates, or keeps its VAT typed', () => {
    const older: Expense = { id: 5, spentOn: '2026-02-01', label: null, category: 'TRAIN', amount: 84, vat: 7.64, vatRate: null,
      projectId: null, projectRole: null, notes: null, receipt: null, rebillable: false, invoiceId: null, distanceKm: null, vehicleHorsepower: null, vehicleElectric: false };
    expect(create({ expense: older }).form.value.vatRate).toBe(10);
    TestBed.resetTestingModule();
    expect(create({ expense: { ...older, vat: 0 } }).form.value.vatRate).toBe(0);
    TestBed.resetTestingModule();
    const mixed = create({ expense: { ...older, category: 'CLIENT_MEALS', vat: 9 } });
    expect(mixed.form.value.vatRate).toBe('other');
    expect(mixed.form.value.vat).toBe(9);
  });

  it('opens again with what was written and not saved', () => {
    const draft: ExpenseDraft = { spentOn: '2026-03-04', label: 'Train Lyon', category: 'TRAVEL', amount: 84, vat: 7.64, vatRate: 10,
      projectId: null, notes: 'Client meeting', receiptId: 4, rebillable: false };
    // With the receipt it was written with, its name shown again.
    const component = create({ draft, receipt: ticket, expense: { ...draft, amount: 84, vat: 7.64, id: 2, projectRole: null, receipt: null,
      invoiceId: null, distanceKm: null, vehicleHorsepower: null, vehicleElectric: false } });
    expect(component.receipt).toEqual(ticket);
    component.save();
    expect(close).toHaveBeenCalledWith({ ...draft, distanceKm: null });
  });

  it('covers receipt AI prefill (vat fallback, merchant notes, driven short-circuit, error), viewReceipt null guard, and mileage save', () => {
    const component = create({ car: { horsepower: 6, electric: true } });
    // Upload receipt -> triggers readReceipt() with vat fallback (no vatRate), merchant notes, and spentOn
    expenses.uploadReceipt.and.returnValue(of(ticket));
    expenses.readReceipt.and.returnValue(of({
      spentOn: '2026-04-12', category: 'MEALS', amount: 42.5, vatRate: null, vat: 4.25, merchant: 'Bistro Paris'
    }));
    const input = document.createElement('input');
    input.type = 'file';
    const dt = new DataTransfer();
    dt.items.add(new File(['%PDF'], 'ticket.pdf', { type: 'application/pdf' }));
    input.files = dt.files;
    component.pickReceipt({ target: input } as unknown as Event);

    expect(component.receiptRead).toBeTrue();
    expect(component.form.value.spentOn).toBe('2026-04-12');
    expect(component.form.value.category).toBe('MEALS');
    expect(component.form.value.amount).toBe(42.5);
    expect(component.form.value.vatRate).toBe('other');
    expect(component.form.value.vat).toBe(4.25);
    expect(component.form.value.notes).toBe('Bistro Paris');

    // readReceipt error clears isReading cleanly
    expenses.readReceipt.and.returnValue(throwError(() => new Error('ai down')));
    component.pickReceipt({ target: input } as unknown as Event);
    expect(component.isReading).toBeFalse();

    // viewReceipt with no receipt is a no-op
    component.receipt = null;
    expenses.receiptContent.calls.reset();
    component.viewReceipt();
    expect(expenses.receiptContent).not.toHaveBeenCalled();

    // Mileage save rounds distanceKm, nulls amount/vat/vatRate, and marks rebillable only when projectId is set
    component.form.patchValue({ category: 'MILEAGE', distanceKm: 123.6, projectId: 8, rebillable: true });
    component.save();
    expect(close).toHaveBeenCalledWith(jasmine.objectContaining({
      category: 'MILEAGE', amount: null, vat: null, vatRate: null, distanceKm: 124, projectId: 8, rebillable: true
    }));
  });

  it('covers solo meal helpers, invalid missionMonth, WebP transcoding fallback, mileage prefill short-circuit, and trip errors', async () => {
    const component = create({ car: { horsepower: 5, electric: false } });
    // Solo meal getters
    component.form.patchValue({ category: 'MEALS', amount: 18 });
    expect(component.isSoloMeal).toBeTrue();
    expect(component.soloMealDeductible).toBeGreaterThan(0);

    // Invalid spentOn gives empty missionMonth; useDistance caps at MAX_DISTANCE_KM
    component.form.patchValue({ spentOn: 'not-a-date' });
    expect(component.missionMonth).toBe('');
    component.useDistance(999_999);
    expect(component.form.controls.distanceKm.value).toBe(component.maxDistance);

    // readMissionTrip catches commute/report errors cleanly
    commutes.getProjectCommute.and.returnValue(throwError(() => new Error('down')));
    reports.getReports.and.returnValue(throwError(() => new Error('down')));
    component.form.patchValue({ category: 'MILEAGE', projectId: 8 });
    expect(component.missionTrip).toBeNull();

    // Receipt prefill short-circuits when category is MILEAGE (driven === true)
    expenses.uploadReceipt.and.returnValue(of(ticket));
    expenses.readReceipt.and.returnValue(of({ spentOn: '2026-05-01', category: 'MILEAGE', amount: 99, vatRate: 20, vat: 16.5, merchant: 'Shell' }));
    pick(component, new File(['%PDF'], 'fuel.pdf', { type: 'application/pdf' }));
    expect(component.form.controls.notes.value).toBe('');

    const waitForUpload = async (): Promise<void> => {
      for (let i = 0; i < 100 && expenses.uploadReceipt.calls.count() === 0; i++) {
        await new Promise(resolve => setTimeout(resolve, 10));
      }
    };

    // WebP transcoding: falls back to original file when createImageBitmap rejects
    const webp = new File(['webp'], 'photo.webp', { type: 'image/webp' });
    const bitmapSpy = spyOn(globalThis, 'createImageBitmap').and.returnValue(Promise.reject(new Error('decode failed')));
    expenses.uploadReceipt.calls.reset();
    expenses.uploadReceipt.and.returnValue(of(ticket));
    pick(component, webp);
    await waitForUpload();
    expect(expenses.uploadReceipt).toHaveBeenCalledOnceWith(webp);

    // WebP transcoding: succeeds and converts to PNG when bitmap + canvas succeed
    const srcCanvas = document.createElement('canvas');
    srcCanvas.width = 2;
    srcCanvas.height = 2;
    const realBitmap = await (bitmapSpy.and.callThrough(), createImageBitmap(srcCanvas));
    bitmapSpy.and.returnValue(Promise.resolve(realBitmap));
    expenses.uploadReceipt.calls.reset();
    pick(component, webp);
    await waitForUpload();
    expect(expenses.uploadReceipt).toHaveBeenCalledTimes(1);
    const uploaded = expenses.uploadReceipt.calls.mostRecent().args[0];
    expect(uploaded.name).toBe('photo.png');
    expect(uploaded.type).toBe('image/png');

    // Concurrent upload guard and 409/500 upload errors
    component.isUploading = true;
    expenses.uploadReceipt.calls.reset();
    pick(component, new File(['%PDF'], 'second.pdf', { type: 'application/pdf' }));
    expect(expenses.uploadReceipt).not.toHaveBeenCalled();
    component.isUploading = false;

    expenses.uploadReceipt.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    pick(component, new File(['%PDF'], 'limit.pdf', { type: 'application/pdf' }));
    expect(component.receiptError).toBe('expenses.receiptTooMany');

    expenses.uploadReceipt.and.returnValue(throwError(() => new HttpErrorResponse({ status: 400 })));
    pick(component, new File(['%PDF'], 'bad.pdf', { type: 'application/pdf' }));
    expect(component.receiptError).toBe('expenses.receiptRefused');

    // carLabel for MOPED, MOTORCYCLE, and null
    TestBed.resetTestingModule();
    const moped = create({ car: { type: 'MOPED', horsepower: null, electric: false } });
    expect(moped.carLabel).toEqual({ key: 'profile.vehicleTypes.MOPED' });
    expect(moped.carBand).toBeTruthy();

    TestBed.resetTestingModule();
    const moto = create({ car: { type: 'MOTORCYCLE', horsepower: 4, electric: false } });
    expect(moto.carLabel?.key).toBe('expenses.mileageMotorcycle');

    TestBed.resetTestingModule();
    const noCar = create({ car: null });
    expect(noCar.carLabel).toBeNull();
    expect(noCar.carHorsepower).toBeNull();
  });

  it('covers askBeforeClosing, null spentOn/unknown category, WebP canvas fallback paths, and same-day mileage tie-breaking', async () => {
    const backdrop = new Subject<MouseEvent>();
    const keydown = new Subject<KeyboardEvent>();
    const afterClosed = new Subject<unknown>();
    const realClose = jasmine.createSpy('close');
    const dialogRef = Object.assign(Object.create(MatDialogRef.prototype), {
      close: realClose,
      backdropClick: () => backdrop.asObservable(),
      keydownEvents: () => keydown.asObservable(),
      afterClosed: () => afterClosed.asObservable(),
      disableClose: false
    });
    const prevSameDay: Expense = {
      id: 1, spentOn: '2026-03-10', label: null, category: 'MILEAGE', amount: 30, vat: 0, vatRate: null,
      projectId: null, projectRole: null, notes: null, receipt: null, rebillable: false, invoiceId: null,
      distanceKm: null, vehicleHorsepower: 5, vehicleElectric: false
    };
    const editing: Expense = {
      id: 2, spentOn: '2026-03-10', label: null, category: 'MILEAGE', amount: undefined as unknown as number, vat: null as unknown as number, vatRate: null,
      projectId: null, projectRole: null, notes: null, receipt: null, rebillable: false, invoiceId: null,
      distanceKm: 100, vehicleHorsepower: 5, vehicleElectric: false
    };
    expenses = jasmine.createSpyObj<ExpenseService>('ExpenseService', ['uploadReceipt', 'readReceipt', 'receiptContent']);
    expenses.readReceipt.and.returnValue(of(null as unknown as ExpenseReceiptReading));
    commutes = jasmine.createSpyObj<CommuteService>('CommuteService', ['getProjectCommute']);
    commutes.getProjectCommute.and.returnValue(of([] as CommuteInfoDto[]));
    reports = jasmine.createSpyObj<ActivityReportService>('ActivityReportService', ['getReports']);
    reports.getReports.and.returnValue(of([]));
    TestBed.configureTestingModule({
      imports: [ExpenseDialogComponent, TranslateModule.forRoot()],
      providers: [
        { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: MAT_DIALOG_DATA, useValue: { projects, expense: editing, yearExpenses: [prevSameDay, editing], car: { horsepower: 5, electric: false } } },
        { provide: MatDialogRef, useValue: dialogRef },
        { provide: ExpenseService, useValue: expenses },
        { provide: CommuteService, useValue: commutes },
        { provide: ActivityReportService, useValue: reports }
      ]
    });
    const fixture = TestBed.createComponent(ExpenseDialogComponent);
    fixture.detectChanges();
    const component = fixture.componentInstance;

    // Trigger askBeforeClosing while clean -> closes directly, then mark dirty
    keydown.next(new KeyboardEvent('keydown', { key: 'Escape' }));
    expect(realClose).toHaveBeenCalledTimes(1);
    component.form.markAsDirty();
    backdrop.next(new MouseEvent('click'));

    // Same-day mileage expense with vehicleType undefined exercises both ?? 'CAR' and tie-breaker
    expect(component.mileageEstimate).toBeGreaterThan(0);

    // Null spentOn exercises spentOn ?? '' across missionMonthDays, missionMonth, mileageEstimate
    component.form.controls.spentOn.setValue(null);
    expect(component.missionMonthDays).toBe(0);
    expect(component.missionMonth).toBe('');
    expect(component.mileageEstimate).toBeGreaterThan(0);

    // Unknown category exercises USUAL_VAT_RATES[category] ?? 20 on a fresh dialog
    TestBed.resetTestingModule();
    const fresh = create();
    fresh.form.controls.category.setValue('UNKNOWN_CAT' as unknown as ExpenseCategory);
    expect(fresh.form.controls.vatRate.value).toBe(20);

    // savedVat with undefined vat
    fresh.form.patchValue({ category: 'MEALS', amount: 50, vatRate: 'other' });
    fresh.form.controls.vat.setValue(undefined as unknown as number | null);
    fresh.receipt = ticket;
    fresh.save();
    expect(close).toHaveBeenCalledWith(jasmine.objectContaining({ vat: null }));

    // WebP transcoding: null canvas context, null toBlob result, and '.webp' filename fallback to 'receipt.png'
    const fakeBitmap = { width: 4, height: 4, close: jasmine.createSpy('close') } as unknown as ImageBitmap;
    spyOn(globalThis, 'createImageBitmap').and.returnValue(Promise.resolve(fakeBitmap));
    const origCreateElement = document.createElement.bind(document);
    let mode: 'nullCtx' | 'nullBlob' | 'ok' = 'nullCtx';
    spyOn(document, 'createElement').and.callFake(((tag: string) => {
      if (tag === 'canvas') {
        if (mode === 'nullCtx') {
          return { width: 0, height: 0, getContext: () => null } as unknown as HTMLCanvasElement;
        }
        if (mode === 'nullBlob') {
          return {
            width: 0, height: 0,
            getContext: () => ({ drawImage: () => undefined }),
            toBlob: (cb: (b: Blob | null) => void) => cb(null)
          } as unknown as HTMLCanvasElement;
        }
        return {
          width: 0, height: 0,
          getContext: () => ({ drawImage: () => undefined }),
          toBlob: (cb: (b: Blob | null) => void) => cb(new Blob(['png'], { type: 'image/png' }))
        } as unknown as HTMLCanvasElement;
      }
      return origCreateElement(tag);
    }) as typeof document.createElement);

    const waitUpload = async (): Promise<void> => {
      for (let i = 0; i < 100 && expenses.uploadReceipt.calls.count() === 0; i++) {
        await new Promise(resolve => setTimeout(resolve, 10));
      }
    };

    const dotWebp = new File(['webp'], '', { type: 'image/webp' });
    expenses.uploadReceipt.and.returnValue(of(ticket));

    mode = 'nullCtx';
    expenses.uploadReceipt.calls.reset();
    pick(fresh, dotWebp);
    await waitUpload();
    expect(expenses.uploadReceipt).toHaveBeenCalledOnceWith(dotWebp);

    mode = 'nullBlob';
    expenses.uploadReceipt.calls.reset();
    pick(fresh, dotWebp);
    await waitUpload();
    expect(expenses.uploadReceipt).toHaveBeenCalledOnceWith(dotWebp);

    mode = 'ok';
    expenses.uploadReceipt.calls.reset();
    pick(fresh, dotWebp);
    await waitUpload();
    expect(expenses.uploadReceipt.calls.mostRecent().args[0].name).toBe('receipt.png');

    afterClosed.next(undefined);
    afterClosed.complete();
  });
});
