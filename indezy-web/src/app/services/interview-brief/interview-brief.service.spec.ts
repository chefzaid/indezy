import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { environment } from '../../../environments/environment';
import { InterviewBriefService } from './interview-brief.service';

describe('InterviewBriefService', () => {
  let service: InterviewBriefService;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    service = TestBed.inject(InterviewBriefService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('loads interview briefs and patches step notes', () => {
    service.getBrief(3, 14).subscribe();
    http.expectOne(`${environment.apiUrl}/projects/3/interview-brief/14`).flush({});

    service.patchNotes(14, 'Great discussion', 2).subscribe();
    const req = http.expectOne(`${environment.apiUrl}/interview-steps/14/notes`);
    expect(req.request.method).toBe('PATCH');
    expect(req.request.body).toEqual({ notes: 'Great discussion', version: 2 });
    req.flush({});
  });
});
