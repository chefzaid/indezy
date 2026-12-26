import { ComponentFixture, TestBed } from '@angular/core/testing';
import { ActivatedRoute, convertToParamMap } from '@angular/router';
import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';
import en from '../../../../assets/i18n/en.json';
import {
  ExternalBenchmarks,
  ExternalBenchmarksService
} from '../../../services/external-benchmarks/external-benchmarks.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { ExternalBenchmarksComponent } from './external-benchmarks.component';

describe('ExternalBenchmarksComponent', () => {
  let service: jasmine.SpyObj<ExternalBenchmarksService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  let confirm: jasmine.SpyObj<ConfirmDialogService>;

  const sample: ExternalBenchmarks = {
    clientId: 7,
    companyName: 'Capgemini',
    siren: '330703844',
    openData: {
      siren: '330703844',
      companyName: 'CAPGEMINI',
      headcountCode: '53',
      headcountLabel: '10 000+ salariés',
      creationDate: '1975-01-01',
      nafCode: '62.02A',
      legalForm: 'SA',
      idccCodes: ['1486'],
      conventionLabel: "Syntec (Bureaux d'études techniques)",
      ess: true,
      societeMission: true,
      egaproScore: 91,
      egaproYear: 2025
    },
    links: [
      { code: 'GLASSDOOR', label: 'Glassdoor', url: 'https://www.glassdoor.fr/Avis/company-reviews.htm?sc.keyword=Capgemini' },
      { code: 'PAPPERS', label: 'Pappers', url: 'https://www.pappers.fr/entreprise/330703844' }
    ],
    snapshot: {
      id: 1,
      source: 'GLASSDOOR',
      overallRating: 3.1,
      cultureRating: 3.2,
      workLifeRating: 3.4,
      managementRating: 2.9,
      compensationRating: 3.0,
      recommendPercent: 60,
      ceoApprovalPercent: 75,
      reviewCount: 1500,
      sourceUrl: 'https://www.glassdoor.fr/Avis/Capgemini',
      capturedAt: '2026-12-26T04:00:00',
      notes: 'Employee reviews'
    },
    realityGap: {
      direction: 'FREELANCE_HIGHER',
      externalRating: 3.1,
      indezyRating: 4.5,
      indezyReviewCount: 4,
      delta: 1.4
    }
  };

  function create(data = of(sample), query: Record<string, string> = {}): ComponentFixture<ExternalBenchmarksComponent> {
    service = jasmine.createSpyObj('ExternalBenchmarksService', ['get', 'saveSnapshot', 'deleteSnapshot']);
    service.get.and.returnValue(data);
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    confirm = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    TestBed.configureTestingModule({
      imports: [ExternalBenchmarksComponent, TranslateModule.forRoot()],
      providers: [
        { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: ExternalBenchmarksService, useValue: service },
        { provide: NotificationService, useValue: notifications },
        { provide: ConfirmDialogService, useValue: confirm },
        { provide: ActivatedRoute, useValue: { snapshot: { queryParamMap: convertToParamMap(query) } } }
      ]
    });
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('en', en);
    translate.use('en');
    const fixture = TestBed.createComponent(ExternalBenchmarksComponent);
    fixture.componentInstance.clientId = 7;
    fixture.componentInstance.ngOnChanges();
    fixture.detectChanges();
    return fixture;
  }

  it('renders open-data badges, deep links, reality gap, and saves/deletes private snapshots', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    const el: HTMLElement = fixture.nativeElement;

    expect(el.querySelector('[data-reality-gap]')).not.toBeNull();
    expect(el.querySelector('[data-egapro-score]')?.textContent).toContain('91');
    expect(el.querySelector('[data-ext-link="GLASSDOOR"]')).not.toBeNull();

    // Open editor, validate invalid guard, then save
    component.openEditor();
    component.form.controls.overallRating.setValue(null);
    component.save();
    expect(service.saveSnapshot).not.toHaveBeenCalled();

    component.form.patchValue({ overallRating: 4.1, reviewCount: 200, sourceUrl: ' https://glassdoor.fr/x ', notes: ' ok ' });
    service.saveSnapshot.and.returnValue(of(sample));
    component.save();
    expect(service.saveSnapshot).toHaveBeenCalledWith(7, jasmine.objectContaining({
      overallRating: 4.1,
      sourceUrl: 'https://glassdoor.fr/x',
      notes: 'ok'
    }));
    expect(notifications.success).toHaveBeenCalledWith('clients.externalBenchmarks.saved');

    service.saveSnapshot.and.returnValue(throwError(() => new Error('err')));
    component.editing = true;
    component.save();
    expect(notifications.error).toHaveBeenCalledWith('clients.externalBenchmarks.saveError');
    expect(component.saving).toBeFalse();

    // Delete cancel, success, and error
    confirm.confirm.and.returnValue(of(false));
    component.removeSnapshot();
    expect(service.deleteSnapshot).not.toHaveBeenCalled();

    confirm.confirm.and.returnValue(of(true));
    service.deleteSnapshot.and.returnValue(of(undefined));
    component.removeSnapshot();
    expect(notifications.success).toHaveBeenCalledWith('clients.externalBenchmarks.deleted');

    service.deleteSnapshot.and.returnValue(throwError(() => new Error('err')));
    component.removeSnapshot();
    expect(notifications.error).toHaveBeenCalledWith('common.deleteError');

    // Switching clientId closes editor
    component.editing = true;
    component.clientId = 8;
    component.ngOnChanges();
    expect(component.editing).toBeFalse();

    component.clientId = 0;
    component.ngOnChanges();
  });

  it('prefills editor from browser extension query params and handles load errors', () => {
    const fixture = create(of({ ...sample, snapshot: null }), {
      gdRating: '3.9',
      gdRecommend: '74',
      gdCeo: '81',
      gdCount: '500',
      gdUrl: 'https://www.glassdoor.fr/Avis/Acme'
    });
    const component = fixture.componentInstance;
    expect(component.editing).toBeTrue();
    expect(component.form.value.overallRating).toBe(3.9);
    expect(component.form.value.recommendPercent).toBe(74);

    // Invalid gdRating ignored + non-numeric optional query params + empty snapshot editor + empty save fields
    TestBed.resetTestingModule();
    const invalidRatingFixture = create(of({ ...sample, snapshot: null }), { gdRating: '99' });
    expect(invalidRatingFixture.componentInstance.editing).toBeFalse();
    invalidRatingFixture.componentInstance.openEditor();
    expect(invalidRatingFixture.componentInstance.form.value.overallRating).toBeNull();
    invalidRatingFixture.componentInstance.form.patchValue({ overallRating: 4.0, sourceUrl: '  ', notes: '' });
    service.saveSnapshot.and.returnValue(of(sample));
    invalidRatingFixture.componentInstance.save();
    expect(service.saveSnapshot).toHaveBeenCalledWith(7, jasmine.objectContaining({ sourceUrl: null, notes: null }));

    TestBed.resetTestingModule();
    const partialQueryFixture = create(of({ ...sample, snapshot: null }), { gdRating: '4.2', gdRecommend: 'abc' });
    expect(partialQueryFixture.componentInstance.form.value.recommendPercent).toBeNull();
    expect(partialQueryFixture.componentInstance.form.value.sourceUrl).toBe('');

    TestBed.resetTestingModule();
    const errFixture = create(throwError(() => new Error('offline')), { gdRating: '99' });
    expect(errFixture.componentInstance.benchmarks).toBeNull();
  });
});
