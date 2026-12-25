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

    service.list(7).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/invoices/by-freelance/7')).request.method).toBe('GET');
    service.reminded(4).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/invoices/4/reminded')).request.method).toBe('POST');
    service.get(4).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/invoices/4')).request.method).toBe('GET');
    service.create({} as never).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/invoices') && c.method === 'POST').request.method).toBe('POST');
    service.paymentDelays().subscribe();
    expect(http.expectOne(c => c.url.endsWith('/invoices/payment-delays')).request.method).toBe('GET');

    service.ceilings().subscribe();
    expect(http.expectOne(c => c.url.endsWith('/invoices/ceilings')).request.params.has('year')).toBeFalse();
    service.ceilings(2026).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/invoices/ceilings')).request.params.get('year')).toBe('2026');

    service.contributions().subscribe();
    expect(http.expectOne(c => c.url.endsWith('/invoices/contributions')).request.params.has('year')).toBeFalse();
    service.contributions(2026).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/invoices/contributions')).request.params.get('year')).toBe('2026');

    service.taxCalendar().subscribe();
    expect(http.expectOne(c => c.url.endsWith('/invoices/tax-calendar')).request.method).toBe('GET');
    service.exchangeRate('USD').subscribe();
    expect(http.expectOne(c => c.url.endsWith('/invoices/exchange-rate')).request.params.has('date')).toBeFalse();
    service.exchangeRate('USD', '2026-11-01').subscribe();
    expect(http.expectOne(c => c.url.endsWith('/invoices/exchange-rate')).request.params.get('date')).toBe('2026-11-01');
    service.desSummary(2026, 11).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/invoices/des/2026/11')).request.method).toBe('GET');
    service.invoiceableReports().subscribe();
    expect(http.expectOne(c => c.url.endsWith('/invoices/invoiceable-reports')).request.method).toBe('GET');
    service.invoiceableReports(true).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/invoices/invoiceable-reports')).request.method).toBe('GET');
    service.fromReport(10, 2026, 11).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/invoices/from-report')).request.method).toBe('POST');
    service.creditNote(4).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/invoices/4/credit-note')).request.method).toBe('POST');
    service.update(4, {} as never).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/invoices/4') && c.method === 'PUT').request.method).toBe('PUT');
    service.delete(4).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/invoices/4') && c.method === 'DELETE').request.method).toBe('DELETE');
    service.issue(4, '2026-11-01').subscribe();
    expect(http.expectOne(c => c.url.endsWith('/invoices/4/issue')).request.body).toEqual({ issueDate: '2026-11-01' });

    service.setPaid(4, '2026-11-10').subscribe();
    expect(http.expectOne(c => c.url.endsWith('/invoices/4/payment')).request.body).toEqual({ paidOn: '2026-11-10' });
    service.setPaid(4, '2026-11-10', 500).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/invoices/4/payment')).request.body).toEqual({ paidOn: '2026-11-10', amount: 500 });

    service.exportYear(2026, 'FEC', 'FR').subscribe();
    expect(http.expectOne(c => c.url.endsWith('/invoices/export/2026')).request.responseType).toBe('blob');
    service.downloadPdf(4).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/invoices/4/pdf')).request.responseType).toBe('blob');
    service.sendByEmail(4, { contactId: 1, subject: 'Inv', body: 'Hi' }).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/invoices/4/email')).request.method).toBe('POST');
    http.verify();
  });
});
