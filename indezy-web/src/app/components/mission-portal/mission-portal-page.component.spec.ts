import { ComponentFixture, TestBed } from '@angular/core/testing';
import { ActivatedRoute, convertToParamMap } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';
import { BehaviorSubject, of } from 'rxjs';
import { MissionPortalPageComponent } from './mission-portal-page.component';
import { MissionPortalService } from '../../services/mission-portal/mission-portal.service';
import { NotificationService } from '../../services/notification/notification.service';

describe('MissionPortalPageComponent', () => {
  let fixture: ComponentFixture<MissionPortalPageComponent>;
  let component: MissionPortalPageComponent;
  let api: jasmine.SpyObj<MissionPortalService>;

  beforeEach(async () => {
    const paramMap$ = new BehaviorSubject(convertToParamMap({ token: 'tok-123' }));
    api = jasmine.createSpyObj<MissionPortalService>('MissionPortalService', [
      'openPublic', 'downloadPublicCraPdf', 'decidePublicCra', 'downloadPublicInvoicePdf', 'downloadPublicComplianceDoc'
    ]);
    api.openPublic.and.returnValue(of({
      label: 'Client Portal',
      seller: { name: 'Swirl SASU', accentColor: '#4f46e5', siret: '12345678900012' },
      missionRole: 'Lead Architect',
      clientName: 'Big Bank',
      showCras: true,
      showInvoices: true,
      showCompliancePack: true,
      showPurchaseOrders: true,
      allowTestimonial: true,
      cras: [{ id: 1, year: 2026, month: 11, status: 'SUBMITTED', workedDays: 20 }],
      invoices: [{ id: 2, number: 'F2026-0001', status: 'ISSUED', totalTtc: 14400, currency: 'EUR' }],
      purchaseOrders: [{ id: 3, number: 'PO-1', dayCeiling: 60, workedDays: 20, consumedAmount: 14000, level: 'OK' }],
      complianceDocuments: [{ id: 4, type: 'URSSAF_VIGILANCE', label: 'URSSAF', fileName: 'urssaf.pdf', sizeBytes: 1200 }]
    }));
    api.decidePublicCra.and.returnValue(of({ id: 1, year: 2026, month: 11, status: 'VALIDATED', workedDays: 20, validatorName: 'Claire' }));

    await TestBed.configureTestingModule({
      imports: [MissionPortalPageComponent, TranslateModule.forRoot()],
      providers: [
        { provide: MissionPortalService, useValue: api },
        { provide: NotificationService, useValue: jasmine.createSpyObj<NotificationService>('NotificationService', ['success', 'error', 'info']) },
        { provide: ActivatedRoute, useValue: { paramMap: paramMap$.asObservable() } }
      ]
    }).compileComponents();

    fixture = TestBed.createComponent(MissionPortalPageComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  it('loads public portal sections and submits CRA approval', () => {
    expect(api.openPublic).toHaveBeenCalledWith('tok-123');
    expect(component.portal?.missionRole).toBe('Lead Architect');
    expect(component.poPercent(component.portal!.purchaseOrders[0])).toBeCloseTo(33.33, 1);

    component.validatorName = 'Claire';
    component.submitDecision(1, true);
    expect(api.decidePublicCra).toHaveBeenCalledWith('tok-123', 1, true, 'Claire', '');
  });
});
