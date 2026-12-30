import { SimpleChange } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { TranslateModule } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';
import { SubcontractingSummary } from '../../../models';
import { SubcontractingService } from '../../../services/subcontracting/subcontracting.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { SubcontractingCardComponent } from './subcontracting-card.component';

describe('SubcontractingCardComponent', () => {
  it('loads subcontractors, manages partners and entries, and handles guards and errors', () => {
    const partner = {
      id: 1, projectId: 8, contactId: null, networkMemberId: null, partnerName: 'Marc SASU',
      dailyCostHt: 500, fixedCostHt: null, role: 'DevOps', notes: null, totalDays: 10, totalCostHt: 5000, entries: []
    };
    const summary: SubcontractingSummary = {
      grossRevenueHt: 20000, totalSubcontractedCostHt: 5000, netMarginHt: 15000, netMarginPct: 75,
      subcontractors: [partner]
    };
    const service = jasmine.createSpyObj<SubcontractingService>('SubcontractingService', ['summary', 'create', 'delete', 'addEntry', 'deleteEntry']);
    service.summary.and.returnValue(of(summary));
    service.create.and.returnValue(of(partner));
    service.delete.and.returnValue(of(undefined));
    service.addEntry.and.returnValue(of({
      id: 2, subcontractorId: 1, month: '2026-12', days: 5, costHt: 2500, supplierInvoiceRef: null, paidOn: null, expenseId: 40
    }));
    service.deleteEntry.and.returnValue(of(undefined));
    const notifications = jasmine.createSpyObj<NotificationService>('NotificationService', ['success', 'error']);
    const confirm = jasmine.createSpyObj<ConfirmDialogService>('ConfirmDialogService', ['confirm']);
    confirm.confirm.and.returnValue(of(true));

    TestBed.configureTestingModule({
      imports: [SubcontractingCardComponent, TranslateModule.forRoot()],
      providers: [
        { provide: SubcontractingService, useValue: service },
        { provide: NotificationService, useValue: notifications },
        { provide: ConfirmDialogService, useValue: confirm }
      ]
    });

    const fixture = TestBed.createComponent(SubcontractingCardComponent);
    const comp = fixture.componentInstance;
    comp.ngOnChanges({ projectId: new SimpleChange(undefined, 0, true) });
    expect(service.summary).not.toHaveBeenCalled();

    comp.projectId = 8;
    comp.ngOnChanges({ projectId: new SimpleChange(0, 8, false) });
    fixture.detectChanges();
    expect(comp.summary()?.netMarginPct).toBe(75);

    // addPartner blank guard, success with role, success without role, and error
    comp.partnerName.set('   ');
    comp.addPartner();
    expect(service.create).not.toHaveBeenCalled();

    comp.partnerName.set('Nova SASU');
    comp.partnerRole.set('SRE');
    comp.dailyCost.set(600);
    comp.addPartner();
    expect(service.create).toHaveBeenCalledWith(8, { partnerName: 'Nova SASU', role: 'SRE', dailyCostHt: 600 });
    expect(notifications.success).toHaveBeenCalledWith('subcontracting.partnerAdded');

    comp.partnerName.set('Beta');
    comp.partnerRole.set('  ');
    service.create.and.returnValue(throwError(() => new Error('500')));
    comp.addPartner();
    expect(service.create).toHaveBeenCalledWith(8, { partnerName: 'Beta', role: null, dailyCostHt: null });
    expect(notifications.error).toHaveBeenCalledWith('subcontracting.saveError');

    // removePartner & removeEntry (success & error)
    comp.removePartner(partner);
    expect(service.delete).toHaveBeenCalledWith(8, 1);
    comp.removeEntry(partner, 2);
    expect(service.deleteEntry).toHaveBeenCalledWith(8, 1, 2);
    service.delete.and.returnValue(throwError(() => new Error('500')));
    service.deleteEntry.and.returnValue(throwError(() => new Error('500')));
    comp.removePartner(partner);
    comp.removeEntry(partner, 2);

    // addEntry guard (missing days), success, and error
    comp.entryDays.set(null);
    comp.addEntry(partner);
    expect(service.addEntry).not.toHaveBeenCalled();

    comp.entryDays.set(5);
    comp.addEntry(partner);
    expect(notifications.success).toHaveBeenCalledWith('subcontracting.entryAdded');
    service.addEntry.and.returnValue(throwError(() => new Error('500')));
    comp.addEntry(partner);
    expect(notifications.error).toHaveBeenCalledWith('subcontracting.saveError');

    // load handles malformed response & error cleanly
    service.summary.and.returnValue(of(null as unknown as SubcontractingSummary));
    comp.load();
    expect(comp.summary()).toBeNull();
    service.summary.and.returnValue(throwError(() => new Error('down')));
    comp.load();
  });
});
