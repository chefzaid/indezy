import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { TestBed } from '@angular/core/testing';
import { MAT_DIALOG_DATA, MatDialogRef } from '@angular/material/dialog';
import { TranslateModule, TranslateService } from '@ngx-translate/core';

import { Expense, ProjectDto, ExpenseDraft } from '../../../models';
import { ExpenseDialogComponent, ExpenseDialogData } from './expense-dialog.component';

describe('ExpenseDialogComponent', () => {
  let close: jasmine.Spy;
  const projects = [{ id: 8, role: 'Java lead' }] as ProjectDto[];

  function create(data: Partial<ExpenseDialogData> = {}): ExpenseDialogComponent {
    close = jasmine.createSpy('close');
    TestBed.configureTestingModule({
      imports: [ExpenseDialogComponent, TranslateModule.forRoot()],
      providers: [{ provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: MAT_DIALOG_DATA, useValue: { projects, ...data } }, { provide: MatDialogRef, useValue: { close } }]
    });
    const fixture = TestBed.createComponent(ExpenseDialogComponent);
    fixture.detectChanges();
    return fixture.componentInstance;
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
    // The VAT follows from the normal rate.
    expect(close).toHaveBeenCalledWith({ spentOn: '2026-03-12', label: null, category: 'TRAVEL', amount: 120, vat: 20, vatRate: 20,
      projectId: 8, notes: null });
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
      projectId: null, projectRole: null, notes: 'February' };
    const component = create({ expense });
    expect(component.form.value.vatRate).toBe(20);
    // Its category changed, the rate stays.
    component.form.patchValue({ category: 'BOOKS' });
    expect(component.form.value.vatRate).toBe(20);
    component.save();
    expect(close).toHaveBeenCalledWith(jasmine.objectContaining({ label: 'Coworking', category: 'BOOKS', notes: 'February', vat: 41.67,
      vatRate: 20 }));
  });

  it('finds the rate of an expense written before the rates, or keeps its VAT typed', () => {
    const older: Expense = { id: 5, spentOn: '2026-02-01', label: null, category: 'TRAIN', amount: 84, vat: 7.64, vatRate: null,
      projectId: null, projectRole: null, notes: null };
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
      projectId: null, notes: 'Client meeting' };
    const component = create({ draft });
    component.save();
    expect(close).toHaveBeenCalledWith(draft);
  });
});
