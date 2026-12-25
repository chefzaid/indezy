import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { StepStatus } from '../../models/interview-step.models';
import { InterviewStepService } from './interview-step.service';

describe('InterviewStepService', () => {
  let service: InterviewStepService;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    service = TestBed.inject(InterviewStepService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('calls all interview step endpoints with optional status and version params', () => {
    service.getByProjectIdOrderByDate(5).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/interview-steps/by-project/5/ordered')).request.method).toBe('GET');

    service.getByFreelanceIdAndStatus(1).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/interview-steps/by-freelance/1')).request.params.has('status')).toBeFalse();

    service.getByFreelanceIdAndStatus(1, StepStatus.PLANNED).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/interview-steps/by-freelance/1')).request.params.get('status')).toBe(StepStatus.PLANNED);

    service.create({ title: 'Intro', projectId: 5 } as never).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/interview-steps') && c.method === 'POST').request.method).toBe('POST');

    service.update(9, { title: 'Tech' } as never).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/interview-steps/9') && c.method === 'PUT').request.method).toBe('PUT');

    service.delete(9).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/interview-steps/9') && c.method === 'DELETE').request.method).toBe('DELETE');

    service.updateStatus(9, StepStatus.VALIDATED).subscribe();
    const noVer = http.expectOne(c => c.url.endsWith('/interview-steps/9/status'));
    expect(noVer.request.params.get('status')).toBe(StepStatus.VALIDATED);
    expect(noVer.request.params.has('version')).toBeFalse();

    service.updateStatus(9, StepStatus.VALIDATED, 3).subscribe();
    const withVer = http.expectOne(c => c.url.endsWith('/interview-steps/9/status'));
    expect(withVer.request.params.get('version')).toBe('3');

    service.reorder(5, [2, 1]).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/interview-steps/by-project/5/reorder')).request.body).toEqual({ stepIds: [2, 1] });

    service.downloadIcs(9).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/interview-steps/9/ics')).request.responseType).toBe('blob');
  });
});
