import { TestBed } from '@angular/core/testing';
import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';

import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { UserManagementService } from './user-management.service';
import { sharedReadsInterceptor } from '../shared-reads/shared-reads.interceptor';

describe('UserManagementService', () => {
  let service: UserManagementService;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(withInterceptors([sharedReadsInterceptor])), provideHttpClientTesting()] });
    service = TestBed.inject(UserManagementService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('reads the preferences and the notification settings quietly, once for the shell and the page together', () => {
    service.getUserPreferences().subscribe();
    service.getUserPreferences().subscribe();
    expect(http.expectOne(call => call.url.endsWith('/users/preferences')).request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    service.getNotificationSettings().subscribe();
    service.getNotificationSettings().subscribe();
    expect(http.expectOne(call => call.url.endsWith('/users/notifications')).request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
  });

  it('shares the preferences read at once by the parts of a page, read again once saved or failed', () => {
    const read = () => http.match(call => call.url.endsWith('/users/preferences') && call.method === 'GET');
    let seen = 0;
    service.getUserPreferences().subscribe(() => seen++);
    service.getUserPreferences().subscribe(() => seen++);
    const first = read();
    expect(first.length).toBe(1);
    first[0].flush({ theme: 'dark' });
    expect(seen).toBe(2);

    service.updateUserPreferences({ theme: 'light' }).subscribe();
    http.expectOne(call => call.method === 'PUT').flush({ theme: 'light' });
    service.getUserPreferences().subscribe({ error: () => undefined });
    const again = read();
    expect(again.length).toBe(1);
    again[0].flush('down', { status: 500, statusText: 'Server Error' });

    service.getUserPreferences().subscribe({ error: () => undefined });
    expect(read().length).toBe(1);
  });

  it('sends a CV or a LinkedIn archive to be read into the profile, and asks for the account\'s data', () => {
    const cv = new File(['cv'], 'cv.pdf', { type: 'application/pdf' });
    service.cvImport(cv).subscribe();
    const read = http.expectOne(call => call.url.endsWith('/users/profile-import/cv'));
    expect((read.request.body as FormData).get('file')).toBe(cv);
    const archive = new File(['zip'], 'linkedin.zip', { type: 'application/zip' });
    service.linkedInImport(archive).subscribe();
    expect((http.expectOne(call => call.url.endsWith('/users/profile-import/linkedin')).request.body as FormData).get('file')).toBe(archive);
    service.exportUserData().subscribe();
    expect(http.expectOne(call => call.url.endsWith('/users/export')).request.responseType).toBe('blob');
  });

  it('downloads the dossier as a PDF, or as Word when asked', () => {
    service.downloadDossier('ANONYMOUS', 'EN').subscribe();
    const pdf = http.expectOne(call => call.url.endsWith('/users/dossier'));
    expect(pdf.request.params.get('layout')).toBe('ANONYMOUS');
    expect(pdf.request.params.get('language')).toBe('EN');
    expect(pdf.request.params.has('format')).toBeFalse();
    expect(pdf.request.responseType).toBe('blob');
    service.downloadDossier('NAMED', 'FR', 'DOCX').subscribe();
    expect(http.expectOne(call => call.url.endsWith('/users/dossier') && call.params.get('format') === 'DOCX').request.params.get('layout'))
      .toBe('NAMED');
  });

  it('reads the security settings silently, two-factor shown off when they cannot be read', () => {
    service.getSecuritySettings().subscribe();
    expect(http.expectOne(call => call.url.endsWith('/users/security')).request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
  });

  it('reads the profile, silently beside a page that does without it', () => {
    service.getUserProfile().subscribe();
    expect(http.expectOne(call => call.url.endsWith('/users/profile')).request.context.get(SILENT_HTTP_ERRORS)).toBeFalse();
    service.getUserProfile(true).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/users/profile')).request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
  });

  it('reads storage usage silently from /users/storage', () => {
    service.getStorageUsage().subscribe();
    const req = http.expectOne(call => call.url.endsWith('/users/storage'));
    expect(req.request.method).toBe('GET');
    expect(req.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
  });

  it('sends a test digest and unsubscribes from all notification emails', () => {
    service.sendTestDigest().subscribe();
    http.expectOne(call => call.method === 'POST' && call.url.endsWith('/users/notifications/test-digest')).flush(null);

    service.unsubscribeAllEmails().subscribe();
    http.expectOne(call => call.method === 'POST' && call.url.endsWith('/users/notifications/unsubscribe-all')).flush({});
  });

  it('tracks and forwards the latest User @Version across profile, preferences and notifications', () => {
    service.getUserProfile().subscribe();
    http.expectOne(call => call.url.endsWith('/users/profile')).flush({ id: 1, version: 4 });
    expect(service.currentUserVersion()).toBe(4);

    service.updateUserPreferences({ theme: 'dark' }).subscribe();
    const prefReq = http.expectOne(call => call.method === 'PUT' && call.url.endsWith('/users/preferences'));
    expect(prefReq.request.body).toEqual({ theme: 'dark', version: 4 });
    prefReq.flush({ theme: 'dark', version: 5 });
    expect(service.currentUserVersion()).toBe(5);

    service.updateNotificationSettings({ weeklyReports: false }).subscribe();
    const notifReq = http.expectOne(call => call.method === 'PUT' && call.url.endsWith('/users/notifications'));
    expect(notifReq.request.body).toEqual({ weeklyReports: false, version: 5 });
    notifReq.flush({ weeklyReports: false, version: 6 });
    expect(service.currentUserVersion()).toBe(6);

    service.updateUserProfile({ firstName: 'Lea' }).subscribe();
    const profReq = http.expectOne(call => call.method === 'PUT' && call.url.endsWith('/users/profile'));
    expect(profReq.request.body).toEqual({ firstName: 'Lea', version: 6 });
    profReq.flush({ id: 1, firstName: 'Lea', version: 7 });
    expect(service.currentUserVersion()).toBe(7);

    service.syncUserVersion(null);
    expect(service.currentUserVersion()).toBeUndefined();
  });

  it('invalidates cached User @Version after non-version-returning User mutations', () => {
    service.syncUserVersion(9);
    service.uploadAvatar(new Blob(['img'])).subscribe();
    http.expectOne(call => call.method === 'POST' && call.url.endsWith('/users/avatar')).flush('data:image/jpeg;base64,a');
    expect(service.currentUserVersion()).toBeUndefined();

    service.syncUserVersion(10);
    service.changePassword({ currentPassword: 'a', newPassword: 'b', confirmPassword: 'b' }).subscribe();
    http.expectOne(call => call.method === 'POST' && call.url.endsWith('/users/change-password')).flush(true);
    expect(service.currentUserVersion()).toBeUndefined();

    service.syncUserVersion(11);
    service.enableTwoFactor().subscribe();
    http.expectOne(call => call.method === 'POST' && call.url.endsWith('/users/security/2fa/enable')).flush({ secret: 'S', otpauthUri: 'otpauth://x' });
    expect(service.currentUserVersion()).toBeUndefined();

    service.syncUserVersion(12);
    service.verifyTwoFactor('123456').subscribe();
    http.expectOne(call => call.method === 'POST' && call.url.endsWith('/users/security/2fa/verify')).flush(true);
    expect(service.currentUserVersion()).toBeUndefined();

    service.syncUserVersion(13);
    service.disableTwoFactor('123456').subscribe();
    http.expectOne(call => call.method === 'POST' && call.url.endsWith('/users/security/2fa/disable')).flush(true);
    expect(service.currentUserVersion()).toBeUndefined();
    expect(service.resolveUserVersion(13)).toBeUndefined();

    service.syncUserVersion(14);
    expect(service.resolveUserVersion(13)).toBe(14);
  });

  it('uses localFallback in resolveUserVersion only before an invalidation', () => {
    expect(service.resolveUserVersion(5)).toBe(5);
    service.syncUserVersion(null);
    expect(service.resolveUserVersion(5)).toBeUndefined();
    service.syncUserVersion(8);
    expect(service.resolveUserVersion(5)).toBe(8);
  });

  it('strips stale caller version after invalidation and upgrades to latestUserVersion when newer', () => {
    service.syncUserVersion(null);
    service.updateUserProfile({ firstName: 'Ada', version: 3 }).subscribe();
    const stripped = http.expectOne(call => call.method === 'PUT' && call.url.endsWith('/users/profile'));
    expect(stripped.request.body).toEqual({ firstName: 'Ada' });
    expect('version' in stripped.request.body).toBeFalse();
    stripped.flush({ id: 1, firstName: 'Ada', version: 10 });

    service.updateUserPreferences({ theme: 'dark', version: 3 }).subscribe();
    const upgraded = http.expectOne(call => call.method === 'PUT' && call.url.endsWith('/users/preferences'));
    expect(upgraded.request.body).toEqual({ theme: 'dark', version: 10 });
    upgraded.flush({ theme: 'dark', version: 11 });
  });

  it('invalidates cached User @Version on 409 conflict errors', () => {
    service.syncUserVersion(12);
    service.updateUserProfile({ firstName: 'Ada' }).subscribe({ error: () => undefined });
    http.expectOne(call => call.method === 'PUT' && call.url.endsWith('/users/profile'))
      .flush('conflict', { status: 409, statusText: 'Conflict' });
    expect(service.currentUserVersion()).toBeUndefined();

    service.syncUserVersion(13);
    service.updateUserPreferences({ theme: 'dark' }).subscribe({ error: () => undefined });
    http.expectOne(call => call.method === 'PUT' && call.url.endsWith('/users/preferences'))
      .flush('conflict', { status: 409, statusText: 'Conflict' });
    expect(service.currentUserVersion()).toBeUndefined();

    service.syncUserVersion(14);
    service.updateNotificationSettings({ weeklyReports: true }).subscribe({ error: () => undefined });
    http.expectOne(call => call.method === 'PUT' && call.url.endsWith('/users/notifications'))
      .flush('conflict', { status: 409, statusText: 'Conflict' });
    expect(service.currentUserVersion()).toBeUndefined();
  });
});
