import { ComponentFixture, TestBed } from '@angular/core/testing';
import { ActivatedRoute, convertToParamMap } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';
import { BehaviorSubject, of, throwError } from 'rxjs';
import { MissionPortalPageComponent } from './mission-portal-page.component';
import { MissionPortalService } from '../../services/mission-portal/mission-portal.service';
import { NotificationService } from '../../services/notification/notification.service';

describe('MissionPortalPageComponent', () => {
  let fixture: ComponentFixture<MissionPortalPageComponent>;
  let component: MissionPortalPageComponent;
  let api: jasmine.SpyObj<MissionPortalService>;
  let paramMap$: BehaviorSubject<ReturnType<typeof convertToParamMap>>;

  beforeEach(async () => {
    paramMap$ = new BehaviorSubject(convertToParamMap({ token: 'tok-123' }));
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

  it('handles language switch, print, downloads, errors, PO percentage variants, and missing/failed tokens', () => {
    const notifications = TestBed.inject(NotificationService) as jasmine.SpyObj<NotificationService>;
    const printSpy = spyOn(globalThis, 'print');
    component.printPage();
    expect(printSpy).toHaveBeenCalled();

    expect(component.currentLang).toBe('fr');
    component.switchLang();
    expect(component.currentLang).toBe('en');
    component.switchLang();
    expect(component.currentLang).toBe('fr');

    // Downloads success and error paths
    const link = document.createElement('a');
    spyOn(document, 'createElement').and.returnValue(link);
    spyOn(link, 'click');
    api.downloadPublicCraPdf.and.returnValues(of(new Blob(['%PDF'])), throwError(() => new Error('down')));
    component.downloadCra(1);
    expect(link.download).toBe('cra-1.pdf');
    component.downloadCra(1);
    expect(notifications.error).toHaveBeenCalledWith('common.downloadError');

    api.downloadPublicInvoicePdf.and.returnValues(of(new Blob(['%PDF'])), throwError(() => new Error('down')));
    component.downloadInvoice(2, 'F2026-0001');
    expect(link.download).toBe('invoice-F2026-0001.pdf');
    component.downloadInvoice(2, 'F2026-0001');

    api.downloadPublicComplianceDoc.and.returnValues(of(new Blob(['%PDF'])), throwError(() => new Error('down')));
    component.downloadCompliance(4, 'urssaf.pdf');
    expect(link.download).toBe('urssaf.pdf');
    component.downloadCompliance(4, 'urssaf.pdf');
    expect(notifications.error).toHaveBeenCalledTimes(3);

    // Decision empty validator guard, blank rejection comment guard & error
    api.decidePublicCra.calls.reset();
    component.validatorName = '   ';
    component.submitDecision(1, true);
    expect(api.decidePublicCra).not.toHaveBeenCalled();

    component.validatorName = 'Claire';
    component.decisionComment = '   ';
    component.submitDecision(1, false);
    expect(api.decidePublicCra).not.toHaveBeenCalled();

    component.decisionComment = 'Day 12 was off';
    api.decidePublicCra.and.returnValue(throwError(() => new Error('down')));
    component.submitDecision(1, false);
    expect(notifications.error).toHaveBeenCalledWith('missionPortal.public.decisionError');
    expect(component.deciding).toBeFalse();

    // poPercent variants: amountCeiling and neither
    expect(component.poPercent({ id: 9, number: 'PO-2', amountCeiling: 10000, workedDays: 0, consumedAmount: 2500, level: 'OK' })).toBe(25);
    expect(component.poPercent({ id: 10, number: 'PO-3', workedDays: 0, consumedAmount: 0, level: 'OK' })).toBe(0);

    // Load error & empty token
    api.openPublic.and.returnValue(throwError(() => new Error('404')));
    component.load();
    expect(component.notFound).toBeTrue();

    component.token = '';
    component.load();
    expect(component.notFound).toBeTrue();
    expect(component.loading).toBeFalse();

    // Missing token route param defaults token to ''
    paramMap$.next(convertToParamMap({}));
    expect(component.token).toBe('');
    expect(component.notFound).toBeTrue();
  });
});
