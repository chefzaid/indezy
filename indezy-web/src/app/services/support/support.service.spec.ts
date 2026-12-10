import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { environment } from '../../../environments/environment';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { SupportService } from './support.service';

describe('SupportService', () => {
  it('sends, lists, receives and answers requests', () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const service = TestBed.inject(SupportService);
    const http = TestBed.inject(HttpTestingController);
    service.send({ kind: 'QUESTION', subject: 'S', description: 'D', context: null }).subscribe();
    expect(http.expectOne(`${environment.apiUrl}/support/requests`).request.body.kind).toBe('QUESTION');
    service.mine().subscribe();
    http.expectOne(`${environment.apiUrl}/support/requests`).flush([]);
    service.received().subscribe();
    http.expectOne(`${environment.apiUrl}/admin/support/requests`).flush([]);
    service.answer(3, 'Fixed.', true).subscribe();
    const answer = http.expectOne(`${environment.apiUrl}/admin/support/requests/3`);
    expect(answer.request.method).toBe('PUT');
    expect(answer.request.body).toEqual({ answer: 'Fixed.', close: true });
    service.attach(3, new File(['png'], 'a.png')).subscribe();
    expect(http.expectOne(`${environment.apiUrl}/support/requests/3/attachments`).request.body instanceof FormData).toBeTrue();
    service.contact({ email: 'lea@example.org', kind: 'QUESTION', subject: 'S', description: 'D', language: 'EN', website: null }).subscribe();
    const contact = http.expectOne(`${environment.apiUrl}/public/support/requests`);
    expect(contact.request.method).toBe('POST');
    expect(contact.request.body.email).toBe('lea@example.org');
    expect(contact.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    service.file({ id: 9, requestId: 3, fileName: 'a.jpg', contentType: 'image/jpeg', sizeBytes: 1 }).subscribe();
    expect(http.expectOne(`${environment.apiUrl}/support/requests/3/attachments/9`).request.responseType).toBe('blob');
    http.verify();
  });
});
