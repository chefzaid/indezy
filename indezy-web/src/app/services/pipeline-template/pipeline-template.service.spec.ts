import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { environment } from '../../../environments/environment';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { PipelineTemplateService } from './pipeline-template.service';

describe('PipelineTemplateService', () => {
  let service: PipelineTemplateService;
  let http: HttpTestingController;
  const api = `${environment.apiUrl}/pipeline-templates`;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    service = TestBed.inject(PipelineTemplateService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('lists, saves, applies and deletes templates', () => {
    service.list().subscribe();
    service.create('Alten', 8, 5).subscribe();
    service.apply(1, 8).subscribe();
    service.delete(1).subscribe();

    const listed = http.expectOne({ method: 'GET', url: api });
    const create = http.expectOne({ method: 'POST', url: api });
    expect(create.request.body).toEqual({ name: 'Alten', projectId: 8, clientId: 5 });
    const applied = http.expectOne({ method: 'POST', url: `${api}/1/apply/8` });
    const deleted = http.expectOne({ method: 'DELETE', url: `${api}/1` });
    // Each caller says what failed itself: none is reported by the interceptor too.
    expect([listed, create, applied, deleted].map(request => request.request.context.get(SILENT_HTTP_ERRORS))).toEqual([true, true, true, true]);
    listed.flush([]);
    create.flush({});
    applied.flush([]);
    deleted.flush(null);
  });

  it('saves steps written out one by one', () => {
    const steps = [{ title: 'Call', checklist: ['Rate stated'] }];
    service.createFromSteps('Through an ESN', steps).subscribe();

    const create = http.expectOne({ method: 'POST', url: `${api}/steps` });
    expect(create.request.body).toEqual({ name: 'Through an ESN', steps });
    expect(create.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    create.flush({});

    service.update(2, 'Updated', steps).subscribe();
    const updated = http.expectOne({ method: 'PUT', url: `${api}/2` });
    expect(updated.request.body).toEqual({ name: 'Updated', steps });
    expect(updated.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    updated.flush({});

    service.apply(2, 9, true).subscribe();
    const replaced = http.expectOne(req => req.method === 'POST' && req.url === `${api}/2/apply/9`);
    expect(replaced.request.params.get('replace')).toBe('true');
    expect(replaced.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    replaced.flush([]);
  });
});
