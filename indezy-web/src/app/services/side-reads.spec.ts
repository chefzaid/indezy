import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Observable } from 'rxjs';

import { SILENT_HTTP_ERRORS } from '../interceptors/error.interceptor';
import { AiService } from './ai/ai.service';
import { AuthService } from './auth/auth.service';
import { BillingService } from './billing/billing.service';
import { ClientService } from './client/client.service';
import { CommuteService } from './commute/commute.service';
import { ContactService } from './contact/contact.service';
import { CvProfileService } from './cv-profile/cv-profile.service';
import { InvoiceService } from './invoice/invoice.service';
import { NetworkService } from './network/network.service';
import { OfferService } from './offer/offer.service';
import { RateBenchmarkService } from './rate-benchmark/rate-benchmark.service';

/**
 * The reads of a card or a line beside a page (a company's health and scorecard, its contacts' chart, a mission's commutes,
 * the suggestions to hide offers, an offer's verdict, the tags followed and the missions' matches, the invoices' cards,
 * the CV profiles' results, the network's rates): each leaves its card empty when it fails, so no error toast tells it.
 */
describe('Reads beside a page', () => {
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(), { provide: AuthService, useValue: {} }] });
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  const reads: [string, () => Observable<unknown>, string][] = [
    ['a company\'s health', () => TestBed.inject(ClientService).getHealth(3), '/clients/3/health'],
    ['a company\'s scorecard', () => TestBed.inject(ClientService).getScorecard(3), '/clients/3/scorecard'],
    ['a company\'s contacts chart', () => TestBed.inject(ContactService).getClientRelations(3), '/clients/3/contact-relations'],
    ['a mission\'s commutes', () => TestBed.inject(CommuteService).getProjectCommute(4), '/commute/project/4'],
    ['every opportunity\'s commute, its sort telling a failure itself', () => TestBed.inject(CommuteService).getProjectsSortedByCommute(1),
      '/commute/projects/1'],
    ['an opportunity\'s AI chat', () => TestBed.inject(AiService).chatHistory(4), '/ai/chat/4'],
    ['the billing logo', () => TestBed.inject(BillingService).logo(2), '/logos/2'],
    ['the publishers to block', () => TestBed.inject(OfferService).blockSuggestions(), '/offers/blocked-publishers/suggestions'],
    ['the words to hide', () => TestBed.inject(OfferService).wordSuggestions(), '/offers/hidden-words/suggestions'],
    ['an offer\'s verdict', () => TestBed.inject(AiService).offerVerdict(5), '/ai/offers/5/verdict'],
    ['the tags followed', () => TestBed.inject(NetworkService).followedTags(), '/network/tags'],
    ['the missions\' matches', () => TestBed.inject(NetworkService).missionMatches([1, 2]), '/network/feed/missions/matches'],
    ['the revenue ceilings', () => TestBed.inject(InvoiceService).ceilings(), '/invoices/ceilings'],
    ['the tax calendar', () => TestBed.inject(InvoiceService).taxCalendar(), '/invoices/tax-calendar'],
    ['the contributions', () => TestBed.inject(InvoiceService).contributions(), '/invoices/contributions'],
    ['the CV profiles\' results', () => TestBed.inject(CvProfileService).results(6), '/cv-profiles/results'],
    ['the skills benchmarked', () => TestBed.inject(RateBenchmarkService).skills(), '/network/benchmark/skills'],
    ['a skill\'s rates', () => TestBed.inject(RateBenchmarkService).figure('Java', null, null), '/network/benchmark']
  ];

  for (const [name, read, path] of reads) {
    it(`reads ${name} silently`, () => {
      read().subscribe();
      const request = http.expectOne(call => call.url.endsWith(path));
      expect(request.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
      request.flush(null);
    });
  }
});
