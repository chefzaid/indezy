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

  it('handles drag/drop, file input reset, oversized PDFs, and server/fallback errors', () => {
    const comp = fixture.componentInstance;

    // dragover prevents default; drop without file is a no-op; drop with file submits
    const dragEvt = new Event('dragover', { cancelable: true }) as DragEvent;
    comp.onDragOver(dragEvt);
    expect(dragEvt.defaultPrevented).toBeTrue();

    comp.onDrop({ preventDefault: jasmine.createSpy('preventDefault'), dataTransfer: { files: [] } } as unknown as DragEvent);
    httpMock.expectNone(`${environment.apiUrl}/public/tools/facturx-check`);

    const smallFile = new File(['%PDF-1.7'], 'drop.pdf', { type: 'application/pdf' });
    comp.onDrop({ preventDefault: jasmine.createSpy('preventDefault'), dataTransfer: { files: [smallFile] } } as unknown as DragEvent);
    httpMock.expectOne(`${environment.apiUrl}/public/tools/facturx-check`)
      .flush({ message: 'Invalid PDF' }, { status: 400, statusText: 'Bad Request' });
    expect(comp.errorMsg()).toBe('Invalid PDF');
    expect(comp.checking()).toBeFalse();

    // onFileSelected with empty files is a no-op; with file submits and clears input.value; generic error uses fallback key
    const inputMock = { files: [], value: 'invoice.pdf' };
    comp.onFileSelected({ target: inputMock } as unknown as Event);
    expect(inputMock.value).toBe('');
    httpMock.expectNone(`${environment.apiUrl}/public/tools/facturx-check`);

    const inputWithFile = { files: [smallFile], value: 'drop.pdf' };
    comp.onFileSelected({ target: inputWithFile } as unknown as Event);
    expect(inputWithFile.value).toBe('');
    httpMock.expectOne(`${environment.apiUrl}/public/tools/facturx-check`).error(new ProgressEvent('error'));
    expect(comp.errorMsg()).toBe('publicCalc.facturx.checkError');

    // Oversized file (> 5 MB) is rejected client-side
    const huge = new File(['x'], 'huge.pdf', { type: 'application/pdf' });
    Object.defineProperty(huge, 'size', { value: 6 * 1024 * 1024 });
    comp.submitFile(huge);
    expect(comp.errorMsg()).toBe('publicCalc.facturx.tooLarge');
  });
});
