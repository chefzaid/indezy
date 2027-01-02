import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { environment } from '../environments/environment';
import { AccountSecurityService } from './services/account-security/account-security.service';
import { AiService } from './services/ai/ai.service';
import { BillingService } from './services/billing/billing.service';
import { ContactService } from './services/contact/contact.service';
import { NetworkCommunitiesService } from './services/network/network-communities.service';
import { NetworkMessagesService } from './services/network/network-messages.service';
import { NetworkService } from './services/network/network.service';
import { UserManagementService } from './services/user-management/user-management.service';
import { VoiceCaptureService } from './services/voice-capture/voice-capture.service';
import { VoiceCommitRequest } from './models';

describe('Pass 22 Frontend @Version Parity & Shared Version Invalidation', () => {
  let httpMock: HttpTestingController;
  let network: NetworkService;
  let communities: NetworkCommunitiesService;
  let messages: NetworkMessagesService;
  let users: UserManagementService;
  let ai: AiService;
  let contacts: ContactService;
  let voice: VoiceCaptureService;
  let billing: BillingService;
  let security: AccountSecurityService;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()]
    });
    httpMock = TestBed.inject(HttpTestingController);
    network = TestBed.inject(NetworkService);
    communities = TestBed.inject(NetworkCommunitiesService);
    messages = TestBed.inject(NetworkMessagesService);
    users = TestBed.inject(UserManagementService);
    ai = TestBed.inject(AiService);
    contacts = TestBed.inject(ContactService);
    voice = TestBed.inject(VoiceCaptureService);
    billing = TestBed.inject(BillingService);
    security = TestBed.inject(AccountSecurityService);
  });

  afterEach(() => {
    httpMock.verify();
  });

  it('invalidates cached NetworkMember.@Version when deleting a post directly or via a community', () => {
    network.syncMemberVersion(7);
    expect(network.resolveMemberVersion(7)).toBe(7);

    network.deletePost(42).subscribe();
    const delReq = httpMock.expectOne(`${environment.apiUrl}/network/posts/42`);
    expect(delReq.request.method).toBe('DELETE');
    delReq.flush(null);
    expect(network.resolveMemberVersion(7)).toBeUndefined();

    network.syncMemberVersion(9);
    expect(network.resolveMemberVersion(9)).toBe(9);

    communities.removePost('java', 55).subscribe();
    const commDelReq = httpMock.expectOne(`${environment.apiUrl}/network/communities/java/posts/55`);
    expect(commDelReq.request.method).toBe('DELETE');
    commDelReq.flush(null);
    expect(network.resolveMemberVersion(9)).toBeUndefined();
  });

  it('syncs User.@Version through AiService status, BYOK mutations, approveCv and 409 error paths', () => {
    ai.status().subscribe();
    const statusReq = httpMock.expectOne(`${environment.apiUrl}/ai/status`);
    statusReq.flush({ available: true, reason: null, ownKey: true, model: null, models: {}, spentUsd: 0, limitUsd: 10, userVersion: 4 });
    expect(users.currentUserVersion()).toBe(4);

    ai.setKey('sk-ant-1234', 'claude-sonnet-5-5').subscribe();
    const setKeyReq = httpMock.expectOne(`${environment.apiUrl}/ai/key`);
    expect(setKeyReq.request.body).toEqual({ apiKey: 'sk-ant-1234', model: 'claude-sonnet-5-5', version: 4 });
    setKeyReq.flush({ available: true, reason: null, ownKey: true, model: 'claude-sonnet-5-5', models: {}, spentUsd: 0, limitUsd: 10, userVersion: 5 });
    expect(users.currentUserVersion()).toBe(5);

    ai.setTaskModels({ FIT: 'claude-haiku-5-5' }).subscribe({ error: () => undefined });
    const modelsReq = httpMock.expectOne(`${environment.apiUrl}/ai/key/models`);
    expect(modelsReq.request.body).toEqual({ models: { FIT: 'claude-haiku-5-5' }, version: 5 });
    modelsReq.flush({ message: 'conflict' }, { status: 409, statusText: 'Conflict' });
    expect(users.resolveUserVersion(5)).toBeUndefined();

    users.syncUserVersion(6);
    ai.removeKey().subscribe();
    const rmReq = httpMock.expectOne(`${environment.apiUrl}/ai/key?version=6`);
    expect(rmReq.request.method).toBe('DELETE');
    rmReq.flush({ available: true, reason: null, ownKey: false, model: null, models: {}, spentUsd: 0, limitUsd: 10, userVersion: 7 });
    expect(users.currentUserVersion()).toBe(7);

    ai.approveCv({ headline: 'Architecte', summary: 'Resume', positions: [] }).subscribe({ error: () => undefined });
    const approveReq = httpMock.expectOne(`${environment.apiUrl}/ai/cv/profile`);
    expect(approveReq.request.body).toEqual({ headline: 'Architecte', summary: 'Resume', positions: [], version: 7 });
    approveReq.flush({ message: 'conflict' }, { status: 409, statusText: 'Conflict' });
    expect(users.resolveUserVersion(7)).toBeUndefined();
  });

  it('forwards User.@Version and invalidates on 409 across avatar, password and 2FA endpoints', () => {
    users.syncUserVersion(3);
    users.uploadAvatar(new Blob(['img'], { type: 'image/png' }), 'a.png').subscribe({ error: () => undefined });
    const avReq = httpMock.expectOne(`${environment.apiUrl}/users/avatar?version=3`);
    expect(avReq.request.method).toBe('POST');
    avReq.flush('conflict', { status: 409, statusText: 'Conflict' });
    expect(users.resolveUserVersion(3)).toBeUndefined();

    users.syncUserVersion(4);
    users.changePassword({ currentPassword: 'old', newPassword: 'new', confirmPassword: 'new' }).subscribe();
    const pwReq = httpMock.expectOne(`${environment.apiUrl}/users/change-password`);
    expect(pwReq.request.body).toEqual({ currentPassword: 'old', newPassword: 'new', confirmPassword: 'new', version: 4 });
    pwReq.flush(true);
    expect(users.resolveUserVersion(4)).toBeUndefined();

    users.syncUserVersion(5);
    users.enableTwoFactor().subscribe();
    const enReq = httpMock.expectOne(`${environment.apiUrl}/users/security/2fa/enable?version=5`);
    enReq.flush({ secret: 'ABC', otpauthUri: 'otpauth://totp/test' });
    expect(users.resolveUserVersion(5)).toBeUndefined();

    users.syncUserVersion(6);
    users.verifyTwoFactor('123456').subscribe({ error: () => undefined });
    const verReq = httpMock.expectOne(`${environment.apiUrl}/users/security/2fa/verify`);
    expect(verReq.request.body).toEqual({ code: '123456', version: 6 });
    verReq.flush({}, { status: 409, statusText: 'Conflict' });
    expect(users.resolveUserVersion(6)).toBeUndefined();

    users.syncUserVersion(7);
    users.disableTwoFactor('654321').subscribe();
    const disReq = httpMock.expectOne(`${environment.apiUrl}/users/security/2fa/disable`);
    expect(disReq.request.body).toEqual({ code: '654321', version: 7 });
    disReq.flush(true);
    expect(users.resolveUserVersion(7)).toBeUndefined();
  });

  it('forwards optional @Version across contacts, voice capture, communities, follow requests, messages, billing assets and sessions', () => {
    contacts.link(10, 20, 'Colleague', 2).subscribe();
    const linkReq = httpMock.expectOne(`${environment.apiUrl}/contacts/10/relations`);
    expect(linkReq.request.body).toEqual({ otherId: 20, note: 'Colleague', version: 2 });
    linkReq.flush({ contactId: 10, otherId: 20, otherName: 'Bob', version: 3 });

    const commitPayload = { includeClient: false } as VoiceCommitRequest;
    voice.commit(commitPayload, 8).subscribe();
    const vcReq = httpMock.expectOne(`${environment.apiUrl}/crm/capture-commit?projectVersion=8`);
    expect(vcReq.request.method).toBe('POST');
    vcReq.flush({});

    communities.answer('java', 'alice', true, 4).subscribe();
    const ansReq = httpMock.expectOne(`${environment.apiUrl}/network/communities/java/requests/alice?version=4`);
    expect(ansReq.request.method).toBe('PUT');
    ansReq.flush([]);

    communities.answer('java', 'bob', false, 5).subscribe();
    const decReq = httpMock.expectOne(`${environment.apiUrl}/network/communities/java/requests/bob?version=5`);
    expect(decReq.request.method).toBe('DELETE');
    decReq.flush([]);

    network.answerFollowRequest('claire', true, 3).subscribe();
    const frApprove = httpMock.expectOne(`${environment.apiUrl}/network/follow-requests/claire?version=3`);
    expect(frApprove.request.method).toBe('PUT');
    frApprove.flush([]);

    network.answerFollowRequest('claire', false, 3).subscribe();
    const frDecline = httpMock.expectOne(`${environment.apiUrl}/network/follow-requests/claire?version=3`);
    expect(frDecline.request.method).toBe('DELETE');
    frDecline.flush([]);

    messages.react(99, 'LIKE', 6).subscribe();
    const reactPut = httpMock.expectOne(`${environment.apiUrl}/network/messages/99/reaction?reaction=LIKE&version=6`);
    expect(reactPut.request.method).toBe('PUT');
    reactPut.flush({});

    messages.react(99, null, 7).subscribe();
    const reactDel = httpMock.expectOne(`${environment.apiUrl}/network/messages/99/reaction?version=7`);
    expect(reactDel.request.method).toBe('DELETE');
    reactDel.flush({});

    const file = new File(['x'], 'doc.pdf', { type: 'application/pdf' });
    billing.uploadLogo(file, 1).subscribe();
    httpMock.expectOne(`${environment.apiUrl}/users/billing/logo?version=1`).flush({});
    billing.removeLogo(2).subscribe();
    httpMock.expectOne(`${environment.apiUrl}/users/billing/logo?version=2`).flush({});
    billing.uploadTermsFile(file, 3).subscribe();
    httpMock.expectOne(`${environment.apiUrl}/users/billing/quote-terms-file?version=3`).flush({});
    billing.removeTermsFile(4).subscribe();
    httpMock.expectOne(`${environment.apiUrl}/users/billing/quote-terms-file?version=4`).flush({});
    billing.uploadFont(file, null, 5).subscribe();
    httpMock.expectOne(`${environment.apiUrl}/users/billing/font?version=5`).flush({});
    billing.removeFont(6).subscribe();
    httpMock.expectOne(`${environment.apiUrl}/users/billing/font?version=6`).flush({});
    billing.uploadLetterhead(file, 7).subscribe();
    httpMock.expectOne(`${environment.apiUrl}/users/billing/letterhead?version=7`).flush({});
    billing.removeLetterhead(8).subscribe();
    httpMock.expectOne(`${environment.apiUrl}/users/billing/letterhead?version=8`).flush({});

    security.end(14, 9).subscribe();
    const endReq = httpMock.expectOne(`${environment.apiUrl}/users/sessions/14?version=9`);
    expect(endReq.request.method).toBe('DELETE');
    endReq.flush(null);
  });
});
