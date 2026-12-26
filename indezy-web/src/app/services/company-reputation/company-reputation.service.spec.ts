import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { environment } from '../../../environments/environment';
import { CompanyReputationService } from './company-reputation.service';

describe('CompanyReputationService', () => {
  it('calls search, leaderboards, lookup, profile, and addToCrm endpoints', () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const service = TestBed.inject(CompanyReputationService);
    const http = TestBed.inject(HttpTestingController);
    const base = `${environment.apiUrl}/network/companies`;

    service.search().subscribe();
    http.expectOne(base).flush([]);

    service.search({ q: 'Acme', kind: 'ESN', minRating: 4, maxPaymentDays: 45, withReviewsOnly: true }).subscribe();
    http.expectOne(`${base}?q=Acme&kind=ESN&minRating=4&maxPaymentDays=45&withReviewsOnly=true`).flush([]);

    service.leaderboards().subscribe();
    http.expectOne(`${base}/leaderboards`).flush({ fastestPaying: [], topRatedClients: [], mostTransparentEsns: [], redFlagWatchlist: [] });

    service.lookup('Acme', '552100554').subscribe();
    http.expectOne(`${base}/lookup?name=Acme&siren=552100554`).flush(null);

    service.profile('siren:552100554').subscribe();
    http.expectOne(`${base}/siren%3A552100554`).flush({});

    service.addToCrm({ companyName: 'Acme', siren: '552100554', kind: 'CLIENT' }).subscribe();
    const post = http.expectOne(`${base}/add-to-crm`);
    expect(post.request.method).toBe('POST');
    post.flush({ clientId: 10, companyName: 'Acme', created: true });

    http.verify();
  });
});
