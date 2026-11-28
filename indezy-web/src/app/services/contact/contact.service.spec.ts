import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { AuthService } from '../auth/auth.service';
import { ContactService } from './contact.service';

describe('ContactService', () => {
  it('asks for each contact\'s closest CV profile at once', () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(), { provide: AuthService, useValue: {} }] });
    const service = TestBed.inject(ContactService);
    const http = TestBed.inject(HttpTestingController);
    let targets: unknown = null;
    service.targetCvProfiles([1, 2]).subscribe(found => targets = found);
    const request = http.expectOne(call => call.url.endsWith('/contacts/emails/cv-profiles'));
    expect(request.request.params.getAll('contactIds')).toEqual(['1', '2']);
    request.flush([{ contactId: 1, id: 4, name: 'Backend' }]);
    expect(targets).toEqual([{ contactId: 1, id: 4, name: 'Backend' }]);
    http.verify();
  });
});
