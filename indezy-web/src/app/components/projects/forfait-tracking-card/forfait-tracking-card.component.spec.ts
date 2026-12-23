import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';
import { of } from 'rxjs';
import { ProjectMilestone } from '../../../models';
import { ForfaitTrackingService } from '../../../services/forfait-tracking/forfait-tracking.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ForfaitTrackingCardComponent } from './forfait-tracking-card.component';

describe('ForfaitTrackingCardComponent', () => {
  it('displays milestones, drafts an invoice, and logs private time for effective TJM', () => {
    const service = jasmine.createSpyObj<ForfaitTrackingService>('ForfaitTrackingService', [
      'listMilestones', 'listTimeEntries', 'draftInvoice', 'addTimeEntry'
    ]);
    service.listMilestones.and.returnValue(of({
      fixedBudget: 10000, totalAllocatedHt: 3000, totalAllocatedPct: 30, invoicedHt: 0, paidHt: 0, exceedsBudget: false,
      milestones: [{ id: 1, projectId: 5, title: 'Deposit', percentage: 30, amountHt: 3000, dueDate: null, status: 'READY', invoiceId: null, sortOrder: 0 }]
    }));
    service.listTimeEntries.and.returnValue(of({
      fixedBudget: 10000, totalLoggedDays: 10, effectiveDailyRate: 1000, targetDailyRate: 700, targetGapPct: 42.9, health: 'HEALTHY', entries: []
    }));
    service.draftInvoice.and.returnValue(of({ milestone: { id: 1 } as unknown as ProjectMilestone, invoice: { id: 99 } }));
    service.addTimeEntry.and.returnValue(of({ id: 2, projectId: 5, workedOn: '2026-12-23', days: 1, note: null }));

    const notifications = jasmine.createSpyObj<NotificationService>('NotificationService', ['success', 'error']);

    TestBed.configureTestingModule({
      imports: [ForfaitTrackingCardComponent, TranslateModule.forRoot()],
      providers: [
        provideRouter([]),
        { provide: ForfaitTrackingService, useValue: service },
        { provide: NotificationService, useValue: notifications }
      ]
    });

    const fixture = TestBed.createComponent(ForfaitTrackingCardComponent);
    const comp = fixture.componentInstance;
    comp.projectId = 5;
    comp.load();
    fixture.detectChanges();

    expect(comp.time()?.effectiveDailyRate).toBe(1000);
    comp.draftInvoice(comp.milestones()!.milestones[0]);
    expect(service.draftInvoice).toHaveBeenCalledWith(5, 1);

    comp.quickLog(1);
    expect(service.addTimeEntry).toHaveBeenCalled();
  });
});
