import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { environment } from '../../../environments/environment';
import { WebhookService } from './webhook.service';

describe('WebhookService', () => {
  const api = `${environment.apiUrl}/users/webhooks`;
  let service: WebhookService;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    service = TestBed.inject(WebhookService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('lists, manages, pings, retries deliveries, and rotates secrets for webhooks', () => {
    service.list().subscribe();
    expect(http.expectOne(api).request.method).toBe('GET');

    const write = { url: 'https://hooks.example.test', events: ['INVOICE_PAID' as const], active: true };
    service.create(write).subscribe();
    expect(http.expectOne(api).request.method).toBe('POST');

    service.update(2, write).subscribe();
    expect(http.expectOne(`${api}/2`).request.method).toBe('PUT');

    service.delete(2).subscribe();
    expect(http.expectOne(`${api}/2`).request.method).toBe('DELETE');

    service.ping(2).subscribe();
    expect(http.expectOne(`${api}/2/ping`).request.method).toBe('POST');

    service.deliveries(2).subscribe();
    expect(http.expectOne(`${api}/2/deliveries`).request.method).toBe('GET');

    service.retryDelivery(2, 11).subscribe();
    expect(http.expectOne(`${api}/2/deliveries/11/retry`).request.method).toBe('POST');

    service.retryDelivery(2, 11, 7).subscribe();
    expect(http.expectOne(`${api}/2/deliveries/11/retry?version=7`).request.method).toBe('POST');

    service.rotateSecret(2).subscribe();
    expect(http.expectOne(`${api}/2/rotate-secret`).request.method).toBe('POST');

    service.rotateSecret(2, 8).subscribe();
    expect(http.expectOne(`${api}/2/rotate-secret?version=8`).request.method).toBe('POST');
  });
});
