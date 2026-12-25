import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { PreviewPage } from '../billing/billing.service';
import { CvProfile } from '../../models';
import { CvProfileService } from './cv-profile.service';

describe('CvProfileService', () => {
  it('lists, writes and draws the CV profiles', () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const service = TestBed.inject(CvProfileService);
    const http = TestBed.inject(HttpTestingController);
    const details = { name: 'Backend', language: 'FR' as const, headline: null, summary: null, skills: null, missions: null, positions: null };

    service.list().subscribe();
    const listed = http.expectOne(call => call.url.endsWith('/users/cv-profiles'));
    expect(listed.request.method).toBe('GET');
    expect(listed.request.context.get(SILENT_HTTP_ERRORS)).toBeFalse();
    service.list(true).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/users/cv-profiles')).request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    let closest: unknown = 'unset';
    service.closestToOffer(9).subscribe(profile => closest = profile);
    http.expectOne(call => call.url.endsWith('/users/cv-profiles/closest') && call.params.get('offerId') === '9').flush(null, { status: 204, statusText: 'No Content' });
    expect(closest).toBeNull();
    service.history(4).subscribe();
    http.expectOne(call => call.url.endsWith('/users/cv-profiles/4/history') && call.method === 'GET');
    service.restore(4, 9).subscribe();
    http.expectOne(call => call.url.endsWith('/users/cv-profiles/4/history/9/restore') && call.method === 'POST');
    service.sources().subscribe();
    http.expectOne(call => call.url.endsWith('/users/cv-profiles/sources'));
    service.results(12).subscribe();
    http.expectOne(call => call.url.endsWith('/users/cv-profiles/results') && call.params.get('months') === '12');
    service.create(details).subscribe();
    expect(http.expectOne(call => call.method === 'POST').request.body).toEqual(details);
    service.preview(details, 'ANONYMOUS').subscribe();
    const preview = http.expectOne(call => call.url.endsWith('/users/cv-profiles/preview'));
    expect(preview.request.params.get('layout')).toBe('ANONYMOUS');
    expect(preview.request.responseType).toBe('blob');
    service.update(3, details).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/users/cv-profiles/3')).request.method).toBe('PUT');
    service.reviewed(3).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/users/cv-profiles/3/reviewed')).request.method).toBe('PUT');
    service.duplicate(3).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/users/cv-profiles/3/duplicate')).request.method).toBe('POST');
    service.archive(3, true).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/users/cv-profiles/3/archived')).request.body).toEqual({ archived: true });
    service.makeDefault(3).subscribe();
    http.expectOne(call => call.url.endsWith('/users/cv-profiles/3/default'));
    service.audit(3, 'ANONYMOUS').subscribe();
    expect(http.expectOne(call => call.url.endsWith('/users/cv-profiles/3/audit')).request.params.get('layout')).toBe('ANONYMOUS');
    service.translate(3).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/users/cv-profiles/3/translate')).request.method).toBe('POST');
    service.remove(3).subscribe();
    expect(http.expectOne(call => call.method === 'DELETE').request.url).toContain('/users/cv-profiles/3');
    service.dossier(3, 'ANONYMOUS', 'DOCX').subscribe();
    const dossier = http.expectOne(call => call.url.endsWith('/users/cv-profiles/3/dossier'));
    expect(dossier.request.params.get('format')).toBe('DOCX');
    expect(dossier.request.params.get('layout')).toBe('ANONYMOUS');
    expect(dossier.request.responseType).toBe('blob');
    http.verify();
  });

  it('reads the closest profile, the pages of a preview and a dossier in the language asked', () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const service = TestBed.inject(CvProfileService);
    const http = TestBed.inject(HttpTestingController);
    const details = { name: 'Backend', language: 'FR' as const, headline: null, summary: null, skills: null, missions: null, positions: null };

    let closest: CvProfile | null = null;
    service.closestToOffer(9).subscribe(profile => closest = profile);
    const closestCall = http.expectOne(call => call.url.endsWith('/closest'));
    // The pack suggests no profile when it cannot be read: nothing said.
    expect(closestCall.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    closestCall.flush({ id: 5, name: 'Backend' });
    expect(closest).toEqual(jasmine.objectContaining({ id: 5 }));
    // The results load in the background: a failure says nothing.
    service.results(6).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/results')).request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();

    const pages: PreviewPage[] = [];
    service.preview(details, 'NAMED', 2).subscribe(page => pages.push(page));
    const paged = http.expectOne(call => call.url.endsWith('/preview'));
    expect(paged.request.params.get('page')).toBe('2');
    paged.flush(new Blob(['png']), { headers: { 'X-Preview-Pages': '3' } });
    // Without the header nor an image, one empty page.
    service.preview(details, 'NAMED').subscribe(page => pages.push(page));
    http.expectOne(call => call.url.endsWith('/preview')).flush(null);
    expect(pages.map(page => page.pages)).toEqual([3, 1]);
    expect(pages[1].image.size).toBe(0);

    service.dossier(3, 'NAMED', 'PDF', 'EN').subscribe();
    const dossier = http.expectOne(call => call.url.endsWith('/3/dossier'));
    expect(dossier.request.params.has('format')).toBeFalse();
    expect(dossier.request.params.get('language')).toBe('EN');
    service.dossier(3, 'NAMED', 'PDF').subscribe();
    expect(http.expectOne(call => call.url.endsWith('/3/dossier')).request.params.has('language')).toBeFalse();

    // closestToProject (204 and 200) and reorder
    let projClosest: CvProfile | null | string = 'unset';
    service.closestToProject(12).subscribe(profile => projClosest = profile);
    http.expectOne(call => call.url.endsWith('/users/cv-profiles/closest-to-project/12'))
      .flush(null, { status: 204, statusText: 'No Content' });
    expect(projClosest).toBeNull();

    service.closestToProject(12).subscribe(profile => projClosest = profile);
    http.expectOne(call => call.url.endsWith('/users/cv-profiles/closest-to-project/12'))
      .flush({ id: 7, name: 'Java' });
    expect(projClosest).toEqual(jasmine.objectContaining({ id: 7 }));

    service.reorder([7, 3]).subscribe();
    const reordered = http.expectOne(call => call.url.endsWith('/users/cv-profiles/order'));
    expect(reordered.request.method).toBe('PUT');
    expect(reordered.request.body).toEqual({ ids: [7, 3] });
    expect(reordered.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    http.verify();
  });

  it('leaves each failure to its caller to tell, but the audit\'s', () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const service = TestBed.inject(CvProfileService);
    const http = TestBed.inject(HttpTestingController);
    const details = { name: 'Backend', language: 'FR' as const, headline: null, summary: null, skills: null, missions: null, positions: null };
    const silent = (send: () => void, path: string): boolean => {
      send();
      return http.expectOne(call => call.url.endsWith(path)).request.context.get(SILENT_HTTP_ERRORS);
    };

    expect(silent(() => service.history(3).subscribe(), '/3/history')).toBeTrue();
    expect(silent(() => service.restore(3, 9).subscribe(), '/3/history/9/restore')).toBeTrue();
    expect(silent(() => service.create(details).subscribe(), '/users/cv-profiles')).toBeTrue();
    expect(silent(() => service.preview(details, 'NAMED').subscribe(), '/preview')).toBeTrue();
    expect(silent(() => service.update(3, details).subscribe(), '/users/cv-profiles/3')).toBeTrue();
    expect(silent(() => service.reviewed(3).subscribe(), '/3/reviewed')).toBeTrue();
    expect(silent(() => service.duplicate(3).subscribe(), '/3/duplicate')).toBeTrue();
    expect(silent(() => service.archive(3, true).subscribe(), '/3/archived')).toBeTrue();
    expect(silent(() => service.makeDefault(3).subscribe(), '/3/default')).toBeTrue();
    expect(silent(() => service.translate(3).subscribe(), '/3/translate')).toBeTrue();
    expect(silent(() => service.remove(3).subscribe(), '/users/cv-profiles/3')).toBeTrue();
    expect(silent(() => service.dossier(3, 'NAMED', 'PDF').subscribe(), '/3/dossier')).toBeTrue();
    // Its dialog shows an empty check when it fails: the interceptor says why.
    expect(silent(() => service.audit(3, 'NAMED').subscribe(), '/3/audit')).toBeFalse();
    http.verify();
  });
});
