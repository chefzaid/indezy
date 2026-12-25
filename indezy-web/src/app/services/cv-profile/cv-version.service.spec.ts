import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { CvVersionService } from './cv-version.service';

describe('CvVersionService', () => {
  it('lists, keeps, draws and deletes an opportunity\'s CV versions', () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const service = TestBed.inject(CvVersionService);
    const http = TestBed.inject(HttpTestingController);
    const wording = { headline: 'Lead', summary: null, skills: [], missions: [], positions: [] };

    service.list(42).subscribe();
    // The card stays hidden when the versions cannot be read: nothing said.
    expect(http.expectOne(call => call.url.endsWith('/projects/42/cv-versions') && call.method === 'GET').request.context
      .get(SILENT_HTTP_ERRORS)).toBeTrue();
    // Each caller says what failed itself: none of the others is reported by the interceptor either.
    const silent = (request: { request: { context: { get: (token: typeof SILENT_HTTP_ERRORS) => boolean } } }) =>
      expect(request.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    service.create(42, wording, 'EN', 'For Alpha').subscribe();
    const create = http.expectOne(call => call.method === 'POST');
    expect(create.request.body).toEqual({ wording, language: 'EN', label: 'For Alpha' });
    silent(create);
    service.dossier(42, 3, 'ANONYMOUS', 'DOCX').subscribe();
    const dossier = http.expectOne(call => call.url.endsWith('/projects/42/cv-versions/3/dossier'));
    expect(dossier.request.params.get('format')).toBe('DOCX');
    expect(dossier.request.responseType).toBe('blob');
    silent(dossier);
    service.review(42, 3).subscribe();
    silent(http.expectOne(call => call.method === 'GET' && call.url.endsWith('/projects/42/cv-versions/3/review')));
    service.rename(42, 3, 'Alpha').subscribe();
    const rename = http.expectOne(call => call.method === 'PUT' && call.url.endsWith('/projects/42/cv-versions/3/label'));
    expect(rename.request.body).toEqual({ label: 'Alpha' });
    silent(rename);
    service.reviewed(42, 3).subscribe();
    silent(http.expectOne(call => call.method === 'PUT' && call.url.endsWith('/projects/42/cv-versions/3/reviewed')));
    service.remove(42, 3).subscribe();
    const remove = http.expectOne(call => call.method === 'DELETE');
    expect(remove.request.url).toContain('/projects/42/cv-versions/3');
    silent(remove);

    service.dossier(42, 3, 'NAMED', 'PDF').subscribe();
    const pdf = http.expectOne(call => call.url.endsWith('/projects/42/cv-versions/3/dossier'));
    expect(pdf.request.params.has('format')).toBeFalse();
    expect(pdf.request.params.get('layout')).toBe('NAMED');
    silent(pdf);

    service.rename(42, 3, 'Beta', 4).subscribe();
    const renameVer = http.expectOne(call => call.method === 'PUT' && call.url.endsWith('/projects/42/cv-versions/3/label'));
    expect(renameVer.request.body).toEqual({ label: 'Beta', version: 4 });
    silent(renameVer);
    http.verify();
  });
});
