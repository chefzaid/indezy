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
    service.create(42, wording, 'EN', 'For Alpha').subscribe();
    expect(http.expectOne(call => call.method === 'POST').request.body).toEqual({ wording, language: 'EN', label: 'For Alpha' });
    service.dossier(42, 3, 'ANONYMOUS', 'DOCX').subscribe();
    const dossier = http.expectOne(call => call.url.endsWith('/projects/42/cv-versions/3/dossier'));
    expect(dossier.request.params.get('format')).toBe('DOCX');
    expect(dossier.request.responseType).toBe('blob');
    service.review(42, 3).subscribe();
    expect(http.expectOne(call => call.method === 'GET' && call.url.endsWith('/projects/42/cv-versions/3/review'))).toBeTruthy();
    service.reviewed(42, 3).subscribe();
    expect(http.expectOne(call => call.method === 'PUT' && call.url.endsWith('/projects/42/cv-versions/3/reviewed'))).toBeTruthy();
    service.remove(42, 3).subscribe();
    expect(http.expectOne(call => call.method === 'DELETE').request.url).toContain('/projects/42/cv-versions/3');
    http.verify();
  });
});
