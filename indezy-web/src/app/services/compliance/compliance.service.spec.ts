import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { ComplianceService, PACK_TOKEN_HEADER } from './compliance.service';

describe('ComplianceService', () => {
  let service: ComplianceService;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    service = TestBed.inject(ComplianceService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('manages compliance documents, file replacements, packs, and public pack downloads', () => {
    const file = new File(['pdf'], 'kbis.pdf', { type: 'application/pdf' });

    service.list().subscribe();
    expect(http.expectOne(c => c.url.endsWith('/compliance-documents')).request.method).toBe('GET');

    service.upload(file, { type: 'KBIS', label: 'Kbis 2026', issuedOn: '2026-01-01', expiresOn: '2026-04-01' } as never).subscribe();
    const upFull = http.expectOne(c => c.url.endsWith('/compliance-documents') && c.method === 'POST');
    expect((upFull.request.body as FormData).get('label')).toBe('Kbis 2026');

    service.upload(file, { type: 'KBIS' } as never).subscribe();
    const upMin = http.expectOne(c => c.url.endsWith('/compliance-documents') && c.method === 'POST');
    expect((upMin.request.body as FormData).has('label')).toBeFalse();

    service.update(3, { type: 'KBIS', label: 'Updated' } as never).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/compliance-documents/3')).request.method).toBe('PUT');

    service.replaceFile(3, file, 2, '2026-05-01', '2026-08-01').subscribe();
    const repFull = http.expectOne(c => c.url.endsWith('/compliance-documents/3/file'));
    expect((repFull.request.body as FormData).get('version')).toBe('2');
    expect((repFull.request.body as FormData).get('issuedOn')).toBe('2026-05-01');
    expect((repFull.request.body as FormData).get('expiresOn')).toBe('2026-08-01');

    service.replaceFile(3, file).subscribe();
    const repMin = http.expectOne(c => c.url.endsWith('/compliance-documents/3/file'));
    expect((repMin.request.body as FormData).has('version')).toBeFalse();

    service.delete(3).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/compliance-documents/3')).request.method).toBe('DELETE');
    service.content(3).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/compliance-documents/3/content')).request.responseType).toBe('blob');

    service.packs().subscribe();
    expect(http.expectOne(c => c.url.endsWith('/compliance-packs')).request.method).toBe('GET');
    service.share({ documentIds: [3] } as never).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/compliance-packs') && c.method === 'POST').request.method).toBe('POST');
    service.revoke(9).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/compliance-packs/9/revoke')).request.method).toBe('POST');

    service.publicPack('tok').subscribe();
    const pub = http.expectOne(c => c.url.endsWith('/public/compliance-packs'));
    expect(pub.request.headers.get(PACK_TOKEN_HEADER)).toBe('tok');
    expect(pub.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();

    service.publicDocument('tok', 3).subscribe();
    const pubDoc = http.expectOne(c => c.url.endsWith('/public/compliance-packs/documents/3'));
    expect(pubDoc.request.headers.get(PACK_TOKEN_HEADER)).toBe('tok');
    expect(pubDoc.request.responseType).toBe('blob');

    service.publicZip('tok').subscribe();
    const pubZip = http.expectOne(c => c.url.endsWith('/public/compliance-packs/zip'));
    expect(pubZip.request.headers.get(PACK_TOKEN_HEADER)).toBe('tok');
    expect(pubZip.request.responseType).toBe('blob');
  });
});
