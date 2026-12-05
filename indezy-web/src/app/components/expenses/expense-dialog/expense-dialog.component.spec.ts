import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { TestBed } from '@angular/core/testing';
import { MAT_DIALOG_DATA, MatDialogRef } from '@angular/material/dialog';
import { TranslateModule } from '@ngx-translate/core';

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
    component.form.patchValue({ spentOn: '2026-03-12', amount: 120, vat: 20, projectId: 8, notes: ' ' });
    component.save();
    // No category until one is picked among the groups.
    expect(close).not.toHaveBeenCalled();
    component.form.patchValue({ category: 'TRAVEL' });
    component.save();
    expect(close).toHaveBeenCalledWith({ spentOn: '2026-03-12', label: null, category: 'TRAVEL', amount: 120, vat: 20,
      projectId: 8, notes: null });
  });

  it('starts a new expense on the day it is given, in the month shown', () => {
    expect(create({ spentOn: '2026-03-01' }).form.value.spentOn).toBe('2026-03-01');
  });

  it('refuses more VAT than the amount it is part of', () => {
    const component = create();
    component.form.patchValue({ category: 'TELEWORK', amount: 100, vat: 150 });
    expect(component.vatTooHigh).toBeTrue();
    component.save();
    expect(close).not.toHaveBeenCalled();
    component.form.patchValue({ vat: null });
    component.save();
    expect(close).toHaveBeenCalledWith(jasmine.objectContaining({ vat: null, amount: 100 }));
  });

  it('changes an expense, keeping the label it was written with', () => {
    const expense: Expense = { id: 4, spentOn: '2026-02-01', label: 'Coworking', category: 'OFFICE', amount: 250, vat: 0, projectId: null,
      projectRole: null, notes: 'February' };
    const component = create({ expense });
    expect(component.form.value.vat).toBeNull();
    component.save();
    expect(close).toHaveBeenCalledWith(jasmine.objectContaining({ label: 'Coworking', category: 'OFFICE', notes: 'February' }));
  });

  it('opens again with what was written and not saved', () => {
    const draft: ExpenseDraft = { spentOn: '2026-03-04', label: 'Train Lyon', category: 'TRAVEL', amount: 84, vat: 7.64, projectId: null,
      notes: 'Client meeting' };
    const component = create({ draft });
    component.save();
    expect(close).toHaveBeenCalledWith(draft);
  });
});
