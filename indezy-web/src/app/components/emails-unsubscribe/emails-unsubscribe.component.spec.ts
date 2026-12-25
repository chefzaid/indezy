import { ComponentFixture, TestBed } from '@angular/core/testing';
import { HttpErrorResponse, provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ActivatedRoute, provideRouter } from '@angular/router';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';
import fr from '../../../assets/i18n/fr.json';
import { OfferService } from '../../services/offer/offer.service';
import { EmailsUnsubscribeComponent } from './emails-unsubscribe.component';

describe('EmailsUnsubscribeComponent', () => {
  let offers: jasmine.SpyObj<OfferService>;

  function create(fragment: string | null): ComponentFixture<EmailsUnsubscribeComponent> {
    offers = jasmine.createSpyObj('OfferService', ['publicSearchEmails', 'unsubscribeSearchEmails']);
    offers.publicSearchEmails.and.returnValue(of({ searchName: 'Java à Lyon', frequency: 'DAILY', language: 'FR' }));
    offers.unsubscribeSearchEmails.and.returnValue(of({ searchName: 'Java à Lyon', frequency: 'OFF', language: 'FR' }));
    TestBed.configureTestingModule({
      imports: [EmailsUnsubscribeComponent, TranslateModule.forRoot()],
      providers: [
        provideRouter([]),
        { provide: OfferService, useValue: offers },
        { provide: ActivatedRoute, useValue: { snapshot: { fragment } } }
      ]
    });
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('fr', fr);
    translate.use('fr');
    return TestBed.createComponent(EmailsUnsubscribeComponent);
  }

  function text(fixture: ComponentFixture<EmailsUnsubscribeComponent>): string {
    fixture.detectChanges();
    return fixture.nativeElement.textContent.replace(/\s+/g, ' ');
  }

  it('names the search and stops its emails only when asked', () => {
    const fixture = create('tok3n');

    expect(text(fixture)).toContain('Vous recevez par email les nouvelles offres de la recherche « Java à Lyon »');
    expect(offers.publicSearchEmails).toHaveBeenCalledOnceWith('tok3n');
    expect(offers.unsubscribeSearchEmails).not.toHaveBeenCalled();

    fixture.nativeElement.querySelector('[data-unsubscribe]').click();

    expect(offers.unsubscribeSearchEmails).toHaveBeenCalledOnceWith('tok3n');
    expect(text(fixture)).toContain('Vous ne recevez plus par email les nouvelles offres de « Java à Lyon »');
    expect(fixture.nativeElement.querySelector('[data-unsubscribed]')).not.toBeNull();
  });

  it('says so when the emails are already stopped or could not be stopped', () => {
    const fixture = create('tok3n');
    offers.publicSearchEmails.and.returnValue(of({ searchName: 'Java', frequency: 'OFF', language: 'FR' }));
    expect(text(fixture)).toContain('Emails arrêtés');

    TestBed.resetTestingModule();
    const failing = create('tok3n');
    offers.unsubscribeSearchEmails.and.returnValue(throwError(() => new HttpErrorResponse({ status: 503 })));
    text(failing);
    failing.nativeElement.querySelector('[data-unsubscribe]').click();
    expect(text(failing)).toContain('Les emails n\'ont pas pu être arrêtés');
    expect(failing.nativeElement.querySelector('[data-unsubscribe]').disabled).toBeFalse();
  });

  it('tells a link without a token or with an unknown one is no longer valid', () => {
    const empty = create(null);
    expect(text(empty)).toContain('Ce lien n\'est plus valide');
    expect(offers.publicSearchEmails).not.toHaveBeenCalled();

    TestBed.resetTestingModule();
    const unknown = create('gone');
    offers.publicSearchEmails.and.returnValue(throwError(() => new HttpErrorResponse({ status: 404 })));
    expect(text(unknown)).toContain('Ce lien n\'est plus valide');
  });

  it('says a link that could not be read failed, not that it is no longer valid, and reads it again on Retry', () => {
    const fixture = create('token');
    offers.publicSearchEmails.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    expect(text(fixture)).toContain("Cette page n'a pas pu être chargée");
    expect(text(fixture)).not.toContain('Ce lien n\'est plus valide');

    offers.publicSearchEmails.and.returnValue(of({ searchName: 'Java à Lyon', frequency: 'DAILY', language: 'FR' }));
    (fixture.nativeElement as HTMLElement).querySelector<HTMLButtonElement>('[data-unsubscribe-failed] button')?.click();
    expect(text(fixture)).toContain('Java à Lyon');
  });

  it('supports non-saved-search kinds, fragment stream, and unsubscribeAll success/error', () => {
    offers = jasmine.createSpyObj('OfferService', ['publicSearchEmails', 'unsubscribeSearchEmails']);
    TestBed.configureTestingModule({
      imports: [EmailsUnsubscribeComponent, TranslateModule.forRoot()],
      providers: [
        provideRouter([]),
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: OfferService, useValue: offers },
        { provide: ActivatedRoute, useValue: { fragment: of('tok-digest'), snapshot: { fragment: 'tok-digest', data: { kind: 'weekly-digest' } } } }
      ]
    });
    const http = TestBed.inject(HttpTestingController);
    const fixture = TestBed.createComponent(EmailsUnsubscribeComponent);
    fixture.detectChanges();
    const component = fixture.componentInstance;

    const statusReq = http.expectOne(req => req.url.endsWith('/public/weekly-digest/status') && req.method === 'GET');
    expect(statusReq.request.headers.get('X-Email-Token')).toBe('tok-digest');
    statusReq.flush({ subscribed: true, language: 'FR' });
    expect(component.subscribed).toBeTrue();
    expect(component.isStopped).toBeFalse();

    component.unsubscribe();
    const unsubReq = http.expectOne(req => req.url.endsWith('/public/weekly-digest/unsubscribe') && req.method === 'POST');
    unsubReq.flush({ subscribed: false, language: 'FR' });
    expect(component.subscribed).toBeFalse();
    expect(component.isStopped).toBeTrue();

    component.unsubscribeAll();
    const allReq = http.expectOne(req => req.url.endsWith('/public/weekly-digest/unsubscribe-all') && req.method === 'POST');
    allReq.flush({});
    expect(component.allStopped).toBeTrue();

    component.unsubscribeAll();
    const allErr = http.expectOne(req => req.url.endsWith('/public/weekly-digest/unsubscribe-all') && req.method === 'POST');
    allErr.flush('err', { status: 500, statusText: 'Error' });
    expect(component.failed).toBeTrue();

    // Load error on non-saved-search kind
    component.load();
    const loadErr = http.expectOne(req => req.url.endsWith('/public/weekly-digest/status'));
    loadErr.flush('missing', { status: 404, statusText: 'Not Found' });
    expect(component.invalidLink).toBeTrue();

    // saved-search unsubscribeAll updates view
    component.kind = 'saved-search';
    component.unsubscribeAll();
    const savedAll = http.expectOne(req => req.url.endsWith('/public/saved-search-emails/unsubscribe-all'));
    savedAll.flush({ searchName: 'Java', frequency: 'OFF', language: 'FR' });
    expect(component.view?.frequency).toBe('OFF');
    http.verify();
  });
});
