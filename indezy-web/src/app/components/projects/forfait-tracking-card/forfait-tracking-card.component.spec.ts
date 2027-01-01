import { HttpErrorResponse } from '@angular/common/http';
import { SimpleChange } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';
import { MilestoneSummary, ProjectMilestone } from '../../../models';
import { ForfaitTrackingService } from '../../../services/forfait-tracking/forfait-tracking.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { ForfaitTrackingCardComponent } from './forfait-tracking-card.component';

describe('ForfaitTrackingCardComponent', () => {
  let service: jasmine.SpyObj<ForfaitTrackingService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  let confirm: jasmine.SpyObj<ConfirmDialogService>;

  const milestone: ProjectMilestone = {
    id: 1, projectId: 5, title: 'Deposit', percentage: 30, amountHt: 3000,
    dueDate: '2026-05-01', status: 'READY', invoiceId: null, sortOrder: 0
  };

  const summary: MilestoneSummary = {
    fixedBudget: 10000, totalAllocatedHt: 3000, totalAllocatedPct: 30,
    invoicedHt: 3000, paidHt: 0, exceedsBudget: false,
    milestones: [milestone]
  };

  function setup() {
    service = jasmine.createSpyObj<ForfaitTrackingService>('ForfaitTrackingService', [
      'listMilestones', 'listTimeEntries', 'createMilestone', 'deleteMilestone',
      'draftInvoice', 'addTimeEntry', 'deleteTimeEntry'
    ]);
    service.listMilestones.and.returnValue(of(summary));
    service.listTimeEntries.and.returnValue(of({
      fixedBudget: 10000, totalLoggedDays: 10, effectiveDailyRate: 1000, targetDailyRate: 700,
      targetGapPct: 42.9, health: 'HEALTHY',
      entries: [{ id: 2, projectId: 5, workedOn: '2026-12-23', days: 1, note: 'Kickoff' }]
    }));
    notifications = jasmine.createSpyObj<NotificationService>('NotificationService', ['success', 'error']);
    confirm = jasmine.createSpyObj<ConfirmDialogService>('ConfirmDialogService', ['confirm']);
    confirm.confirm.and.returnValue(of(true));

    TestBed.configureTestingModule({
      imports: [ForfaitTrackingCardComponent, TranslateModule.forRoot()],
      providers: [
        provideRouter([]),
        { provide: ForfaitTrackingService, useValue: service },
        { provide: NotificationService, useValue: notifications },
        { provide: ConfirmDialogService, useValue: confirm }
      ]
    });

    const fixture = TestBed.createComponent(ForfaitTrackingCardComponent);
    fixture.componentInstance.projectId = 5;
    fixture.componentInstance.ngOnChanges({ projectId: new SimpleChange(undefined, 5, true) });
    fixture.detectChanges();
    return fixture;
  }

  it('loads milestones on projectId change and computes invoiced percentages safely', () => {
    const fixture = setup();
    const comp = fixture.componentInstance;

    expect(comp.time()?.effectiveDailyRate).toBe(1000);
    expect(comp.invoicedPct(summary)).toBe(30);
    expect(comp.invoicedPct({ ...summary, fixedBudget: 0 })).toBe(0);
    expect(comp.invoicedPct({ ...summary, invoicedHt: 15000 })).toBe(100);
  });

  it('adds, deletes, and drafts invoices for milestones with error handling', () => {
    const fixture = setup();
    const comp = fixture.componentInstance;

    // Invalid milestone input ignored
    comp.msTitle.set('   ');
    comp.addMilestone();
    expect(service.createMilestone).not.toHaveBeenCalled();

    service.createMilestone.and.returnValue(of(milestone));
    comp.msTitle.set(' Delivery ');
    comp.msPct.set(50);
    comp.msDue.set('2026-06-01');
    comp.addMilestone();
    expect(service.createMilestone).toHaveBeenCalledWith(5, { title: 'Delivery', percentage: 50, dueDate: '2026-06-01' });
    expect(comp.msTitle()).toBe('');
    expect(notifications.success).toHaveBeenCalledWith('forfaitTracking.milestoneAdded');

    service.createMilestone.and.returnValue(throwError(() => new Error('fail')));
    comp.msTitle.set('Final');
    comp.msDue.set('');
    comp.addMilestone();
    expect(notifications.error).toHaveBeenCalledWith('forfaitTracking.milestoneError');

    service.deleteMilestone.and.returnValue(of(undefined));
    comp.deleteMilestone(milestone);
    expect(service.deleteMilestone).toHaveBeenCalledWith(5, 1);

    service.deleteMilestone.and.returnValue(throwError(() => new Error('fail')));
    comp.deleteMilestone(milestone);
    expect(notifications.error).toHaveBeenCalledWith('forfaitTracking.milestoneError');

    service.draftInvoice.and.returnValue(of({ milestone, invoice: { id: 99 } }));
    comp.draftInvoice(milestone);
    expect(service.draftInvoice).toHaveBeenCalledWith(5, 1);
    expect(notifications.success).toHaveBeenCalledWith('forfaitTracking.invoiceDrafted');

    service.draftInvoice.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    const listBefore = service.listMilestones.calls.count();
    comp.draftInvoice({ ...milestone, version: 3 });
    expect(service.draftInvoice).toHaveBeenCalledWith(5, 1, 3);
    expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile');
    expect(service.listMilestones.calls.count()).toBeGreaterThan(listBefore);

    service.draftInvoice.and.returnValue(throwError(() => new Error('fail')));
    comp.draftInvoice(milestone);
    expect(notifications.error).toHaveBeenCalledWith('forfaitTracking.invoiceError');
  });

  it('logs and deletes time entries and handles load/time errors', () => {
    const fixture = setup();
    const comp = fixture.componentInstance;

    service.addTimeEntry.and.returnValue(of({ id: 3, projectId: 5, workedOn: '2026-12-23', days: 1, note: null }));
    comp.quickLog(1);
    expect(notifications.success).toHaveBeenCalledWith('forfaitTracking.timeLogged');

    service.addTimeEntry.and.returnValue(throwError(() => new Error('fail')));
    comp.quickLog(0.5);
    expect(notifications.error).toHaveBeenCalledWith('forfaitTracking.timeError');

    service.deleteTimeEntry.and.returnValue(of(undefined));
    comp.deleteTime(2);
    expect(service.deleteTimeEntry).toHaveBeenCalledWith(5, 2);

    service.deleteTimeEntry.and.returnValue(throwError(() => new Error('fail')));
    expect(() => comp.deleteTime(2)).not.toThrow();

    service.listMilestones.and.returnValue(throwError(() => new Error('fail')));
    service.listTimeEntries.and.returnValue(throwError(() => new Error('fail')));
    expect(() => comp.load()).not.toThrow();
  });
});
