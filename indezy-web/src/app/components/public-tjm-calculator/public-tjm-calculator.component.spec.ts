import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ActivatedRoute, provideRouter } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';
import { PublicTjmCalculatorComponent } from './public-tjm-calculator.component';
import { environment } from '../../../environments/environment';

describe('PublicTjmCalculatorComponent', () => {
  let fixture: ComponentFixture<PublicTjmCalculatorComponent>;
  let httpMock: HttpTestingController;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [PublicTjmCalculatorComponent, TranslateModule.forRoot()],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: ActivatedRoute, useValue: { snapshot: { data: { language: 'fr' } } } }
      ]
    }).compileComponents();

    fixture = TestBed.createComponent(PublicTjmCalculatorComponent);
    httpMock = TestBed.inject(HttpTestingController);
    fixture.detectChanges();
  });

  afterEach(() => httpMock.verify());

  it('posts to /public/calculators/tjm and renders side-by-side status comparison', () => {
    const req = httpMock.expectOne(`${environment.apiUrl}/public/calculators/tjm`);
    expect(req.request.method).toBe('POST');
    req.flush({
      taxYear: 2026,
      comparison: {
        taxYear: 2026,
        bestByCash: 'EURL_IS',
        bestByWealth: 'EURL_IS',
        results: [
          { status: 'EURL_IS', annualRevenueHt: 136500, netImmediateCashMonthly: 6200, netImmediateCashAnnual: 74400, effectiveRetentionPercent: 54.5 }
        ]
      },
      reverse: null
    });
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('[data-tjm-comparison-table]')).toBeTruthy();
    expect(fixture.nativeElement.textContent.replace(/\s/g, ' ')).toContain('6 200');
  });

  it('supports reverse mode, handles HTTP errors, and tolerates omitted route language', () => {
    httpMock.expectOne(`${environment.apiUrl}/public/calculators/tjm`).flush(null, { status: 500, statusText: 'Err' });
    expect(fixture.componentInstance.loading()).toBeFalse();

    fixture.componentInstance.mode.set('reverse');
    fixture.componentInstance.targetNetMonthly = 4500;
    fixture.componentInstance.calculate();
    const revReq = httpMock.expectOne(`${environment.apiUrl}/public/calculators/tjm`);
    expect(revReq.request.body.targetNetMonthly).toBe(4500);
    revReq.flush({
      taxYear: 2026,
      comparison: { taxYear: 2026, bestByCash: 'EURL_IS', bestByWealth: 'EURL_IS', results: [] },
      reverse: { targetNetMonthly: 4500, byStatus: [{ status: 'EURL_IS', requiredTjm: 540 }] }
    });
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('[data-tjm-reverse-table]')).toBeTruthy();

    TestBed.resetTestingModule();
    TestBed.configureTestingModule({
      imports: [PublicTjmCalculatorComponent, TranslateModule.forRoot()],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: ActivatedRoute, useValue: { snapshot: { data: {} } } }
      ]
    });
    const noLang = TestBed.createComponent(PublicTjmCalculatorComponent);
    const http2 = TestBed.inject(HttpTestingController);
    noLang.detectChanges();
    http2.expectOne(`${environment.apiUrl}/public/calculators/tjm`).flush({ taxYear: 2026, comparison: { results: [] }, reverse: null });
    http2.verify();
  });
});
