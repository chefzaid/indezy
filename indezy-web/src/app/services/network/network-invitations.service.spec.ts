import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';

import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { NetworkInvitationsService } from './network-invitations.service';

describe('NetworkInvitationsService', () => {
  it("reads who invites from the link's token, the page telling a failure itself, and declines every invitation", () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const service = TestBed.inject(NetworkInvitationsService);
    const http = TestBed.inject(HttpTestingController);

    service.read('tok').subscribe();
    const read = http.expectOne(call => call.method === 'GET' && call.url.endsWith('/public/network-invitations'));
    expect(read.request.headers.get('X-Invitation-Token')).toBe('tok');
    expect(read.request.url).not.toContain('tok');
    expect(read.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    service.decline('tok').subscribe();
    const declined = http.expectOne(call => call.method === 'POST' && call.url.endsWith('/public/network-invitations/decline'));
    expect(declined.request.headers.get('X-Invitation-Token')).toBe('tok');
    http.verify();
  });
});
