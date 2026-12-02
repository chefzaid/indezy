import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { InvoiceService } from './invoice.service';

describe('InvoiceService', () => {
  it('matches a bank statement with the invoices awaiting payment, and downloads an invoice\'s Word copy', () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const service = TestBed.inject(InvoiceService);
    const http = TestBed.inject(HttpTestingController);

    let matches: unknown = null;
    service.reconcile('date;amount\n2026-11-02;1200').subscribe(found => matches = found);
    const statement = http.expectOne(call => call.url.endsWith('/invoices/reconciliation') && call.method === 'POST');
    expect(statement.request.body).toEqual({ content: 'date;amount\n2026-11-02;1200' });
    statement.flush([]);
    expect(matches).toEqual([]);

    service.downloadDocx(4).subscribe();
    const docx = http.expectOne(call => call.url.endsWith('/invoices/4/docx'));
    expect(docx.request.responseType).toBe('blob');
    docx.flush(new Blob(['docx']));
    http.verify();
  });
});
