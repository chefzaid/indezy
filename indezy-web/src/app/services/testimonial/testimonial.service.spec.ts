import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { TESTIMONIAL_TOKEN_HEADER, TestimonialService } from './testimonial.service';

describe('TestimonialService', () => {
  it('asks, lists, changes and deletes testimonials, and sends the link token in a header', () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const service = TestBed.inject(TestimonialService);
    const http = TestBed.inject(HttpTestingController);
    service.list().subscribe();
    http.expectOne(call => call.method === 'GET' && call.url.endsWith('/testimonials'));
    service.request({ contactId: 7 }).subscribe();
    expect(http.expectOne(call => call.method === 'POST' && call.url.endsWith('/testimonials')).request.body)
      .toEqual({ contactId: 7 });
    service.setStatus(3, 'APPROVED').subscribe();
    expect(http.expectOne(call => call.url.endsWith('/testimonials/3/status')).request.body).toEqual({ status: 'APPROVED' });
    service.delete(3).subscribe();
    http.expectOne(call => call.method === 'DELETE' && call.url.endsWith('/testimonials/3'));
    service.open('t').subscribe();
    const opened = http.expectOne(call => call.method === 'GET' && call.url.endsWith('/public/testimonials'));
    expect(opened.request.headers.get(TESTIMONIAL_TOKEN_HEADER)).toBe('t');
    // The page says itself that the link could not be read.
    expect(opened.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    service.answer('t', { authorName: 'Léa', text: 'x'.repeat(20), consent: true }).subscribe();
    expect(http.expectOne(call => call.method === 'POST' && call.url.endsWith('/public/testimonials')).request.headers
      .get(TESTIMONIAL_TOKEN_HEADER)).toBe('t');

    service.importRecommendation({ authorName: 'Bob', authorTitle: 'CTO', text: 'Great delivery!' }).subscribe();
    expect(http.expectOne(call => call.method === 'POST' && call.url.endsWith('/testimonials/import')).request.body)
      .toEqual({ authorName: 'Bob', authorTitle: 'CTO', text: 'Great delivery!' });
    service.setStatus(3, 'HIDDEN', 5).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/testimonials/3/status')).request.body).toEqual({ status: 'HIDDEN', version: 5 });
    service.renew(3).subscribe();
    expect(http.expectOne(call => call.method === 'POST' && call.url.endsWith('/testimonials/3/renew')).request.method).toBe('POST');
    http.verify();
  });
});
