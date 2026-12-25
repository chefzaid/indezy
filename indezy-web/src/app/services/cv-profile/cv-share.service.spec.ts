import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { CvShareService } from './cv-share.service';

describe('CvShareService', () => {
  it('makes, lists and revokes links, and opens one with its token in a header', () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const service = TestBed.inject(CvShareService);
    const http = TestBed.inject(HttpTestingController);

    service.list().subscribe();
    expect(http.expectOne(call => call.url.endsWith('/users/cv-shares') && call.method === 'GET')
      .request.context.get(SILENT_HTTP_ERRORS)).toBeFalse();
    service.list(true).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/users/cv-shares') && call.method === 'GET')
      .request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    service.create({ profileId: 3 }, 'ESN', 'ANONYMOUS', 7).subscribe();
    const created = http.expectOne(call => call.method === 'POST');
    expect(created.request.body).toEqual({ profileId: 3, recipient: 'ESN', layout: 'ANONYMOUS', days: 7 });
    // The dialog and the page say what failed themselves: not reported twice.
    expect(created.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    // A CV version kept with an opportunity is shared the same way.
    service.create({ versionId: 9 }, 'ESN', 'NAMED', 3).subscribe();
    expect(http.expectOne(call => call.method === 'POST').request.body).toEqual({ versionId: 9, recipient: 'ESN', layout: 'NAMED', days: 3 });
    service.revoke(5).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/users/cv-shares/5/revoke')).request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    service.delete(5).subscribe();
    const deleted = http.expectOne(call => call.url.endsWith('/users/cv-shares/5') && call.method === 'DELETE');
    expect(deleted.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    service.open('secret').subscribe();
    const opened = http.expectOne(call => call.url.endsWith('/public/cv-shares'));
    expect(opened.request.headers.get('X-Cv-Token')).toBe('secret');
    expect(opened.request.url).not.toContain('secret');
    // The page says itself that the link could not be read.
    expect(opened.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    service.dossier('secret', 'DOCX').subscribe();
    const dossier = http.expectOne(call => call.url.endsWith('/public/cv-shares/dossier'));
    expect(dossier.request.params.get('format')).toBe('DOCX');
    expect(dossier.request.params.has('preview')).toBeFalse();
    expect(dossier.request.responseType).toBe('blob');
    expect(dossier.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    service.dossier('secret', 'PDF', true).subscribe();
    const preview = http.expectOne(call => call.url.endsWith('/public/cv-shares/dossier'));
    expect(preview.request.params.has('format')).toBeFalse();
    expect(preview.request.params.get('preview')).toBe('true');
    http.verify();
  });
});
