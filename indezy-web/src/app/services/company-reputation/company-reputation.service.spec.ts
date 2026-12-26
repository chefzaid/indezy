import { TestBed } from '@angular/core/testing';
import { HttpClient, provideHttpClient } from '@angular/common/http';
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

    service.aiSummary('siren:552100554').subscribe();
    const aiPost = http.expectOne(`${base}/siren%3A552100554/ai-summary`);
    expect(aiPost.request.method).toBe('POST');
    aiPost.flush({ eligible: true, aiGenerated: false, reviewCount: 3, strengths: [], watchOuts: [], cdiVsFreelanceTakeaway: null, interviewQuestions: [] });

    service.watchlist().subscribe();
    http.expectOne(`${base}/watchlist`).flush([]);

    service.watch({ companyKey: 'siren:552100554', companyName: 'Acme', siren: '552100554', kind: 'CLIENT' }).subscribe();
    const watchPost = http.expectOne(`${base}/watchlist`);
    expect(watchPost.request.method).toBe('POST');
    watchPost.flush({ companyKey: 'siren:552100554', companyName: 'Acme', siren: '552100554', kind: 'CLIENT', watchedAt: '', summary: null });

    service.unwatch('siren:552100554').subscribe();
    const unwatchDel = http.expectOne(`${base}/watchlist/siren%3A552100554`);
    expect(unwatchDel.request.method).toBe('DELETE');
    unwatchDel.flush(null);

    let emptyResult: unknown = 'unset';
    service.lookupCached('', '').subscribe(v => {
      emptyResult = v;
    });
    expect(emptyResult).toBeNull();

    let first: unknown;
    let second: unknown;
    service.lookupCached('Acme', null).subscribe(v => {
      first = v;
    });
    service.lookupCached(' acme ', null).subscribe(v => {
      second = v;
    });
    http.expectOne(`${base}/lookup?name=Acme`).flush({ companyKey: 'name:acme', companyName: 'Acme' });
    expect(first).toEqual(second);

    let errResult: unknown = 'unset';
    service.lookupCached('Broken', null).subscribe(v => {
      errResult = v;
    });
    http.expectOne(`${base}/lookup?name=Broken`).flush('err', { status: 500, statusText: 'Err' });
    expect(errResult).toBeNull();

    service.clearCache();
    service.lookupCached(null, '552100554').subscribe();
    http.expectOne(`${base}/lookup?siren=552100554`).flush(null);

    // Exercise 250-entry cache eviction
    for (let i = 0; i < 252; i++) {
      service.lookupCached(`Co${i}`, null).subscribe();
      http.expectOne(`${base}/lookup?name=Co${i}`).flush(null);
    }

    http.verify();
  });

  it('degrades gracefully when HttpClient is not provided', () => {
    TestBed.configureTestingModule({ providers: [{ provide: HttpClient, useValue: null }] });
    const service = TestBed.inject(CompanyReputationService);
    let value: unknown = 'unset';
    service.lookupCached('Acme').subscribe(v => {
      value = v;
    });
    expect(value).toBeNull();
  });
});
