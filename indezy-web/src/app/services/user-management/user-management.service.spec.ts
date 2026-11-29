import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';

import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { UserManagementService } from './user-management.service';

describe('UserManagementService', () => {
  let service: UserManagementService;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    service = TestBed.inject(UserManagementService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('reads the preferences and the notification settings silently only when read in the background', () => {
    service.getUserPreferences(true).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/users/preferences')).request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    service.getUserPreferences().subscribe();
    expect(http.expectOne(call => call.url.endsWith('/users/preferences')).request.context.get(SILENT_HTTP_ERRORS)).toBeFalse();
    service.getNotificationSettings(true).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/users/notifications')).request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    service.getNotificationSettings().subscribe();
    expect(http.expectOne(call => call.url.endsWith('/users/notifications')).request.context.get(SILENT_HTTP_ERRORS)).toBeFalse();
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
});
