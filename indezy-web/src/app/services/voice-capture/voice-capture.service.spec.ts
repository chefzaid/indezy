import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { environment } from '../../../environments/environment';
import { VoiceCaptureService } from './voice-capture.service';

describe('VoiceCaptureService', () => {
  let service: VoiceCaptureService;
  let http: HttpTestingController;
  const base = environment.apiUrl;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    service = TestBed.inject(VoiceCaptureService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('parses voice notes with optional context and commits CRM records', () => {
    service.parseNote('Call with Claire').subscribe();
    let req = http.expectOne(`${base}/ai/capture-note`);
    expect(req.request.body).toEqual({ transcript: 'Call with Claire', projectId: null, contactId: null });
    req.flush({});

    service.parseNote('Follow up', 4, 9).subscribe();
    req = http.expectOne(`${base}/ai/capture-note`);
    expect(req.request.body).toEqual({ transcript: 'Follow up', projectId: 4, contactId: 9 });
    req.flush({});

    service.commit({ summary: 'Call' } as never).subscribe();
    expect(http.expectOne(`${base}/crm/capture-commit`).request.method).toBe('POST');
  });
});
