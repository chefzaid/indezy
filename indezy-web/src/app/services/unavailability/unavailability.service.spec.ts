import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { environment } from '../../../environments/environment';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { UnavailabilityService } from './unavailability.service';

describe('UnavailabilityService', () => {
  const base = `${environment.apiUrl}/calendar/unavailability`;
  let service: UnavailabilityService;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    service = TestBed.inject(UnavailabilityService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('lists silently and creates, updates, and deletes unavailability periods', () => {
    service.list().subscribe();
    const list = http.expectOne(base);
    expect(list.request.method).toBe('GET');
    expect(list.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    list.flush([]);

    const body = { startDate: '2026-08-03', endDate: '2026-08-14', kind: 'VACATION' as const, label: 'Summer' };
    service.create(body).subscribe();
    const created = http.expectOne(base);
    expect(created.request.method).toBe('POST');
    expect(created.request.body).toEqual(body);
    created.flush({ id: 3 });

    service.update(3, body).subscribe();
    const updated = http.expectOne(`${base}/3`);
    expect(updated.request.method).toBe('PUT');
    expect(updated.request.body).toEqual(body);
    updated.flush({ id: 3 });

    service.delete(3).subscribe();
    expect(http.expectOne(`${base}/3`).request.method).toBe('DELETE');
  });
});
