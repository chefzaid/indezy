import { HttpErrorResponse } from '@angular/common/http';
import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { TestBed } from '@angular/core/testing';
import { Clipboard } from '@angular/cdk/clipboard';
import { MAT_DIALOG_DATA, MatDialog, MatDialogRef } from '@angular/material/dialog';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { Subject, of, throwError } from 'rxjs';

import { Booking, BookingPage } from '../../../models';
import { BookingService } from '../../../services/booking/booking.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { BookingConvertRoleDialogComponent, BookingLinkComponent } from './booking-link.component';
import en from '../../../../assets/i18n/en.json';

describe('BookingLinkComponent', () => {
  let service: jasmine.SpyObj<BookingService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  let confirm: jasmine.SpyObj<ConfirmDialogService>;
  let dialog: jasmine.SpyObj<MatDialog>;
  let clipboard: jasmine.SpyObj<Clipboard>;
  const page: BookingPage = { slug: 'abc123', settings: { enabled: true, title: 'Call', durationMinutes: 30, bufferMinutes: 15,
    minNoticeHours: 24, maxDaysAhead: 21, windows: [{ dayOfWeek: 'MONDAY', start: '09:00', end: '12:00' }] } };
  const soon = new Date(Date.now() + 86_400_000).toISOString();
  const later = new Date(Date.now() + 88_200_000).toISOString();
  const call: Booking = { id: 3, startsAt: soon, endsAt: later, name: 'Bob', email: 'bob@esn.example', company: 'ESN', message: 'Mission Java',
    cancelledAt: null };
  const past: Booking = { ...call, id: 2, startsAt: '2026-01-05T09:00:00Z', endsAt: '2026-01-05T09:30:00Z' };

  function create(answer = of(page), calls = of([past, call])): { component: BookingLinkComponent; element: HTMLElement; detect: () => void } {
    service = jasmine.createSpyObj('BookingService', ['page', 'save', 'renewLink', 'list', 'cancel', 'downloadBookingIcs', 'convert']);
    service.page.and.returnValue(answer);
    service.list.and.returnValue(calls);
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error', 'errorWithAction']);
    confirm = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    dialog = jasmine.createSpyObj('MatDialog', ['open']);
    clipboard = jasmine.createSpyObj('Clipboard', ['copy']);
    TestBed.configureTestingModule({
      imports: [BookingLinkComponent, TranslateModule.forRoot()],
      providers: [{ provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } }, { provide: BookingService, useValue: service }, { provide: NotificationService, useValue: notifications },
        { provide: ConfirmDialogService, useValue: confirm }, { provide: Clipboard, useValue: clipboard }]
    });
    TestBed.overrideProvider(MatDialog, { useValue: dialog });
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('en', en);
    translate.use('en');
    const fixture = TestBed.createComponent(BookingLinkComponent);
    fixture.detectChanges();
    return { component: fixture.componentInstance, element: fixture.nativeElement as HTMLElement, detect: () => fixture.detectChanges() };
  }

  it('shows the link to share and the calls to come, and copies the link', () => {
    const { element } = create();
    expect(element.querySelector('[data-booking-url]')!.textContent).toBe(`${location.origin}/book/abc123`);
    expect(element.textContent).toContain('30-minute calls, 1 day a week.');
    expect(element.querySelector('[data-booking="2"]')).toBeNull();
    expect(element.querySelector('[data-booking="3"]')!.textContent).toContain('Mission Java');

    clipboard.copy.and.returnValue(true);
    (element.querySelector('[data-copy-booking-link]') as HTMLButtonElement).click();
    expect(clipboard.copy).toHaveBeenCalledWith(`${location.origin}/book/abc123`);
    expect(notifications.success).toHaveBeenCalledWith('booking.copied');
  });

  it('saves the settings chosen in the dialog', () => {
    const { component, element, detect } = create(of({ slug: null, settings: { ...page.settings, enabled: false, windows: [] } }), of([]));
    expect(element.querySelector('[data-booking-off]')).not.toBeNull();
    expect(element.querySelector('[data-booking-settings]')!.textContent).toContain('Set up the link');
    expect(element.textContent).toContain('No call booked yet.');

    dialog.open.and.returnValue({ afterClosed: () => of(undefined) } as never);
    component.edit();
    expect(service.save).not.toHaveBeenCalled();
    dialog.open.and.returnValue({ afterClosed: () => of(page.settings) } as never);
    service.save.and.returnValue(of(page));
    component.edit();
    detect();
    expect(service.save).toHaveBeenCalledWith(page.settings);
    expect(element.querySelector('[data-booking-url]')).not.toBeNull();
    service.save.and.returnValue(throwError(() => new Error('400')));
    component.edit();
    expect(notifications.error).toHaveBeenCalledWith('booking.saveError');
  });

  it('gives the link a new address once confirmed', () => {
    const { component } = create();
    confirm.confirm.and.returnValue(of(false));
    component.renew();
    expect(service.renewLink).not.toHaveBeenCalled();
    confirm.confirm.and.returnValue(of(true));
    service.renewLink.and.returnValue(of({ ...page, slug: 'new456' }));
    component.renew();
    expect(component.url).toContain('/book/new456');
    expect(notifications.success).toHaveBeenCalledWith('booking.renewed');
    service.renewLink.and.returnValue(throwError(() => new Error('500')));
    component.renew();
    expect(notifications.error).toHaveBeenCalledWith('booking.saveError');
  });

  it('cancels a call once confirmed and tells the calendar', () => {
    const { component, element, detect } = create();
    const changed = spyOn(component.changed, 'emit');
    confirm.confirm.and.returnValue(of(false));
    (element.querySelector('[data-booking="3"] [data-booking-cancel]') as HTMLButtonElement).click();
    expect(service.cancel).not.toHaveBeenCalled();
    expect(confirm.confirm).toHaveBeenCalledWith(jasmine.objectContaining({ messageParams: { name: 'Bob' } }));

    confirm.confirm.and.returnValue(of(true));
    service.cancel.and.returnValue(of({ ...call, cancelledAt: '2026-10-27T10:00:00Z' }));
    component.cancel(call);
    detect();
    expect(service.cancel).toHaveBeenCalledWith(3);
    expect(changed).toHaveBeenCalled();
    expect(element.querySelector('[data-booking="3"]')).toBeNull();
    service.cancel.and.returnValue(throwError(() => new Error('404')));
    component.cancel(call);
    expect(notifications.error).toHaveBeenCalledWith('booking.saveError');
  });

  it('says when the link or the calls could not be read', () => {
    const { component } = create(throwError(() => new Error('500')), throwError(() => new Error('500')));
    expect(component.page).toBeNull();
    expect(component.url).toBeNull();
    expect(notifications.error).toHaveBeenCalledWith('booking.loadError');
    expect(notifications.error).toHaveBeenCalledTimes(2);
  });

  it('handles 409 reload on save, ICS downloads, reload(), recent sorting, and CRM/opportunity conversion with guards', () => {
    const olderPast: Booking = { ...past, id: 1, startsAt: '2026-01-01T09:00:00Z', endsAt: '2026-01-01T09:30:00Z' };
    const versionedPage: BookingPage = { ...page, settings: { ...page.settings, version: 4 } };
    const { component } = create(of(versionedPage), of([olderPast, past, call]));

    // recent sorts past calls newest first; reload() re-fetches list
    expect(component.recent.map(c => c.id)).toEqual([2, 1]);
    component.reload();
    expect(service.list).toHaveBeenCalledTimes(2);

    // 409 conflict on edit save calls errorWithAction and reloads page
    dialog.open.and.returnValue({ afterClosed: () => of(page.settings) } as never);
    service.save.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    notifications.errorWithAction.and.returnValue(of(undefined));
    component.edit();
    expect(service.save).toHaveBeenCalledWith(jasmine.objectContaining({ version: 4 }));
    expect(notifications.errorWithAction).toHaveBeenCalledWith('errors.recordChangedMeanwhile', 'common.reload', 8000);
    expect(service.page).toHaveBeenCalledTimes(2);

    // copy() is a no-op when url is null
    component.page = null;
    component.copy();
    expect(clipboard.copy).not.toHaveBeenCalled();

    // downloadIcs success and error
    spyOn(URL, 'createObjectURL').and.returnValue('blob:ics');
    spyOn(URL, 'revokeObjectURL');
    let downloaded = '';
    spyOn(HTMLAnchorElement.prototype, 'click').and.callFake(function (this: HTMLAnchorElement) {
      downloaded = this.download;
    });
    service.downloadBookingIcs.and.returnValue(of(new Blob(['BEGIN:VCALENDAR'])));
    component.downloadIcs(call);
    expect(downloaded).toBe('booking-3.ics');
    service.downloadBookingIcs.and.returnValue(throwError(() => new Error('down')));
    component.downloadIcs(call);
    expect(notifications.error).toHaveBeenCalledWith('calendar.exportError');

    // convert contact-only with concurrent busy guard and success
    const changed = spyOn(component.changed, 'emit');
    const pending = new Subject<{ clientId: number; contactId: number; projectId: number | null }>();
    service.convert.and.returnValue(pending);
    service.list.and.returnValue(of([{ ...call, contactId: 20, version: 2 }, past]));
    component.convert(call, false);
    component.convert(call, false);
    expect(service.convert).toHaveBeenCalledTimes(1);
    pending.next({ clientId: 10, contactId: 20, projectId: null });
    pending.complete();
    expect(component.calls.find(c => c.id === 3)?.contactId).toBe(20);
    expect(notifications.success).toHaveBeenCalledWith('booking.convertedContact');
    expect(changed).toHaveBeenCalledTimes(1);

    // convert with project: cancelled dialog -> no API call; confirmed role -> creates project
    dialog.open.and.returnValue({ afterClosed: () => of(undefined) } as never);
    component.convert(call, true);
    expect(service.convert).toHaveBeenCalledTimes(1);

    dialog.open.and.returnValue({ afterClosed: () => of('Lead Java') } as never);
    service.convert.and.returnValue(of({ clientId: 10, contactId: 20, projectId: 55 }));
    component.convert(call, true);
    expect(service.convert).toHaveBeenCalledWith(3, true, 'Lead Java');
    expect(notifications.success).toHaveBeenCalledWith('booking.convertedWithProject');

    // convert error
    service.convert.and.returnValue(throwError(() => new Error('500')));
    component.convert(past, false);
    expect(notifications.error).toHaveBeenCalledWith('booking.convertError');
    expect(component.converting.has(past.id)).toBeFalse();

    // openDaysCount when page is null, convert with blank company placeholder & empty role string, and preserving existing projectId
    expect(component.openDaysCount).toBe(0);
    const noCompanyCall: Booking = { ...call, id: 88, company: '   ', projectId: 77 };
    component.calls = [past, noCompanyCall];
    service.list.and.returnValue(of([past, { ...noCompanyCall, contactId: 33, version: 2 }]));
    dialog.open.and.returnValue({ afterClosed: () => of('') } as never);
    service.convert.and.returnValue(of({ clientId: 10, contactId: 33, projectId: null }));
    component.convert(noCompanyCall, true);
    expect(dialog.open).toHaveBeenCalledWith(jasmine.anything(), jasmine.objectContaining({
      data: { name: noCompanyCall.name, placeholder: noCompanyCall.name }
    }));
    expect(service.convert).toHaveBeenCalledWith(88, true, null);
    expect(component.calls.find(c => c.id === 88)?.projectId).toBe(77);

    // Versioned booking convert passes version and reloads on 409 conflict
    const versionedCall: Booking = { ...call, id: 91, version: 5 };
    service.convert.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    component.convert(versionedCall, false);
    expect(service.convert).toHaveBeenCalledWith(91, false, null, 5);
    expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile');

    // Versioned booking cancel passes version and reloads on 409 conflict
    confirm.confirm.and.returnValue(of(true));
    service.cancel.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    component.cancel(versionedCall);
    expect(service.cancel).toHaveBeenCalledWith(91, 5);
    expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile');

    // Versioned booking page renewLink passes version and reloads on 409 conflict
    component.page = { slug: 'alice', settings: { enabled: true, title: 'Call', durationMinutes: 30, bufferMinutes: 0,
      minNoticeHours: 2, maxDaysAhead: 30, windows: [], version: 4 } };
    service.renewLink.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    component.renew();
    expect(service.renewLink).toHaveBeenCalledWith(4);
    expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile');
  });

  it('prompts for an optional opportunity role in BookingConvertRoleDialogComponent', () => {
    const dialogRef = jasmine.createSpyObj<MatDialogRef<BookingConvertRoleDialogComponent, string | undefined>>('MatDialogRef', ['close']);
    TestBed.configureTestingModule({
      imports: [BookingConvertRoleDialogComponent, TranslateModule.forRoot()],
      providers: [
        { provide: MAT_DIALOG_DATA, useValue: { name: 'Bob', placeholder: 'ESN' } },
        { provide: MatDialogRef, useValue: dialogRef }
      ]
    });
    const fixture = TestBed.createComponent(BookingConvertRoleDialogComponent);
    fixture.componentInstance.role = '  Lead Java  ';
    fixture.detectChanges();
    (fixture.nativeElement.querySelector('[data-booking-role-confirm]') as HTMLButtonElement).click();
    expect(dialogRef.close).toHaveBeenCalledWith('Lead Java');
  });
});
