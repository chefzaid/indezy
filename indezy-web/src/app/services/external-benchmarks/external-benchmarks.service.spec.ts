import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { environment } from '../../../environments/environment';
import { ExternalBenchmarksService } from './external-benchmarks.service';

describe('ExternalBenchmarksService', () => {
  it('reads, saves, and deletes external benchmarks snapshots', () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const service = TestBed.inject(ExternalBenchmarksService);
    const http = TestBed.inject(HttpTestingController);
    const base = `${environment.apiUrl}/clients/5/external-benchmarks`;

    service.get(5).subscribe();
    http.expectOne(base).flush({});

    const req = { source: 'GLASSDOOR', overallRating: 3.8, reviewCount: 120 };
    service.saveSnapshot(5, req).subscribe();
    const put = http.expectOne(`${base}/snapshot`);
    expect(put.request.method).toBe('PUT');
    expect(put.request.body).toEqual(req);
    put.flush({});

    service.deleteSnapshot(5).subscribe();
    expect(http.expectOne(`${base}/snapshot?source=GLASSDOOR`).request.method).toBe('DELETE');
    http.verify();
  });
});
