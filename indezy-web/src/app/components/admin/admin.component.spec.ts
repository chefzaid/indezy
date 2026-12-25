import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';

import { AdminOverview, AiSpendSummary, HelpFeedbackTotals, OfferSiteHealth } from '../../models';
import { AdminService } from '../../services/admin/admin.service';
import { NotificationService } from '../../services/notification/notification.service';
import { AdminComponent } from './admin.component';
import en from '../../../assets/i18n/en.json';

describe('AdminComponent', () => {
  let admin: jasmine.SpyObj<AdminService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  const overview: AdminOverview = {
    accounts: 40, disabledAccounts: 2, signupsLast30Days: 5,
    featureWorkspaces: { seasons: 10, opportunities: 30, attachments: 10 }
  };

  function create(): ComponentFixture<AdminComponent> {
    TestBed.configureTestingModule({
      imports: [AdminComponent, TranslateModule.forRoot()],
      providers: [
        { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: AdminService, useValue: admin },
        { provide: NotificationService, useValue: notifications }
      ]
    });
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('en', en);
    translate.use('en');
    const fixture = TestBed.createComponent(AdminComponent);
    fixture.detectChanges();
    return fixture;
  }

  beforeEach(() => {
    admin = jasmine.createSpyObj('AdminService', ['overview', 'accounts', 'setDisabled', 'features', 'setFeature', 'helpFeedback', 'aiSpend', 'offerSites']);
    admin.helpFeedback.and.returnValue(of([]));
    admin.aiSpend.and.returnValue(of({ totalCostMicros: 0, totalCalls: 0, activeWorkspaces: 0, byFeature: [] } as unknown as AiSpendSummary));
    admin.offerSites.and.returnValue(of({ sites: [] } as unknown as OfferSiteHealth));
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error']);
  });

  it('shows the accounts and every feature by its use, most used first', () => {
    admin.overview.and.returnValue(of(overview));
    const fixture = create();
    const page: HTMLElement = fixture.nativeElement;

    expect(page.querySelector('[data-admin-figures]')?.textContent).toContain('40');
    const rows = Array.from(page.querySelectorAll('[data-admin-adoption] tbody tr')).map(row =>
      Array.from(row.querySelectorAll('td')).map(cell => cell.textContent?.trim()).join(' '));
    expect(rows).toEqual(['Opportunities 30 75 %', 'Attachments 10 25 %', 'Seasons 10 25 %']);
  });

  it('shows how each help article helped its readers', () => {
    admin.overview.and.returnValue(of(overview));
    admin.helpFeedback.and.returnValue(of([{ slug: 'offers', helpful: 3, unhelpful: 1 }]));
    const fixture = create();
    const row = (fixture.nativeElement as HTMLElement).querySelector('[data-admin-help-article="offers"]')!;
    expect(Array.from(row.querySelectorAll('td')).map(cell => cell.textContent?.trim()).slice(1)).toEqual(['3', '1', '75 %']);
    expect(fixture.componentInstance.helpfulShare({ slug: 'x', helpful: 0, unhelpful: 0 })).toBe(0);
  });

  it('counts no share without accounts', () => {
    admin.overview.and.returnValue(of({ ...overview, accounts: 0 }));
    expect(create().componentInstance.share(3)).toBe(0);
  });

  it('says when the console cannot be loaded', () => {
    admin.overview.and.returnValue(throwError(() => new Error('403')));
    const fixture = create();

    expect(notifications.error).toHaveBeenCalledWith('admin.loadError');
    expect(fixture.componentInstance.overview).toBeUndefined();
  });

  it('loads AI spend and offer site health, handles non-array/error secondary streams, and formats dollars', () => {
    admin.overview.and.returnValue(of(overview));
    admin.helpFeedback.and.returnValue(of(null as unknown as HelpFeedbackTotals[]));
    admin.aiSpend.and.returnValue(of({ totalCostMicros: 2_500_000, totalCalls: 12, activeWorkspaces: 3, byFeature: [] } as unknown as AiSpendSummary));
    admin.offerSites.and.returnValue(of({ sites: [{ site: 'freework', healthy: true }] } as unknown as OfferSiteHealth));
    const fixture = create();
    const component = fixture.componentInstance;

    expect(component.helpFeedback).toEqual([]);
    expect(component.aiSpend?.totalCostMicros).toBe(2_500_000);
    expect(component.offerSites).toBeDefined();
    expect(component.dollars(2_500_000)).toBe(2.5);

    admin.helpFeedback.and.returnValue(throwError(() => new Error('down')));
    admin.aiSpend.and.returnValue(throwError(() => new Error('down')));
    admin.offerSites.and.returnValue(throwError(() => new Error('down')));
    component.loadOverview();
    expect(component.helpFeedback).toEqual([]);
  });

  it('tolerates an AdminService without optional aiSpend or offerSites methods', () => {
    const minimal = jasmine.createSpyObj('AdminService', ['overview', 'accounts', 'setDisabled', 'features', 'setFeature', 'helpFeedback']);
    minimal.overview.and.returnValue(of(overview));
    minimal.helpFeedback.and.returnValue(of([]));
    admin = minimal;
    const fixture = create();
    expect(fixture.componentInstance.aiSpend).toBeUndefined();
    expect(fixture.componentInstance.offerSites).toBeUndefined();
  });
});
