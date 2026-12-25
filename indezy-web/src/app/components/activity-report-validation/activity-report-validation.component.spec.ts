import { LOCALE_ID } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { registerLocaleData } from '@angular/common';
import localeFr from '@angular/common/locales/fr';
import { ActivatedRoute, convertToParamMap } from '@angular/router';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { BehaviorSubject, Subject, of, throwError } from 'rxjs';
import fr from '../../../assets/i18n/fr.json';
import { ActivityReport, PublicActivityReport } from '../../models';
import { ActivityReportService } from '../../services/activity-report/activity-report.service';
import { NotificationService } from '../../services/notification/notification.service';
import { ActivityReportValidationComponent } from './activity-report-validation.component';

describe('ActivityReportValidationComponent', () => {
  let service: jasmine.SpyObj<ActivityReportService>;
  let notifications: jasmine.SpyObj<NotificationService>;

  function view(overrides: Partial<ActivityReport> = {}, showsLocation = true): PublicActivityReport {
    return {
      consultantName: 'Zoé Martin', clientName: 'Société Générale', middlemanName: 'Capgemini',
      missionRole: 'Développeur Java', showsLocation,
      report: {
        year: 2026, month: 11, status: 'SUBMITTED', comment: 'Pont du 10 posé',
        days: [{ date: '2026-11-02', type: 'ONSITE', halfDay: false }, { date: '2026-11-03', type: 'REMOTE', halfDay: true }],
        publicHolidays: [{ date: '2026-11-11', holiday: 'ARMISTICE' }], businessDays: 20,
        workedDays: 1.5, onsiteDays: 1, remoteDays: 0.5, absenceDays: 0, ...overrides
      }
    };
  }

  function create(fragment: string | null, loaded?: PublicActivityReport | HttpErrorResponse,
                  decision?: string): ComponentFixture<ActivityReportValidationComponent> {
    registerLocaleData(localeFr);
    service = jasmine.createSpyObj('ActivityReportService', ['getPublicReport', 'downloadPublicPdf', 'decide']);
    notifications = jasmine.createSpyObj('NotificationService', ['error']);
    service.getPublicReport.and.returnValue(loaded instanceof HttpErrorResponse ? throwError(() => loaded) : of(loaded ?? view()));
    TestBed.configureTestingModule({
      imports: [ActivityReportValidationComponent, TranslateModule.forRoot()],
      providers: [
        { provide: LOCALE_ID, useValue: 'fr-FR' },
        { provide: ActivatedRoute, useValue: { snapshot: { fragment, queryParamMap: convertToParamMap(decision ? { decision } : {}) } } },
        { provide: ActivityReportService, useValue: service },
        { provide: NotificationService, useValue: notifications }
      ]
    });
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('fr', fr);
    translate.use('fr');
    const fixture = TestBed.createComponent(ActivityReportValidationComponent);
    fixture.detectChanges();
    return fixture;
  }

  function text(fixture: ComponentFixture<ActivityReportValidationComponent>): string {
    fixture.detectChanges();
    return (fixture.nativeElement as HTMLElement).innerText.replace(/\s+/g, ' ');
  }

  function fillName(fixture: ComponentFixture<ActivityReportValidationComponent>, name: string, comment = ''): void {
    fixture.componentInstance.form.setValue({ validatorName: name, comment });
  }

  it('reads the token after the # and shows the month to validate', () => {
    const fixture = create('link-token');

    expect(service.getPublicReport).toHaveBeenCalledWith('link-token');
    expect(text(fixture)).toContain('Validation du compte rendu d\'activité');
    expect(text(fixture)).toContain('Zoé Martin vous demande de valider son compte rendu d\'activité de Novembre 2026, ou de demander des corrections.');
    expect(text(fixture)).toContain('ESN / intermédiaire Capgemini');
    expect(text(fixture)).toContain('Jours travaillés 1,5');
    expect(text(fixture)).toContain('Télétravail 0,5');
    expect(text(fixture)).toContain('Pont du 10 posé');
    expect(fixture.nativeElement.querySelectorAll('app-activity-calendar .day[data-date]').length).toBe(30);
    expect(fixture.nativeElement.querySelector('app-activity-calendar button')).toBeNull();
  });

  it('leaves out the on-site and remote split when the template hides it', () => {
    const fixture = create('link-token', view({}, false));

    expect(text(fixture)).not.toContain('Télétravail 0,5');
  });

  it('explains an invalid link without a token or when the server refuses it', () => {
    expect(text(create(null))).toContain('Lien invalide ou expiré');
    expect(service.getPublicReport).not.toHaveBeenCalled();

    TestBed.resetTestingModule();
    expect(text(create('expired', new HttpErrorResponse({ status: 404 })))).toContain('Ce lien de validation n\'est plus valable.');
  });

  it('says a report that could not be read failed, not that the link no longer works, and reads it again on Retry', () => {
    const fixture = create('link-token', new HttpErrorResponse({ status: 503 }));
    expect(text(fixture)).toContain("Cette page n'a pas pu être chargée");
    expect(text(fixture)).not.toContain('Ce lien de validation n\'est plus valable.');

    service.getPublicReport.and.returnValue(of(view()));
    (fixture.nativeElement as HTMLElement).querySelector<HTMLButtonElement>('[data-report-failed] button')?.click();
    expect(text(fixture)).not.toContain("Cette page n'a pas pu être chargée");
    expect(service.getPublicReport).toHaveBeenCalledTimes(2);
  });

  it('asks for the validator name before approving, then shows the approval', () => {
    const fixture = create('link-token');
    service.decide.and.returnValue(of(view({ status: 'VALIDATED', validatorName: 'Jean Dupont', decidedAt: '2026-12-01T09:42:00Z' })));

    fillName(fixture, '   ');
    fixture.componentInstance.approve();
    expect(service.decide).not.toHaveBeenCalled();
    expect(text(fixture)).toContain('Votre nom est requis pour signer');

    fillName(fixture, ' Jean Dupont ', ' Conforme ');
    fixture.componentInstance.approve();

    expect(service.decide).toHaveBeenCalledWith('link-token', { approved: true, validatorName: 'Jean Dupont', comment: 'Conforme' });
    expect(fixture.componentInstance.answered).toBeTrue();
    expect(text(fixture)).toContain('Compte rendu validé');
    expect(text(fixture)).toContain('Validé par Jean Dupont le 1 déc. 2026');
    expect(fixture.nativeElement.querySelector('form')).toBeNull();
  });

  it('needs the corrections to make to request them', () => {
    const fixture = create('link-token');
    service.decide.and.returnValue(of(view({
      status: 'REJECTED', validatorName: 'Jean Dupont', decidedAt: '2026-12-01T09:42:00Z', decisionComment: 'Le 11 est férié'
    })));

    fillName(fixture, 'Jean Dupont');
    fixture.componentInstance.reject();
    expect(service.decide).not.toHaveBeenCalled();
    expect(text(fixture)).toContain('Indiquez les corrections à apporter');

    fillName(fixture, 'Jean Dupont', 'Le 11 est férié');
    fixture.componentInstance.reject();

    expect(service.decide).toHaveBeenCalledWith('link-token', { approved: false, validatorName: 'Jean Dupont', comment: 'Le 11 est férié' });
    expect(text(fixture)).toContain('Corrections demandées');
    expect(text(fixture)).toContain('Corrections à apporter : Le 11 est férié');
  });

  it('starts at the corrections to describe, or at the name, as chosen in the email', async () => {
    const corrections = create('link-token', undefined, 'corrections');
    await corrections.whenStable();
    expect(text(corrections)).toContain('Indiquez les corrections à apporter, puis signez de votre nom.');
    expect(document.activeElement).toBe(corrections.nativeElement.querySelector('textarea'));
    corrections.destroy();
    TestBed.resetTestingModule();

    const approve = create('link-token', undefined, 'approve');
    await approve.whenStable();
    expect(text(approve)).not.toContain('puis signez de votre nom');
    expect(document.activeElement).toBe(approve.nativeElement.querySelector('input[autocomplete="name"]'));
  });

  it('reloads the report when someone else answered first, and reports other failures', () => {
    const fixture = create('link-token');
    fillName(fixture, 'Jean Dupont');
    service.decide.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));

    fixture.componentInstance.approve();
    expect(notifications.error).toHaveBeenCalledWith('activityReports.validation.alreadyDecided', 5000);
    expect(service.getPublicReport).toHaveBeenCalledTimes(2);

    service.decide.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    fixture.componentInstance.approve();
    expect(notifications.error).toHaveBeenCalledWith('activityReports.validation.decisionError', 5000);
    expect(fixture.componentInstance.isSending).toBeFalse();
  });

  it('says when the report no longer waits for an answer', () => {
    const fixture = create('link-token', view({ status: 'DRAFT' }));

    expect(text(fixture)).toContain('Ce compte rendu n\'attend plus de validation.');
  });

  it('downloads the PDF through the link and reports a failure', () => {
    const fixture = create('link-token');
    const click = spyOn(HTMLAnchorElement.prototype, 'click');
    service.downloadPublicPdf.and.returnValue(of(new Blob(['%PDF'])));

    fixture.componentInstance.downloadPdf();
    expect(service.downloadPublicPdf).toHaveBeenCalledWith('link-token');
    expect(click).toHaveBeenCalled();

    service.downloadPublicPdf.and.returnValue(throwError(() => new Error('down')));
    fixture.componentInstance.downloadPdf();
    expect(notifications.error).toHaveBeenCalledWith('activityReports.pdfError');
  });

  it('formats nothing before a report is loaded or decided', () => {
    const fixture = create(null);

    expect(fixture.componentInstance.monthLabel).toBe('');
    expect(fixture.componentInstance.decidedAt).toBe('');
  });

  it('tracks fragment changes, prefills single validator name, selects validator chips, and guards concurrent actions', () => {
    registerLocaleData(localeFr);
    const fragment$ = new BehaviorSubject<string | null>('tok-1');
    service = jasmine.createSpyObj('ActivityReportService', ['getPublicReport', 'downloadPublicPdf', 'decide']);
    notifications = jasmine.createSpyObj('NotificationService', ['error']);
    const loadedView: PublicActivityReport = {
      ...view(),
      missionRole: 'Architecte Principal Cloud Kubernetes Plateforme Haute Disponibilite',
      validatorNames: ['Claire Martin']
    };
    service.getPublicReport.and.returnValue(of(loadedView));
    TestBed.configureTestingModule({
      imports: [ActivityReportValidationComponent, TranslateModule.forRoot()],
      providers: [
        { provide: LOCALE_ID, useValue: 'fr-FR' },
        { provide: ActivatedRoute, useValue: { fragment: fragment$, snapshot: { fragment: 'tok-1', queryParamMap: convertToParamMap({}) } } },
        { provide: ActivityReportService, useValue: service },
        { provide: NotificationService, useValue: notifications }
      ]
    });
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('fr', fr);
    translate.use('fr');
    const fixture = TestBed.createComponent(ActivityReportValidationComponent);
    fixture.detectChanges();
    const comp = fixture.componentInstance;

    // Single validator name auto-prefilled; duplicate fragment emission ignored
    expect(comp.form.controls.validatorName.value).toBe('Claire Martin');
    fragment$.next('tok-1');
    expect(service.getPublicReport).toHaveBeenCalledTimes(1);

    // selectValidatorName updates control and marks dirty
    comp.selectValidatorName('Marc Leroy');
    expect(comp.form.controls.validatorName.value).toBe('Marc Leroy');
    expect(comp.form.controls.validatorName.dirty).toBeTrue();

    // Concurrent download guard + long hyphenated role truncation
    const pendingPdf = new Subject<Blob>();
    service.downloadPublicPdf.and.returnValue(pendingPdf);
    comp.downloadPdf();
    comp.downloadPdf(); // ignored while downloading
    expect(service.downloadPublicPdf).toHaveBeenCalledTimes(1);
    const link = document.createElement('a');
    spyOn(document, 'createElement').and.returnValue(link);
    spyOn(link, 'click');
    pendingPdf.next(new Blob(['%PDF']));
    pendingPdf.complete();
    expect(link.download).toBe('CRA-2026-11-architecte-principal-cloud-kubernetes.pdf');

    // Concurrent decide guard
    comp.isSending = true;
    comp.approve();
    expect(service.decide).not.toHaveBeenCalled();

    // Long unhyphenated role truncates at 40 chars; empty role & null view omit slug
    service.downloadPublicPdf.and.returnValue(of(new Blob(['%PDF'])));
    comp.view = { ...loadedView, missionRole: 'a'.repeat(50) };
    comp.downloadPdf();
    expect(link.download).toBe(`CRA-2026-11-${'a'.repeat(40)}.pdf`);

    comp.view = undefined;
    comp.downloadPdf();
    expect(link.download).toBe('CRA-undefined-00.pdf');

    // Switching fragment to empty marks invalidLink
    fragment$.next('');
    expect(comp.invalidLink).toBeTrue();
    expect(comp.view).toBeUndefined();
  });
});
