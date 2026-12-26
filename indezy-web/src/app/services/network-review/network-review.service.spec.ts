import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';

import { environment } from '../../../environments/environment';
import { NetworkReviewService } from './network-review.service';

describe('NetworkReviewService', () => {
  it('reads, filters, writes, deletes, votes helpful and fetches nudges', () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const service = TestBed.inject(NetworkReviewService);
    const http = TestBed.inject(HttpTestingController);
    const base = `${environment.apiUrl}/network/reviews`;
    const url = `${base}/client/3`;

    service.company(3).subscribe();
    http.expectOne(url).flush({});

    service.company(3, { track: 'INTERVIEW', verifiedOnly: true, sort: 'HELPFUL' }).subscribe();
    http.expectOne(`${url}?track=INTERVIEW&verifiedOnly=true&sort=HELPFUL`).flush({});

    const draft = { paymentRating: 2, processRating: 4, rateRating: 3, text: 'Paid at 45 days, process quick.' };
    service.write(3, draft).subscribe();
    const written = http.expectOne(url);
    expect(written.request.method).toBe('PUT');
    expect(written.request.body).toEqual(draft);
    written.flush({});

    service.delete(3).subscribe();
    expect(http.expectOne(url).request.method).toBe('DELETE');

    service.delete(3, 'INTERVIEW').subscribe();
    expect(http.expectOne(`${url}?track=INTERVIEW`).request.method).toBe('DELETE');

    service.toggleHelpful(12).subscribe();
    expect(http.expectOne(`${base}/12/helpful`).request.method).toBe('POST');

    service.nudges().subscribe();
    expect(http.expectOne(`${base}/nudges`).request.method).toBe('GET');

    http.verify();
  });
});
