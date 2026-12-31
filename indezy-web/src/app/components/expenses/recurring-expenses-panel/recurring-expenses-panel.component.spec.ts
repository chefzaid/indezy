import { TestBed } from '@angular/core/testing';
import { TranslateModule } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';
import { Expense, ForwardedExpenseDraft, RecurringExpense, mealDeductible2026 } from '../../../models';
import { RecurringExpenseService } from '../../../services/expense/recurring-expense.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { CopyService } from '../../../shared/services/copy.service';
import { RecurringExpensesPanelComponent } from './recurring-expenses-panel.component';

describe('RecurringExpensesPanelComponent', () => {
  let service: jasmine.SpyObj<RecurringExpenseService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  let confirm: jasmine.SpyObj<ConfirmDialogService>;
  let copier: jasmine.SpyObj<CopyService>;

  const sampleRecurring: RecurringExpense = {
    id: 1, label: 'JetBrains', category: 'SOFTWARE', amountTtc: 29.88, vatRate: 20,
    frequency: 'MONTHLY', dayOfMonth: 1, projectId: null, rebillable: false, active: true,
    lastGeneratedMonth: null, dueThisMonth: true
  };

  const sampleDraft: ForwardedExpenseDraft = {
    id: 10,
    senderEmail: 'billing@sncf.fr',
    subject: 'Train ticket',
    label: 'TGV Paris-Lyon',
    category: 'TRAVEL',
    spentOn: '2026-04-02',
    amountTtc: 89.5,
    vatRate: 10,
    receiptId: null,
    status: 'PENDING_REVIEW'
  };

  function setup() {
    service = jasmine.createSpyObj<RecurringExpenseService>('RecurringExpenseService', [
      'listRecurring', 'listForwarded', 'forwardingAddress', 'createRecurring', 'updateRecurring',
      'confirmRecurring', 'deleteRecurring', 'confirmForwarded', 'dismissForwarded', 'rotateForwardingAddress'
    ]);
    service.listRecurring.and.returnValue(of([sampleRecurring]));
    service.listForwarded.and.returnValue(of([sampleDraft]));
    service.forwardingAddress.and.returnValue(of({ enabled: true, address: 'expenses+abc@replies.swirlit.dev' }));

    notifications = jasmine.createSpyObj<NotificationService>('NotificationService', ['success', 'error', 'errorWithAction']);
    notifications.errorWithAction.and.returnValue(of(undefined));
    confirm = jasmine.createSpyObj<ConfirmDialogService>('ConfirmDialogService', ['confirm']);
    confirm.confirm.and.returnValue(of(true));
    copier = jasmine.createSpyObj<CopyService>('CopyService', ['copy']);

    TestBed.configureTestingModule({
      imports: [RecurringExpensesPanelComponent, TranslateModule.forRoot()],
      providers: [
        { provide: RecurringExpenseService, useValue: service },
        { provide: NotificationService, useValue: notifications },
        { provide: ConfirmDialogService, useValue: confirm },
        { provide: CopyService, useValue: copier }
      ]
    });

    const fixture = TestBed.createComponent(RecurringExpensesPanelComponent);
    fixture.detectChanges();
    return fixture;
  }

  it('computes 2026 French solo meal deductible amounts accurately', () => {
    expect(mealDeductible2026(5.0)).toBe(0);
    expect(mealDeductible2026(18.0)).toBe(12.55);
    expect(mealDeductible2026(30.0)).toBe(15.65);
  });

  it('adds, confirms, and deletes recurring expenses with error handling', () => {
    const fixture = setup();
    const comp = fixture.componentInstance;
    const confirmedSpy = spyOn(comp.expenseConfirmed, 'emit');

    // Invalid inputs do not call API
    comp.label.set('   ');
    comp.amountTtc.set(0);
    comp.addRecurring();
    expect(service.createRecurring).not.toHaveBeenCalled();

    // Create success prepends item and resets form
    const created: RecurringExpense = { ...sampleRecurring, id: 2, label: 'Fiber', amountTtc: 45 };
    service.createRecurring.and.returnValue(of(created));
    comp.label.set(' Fiber ');
    comp.amountTtc.set(45);
    comp.category.set('PHONE_INTERNET');
    comp.frequency.set('MONTHLY');
    comp.addRecurring();
    expect(comp.recurring().map(r => r.id)).toEqual([2, 1]);
    expect(comp.label()).toBe('');
    expect(comp.amountTtc()).toBeNull();
    expect(notifications.success).toHaveBeenCalledWith('expenses.recurring.saved');

    // Create error notifies
    service.createRecurring.and.returnValue(throwError(() => new Error('fail')));
    comp.label.set('Broken');
    comp.amountTtc.set(10);
    comp.addRecurring();
    expect(notifications.error).toHaveBeenCalledWith('expenses.recurring.saveError');

    // Confirm success & error
    service.confirmRecurring.and.returnValue(of({} as unknown as Expense));
    comp.confirmRecurring(sampleRecurring);
    expect(service.confirmRecurring).toHaveBeenCalledWith(1);
    expect(confirmedSpy).toHaveBeenCalledTimes(1);

    service.confirmRecurring.and.returnValue(throwError(() => new Error('fail')));
    comp.confirmRecurring(sampleRecurring);
    expect(notifications.error).toHaveBeenCalledWith('expenses.recurring.confirmError');

    // Delete success & error
    service.deleteRecurring.and.returnValue(of(undefined));
    comp.deleteRecurring(sampleRecurring);
    expect(comp.recurring().some(r => r.id === 1)).toBeFalse();

    service.deleteRecurring.and.returnValue(throwError(() => new Error('fail')));
    comp.deleteRecurring(created);
    expect(notifications.error).toHaveBeenCalledWith('expenses.recurring.deleteError');
  });

  it('confirms/dismisses forwarded drafts, copies/rotates forwarding address, and tolerates load errors', () => {
    const fixture = setup();
    const comp = fixture.componentInstance;
    const confirmedSpy = spyOn(comp.expenseConfirmed, 'emit');

    // Confirm forwarded success & error
    service.confirmForwarded.and.returnValue(of({} as unknown as Expense));
    comp.confirmForwarded(sampleDraft);
    expect(service.confirmForwarded).toHaveBeenCalledWith(10, 89.5);
    expect(comp.forwarded().length).toBe(0);
    expect(confirmedSpy).toHaveBeenCalledTimes(1);
    expect(notifications.success).toHaveBeenCalledWith('expenses.forwarded.confirmed');

    comp.forwarded.set([{ ...sampleDraft, id: 11, amountTtc: null }]);
    service.confirmForwarded.and.returnValue(throwError(() => new Error('fail')));
    comp.confirmForwarded(comp.forwarded()[0]);
    expect(service.confirmForwarded).toHaveBeenCalledWith(11, undefined);
    expect(notifications.error).toHaveBeenCalledWith('expenses.forwarded.confirmError');

    // Dismiss forwarded success & error
    service.dismissForwarded.and.returnValue(of(undefined));
    comp.dismissForwarded(comp.forwarded()[0]);
    expect(comp.forwarded().length).toBe(0);

    service.dismissForwarded.and.returnValue(throwError(() => new Error('fail')));
    comp.dismissForwarded(sampleDraft);

    // Copy & rotate forwarding address
    comp.copyAddress('expenses+abc@replies.swirlit.dev');
    expect(copier.copy).toHaveBeenCalledWith(
      'expenses+abc@replies.swirlit.dev',
      'expenses.forwarded.copied',
      'expenses.forwarded.copyFailed'
    );

    service.rotateForwardingAddress.and.returnValue(of({ enabled: true, address: 'expenses+xyz@replies.swirlit.dev' }));
    comp.rotateAddress();
    expect(comp.forwarding()?.address).toBe('expenses+xyz@replies.swirlit.dev');
    expect(notifications.success).toHaveBeenCalledWith('expenses.forwarded.rotated');

    service.rotateForwardingAddress.and.returnValue(throwError(() => new Error('fail')));
    comp.rotateAddress();

    // Load errors are swallowed cleanly
    service.listRecurring.and.returnValue(throwError(() => new Error('err')));
    service.listForwarded.and.returnValue(throwError(() => new Error('err')));
    service.forwardingAddress.and.returnValue(throwError(() => new Error('err')));
    expect(() => comp.load()).not.toThrow();
  });

  it('edits recurring expenses with @Version, handles 409 conflict reload, clamps dayOfMonth, and tracks category VAT defaults', () => {
    const fixture = setup();
    const comp = fixture.componentInstance;

    // Category changes update default VAT only when not editing
    comp.onCategoryChange('INSURANCE');
    expect(comp.vatRate()).toBe(0);
    comp.onCategoryChange('PUBLIC_TRANSPORT');
    expect(comp.vatRate()).toBe(10);
    comp.onCategoryChange('SOFTWARE');
    expect(comp.vatRate()).toBe(20);

    // Start edit populates form and keeps VAT when changing category during edit
    const versioned: RecurringExpense = { ...sampleRecurring, version: 3 };
    comp.recurring.set([versioned]);
    comp.startEdit(versioned);
    expect(comp.editingId()).toBe(1);
    comp.onCategoryChange('INSURANCE');
    expect(comp.vatRate()).toBe(20);

    // Day-of-month clamping (>28 -> 28, NaN -> 1) and successful update
    comp.label.set('JetBrains All');
    comp.amountTtc.set(35);
    comp.dayOfMonth.set(31);
    const updated: RecurringExpense = { ...versioned, label: 'JetBrains All', amountTtc: 35, dayOfMonth: 28, version: 4 };
    service.updateRecurring.and.returnValue(of(updated));
    comp.saveEdit();
    expect(service.updateRecurring).toHaveBeenCalledWith(1, jasmine.objectContaining({ dayOfMonth: 28, version: 3 }));
    expect(comp.editingId()).toBeNull();
    expect(comp.recurring()[0].label).toBe('JetBrains All');

    // 409 Conflict shows reload action and reloads recurring list
    comp.startEdit(updated);
    comp.dayOfMonth.set(Number.NaN);
    service.listRecurring.calls.reset();
    service.updateRecurring.and.returnValue(throwError(() => ({ status: 409 })));
    comp.saveEdit();
    expect(service.updateRecurring).toHaveBeenCalledWith(1, jasmine.objectContaining({ dayOfMonth: 1, version: 4 }));
    expect(notifications.errorWithAction).toHaveBeenCalledWith('errors.recordChangedMeanwhile', 'common.reload', 8000);
    expect(service.listRecurring).toHaveBeenCalled();

    // Non-409 error shows saveError; cancelEdit resets form; delete while editing resets form
    service.updateRecurring.and.returnValue(throwError(() => ({ status: 500 })));
    comp.saveEdit();
    expect(notifications.error).toHaveBeenCalledWith('expenses.recurring.saveError');
    comp.cancelEdit();
    expect(comp.editingId()).toBeNull();

    comp.startEdit(updated);
    service.deleteRecurring.and.returnValue(of(undefined));
    comp.deleteRecurring(updated);
    expect(comp.editingId()).toBeNull();

    // Busy guards block concurrent mutations cleanly
    comp.busy.set(true);
    service.confirmRecurring.calls.reset();
    service.deleteRecurring.calls.reset();
    service.dismissForwarded.calls.reset();
    service.rotateForwardingAddress.calls.reset();
    comp.confirmRecurring(updated);
    comp.deleteRecurring(updated);
    comp.dismissForwarded(sampleDraft);
    comp.rotateAddress();
    expect(service.confirmRecurring).not.toHaveBeenCalled();
    expect(service.deleteRecurring).not.toHaveBeenCalled();
    expect(service.dismissForwarded).not.toHaveBeenCalled();
    expect(service.rotateForwardingAddress).not.toHaveBeenCalled();
    comp.busy.set(false);

    // 409 conflict on confirmRecurring, confirmForwarded & dismissForwarded reloads cleanly
    const versionedDraft = { ...sampleDraft, version: 6 };
    service.confirmRecurring.and.returnValue(throwError(() => ({ status: 409 })));
    comp.confirmRecurring(updated);
    expect(service.confirmRecurring).toHaveBeenCalledWith(1, undefined, 4);
    expect(notifications.errorWithAction).toHaveBeenCalledWith('errors.recordChangedMeanwhile', 'common.reload', 8000);

    service.confirmForwarded.and.returnValue(throwError(() => ({ status: 409 })));
    comp.confirmForwarded(versionedDraft);
    expect(service.confirmForwarded).toHaveBeenCalledWith(10, 89.5, 6);

    service.dismissForwarded.and.returnValue(throwError(() => ({ status: 409 })));
    comp.dismissForwarded(versionedDraft);
    expect(service.dismissForwarded).toHaveBeenCalledWith(10, 6);
  });
});
