import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { environment } from '../../../environments/environment';
import { CashflowService } from './cashflow.service';

describe('CashflowService', () => {
  let service: CashflowService;
  let http: HttpTestingController;
  const base = `${environment.apiUrl}/finance/cashflow`;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    service = TestBed.inject(CashflowService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('requests cashflow forecast with default and custom parameters and posts simulations', () => {
    service.forecast().subscribe();
    http.expectOne(`${base}?months=12&startingBalance=0`).flush({});

    service.forecast(6, 15000).subscribe();
    http.expectOne(`${base}?months=6&startingBalance=15000`).flush({});

    service.simulate({ months: 6, startingBalance: 5000 } as never).subscribe();
    expect(http.expectOne(`${base}/simulate`).request.method).toBe('POST');
  });
});
