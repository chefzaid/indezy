import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { environment } from '../../../environments/environment';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { ForfaitTrackingService } from './forfait-tracking.service';

describe('ForfaitTrackingService', () => {
  let service: ForfaitTrackingService;
  let http: HttpTestingController;
  const api = environment.apiUrl;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    service = TestBed.inject(ForfaitTrackingService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('calls milestone and time-entry endpoints', () => {
    service.listMilestones(5).subscribe();
    const listM = http.expectOne(`${api}/projects/5/milestones`);
    expect(listM.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    listM.flush({});

    service.createMilestone(5, { title: 'Kickoff', amountHt: 3000 } as never).subscribe();
    expect(http.expectOne(`${api}/projects/5/milestones`).request.method).toBe('POST');

    service.deleteMilestone(5, 2).subscribe();
    expect(http.expectOne(`${api}/projects/5/milestones/2`).request.method).toBe('DELETE');

    service.draftInvoice(5, 2).subscribe();
    expect(http.expectOne(`${api}/projects/5/milestones/2/invoice`).request.method).toBe('POST');

    service.listTimeEntries(5).subscribe();
    const listT = http.expectOne(`${api}/projects/5/time-entries`);
    expect(listT.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    listT.flush({});

    service.addTimeEntry(5, '2026-10-15', 1, 'Design').subscribe();
    let req = http.expectOne(`${api}/projects/5/time-entries`);
    expect(req.request.body).toEqual({ workedOn: '2026-10-15', days: 1, note: 'Design' });
    req.flush({});

    service.addTimeEntry(5, '2026-10-16', 0.5).subscribe();
    req = http.expectOne(`${api}/projects/5/time-entries`);
    expect(req.request.body).toEqual({ workedOn: '2026-10-16', days: 0.5, note: null });
    req.flush({});

    service.deleteTimeEntry(5, 8).subscribe();
    expect(http.expectOne(`${api}/projects/5/time-entries/8`).request.method).toBe('DELETE');
  });
});
