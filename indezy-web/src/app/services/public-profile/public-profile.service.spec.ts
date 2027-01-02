import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';

import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { UserManagementService } from '../user-management/user-management.service';
import { PublicProfileService } from './public-profile.service';

describe('PublicProfileService', () => {
  it('reads and saves the settings, strips stale version after invalidation, and reads a shown profile', () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const service = TestBed.inject(PublicProfileService);
    const users = TestBed.inject(UserManagementService);
    const http = TestBed.inject(HttpTestingController);

    service.settings().subscribe();
    expect(http.expectOne(call => call.url.endsWith('/users/public-profile')).request.method).toBe('GET');
    service.save({ enabled: true, slug: 'ada' }).subscribe();
    const saved = http.expectOne(call => call.url.endsWith('/users/public-profile') && call.method === 'PUT');
    expect(saved.request.body).toEqual({ enabled: true, slug: 'ada' });
    saved.flush({ enabled: true, slug: 'ada', version: 4 });

    users.syncUserVersion(null);
    service.save({ enabled: false, slug: 'ada', version: 4 }).subscribe();
    const stripped = http.expectOne(call => call.url.endsWith('/users/public-profile') && call.method === 'PUT');
    expect(stripped.request.body).toEqual({ enabled: false, slug: 'ada' });
    expect('version' in stripped.request.body).toBeFalse();
    stripped.flush({ enabled: false, slug: 'ada', version: 6 });

    service.save({ enabled: true, slug: 'ada' }).subscribe({ error: () => undefined });
    http.expectOne(call => call.url.endsWith('/users/public-profile') && call.method === 'PUT')
      .flush('conflict', { status: 409, statusText: 'Conflict' });
    expect(users.currentUserVersion()).toBeUndefined();

    service.view('ada lovelace').subscribe();
    const viewed = http.expectOne(call => call.url.endsWith('/public/profiles/ada%20lovelace'));
    expect(viewed.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    http.verify();
  });
});
