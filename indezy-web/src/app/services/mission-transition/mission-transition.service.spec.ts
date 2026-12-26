import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { environment } from '../../../environments/environment';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { MissionTransitionService } from './mission-transition.service';

describe('MissionTransitionService', () => {
  const base = `${environment.apiUrl}/projects`;
  let service: MissionTransitionService;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    service = TestBed.inject(MissionTransitionService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('reads active plans and project plans silently and updates transition steps', () => {
    service.activePlans().subscribe();
    const active = http.expectOne(`${base}/transition-plans/active`);
    expect(active.request.method).toBe('GET');
    expect(active.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    active.flush([]);

    service.get(7).subscribe();
    const plan = http.expectOne(`${base}/7/transition-plan`);
    expect(plan.request.method).toBe('GET');
    expect(plan.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    plan.flush({ projectId: 7 });

    service.update(7, { stepRenewalDone: true, dismissed: false }).subscribe();
    const updated = http.expectOne(`${base}/7/transition-plan`);
    expect(updated.request.method).toBe('PUT');
    expect(updated.request.body).toEqual({ stepRenewalDone: true, dismissed: false });
    updated.flush({ projectId: 7 });
  });
});
