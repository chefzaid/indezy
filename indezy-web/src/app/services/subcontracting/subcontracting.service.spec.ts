import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { environment } from '../../../environments/environment';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { SubcontractingService } from './subcontracting.service';

describe('SubcontractingService', () => {
  const api = environment.apiUrl;
  let service: SubcontractingService;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    service = TestBed.inject(SubcontractingService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('reads summary silently and manages subcontractors and monthly entries', () => {
    service.summary(10).subscribe();
    const summary = http.expectOne(`${api}/projects/10/subcontractors`);
    expect(summary.request.method).toBe('GET');
    expect(summary.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    summary.flush({ subcontractors: [], totalCostHt: 0 });

    service.create(10, { partnerName: 'Acme Partners', dailyCostHt: 450, role: 'Backend' }).subscribe();
    const created = http.expectOne(`${api}/projects/10/subcontractors`);
    expect(created.request.method).toBe('POST');
    expect(created.request.body).toEqual({ partnerName: 'Acme Partners', dailyCostHt: 450, role: 'Backend' });
    created.flush({ id: 2 });

    service.addEntry(10, 2, { month: '2026-04', days: 5, costHt: 2250, supplierInvoiceRef: 'INV-1', linkToExpense: true }).subscribe();
    const entry = http.expectOne(`${api}/projects/10/subcontractors/2/entries`);
    expect(entry.request.method).toBe('POST');
    expect(entry.request.body.month).toBe('2026-04');
    entry.flush({ id: 7 });

    service.deleteEntry(10, 2, 7).subscribe();
    expect(http.expectOne(`${api}/projects/10/subcontractors/2/entries/7`).request.method).toBe('DELETE');

    service.delete(10, 2).subscribe();
    expect(http.expectOne(`${api}/projects/10/subcontractors/2`).request.method).toBe('DELETE');
  });
});
