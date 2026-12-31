import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { environment } from '../../../environments/environment';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { RecurringExpenseService } from './recurring-expense.service';

describe('RecurringExpenseService', () => {
  let service: RecurringExpenseService;
  let http: HttpTestingController;
  const api = `${environment.apiUrl}/expenses`;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    service = TestBed.inject(RecurringExpenseService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('lists, creates, deletes, and confirms recurring expenses', () => {
    service.listRecurring().subscribe();
    const listReq = http.expectOne(`${api}/recurring`);
    expect(listReq.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    listReq.flush([]);

    const payload = { label: 'Fiber', category: 'SOFTWARE', amount: 40, dayOfMonth: 5 } as never;
    service.createRecurring(payload).subscribe();
    expect(http.expectOne(`${api}/recurring`).request.method).toBe('POST');

    service.deleteRecurring(4).subscribe();
    expect(http.expectOne(`${api}/recurring/4`).request.method).toBe('DELETE');

    service.confirmRecurring(4).subscribe();
    let req = http.expectOne(`${api}/recurring/4/confirm`);
    expect(req.request.body).toEqual({});
    req.flush({});

    service.confirmRecurring(4, '2026-10', 7).subscribe();
    req = http.expectOne(`${api}/recurring/4/confirm`);
    expect(req.request.body).toEqual({ month: '2026-10', version: 7 });
    req.flush({});
  });

  it('manages forwarding addresses and forwarded expense drafts with version forwarding', () => {
    service.forwardingAddress().subscribe();
    const addr = http.expectOne(`${api}/forwarding-address`);
    expect(addr.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    addr.flush({ address: 'receipts+abc@indezy.app' });

    service.rotateForwardingAddress().subscribe();
    http.expectOne(`${api}/forwarding-address/rotate`).flush({ address: 'receipts+def@indezy.app' });

    service.listForwarded().subscribe();
    const fwd = http.expectOne(`${api}/forwarded`);
    expect(fwd.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    fwd.flush([]);

    service.confirmForwarded(9).subscribe();
    let req = http.expectOne(`${api}/forwarded/9/confirm`);
    expect(req.request.body).toEqual({});
    req.flush({});

    service.confirmForwarded(9, 120.5, 3).subscribe();
    req = http.expectOne(`${api}/forwarded/9/confirm`);
    expect(req.request.body).toEqual({ amountTtc: 120.5, version: 3 });
    req.flush({});

    service.dismissForwarded(9).subscribe();
    http.expectOne(`${api}/forwarded/9/dismiss`).flush(null);

    service.dismissForwarded(9, 5).subscribe();
    const dismissReq = http.expectOne(r => r.url === `${api}/forwarded/9/dismiss` && r.params.get('version') === '5');
    expect(dismissReq.request.method).toBe('POST');
    dismissReq.flush(null);
  });
});
