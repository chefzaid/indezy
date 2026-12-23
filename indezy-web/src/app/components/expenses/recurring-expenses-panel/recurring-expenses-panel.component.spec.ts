import { TestBed } from '@angular/core/testing';
import { TranslateModule } from '@ngx-translate/core';
import { of } from 'rxjs';
import { Expense, mealDeductible2026 } from '../../../models';
import { RecurringExpenseService } from '../../../services/expense/recurring-expense.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { CopyService } from '../../../shared/services/copy.service';
import { RecurringExpensesPanelComponent } from './recurring-expenses-panel.component';

describe('RecurringExpensesPanelComponent', () => {
  it('computes 2026 French solo meal deductible amounts accurately', () => {
    expect(mealDeductible2026(5.0)).toBe(0);
    expect(mealDeductible2026(18.0)).toBe(12.55);
    expect(mealDeductible2026(30.0)).toBe(15.65);
  });

  it('loads recurring and forwarded expenses and confirms them', () => {
    const service = jasmine.createSpyObj<RecurringExpenseService>('RecurringExpenseService', [
      'listRecurring', 'listForwarded', 'forwardingAddress', 'confirmRecurring', 'confirmForwarded'
    ]);
    service.listRecurring.and.returnValue(of([{
      id: 1, label: 'JetBrains', category: 'SOFTWARE', amountTtc: 29.88, vatRate: 20,
      frequency: 'MONTHLY', dayOfMonth: 1, projectId: null, rebillable: false, active: true,
      lastGeneratedMonth: null, dueThisMonth: true
    }]));
    service.listForwarded.and.returnValue(of([]));
    service.forwardingAddress.and.returnValue(of({ enabled: true, address: 'expenses+abc@replies.swirlit.dev' }));
    service.confirmRecurring.and.returnValue(of({} as unknown as Expense));

    const notifications = jasmine.createSpyObj<NotificationService>('NotificationService', ['success', 'error']);
    const copier = jasmine.createSpyObj<CopyService>('CopyService', ['copy']);

    TestBed.configureTestingModule({
      imports: [RecurringExpensesPanelComponent, TranslateModule.forRoot()],
      providers: [
        { provide: RecurringExpenseService, useValue: service },
        { provide: NotificationService, useValue: notifications },
        { provide: CopyService, useValue: copier }
      ]
    });

    const fixture = TestBed.createComponent(RecurringExpensesPanelComponent);
    const comp = fixture.componentInstance;
    fixture.detectChanges();
    expect(comp.recurring().length).toBe(1);

    comp.confirmRecurring(comp.recurring()[0]);
    expect(service.confirmRecurring).toHaveBeenCalledWith(1);
  });
});
