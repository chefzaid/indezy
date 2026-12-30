import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { TestBed, fakeAsync, tick } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { Observable, of, throwError } from 'rxjs';

import { PublicBookingPage } from '../../models';
import { BookingService } from '../../services/booking/booking.service';
import { ConfirmDialogService } from '../../shared/services/confirm-dialog.service';
import { BookComponent } from './book.component';
import en from '../../../assets/i18n/en.json';

describe('BookComponent', () => {
  let service: jasmine.SpyObj<BookingService>;
  let confirm: jasmine.SpyObj<ConfirmDialogService>;
  const page: PublicBookingPage = {
    freelancer: 'Alice Martin', title: 'Call with Alice', durationMinutes: 30, timeZone: 'Europe/Paris',
    days: [{ date: '2026-11-02', starts: ['2026-11-02T09:00:00Z', '2026-11-02T09:45:00Z'] }]
  };

  function create(answer: Observable<PublicBookingPage> = of(page),
                  params: Record<string, string> = { slug: 'abc123' }): { component: BookComponent; element: HTMLElement; detect: () => void } {
    service = jasmine.createSpyObj('BookingService', ['publicPage', 'book', 'publicBookingIcsUrl', 'cancelByToken']);
    service.publicPage.and.returnValue(answer);
    service.publicBookingIcsUrl.and.callFake(token => `/api/public/bookings/${token}/ics`);
    confirm = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    confirm.confirm.and.returnValue(of(true));
    TestBed.configureTestingModule({
      imports: [BookComponent, TranslateModule.forRoot()],
      providers: [{ provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } }, provideRouter([]), { provide: BookingService, useValue: service },
        { provide: ConfirmDialogService, useValue: confirm },
        { provide: ActivatedRoute, useValue: { snapshot: { paramMap: convertToParamMap(params) } } }]
    });
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('en', en);
    translate.use('en');
    const fixture = TestBed.createComponent(BookComponent);
    fixture.detectChanges();
    return { component: fixture.componentInstance, element: fixture.nativeElement as HTMLElement, detect: () => fixture.detectChanges() };
  }

  function fill(element: HTMLElement, name: string, value: string): void {
    const input = element.querySelector(`[formControlName="${name}"]`) as HTMLInputElement;
    input.value = value;
    input.dispatchEvent(new Event('input'));
  }

  it('books a chosen time with the visitor\'s details', () => {
    const { element, detect } = create();
    expect(service.publicPage).toHaveBeenCalledWith('abc123');
    expect(element.textContent).toContain('Book a 30-minute call with Alice Martin.');
    expect(element.querySelectorAll('[data-book-start]').length).toBe(2);
    expect(element.querySelector('[data-book-form]')).toBeNull();

    (element.querySelector('[data-book-start="2026-11-02T09:45:00Z"]') as HTMLButtonElement).click();
    detect();
    expect(element.querySelector('[data-book-start="2026-11-02T09:45:00Z"]')!.getAttribute('aria-pressed')).toBe('true');
    (element.querySelector('[data-book-submit]') as HTMLButtonElement).click();
    expect(service.book).not.toHaveBeenCalled();

    fill(element, 'name', ' Bob Recruiter ');
    fill(element, 'email', 'bob@esn.example');
    service.book.and.returnValue(of({ startsAt: '2026-11-02T09:45:00Z', endsAt: '2026-11-02T10:15:00Z', freelancer: 'Alice Martin' }));
    (element.querySelector('[data-book-submit]') as HTMLButtonElement).click();
    detect();
    expect(service.book).toHaveBeenCalledWith('abc123', { start: '2026-11-02T09:45:00Z', name: 'Bob Recruiter', email: 'bob@esn.example',
      company: null, message: null });
    expect(element.querySelector('[data-book-confirmed]')!.textContent).toContain('Alice Martin expects your call');
  });

  it('shows the times again when the chosen one was just taken, and says when there were too many bookings', () => {
    const { element, detect } = create();
    (element.querySelector('[data-book-start]') as HTMLButtonElement).click();
    detect();
    fill(element, 'name', 'Bob');
    fill(element, 'email', 'bob@esn.example');
    fill(element, 'company', ' ESN ');
    service.book.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    (element.querySelector('[data-book-submit]') as HTMLButtonElement).click();
    detect();
    expect(element.querySelector('[data-book-error]')!.textContent).toContain('This time was just taken');
    expect(element.querySelector('[data-book-form]')).toBeNull();
    expect(service.publicPage).toHaveBeenCalledTimes(2);

    (element.querySelector('[data-book-start]') as HTMLButtonElement).click();
    service.book.and.returnValue(throwError(() => new HttpErrorResponse({ status: 429 })));
    detect();
    (element.querySelector('[data-book-submit]') as HTMLButtonElement).click();
    detect();
    expect(service.book.calls.mostRecent().args[1].company).toBe('ESN');
    expect(element.querySelector('[data-book-error]')!.textContent).toContain('Too many bookings');
    service.book.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    (element.querySelector('[data-book-submit]') as HTMLButtonElement).click();
    detect();
    expect(element.querySelector('[data-book-error]')!.textContent).toContain('could not be booked');
  });

  it('says a link turned off or replaced does not work, and when no time is free', () => {
    expect(create(throwError(() => new HttpErrorResponse({ status: 404 }))).element.querySelector('[data-book-invalid]')).not.toBeNull();
    TestBed.resetTestingModule();
    expect(create(of({ ...page, days: [] })).element.textContent).toContain('No free time in the coming days.');
  });

  it('says a page that could not be read failed, not that the link does not work, and reads it again on Retry', () => {
    const { element, detect } = create(throwError(() => new HttpErrorResponse({ status: 502 })));
    expect(element.querySelector('[data-book-failed]')?.textContent).toContain('This page could not be loaded');
    expect(element.querySelector('[data-book-invalid]')).toBeNull();

    service.publicPage.and.returnValue(of(page));
    element.querySelector<HTMLButtonElement>('[data-book-failed] button')?.click();
    detect();
    expect(element.querySelector('[data-book-failed]')).toBeNull();
    expect(element.querySelector('h1')?.textContent).toContain('Call with Alice');
  });

  it('supports cancel-link mode, cancellation error/busy guard, icsUrl, isLink, and optional phone field', () => {
    const { component } = create(of(page), { token: 'cancel-tok' });
    expect(component.cancelToken).toBe('cancel-tok');
    expect(component.loading).toBeFalse();
    expect(component.page).toBeNull();
    expect(service.publicPage).not.toHaveBeenCalled();

    expect(component.icsUrl('tok-1')).toBe('/api/public/bookings/tok-1/ics');
    expect(component.isLink('https://meet.example/room')).toBeTrue();
    expect(component.isLink('Paris office')).toBeFalse();
    expect(component.isLink(null)).toBeFalse();

    const conf = { startsAt: '2026-11-02T09:45:00Z', endsAt: '2026-11-02T10:15:00Z', freelancer: 'Alice Martin' };
    service.cancelByToken.and.returnValue(of(conf));
    component.cancelCall('cancel-tok');
    expect(component.cancelledConfirmation).toEqual(conf);
    expect(component.cancelling).toBeFalse();

    // Busy guard prevents duplicate cancel call
    component.cancelling = true;
    service.cancelByToken.calls.reset();
    component.cancelCall('cancel-tok');
    expect(service.cancelByToken).not.toHaveBeenCalled();

    component.cancelling = false;
    service.cancelByToken.and.returnValue(throwError(() => new HttpErrorResponse({ status: 404 })));
    component.cancelCall('cancel-tok');
    expect(component.cancelError).toBeTrue();
    expect(component.cancelling).toBeFalse();

    // Booking with phone + message
    TestBed.resetTestingModule();
    const booked = create();
    booked.component.choose('2026-11-02T09:00:00Z');
    booked.component.form.patchValue({ name: 'Bob', email: 'bob@esn.fr', phone: ' 0611223344 ', message: ' Discuss role ' });
    service.book.and.returnValue(of(conf));
    booked.component.book();
    expect(service.book).toHaveBeenCalledWith('abc123', {
      start: '2026-11-02T09:00:00Z', name: 'Bob', email: 'bob@esn.fr', company: null, phone: '0611223344', message: 'Discuss role'
    });
  });

  it('scrolls and focuses the booking form asynchronously on choose with normal and reduced motion and tolerates missing slug', fakeAsync(() => {
    const { component, detect } = create(of(page), {});
    expect(service.publicPage).toHaveBeenCalledWith('');
    const matchSpy = spyOn(window, 'matchMedia').and.returnValues(
      { matches: false } as MediaQueryList,
      { matches: true } as MediaQueryList
    );
    try {
      component.choose('2026-11-02T09:00:00Z');
      detect();
      tick();
      component.choose('2026-11-02T09:45:00Z');
      detect();
      tick();
      expect(component.chosen).toBe('2026-11-02T09:45:00Z');
    } finally {
      matchSpy.and.callThrough();
    }
  }));

  it('asks confirmation before cancelling a call from the confirmation screen', () => {
    const { component } = create();
    confirm.confirm.and.returnValue(of(false));
    component.confirmCancelCall('tok-1');
    expect(service.cancelByToken).not.toHaveBeenCalled();

    confirm.confirm.and.returnValue(of(true));
    service.cancelByToken.and.returnValue(of({ startsAt: '2026-11-02T09:45:00Z', endsAt: '2026-11-02T10:15:00Z', freelancer: 'Alice Martin' }));
    component.confirmCancelCall('tok-1');
    expect(service.cancelByToken).toHaveBeenCalledWith('tok-1');
    expect(component.cancelledConfirmation).not.toBeNull();
  });
});
