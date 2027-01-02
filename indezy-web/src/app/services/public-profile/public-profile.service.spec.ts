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

    // Non-409 error leaves user version intact
    users.syncUserVersion(9);
    service.save({ enabled: true, slug: 'ada' }).subscribe({ error: () => undefined });
    const req9 = http.expectOne(call => call.url.endsWith('/users/public-profile') && call.method === 'PUT');
    expect(req9.request.body).toEqual({ enabled: true, slug: 'ada', version: 9 });
    req9.flush('boom', { status: 500, statusText: 'Server Error' });
    expect(users.currentUserVersion()).toBe(9);

    service.view('ada lovelace').subscribe();
    const viewed = http.expectOne(call => call.url.endsWith('/public/profiles/ada%20lovelace'));
    expect(viewed.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    http.verify();
  });

  it('works when UserManagementService is not provided (optional DI branch)', () => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), { provide: UserManagementService, useValue: null }]
    });
    const service = TestBed.inject(PublicProfileService);
    const http = TestBed.inject(HttpTestingController);
    service.save({ enabled: true, slug: 'ada', version: 3 }).subscribe();
    const req = http.expectOne(call => call.url.endsWith('/users/public-profile') && call.method === 'PUT');
    expect(req.request.body).toEqual({ enabled: true, slug: 'ada', version: 3 });
    req.flush({ enabled: true, slug: 'ada', version: 4 });
    http.verify();
  });
});
