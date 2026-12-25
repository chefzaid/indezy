import { ComponentFixture, TestBed } from '@angular/core/testing';
import { LOCALE_ID } from '@angular/core';
import { registerLocaleData } from '@angular/common';
import localeFr from '@angular/common/locales/fr';
import { HttpErrorResponse } from '@angular/common/http';
import { MatDialog } from '@angular/material/dialog';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { BehaviorSubject, Observable, Subject, of, throwError } from 'rxjs';
import fr from '../../../../assets/i18n/fr.json';
import { Offer, OfferClusterDetail, OfferClusterSibling } from '../../../models/offer.models';
import { BackNavigationService } from '../../../shared/services/back-navigation.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { OfferService } from '../../../services/offer/offer.service';
import { OfferShareService } from '../../../services/offer/offer-share.service';
import { OfferPageComponent } from './offer-page.component';

describe('OfferPageComponent', () => {
  const offer: Offer = {
    id: 7, site: 'FREE_WORK', siteName: 'Free-Work', url: 'https://www.free-work.com/fr/tech-it/job-mission/java/7',
    title: 'Développeur Java Spring', company: 'Exemple Conseil', excerpt: 'Refonte…', description: 'Refonte complète du SI bancaire.',
    skills: ['Java'], publishedAt: new Date(Date.now() - 3_600_000).toISOString(), datePrecision: 'EXACT', expired: false, saved: false,
    hidden: false, seen: false
  };
  let offers: jasmine.SpyObj<OfferService>;
  let share: jasmine.SpyObj<OfferShareService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  let params: BehaviorSubject<Record<string, string>>;

  function create(answer: Observable<Offer>, id = '7', query: Record<string, string> = {}): ComponentFixture<OfferPageComponent> {
    registerLocaleData(localeFr);
    offers = jasmine.createSpyObj('OfferService', ['get', 'updateState', 'searchEmailOpened', 'cluster']);
    offers.searchEmailOpened.and.returnValue(of(undefined));
    offers.cluster.and.returnValue(of({ clusterKey: 'ck', offerCount: 1, publisherCount: 1, siblings: [] }));
    share = jasmine.createSpyObj('OfferShareService', ['copyLink']);
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    offers.get.and.returnValue(answer);
    offers.updateState.and.returnValue(of({ offerId: 7, saved: true, hidden: false, seen: true }));
    params = new BehaviorSubject<Record<string, string>>({ id });
    TestBed.configureTestingModule({
      imports: [OfferPageComponent, TranslateModule.forRoot()],
      providers: [
        provideRouter([]),
        { provide: LOCALE_ID, useValue: 'fr-FR' },
        { provide: ActivatedRoute, useValue: { paramMap: params.pipe(source => new Observable(subscriber =>
          source.subscribe(value => subscriber.next(convertToParamMap(value))))), snapshot: { queryParamMap: convertToParamMap(query) } } },
        { provide: OfferService, useValue: offers },
        { provide: OfferShareService, useValue: share },
        { provide: NotificationService, useValue: notifications },
        { provide: MatDialog, useValue: { open: () => ({ afterClosed: () => of(undefined) }) } }
      ]
    });
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('fr', fr);
    translate.use('fr');
    const fixture = TestBed.createComponent(OfferPageComponent);
    fixture.detectChanges();
    return fixture;
  }

  function text(fixture: ComponentFixture<OfferPageComponent>): string {
    return (fixture.nativeElement as HTMLElement).textContent!.replace(/\s+/g, ' ');
  }

  it('shows the offer asked last when the one before answers after it', () => {
    const fixture = create(of(offer));
    const before = new Subject<Offer>();
    const now = new Subject<Offer>();
    offers.get.and.returnValues(before, now);

    params.next({ id: '8' });
    params.next({ id: '9' });
    now.next({ ...offer, id: 9, title: 'Architecte cloud' });
    before.next({ ...offer, id: 8, title: 'Développeur Java' });

    expect(fixture.componentInstance.offer?.title).toBe('Architecte cloud');
  });

  it('shows the whole offer, marks it seen and copies its link', () => {
    const fixture = create(of(offer));

    expect(offers.get).toHaveBeenCalledWith(7);
    expect(offers.updateState).toHaveBeenCalledWith(7, { seen: true }, true);
    expect(text(fixture)).toContain('Refonte complète du SI bancaire.');
    expect(fixture.nativeElement.querySelector('h1').textContent).toContain('Développeur Java Spring');
    expect(fixture.nativeElement.querySelector('.details-button')).toBeNull();
    expect(fixture.nativeElement.querySelector('[data-select]')).toBeNull();
    expect(fixture.nativeElement.querySelector('[data-offer-expired]')).toBeNull();
    (fixture.nativeElement.querySelector('[data-copy-offer-link]') as HTMLButtonElement).click();
    expect(share.copyLink).toHaveBeenCalledWith(7);
    expect(text(fixture)).toContain('Ouvrir sur Free-Work');
  });

  it('acts on the offer at once and puts it back when the server refuses', () => {
    const fixture = create(of(offer));
    const component = fixture.componentInstance;

    component.actions.toggleSaved(component.offer!);
    expect(component.offer!.saved).toBeTrue();

    offers.updateState.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    component.actions.toggleHidden(component.offer!);
    fixture.detectChanges();
    expect(component.offer!.hidden).toBeFalse();
    expect(notifications.error).toHaveBeenCalledWith('offers.errors.state');

    offers.updateState.and.returnValue(of({ offerId: 7, saved: true, hidden: true, seen: true }));
    component.actions.toggleHidden(component.offer!);
    fixture.detectChanges();
    // Hidden, it stays on its page, which says so.
    expect(fixture.nativeElement.querySelector('[data-offer-hidden]')).not.toBeNull();
    component.patch(99, { saved: false });
    expect(component.offer!.saved).toBeTrue();
  });

  it('lists every change its site made', () => {
    const fixture = create(of({ ...offer, history: { changes: [
      { field: 'START', after: 'ASAP', changedAt: '2026-10-20T08:00:00Z' },
      { field: 'RATE', before: '|500', after: '|550', changedAt: '2026-10-18T08:00:00Z' }] } }));

    expect(Array.from(fixture.nativeElement.querySelectorAll('[data-offer-history-list] li') as NodeListOf<HTMLElement>)
      .map(item => item.textContent!.replace(/\s+/g, ' ').trim()))
      .toEqual(['Démarre désormais au plus tôt, le 20 oct. 2026', 'TJM relevé de 500 € à 550 €, le 18 oct. 2026']);
  });

  it('says when the offer has expired', () => {
    const expiring = create(of({ ...offer, expired: true, expiresAt: '2026-10-15T10:00:00Z' }));
    expect(expiring.nativeElement.querySelector('[data-offer-expired]').textContent).toContain('Cette offre a expiré le 15 octobre 2026');

    TestBed.resetTestingModule();
    const expired = create(of({ ...offer, expired: true }));
    expect(expired.nativeElement.querySelector('[data-offer-expired]').textContent).toContain('Cette offre a expiré :');
  });

  it('explains an offer no longer in the feed, and an address naming no offer', () => {
    const gone = create(throwError(() => new HttpErrorResponse({ status: 404 })));
    expect(gone.nativeElement.querySelector('[data-offer-gone]')).not.toBeNull();
    expect(text(gone)).toContain('Les offres quittent le fil 90 jours après leur publication');

    TestBed.resetTestingModule();
    const named = create(of(offer), 'abc');
    expect(offers.get).not.toHaveBeenCalled();
    expect(named.nativeElement.querySelector('[data-offer-gone]')).not.toBeNull();
  });

  it('offers to try again after a failure, and follows the address to another offer', () => {
    const fixture = create(throwError(() => new HttpErrorResponse({ status: 500 })));
    expect(text(fixture)).toContain('L\'offre n\'a pas pu être chargée.');

    offers.get.and.returnValue(of(offer));
    (fixture.nativeElement.querySelector('.state-card button') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(text(fixture)).toContain('Refonte complète du SI bancaire.');

    offers.get.and.returnValue(of({ ...offer, id: 8, title: 'Architecte cloud', seen: true }));
    params.next({ id: '8' });
    fixture.detectChanges();
    expect(offers.get).toHaveBeenCalledWith(8);
    expect(fixture.nativeElement.querySelector('h1').textContent).toContain('Architecte cloud');
  });

  it('tells a saved search its email was opened when the offer is opened from it', () => {
    create(of(offer), '7', { search: '4', from: 'email' });
    expect(offers.searchEmailOpened).toHaveBeenCalledOnceWith(4);

    TestBed.resetTestingModule();
    create(of(offer), '7', { search: '4' });
    TestBed.resetTestingModule();
    create(of(offer), '7', { search: 'x', from: 'email' });
    expect(offers.searchEmailOpened).not.toHaveBeenCalled();
  });

  it('loads cluster details when offer has a clusterSummary and ignores cluster fetch errors', () => {
    const clustered: Offer = {
      ...offer,
      clusterSummary: { offerCount: 2, publisherCount: 2, minDailyRate: 600, maxDailyRate: 700 }
    };
    const detail: OfferClusterDetail = {
      clusterKey: 'ck-1',
      offerCount: 2,
      publisherCount: 2,
      minDailyRate: 600,
      maxDailyRate: 700,
      rateSpread: 100,
      siblings: []
    };
    const fixture = create(of(clustered));
    offers.cluster.and.returnValue(of(detail));
    fixture.componentInstance.load();
    expect(fixture.componentInstance.clusterDetail).toEqual(detail);

    offers.cluster.and.returnValue(throwError(() => new Error('down')));
    fixture.componentInstance.load();
    expect(fixture.componentInstance.clusterDetail).toBeUndefined();
  });

  it('formats sibling rates, shares to network, navigates back, and handles drop/copyLink without offer', () => {
    const fixture = create(of(offer));
    const component = fixture.componentInstance;
    const baseSibling: OfferClusterSibling = {
      id: 1, title: 'Java', site: 'FREE_WORK', siteName: 'Free-Work', url: 'https://example.com',
      publishedAt: '2026-10-01T10:00:00Z', current: false
    };

    expect(component.siblingRateLabel({ ...baseSibling, rateMin: 500, rateMax: 650 })).toBe('500–650 €/j');
    expect(component.siblingRateLabel({ ...baseSibling, rateMin: 600, rateMax: 600 })).toBe('600 €/j');
    expect(component.siblingRateLabel({ ...baseSibling, rateMin: 550 })).toBe('550 €/j');
    expect(component.siblingRateLabel({ ...baseSibling, rateMax: 700 })).toBe('700 €/j');
    expect(component.siblingRateLabel({ ...baseSibling, budgetMin: 4000, budgetMax: 6000 })).toBe('6000 €');
    expect(component.siblingRateLabel({ ...baseSibling, budgetMin: 4000 })).toBe('4000 €');
    expect(component.siblingRateLabel(baseSibling)).toBe('—');

    const shared = component.networkShare();
    expect(shared.text).toContain(offer.url);
    expect(shared.details?.role).toBe('Développeur Java Spring');

    const back = TestBed.inject(BackNavigationService);
    const backSpy = spyOn(back, 'back');
    component.goBack();
    expect(backSpy).toHaveBeenCalledWith('/offers');

    component.drop();
    expect(component.offer?.id).toBe(7);

    component.offer = undefined;
    share.copyLink.calls.reset();
    component.copyLink();
    expect(share.copyLink).not.toHaveBeenCalled();
  });
});
