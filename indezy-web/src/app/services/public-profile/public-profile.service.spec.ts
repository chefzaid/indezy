import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';

import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { PublicProfileService } from './public-profile.service';

describe('PublicProfileService', () => {
  it('reads and saves the settings, and reads a shown profile, the page telling its failure', () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const service = TestBed.inject(PublicProfileService);
    const http = TestBed.inject(HttpTestingController);

    service.settings().subscribe();
    expect(http.expectOne(call => call.url.endsWith('/users/public-profile')).request.method).toBe('GET');
    service.save({ enabled: true, slug: 'ada' }).subscribe();
    const saved = http.expectOne(call => call.url.endsWith('/users/public-profile') && call.method === 'PUT');
    expect(saved.request.body).toEqual({ enabled: true, slug: 'ada' });
    service.view('ada lovelace').subscribe();
    const viewed = http.expectOne(call => call.url.endsWith('/public/profiles/ada%20lovelace'));
    expect(viewed.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    http.verify();
  });
});
