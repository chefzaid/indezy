import { HttpErrorResponse, provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';

import { AccountSecurityService } from './services/account-security/account-security.service';
import { AiService } from './services/ai/ai.service';
import { BookingService } from './services/booking/booking.service';
import { RecurringExpenseService } from './services/expense/recurring-expense.service';
import { ExternalBenchmarksService } from './services/external-benchmarks/external-benchmarks.service';
import { NetworkCommunitiesService } from './services/network/network-communities.service';
import { NetworkMessagesService } from './services/network/network-messages.service';
import { NetworkService } from './services/network/network.service';
import { WebPushService } from './services/push/web-push.service';
import { UserManagementService } from './services/user-management/user-management.service';
import { verificationErrorKey } from './components/profile/network/profile-network.component';

describe('Pass 21 Frontend @Version Parity & Unsubscribe Sync', () => {
  let http: HttpTestingController;
  let users: UserManagementService;
  let network: NetworkService;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()]
    });
    http = TestBed.inject(HttpTestingController);
    users = TestBed.inject(UserManagementService);
    network = TestBed.inject(NetworkService);
  });

  afterEach(() => http.verify());

  it('invalidates shared NetworkMember version when unsubscribing from all emails', () => {
    network.syncMemberVersion(7);
    expect(network.resolveMemberVersion(7)).toBe(7);

    users.unsubscribeAllEmails().subscribe();
    const req = http.expectOne(r => r.url.endsWith('/users/notifications/unsubscribe-all') && r.method === 'POST');
    req.flush({ weeklyReports: false, version: 12 });

    expect(users.currentUserVersion()).toBe(12);
    expect(network.resolveMemberVersion(7)).toBeUndefined();
  });

  it('sends optional ?version= on Pass 20 versioned endpoints and clears User version on 409/rapid push toggles', () => {
    const security = TestBed.inject(AccountSecurityService);
    const messages = TestBed.inject(NetworkMessagesService);
    const communities = TestBed.inject(NetworkCommunitiesService);
    const booking = TestBed.inject(BookingService);
    const ai = TestBed.inject(AiService);
    const recurring = TestBed.inject(RecurringExpenseService);
    const push = TestBed.inject(WebPushService);
    const benchmarks = TestBed.inject(ExternalBenchmarksService);

    security.revokeApiToken(5, 2).subscribe();
    http.expectOne(r => r.url.endsWith('/users/api-tokens/5') && r.params.get('version') === '2').flush(null);

    messages.remove(9, 4).subscribe();
    http.expectOne(r => r.url.endsWith('/network/messages/9') && r.params.get('version') === '4').flush({});

    messages.addMembers(3, ['alice'], 6).subscribe();
    http.expectOne(r => r.url.endsWith('/network/groups/3/members') && r.params.get('version') === '6').flush({});

    messages.removeMember(3, 'alice', 6).subscribe();
    http.expectOne(r => r.url.endsWith('/network/groups/3/members/alice') && r.params.get('version') === '6').flush({});

    communities.removeMember('java', 'bob', 8).subscribe();
    http.expectOne(r => r.url.endsWith('/network/communities/java/members/bob') && r.params.get('version') === '8').flush(null);

    booking.renewCalendarFeedToken(11).subscribe();
    http.expectOne(r => r.url.endsWith('/calendar/feed-token/renew') && r.params.get('version') === '11').flush({ token: 't', version: 12 });

    benchmarks.saveSnapshot(4, { source: 'GLASSDOOR', overallRating: 4.2, version: 3 }).subscribe();
    const snapReq = http.expectOne(r => r.url.endsWith('/clients/4/external-benchmarks/snapshot') && r.method === 'PUT');
    expect(snapReq.request.body.version).toBe(3);
    snapReq.flush({});

    // Inbox watcher & forwarding address send resolved User version and invalidate on 409
    users.syncUserVersion(15);
    ai.renewInboxAddress().subscribe({ error: () => undefined });
    http.expectOne(r => r.url.endsWith('/ai/inbox-watcher/address') && r.params.get('version') === '15')
      .flush('conflict', { status: 409, statusText: 'Conflict' });
    expect(users.currentUserVersion()).toBeUndefined();

    users.syncUserVersion(16);
    ai.disableInboxAddress().subscribe();
    http.expectOne(r => r.url.endsWith('/ai/inbox-watcher/address') && r.method === 'DELETE' && r.params.get('version') === '16').flush({});
    expect(users.currentUserVersion()).toBeUndefined();

    users.syncUserVersion(17);
    recurring.rotateForwardingAddress().subscribe({ error: () => undefined });
    http.expectOne(r => r.url.endsWith('/expenses/forwarding-address/rotate') && r.params.get('version') === '17')
      .flush('conflict', { status: 409, statusText: 'Conflict' });
    expect(users.currentUserVersion()).toBeUndefined();

    // Rapid concurrent WebPushService.setEvents invalidates immediately so second request omits stale version
    users.syncUserVersion(20);
    push.setEvents({ INTERVIEWS: true }).subscribe();
    push.setEvents({ OFFERS: false }).subscribe();
    const pushReqs = http.match(r => r.url.endsWith('/push/events') && r.method === 'PUT');
    expect(pushReqs.length).toBe(2);
    expect(pushReqs[0].request.params.get('version')).toBe('20');
    expect(pushReqs[1].request.params.has('version')).toBeFalse();
    pushReqs[0].flush({ INTERVIEWS: true });
    pushReqs[1].flush({ OFFERS: false });
  });

  it('distinguishes optimistic-lock 409 from registry 409 in verificationErrorKey', () => {
    const stale = new HttpErrorResponse({ status: 409, error: { message: 'Record changed meanwhile' } });
    expect(verificationErrorKey(stale)).toBe('errors.recordChangedMeanwhile');
    const noSiret = new HttpErrorResponse({ status: 409, error: { message: 'Add your SIRET first' } });
    expect(verificationErrorKey(noSiret)).toBe('profile.network.verifyErrors.noSiret');
  });
});
