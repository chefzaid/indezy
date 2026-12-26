import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { environment } from '../../../environments/environment';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { SourceService } from './source.service';

describe('SourceService', () => {
  const api = `${environment.apiUrl}/sources`;
  let service: SourceService;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    service = TestBed.inject(SourceService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('performs CRUD, bulk delete, merge, and returns source types', () => {
    service.getById(4).subscribe();
    expect(http.expectOne(`${api}/4`).request.method).toBe('GET');

    service.getByFreelanceId(1).subscribe();
    expect(http.expectOne(`${api}/by-freelance/1`).request.context.get(SILENT_HTTP_ERRORS)).toBeFalse();

    service.getByFreelanceId(1, true).subscribe();
    expect(http.expectOne(`${api}/by-freelance/1`).request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();

    const source = { name: 'Free-Work', type: 'JOB_BOARD' as const, freelanceId: 1 };
    service.create(source).subscribe();
    expect(http.expectOne(api).request.method).toBe('POST');

    service.update(4, source).subscribe();
    expect(http.expectOne(`${api}/4`).request.method).toBe('PUT');

    service.delete(4).subscribe();
    expect(http.expectOne(`${api}/4`).request.method).toBe('DELETE');

    service.bulkDelete([4, 5]).subscribe();
    const bulk = http.expectOne(`${api}/bulk-delete`);
    expect(bulk.request.method).toBe('POST');
    expect(bulk.request.body).toEqual({ ids: [4, 5] });
    bulk.flush(null);

    service.merge(4, 9).subscribe();
    const merged = http.expectOne(`${api}/4/merge`);
    expect(merged.request.method).toBe('POST');
    expect(merged.request.body).toEqual({ targetId: 9 });
    merged.flush({ id: 9, name: 'Target', type: 'JOB_BOARD' });

    expect(service.getSourceTypes()).toContain('JOB_BOARD');
  });
});
