import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';

import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { BookingService } from './booking.service';

describe('BookingService', () => {
  it("reads a booking link's page for a visitor, the page telling its failure itself", () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const service = TestBed.inject(BookingService);
    const http = TestBed.inject(HttpTestingController);

    service.publicPage('call alice').subscribe();
    const page = http.expectOne(call => call.url.endsWith('/public/booking/call%20alice'));
    expect(page.request.method).toBe('GET');
    expect(page.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();

    service.page().subscribe();
    expect(http.expectOne(c => c.url.endsWith('/users/booking-page')).request.method).toBe('GET');
    service.save({ enabled: true } as never).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/users/booking-page')).request.method).toBe('PUT');
    service.renewLink().subscribe();
    expect(http.expectOne(c => c.url.endsWith('/users/booking-page/new-link')).request.method).toBe('POST');
    service.renewLink(2).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/users/booking-page/new-link') && c.params.get('version') === '2').request.method).toBe('POST');
    service.list().subscribe();
    http.expectOne(c => c.url.endsWith('/bookings')).flush([]);
    service.cancel(5).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/bookings/5/cancel')).request.method).toBe('POST');

    service.convert(5).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/bookings/5/convert')).request.body).toEqual({ createProject: false, projectRole: null });
    service.convert(5, true, 'Lead Java').subscribe();
    expect(http.expectOne(c => c.url.endsWith('/bookings/5/convert')).request.body).toEqual({ createProject: true, projectRole: 'Lead Java' });
    service.convert(5, true, 'Lead Java', 4).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/bookings/5/convert')).request.body).toEqual({ createProject: true, projectRole: 'Lead Java', version: 4 });

    service.downloadBookingIcs(5).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/bookings/5/ics')).request.responseType).toBe('blob');
    service.exportCalendarIcs().subscribe();
    expect(http.expectOne(c => c.url.endsWith('/calendar/export.ics')).request.responseType).toBe('blob');
    service.calendarFeedToken().subscribe();
    expect(http.expectOne(c => c.url.endsWith('/calendar/feed-token')).request.method).toBe('GET');
    service.renewCalendarFeedToken().subscribe();
    expect(http.expectOne(c => c.url.endsWith('/calendar/feed-token/renew')).request.method).toBe('POST');
    expect(service.publicBookingIcsUrl('a b')).toContain('/public/booking/ics/a%20b');

    service.cancelByToken('tok 1').subscribe();
    const cancelTok = http.expectOne(c => c.url.endsWith('/public/booking/cancel/tok%201'));
    expect(cancelTok.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    service.book('call alice', { name: 'Bob' } as never).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/public/booking/call%20alice')).request.method).toBe('POST');
    http.verify();
  });
});
