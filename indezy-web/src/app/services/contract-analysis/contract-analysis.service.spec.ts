import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { environment } from '../../../environments/environment';
import { ContractAnalysisService } from './contract-analysis.service';

describe('ContractAnalysisService', () => {
  let service: ContractAnalysisService;
  let http: HttpTestingController;
  const api = environment.apiUrl;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    service = TestBed.inject(ContractAnalysisService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('posts contract file as multipart form data and applies extracted fields', () => {
    const file = new File(['%PDF-1.4'], 'contract.pdf', { type: 'application/pdf' });
    service.analyze(12, file).subscribe();
    const analyzeReq = http.expectOne(`${api}/projects/12/contract-analysis`);
    expect(analyzeReq.request.method).toBe('POST');
    expect(analyzeReq.request.body instanceof FormData).toBeTrue();
    analyzeReq.flush({});

    service.apply(12, { updatePaymentTerms: true } as never).subscribe();
    const applyReq = http.expectOne(`${api}/projects/12/contract-analysis/apply`);
    expect(applyReq.request.method).toBe('POST');
    applyReq.flush({});
  });
});
