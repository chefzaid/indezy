import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { AdminService } from './admin.service';

describe('AdminService', () => {
  let service: AdminService;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    service = TestBed.inject(AdminService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('turns an account off and on, and reads the help feedback', () => {
    service.setDisabled(4, true).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/admin/accounts/4/disable')).request.method).toBe('POST');
    service.setDisabled(4, false).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/admin/accounts/4/enable')).request.method).toBe('POST');
    service.helpFeedback().subscribe();
    http.expectOne(call => call.url.endsWith('/admin/help-feedback')).flush([]);
  });

  it('reads the reports and decides them, a held post, comment or review published or rejected', () => {
    service.reportsDashboard().subscribe();
    expect(http.expectOne(call => call.url.endsWith('/admin/network/reports/dashboard')).request.params.get('days')).toBe('90');
    service.reportsDashboard(30).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/admin/network/reports/dashboard')).request.params.get('days')).toBe('30');
    service.reports().subscribe();
    expect(http.expectOne(call => call.url.endsWith('/admin/network/reports')).request.method).toBe('GET');

    service.decide(7, 'SUSPENDED' as never, 'Spam répété', 14).subscribe();
    const decided = http.expectOne(call => call.url.endsWith('/admin/network/reports/7'));
    expect(decided.request.method).toBe('PUT');
    expect(decided.request.body).toEqual({ outcome: 'SUSPENDED', note: 'Spam répété', days: 14 });

    service.release(8, false).subscribe();
    const released = http.expectOne(call => call.url.endsWith('/admin/network/held/8'));
    expect(released.request.params.get('publish')).toBe('false');

    service.releaseReview(9, true).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/admin/network/held-reviews/9')).request.body).toEqual({ publish: true, text: null });
    service.releaseReview(9, true, 'Délais de paiement longs.').subscribe();
    expect(http.expectOne(call => call.url.endsWith('/admin/network/held-reviews/9')).request.body)
      .toEqual({ publish: true, text: 'Délais de paiement longs.' });
  });

  it('reads the help feedback and the reports\' dashboard beside the page, silently', () => {
    service.helpFeedback().subscribe();
    expect(http.expectOne(call => call.url.endsWith('/admin/help-feedback')).request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    service.reportsDashboard(30).subscribe();
    const dashboard = http.expectOne(call => call.url.endsWith('/admin/network/reports/dashboard'));
    expect(dashboard.request.params.get('days')).toBe('30');
    expect(dashboard.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
  });

  it('calls overview, account filters, security actions, AI spend, features, offer sites, and sanctions', () => {
    service.overview().subscribe();
    expect(http.expectOne(c => c.url.endsWith('/admin/overview')).request.method).toBe('GET');

    service.accounts('alice', 0, 'all').subscribe();
    const allReq = http.expectOne(c => c.url.endsWith('/admin/accounts'));
    expect(allReq.request.params.has('status')).toBeFalse();

    service.accounts('bob', 2, 'disabled' as never).subscribe();
    const filteredReq = http.expectOne(c => c.url.endsWith('/admin/accounts'));
    expect(filteredReq.request.params.get('status')).toBe('disabled');
    expect(filteredReq.request.params.get('page')).toBe('2');

    service.forceSignOut(4).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/admin/accounts/4/sign-out')).request.method).toBe('POST');
    service.resetTwoFactor(4).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/admin/accounts/4/reset-2fa')).request.method).toBe('POST');
    service.resendVerification(4).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/admin/accounts/4/resend-verification')).request.method).toBe('POST');

    service.aiSpend().subscribe();
    expect(http.expectOne(c => c.url.endsWith('/admin/ai-spend')).request.params.has('month')).toBeFalse();
    service.aiSpend('2026-11').subscribe();
    expect(http.expectOne(c => c.url.endsWith('/admin/ai-spend')).request.params.get('month')).toBe('2026-11');

    service.offerSites().subscribe();
    expect(http.expectOne(c => c.url.endsWith('/admin/offer-sites')).request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    service.features().subscribe();
    expect(http.expectOne(c => c.url.endsWith('/admin/features')).request.method).toBe('GET');
    service.setFeature('AI' as never, false).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/admin/features/AI')).request.body).toEqual({ enabled: false });
    service.sanctioned().subscribe();
    expect(http.expectOne(c => c.url.endsWith('/admin/network/sanctioned')).request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    service.liftSanction(9).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/admin/network/sanctioned/9')).request.method).toBe('DELETE');

    service.setDisabled(1, true, 4).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/admin/accounts/1/disable') && c.params.get('version') === '4').request.method).toBe('POST');
    service.forceSignOut(1, 5).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/admin/accounts/1/sign-out') && c.params.get('version') === '5').request.method).toBe('POST');
    service.resetTwoFactor(1, 6).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/admin/accounts/1/reset-2fa') && c.params.get('version') === '6').request.method).toBe('POST');
    service.decide(7, 'REMOVED' as never, 'Spam', null, 3).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/admin/network/reports/7')).request.body).toEqual({ outcome: 'REMOVED', note: 'Spam', days: null, version: 3 });
    service.release(8, true, 4).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/admin/network/held/8') && c.params.get('version') === '4').request.params.get('publish')).toBe('true');
    service.releaseReview(9, true, 'Clean', undefined, 5).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/admin/network/held-reviews/9')).request.body).toEqual({ publish: true, text: 'Clean', version: 5 });
    service.liftSanction(9, 2).subscribe();
    expect(http.expectOne(c => c.url.endsWith('/admin/network/sanctioned/9') && c.params.get('version') === '2').request.method).toBe('DELETE');
  });
});
