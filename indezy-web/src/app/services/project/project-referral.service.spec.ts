import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { environment } from '../../../environments/environment';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { ProjectReferralService } from './project-referral.service';

describe('ProjectReferralService', () => {
  const url = `${environment.apiUrl}/projects`;
  let service: ProjectReferralService;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    service = TestBed.inject(ProjectReferralService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('reads, saves, deletes a mission referral, and reads the cross-mission summary silently', () => {
    service.get(7).subscribe();
    expect(http.expectOne(`${url}/7/referral`).request.method).toBe('GET');

    service.save(7, { referrer: 'Alice', direction: 'I_PAY', bonusKind: 'FIXED', bonusAmount: 1000, status: 'PROMISED', paidOn: null, note: null }).subscribe();
    expect(http.expectOne(`${url}/7/referral`).request.method).toBe('PUT');

    service.remove(7).subscribe();
    expect(http.expectOne(`${url}/7/referral`).request.method).toBe('DELETE');

    service.summary(2).subscribe();
    const summary = http.expectOne(`${url}/referrals/2`);
    expect(summary.request.method).toBe('GET');
    expect(summary.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    summary.flush({ items: [], totalToPay: 0, totalToReceive: 0 });
  });
});
