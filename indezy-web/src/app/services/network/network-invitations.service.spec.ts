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
    service.list().subscribe();
    http.expectOne(call => call.method === 'GET' && call.url.endsWith('/network/invitations')).flush([]);
    service.standing(5).subscribe();
    const standing = http.expectOne(call => call.method === 'GET' && call.url.endsWith('/network/invitations/contacts/5'));
    expect(standing.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    standing.flush({});
    service.invite(5).subscribe();
    http.expectOne(call => call.method === 'POST' && call.url.endsWith('/network/invitations/contacts/5')).flush({});
    service.resend(9).subscribe();
    http.expectOne(call => call.method === 'POST' && call.url.endsWith('/network/invitations/9/resend')).flush({});
    service.resend(9, 4).subscribe();
    const versioned = http.expectOne(call => call.method === 'POST' && call.url.endsWith('/network/invitations/9/resend'));
    expect(versioned.request.params.get('version')).toBe('4');
    versioned.flush({});
    service.cancel(9).subscribe();
    http.expectOne(call => call.method === 'DELETE' && call.url.endsWith('/network/invitations/9')).flush(null);
    http.verify();
  });
});
