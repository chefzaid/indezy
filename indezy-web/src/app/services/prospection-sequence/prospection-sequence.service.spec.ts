import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { environment } from '../../../environments/environment';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { ProspectionSequenceService } from './prospection-sequence.service';

describe('ProspectionSequenceService', () => {
  const api = `${environment.apiUrl}/prospection-sequences`;
  let service: ProspectionSequenceService;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    service = TestBed.inject(ProspectionSequenceService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('lists silently, creates sequences, and pauses or resumes recipients', () => {
    service.list().subscribe();
    const list = http.expectOne(api);
    expect(list.request.method).toBe('GET');
    expect(list.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    list.flush([]);

    service.create('Q4 Outreach', [{
      stepOrder: 1, delayBusinessDays: 0, subjectTemplate: 'Hi', bodyTemplate: 'Available soon', includeBookingLink: true
    }], [4, 5]).subscribe();
    const created = http.expectOne(api);
    expect(created.request.method).toBe('POST');
    expect(created.request.body.campaignName).toBe('Q4 Outreach');
    expect(created.request.body.contactIds).toEqual([4, 5]);
    created.flush({ id: 1 });

    service.pause(1, 12).subscribe();
    expect(http.expectOne(`${api}/1/recipients/12/pause`).request.method).toBe('POST');

    service.pause(1, 12, 4).subscribe();
    expect(http.expectOne(`${api}/1/recipients/12/pause?version=4`).request.method).toBe('POST');

    service.resume(1, 12).subscribe();
    expect(http.expectOne(`${api}/1/recipients/12/resume`).request.method).toBe('POST');

    service.resume(1, 12, 5).subscribe();
    expect(http.expectOne(`${api}/1/recipients/12/resume?version=5`).request.method).toBe('POST');
  });
});
