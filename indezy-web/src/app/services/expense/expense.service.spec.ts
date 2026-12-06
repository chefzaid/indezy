import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';

import { environment } from '../../../environments/environment';
import { ExpenseDraft } from '../../models';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { ExpenseService } from './expense.service';

describe('ExpenseService', () => {
  let service: ExpenseService;
  let http: HttpTestingController;
  const url = `${environment.apiUrl}/expenses`;
  const draft: ExpenseDraft = { spentOn: '2026-03-12', label: 'Train', category: 'TRAVEL', amount: 120, vat: 20, vatRate: 20, projectId: null,
    notes: null, receiptId: 3, rebillable: false };

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    service = TestBed.inject(ExpenseService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('lists a year, sums it up, and writes, changes and deletes an expense', () => {
    service.list(2026).subscribe();
    http.expectOne(`${url}?year=2026`).flush([]);
    service.summary(2026).subscribe();
    http.expectOne(`${url}/summary/2026`).flush({});
    service.create(draft).subscribe();
    const created = http.expectOne(url);
    expect(created.request.method).toBe('POST');
    expect(created.request.body).toEqual(draft);
    created.flush({});
    service.update(4, draft).subscribe();
    expect(http.expectOne(`${url}/4`).request.method).toBe('PUT');
    service.delete(4).subscribe();
    expect(http.expectOne(`${url}/4`).request.method).toBe('DELETE');
  });

  it('uploads a receipt and reads its content', () => {
    service.uploadReceipt(new File(['%PDF'], 'ticket.pdf')).subscribe();
    const upload = http.expectOne({ method: 'POST', url: `${url}/receipts` });
    expect((upload.request.body as FormData).get('file')).toEqual(jasmine.any(File));
    upload.flush({ id: 3, fileName: 'ticket.pdf', contentType: 'application/pdf', sizeBytes: 4 });
    service.receiptContent(3).subscribe();
    const content = http.expectOne({ method: 'GET', url: `${url}/receipts/3/content` });
    expect(content.request.responseType).toBe('blob');
    content.flush(new Blob(['%PDF']));
    // Read by the AI, a refusal said by the dialog rather than as a notice.
    service.readReceipt(3).subscribe();
    const reading = http.expectOne({ method: 'POST', url: `${url}/receipts/3/reading` });
    expect(reading.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    reading.flush({});
  });

  it('downloads a month\'s expense report in a language, a failure told by the page', () => {
    service.report(2026, 3, 'EN').subscribe();
    const report = http.expectOne({ method: 'GET', url: `${url}/report/2026/3?language=EN` });
    expect(report.request.responseType).toBe('blob');
    expect(report.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    report.flush(new Blob(['%PDF']));
    service.report(2026, 3, 'FR', 8).subscribe();
    http.expectOne({ method: 'GET', url: `${url}/report/2026/3?language=FR&projectId=8` }).flush(new Blob(['%PDF']));
  });
});
