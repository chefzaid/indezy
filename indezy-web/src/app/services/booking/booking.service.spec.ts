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
    http.verify();
  });
});
