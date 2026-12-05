import { HttpErrorResponse } from '@angular/common/http';
import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MAT_DIALOG_DATA, MatDialog, MatDialogRef } from '@angular/material/dialog';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';

import { Expense, ExpenseReceipt, ProjectDto, ExpenseDraft } from '../../../models';
import { ExpenseService } from '../../../services/expense/expense.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { AttachmentPreviewDialogComponent } from '../../projects/project-attachments/attachment-preview-dialog.component';
import { ExpenseDialogComponent, ExpenseDialogData, showReceipt } from './expense-dialog.component';

describe('ExpenseDialogComponent', () => {
  let close: jasmine.Spy;
  let expenses: jasmine.SpyObj<ExpenseService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  let fixture: ComponentFixture<ExpenseDialogComponent>;
  const projects = [{ id: 8, role: 'Java lead' }] as ProjectDto[];
  const ticket: ExpenseReceipt = { id: 4, fileName: 'ticket.pdf', contentType: 'application/pdf', sizeBytes: 900 };

  function create(data: Partial<ExpenseDialogData> = {}): ExpenseDialogComponent {
    close = jasmine.createSpy('close');
    expenses = jasmine.createSpyObj('ExpenseService', ['uploadReceipt', 'receiptContent']);
    notifications = jasmine.createSpyObj('NotificationService', ['error']);
    TestBed.configureTestingModule({
      imports: [ExpenseDialogComponent, TranslateModule.forRoot()],
      providers: [{ provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: MAT_DIALOG_DATA, useValue: { projects, ...data } }, { provide: MatDialogRef, useValue: { close } },
        { provide: ExpenseService, useValue: expenses }, { provide: NotificationService, useValue: notifications }]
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
      projectId: 8, notes: null, receiptId: 4, rebillable: false });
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
      projectId: null, projectRole: null, notes: null, receipt: ticket, rebillable: false, invoiceId: null } });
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

  it('saves a mileage allowance without a receipt', () => {
    const component = create();
    component.form.patchValue({ category: 'MILEAGE', amount: 30 });
    expect(component.needsReceipt).toBeFalse();
    fixture.detectChanges();
    expect((fixture.nativeElement as HTMLElement).querySelector('.receipt-label')?.textContent).toContain('expenses.receiptOptional');
    component.save();
    expect(close).toHaveBeenCalledWith(jasmine.objectContaining({ category: 'MILEAGE', vat: 0, vatRate: 0, receiptId: null }));
  });

  it('shows the receipt added, or says it could not be read', () => {
    const component = create({ expense: { id: 4, spentOn: '2026-02-01', label: null, category: 'TRAIN', amount: 84, vat: 7.64, vatRate: 10,
      projectId: null, projectRole: null, notes: null, receipt: ticket, rebillable: false, invoiceId: null } });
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
      rebillable: false, invoiceId: null };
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
      projectId: null, projectRole: null, notes: null, receipt: null, rebillable: false, invoiceId: null };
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
    const component = create({ draft, receipt: ticket, expense: { ...draft, vat: 7.64, id: 2, projectRole: null, receipt: null,
      invoiceId: null } });
    expect(component.receipt).toEqual(ticket);
    component.save();
    expect(close).toHaveBeenCalledWith(draft);
  });
});
