import { TestBed } from '@angular/core/testing';
import { TranslateModule } from '@ngx-translate/core';
import { of } from 'rxjs';
import { SubcontractingService } from '../../../services/subcontracting/subcontracting.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { SubcontractingCardComponent } from './subcontracting-card.component';

describe('SubcontractingCardComponent', () => {
  it('loads subcontractors, shows net margin, and logs monthly partner cost', () => {
    const service = jasmine.createSpyObj<SubcontractingService>('SubcontractingService', ['summary', 'create', 'addEntry']);
    service.summary.and.returnValue(of({
      grossRevenueHt: 20000, totalSubcontractedCostHt: 5000, netMarginHt: 15000, netMarginPct: 75,
      subcontractors: [{
        id: 1, projectId: 8, contactId: null, networkMemberId: null, partnerName: 'Marc SASU',
        dailyCostHt: 500, fixedCostHt: null, role: 'DevOps', notes: null, totalDays: 10, totalCostHt: 5000, entries: []
      }]
    }));
    service.addEntry.and.returnValue(of({
      id: 2, subcontractorId: 1, month: '2026-12', days: 5, costHt: 2500, supplierInvoiceRef: null, paidOn: null, expenseId: 40
    }));
    const notifications = jasmine.createSpyObj<NotificationService>('NotificationService', ['success', 'error']);

    TestBed.configureTestingModule({
      imports: [SubcontractingCardComponent, TranslateModule.forRoot()],
      providers: [
        { provide: SubcontractingService, useValue: service },
        { provide: NotificationService, useValue: notifications }
      ]
    });

    const fixture = TestBed.createComponent(SubcontractingCardComponent);
    const comp = fixture.componentInstance;
    comp.projectId = 8;
    comp.load();
    fixture.detectChanges();

    expect(comp.summary()?.netMarginPct).toBe(75);
    comp.addEntry(comp.summary()!.subcontractors[0]);
    expect(service.addEntry).toHaveBeenCalled();
  });
});
