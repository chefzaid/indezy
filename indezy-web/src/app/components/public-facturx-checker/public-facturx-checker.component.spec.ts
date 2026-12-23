import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ActivatedRoute, provideRouter } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';
import { PublicFacturXCheckerComponent } from './public-facturx-checker.component';
import { environment } from '../../../environments/environment';

describe('PublicFacturXCheckerComponent', () => {
  let fixture: ComponentFixture<PublicFacturXCheckerComponent>;
  let httpMock: HttpTestingController;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [PublicFacturXCheckerComponent, TranslateModule.forRoot()],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: ActivatedRoute, useValue: { snapshot: { data: { language: 'fr' } } } }
      ]
    }).compileComponents();

    fixture = TestBed.createComponent(PublicFacturXCheckerComponent);
    httpMock = TestBed.inject(HttpTestingController);
    fixture.detectChanges();
  });

  afterEach(() => httpMock.verify());

  it('uploads PDF to /public/tools/facturx-check and displays checklist report', () => {
    const file = new File(['%PDF-1.7'], 'invoice.pdf', { type: 'application/pdf' });
    fixture.componentInstance.submitFile(file);

    const req = httpMock.expectOne(`${environment.apiUrl}/public/tools/facturx-check`);
    expect(req.request.method).toBe('POST');
    req.flush({
      overallStatus: 'PASS',
      pdfA3: true,
      hasFacturXml: true,
      detectedProfile: 'EN 16931',
      pageCount: 1,
      extracted: {
        invoiceNumber: 'F2026-0042',
        issueDate: '20261201',
        dueDate: '20261231',
        currency: 'EUR',
        sellerName: 'Indezy Demo',
        sellerId: '55210055400012',
        buyerName: 'Client SA',
        totalHt: '7000.00',
        totalVat: '1400.00',
        totalTtc: '8400.00'
      },
      checks: [{ code: 'FACTURX_XML', status: 'PASS', detail: 'Embedded Factur-X XML found' }]
    });
    fixture.detectChanges();

    expect(fixture.nativeElement.querySelector('[data-facturx-report]')).toBeTruthy();
    expect(fixture.nativeElement.textContent).toContain('F2026-0042');
  });
});
