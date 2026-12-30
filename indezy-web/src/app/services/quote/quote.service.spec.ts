import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, TestRequest, provideHttpClientTesting } from '@angular/common/http/testing';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { QuoteService } from './quote.service';

describe('QuoteService', () => {
  it('writes, sends, settles, invoices and downloads quotes', () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const service = TestBed.inject(QuoteService);
    const http = TestBed.inject(HttpTestingController);
    const draft = { clientId: 3, language: 'FR' as const, lines: [] };
    // The quotes page says itself what failed: no request is reported by the interceptor too.
    const sent: TestRequest[] = [];
    const expectOne = (matching: (call: { method: string; url: string }) => boolean): TestRequest => {
      const request = http.expectOne(matching);
      sent.push(request);
      return request;
    };
    service.list().subscribe();
    expectOne(call => call.method === 'GET' && call.url.endsWith('/quotes'));
    service.create(draft).subscribe();
    expect(expectOne(call => call.method === 'POST' && call.url.endsWith('/quotes')).request.body).toEqual(draft);
    service.update(4, draft).subscribe();
    expectOne(call => call.method === 'PUT' && call.url.endsWith('/quotes/4'));
    service.delete(4).subscribe();
    expectOne(call => call.method === 'DELETE' && call.url.endsWith('/quotes/4'));
    service.send(4, '2026-11-14').subscribe();
    expect(expectOne(call => call.url.endsWith('/quotes/4/send')).request.body).toEqual({ issueDate: '2026-11-14' });
    service.decide(4, false).subscribe();
    expect(expectOne(call => call.url.endsWith('/quotes/4/decision')).request.body).toEqual({ accepted: false });
    service.deposit(4).subscribe();
    expectOne(call => call.method === 'POST' && call.url.endsWith('/quotes/4/deposit'));
    service.invoice(4).subscribe();
    expectOne(call => call.method === 'POST' && call.url.endsWith('/quotes/4/invoice'));
    service.downloadPdf(4).subscribe();
    expect(expectOne(call => call.url.endsWith('/quotes/4/pdf')).request.responseType).toBe('blob');
    service.downloadDocx(4).subscribe();
    expect(expectOne(call => call.url.endsWith('/quotes/4/docx')).request.responseType).toBe('blob');
    expect(sent.map(request => request.request.context.get(SILENT_HTTP_ERRORS))).toEqual(Array(10).fill(true));

    service.extend(4).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/quotes/4/extend')).request.method).toBe('POST');
    service.extend(4, 30).subscribe();
    expect(http.expectOne(c => c.urlWithParams.endsWith('/quotes/4/extend?validityDays=30')).request.method).toBe('POST');
    service.extend(4, 30, 2).subscribe();
    expect(http.expectOne(c => c.urlWithParams.endsWith('/quotes/4/extend?validityDays=30&version=2')).request.method).toBe('POST');
    service.send(4, '2026-11-14', 5).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/quotes/4/send')).request.body).toEqual({ issueDate: '2026-11-14', version: 5 });
    service.decide(4, true, 6).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/quotes/4/decision')).request.body).toEqual({ accepted: true, version: 6 });
    service.sendByEmail(4, { contactId: 2, subject: 'Quote', body: 'Attached', copy: true }).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/quotes/4/email')).request.body).toEqual({ contactId: 2, subject: 'Quote', body: 'Attached', copy: true });
    http.verify();
  });
});
