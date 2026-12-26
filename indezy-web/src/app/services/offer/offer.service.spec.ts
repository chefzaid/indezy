import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { environment } from '../../../environments/environment';
import { EMAIL_TOKEN_HEADER, OfferService } from './offer.service';
import { defaultOfferQuery } from './offer-query';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';

describe('OfferService', () => {
  const api = `${environment.apiUrl}/offers`;
  let service: OfferService;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    service = TestBed.inject(OfferService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('searches with the query as parameters', () => {
    service.search({ ...defaultOfferQuery(), q: 'java', sites: ['FREE_WORK', 'YEETS'], page: 2 }).subscribe();

    const request = http.expectOne(req => req.url === api);
    expect(request.request.method).toBe('GET');
    expect(request.request.params.get('q')).toBe('java');
    expect(request.request.params.getAll('sites')).toEqual(['FREE_WORK', 'YEETS']);
    expect(request.request.params.get('page')).toBe('2');
    request.flush({ content: [], page: 2, size: 20, totalElements: 0, totalPages: 0, distanceAvailable: false });
  });

  it('sends the known total of the filters only when there is one', () => {
    service.search({ ...defaultOfferQuery(), page: 1 }, 41).subscribe();
    service.search(defaultOfferQuery()).subscribe();

    const [known, counted] = http.match(req => req.url === api);
    expect(known.request.params.get('total')).toBe('41');
    expect(counted.request.params.has('total')).toBeFalse();
    known.flush({ content: [], page: 1, size: 20, totalElements: 41, totalPages: 3, distanceAvailable: false });
    counted.flush({ content: [], page: 0, size: 20, totalElements: 41, totalPages: 3, distanceAvailable: false });
  });

  it('reads the health of the job boards, excludes one and reads one on request without the generic error message', () => {
    service.siteHealth().subscribe();
    http.expectOne(`${api}/sites/health`).flush({ sites: [], leftOut: [], refreshEnabled: true });

    service.setSiteExcluded('YEETS', true).subscribe();
    const exclusion = http.expectOne(`${api}/sites/YEETS/exclusion`);
    expect(exclusion.request.method).toBe('PUT');
    expect(exclusion.request.body).toEqual({ excluded: true });
    expect(exclusion.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    exclusion.flush({ site: 'YEETS', excluded: true });

    service.refreshSite('YEETS').subscribe();
    const refresh = http.expectOne(`${api}/sites/YEETS/refresh`);
    expect(refresh.request.method).toBe('POST');
    expect(refresh.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    refresh.flush({ site: 'YEETS', refreshAvailableAt: '2026-10-19T10:15:00Z' });
  });

  it('records and forgets a visit of a site Indezy does not read', () => {
    service.visitSite('MALT').subscribe();
    const visit = http.expectOne(`${api}/sites/left-out/MALT/visit`);
    expect(visit.request.method).toBe('PUT');
    expect(visit.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    visit.flush({ site: 'MALT', visitedAt: '2026-10-20T10:00:00Z' });

    service.clearSiteVisit('MALT').subscribe();
    const clear = http.expectOne(`${api}/sites/left-out/MALT/visit`);
    expect(clear.request.method).toBe('DELETE');
    clear.flush({ site: 'MALT', visitedAt: null });
  });

  it('lists, blocks and unblocks the publishers the workspace hides', () => {
    service.blockedPublishers().subscribe();
    http.expectOne(`${api}/blocked-publishers`).flush([]);

    service.blockPublisher('Acme').subscribe();
    const block = http.expectOne(`${api}/blocked-publishers`);
    expect(block.request.method).toBe('POST');
    expect(block.request.body).toEqual({ name: 'Acme' });
    block.flush({ id: 9, name: 'Acme' });

    service.unblockPublisher(9).subscribe();
    const unblock = http.expectOne(`${api}/blocked-publishers/9`);
    expect(unblock.request.method).toBe('DELETE');
    unblock.flush(null);
  });

  it('reads an offer again without the generic error message', () => {
    service.getQuietly(7).subscribe();
    const read = http.expectOne(`${api}/7`);
    expect(read.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    read.flush({ id: 7 });
  });

  it('describes the market of the offers a query finds', () => {
    service.market({ ...defaultOfferQuery(), q: 'java', workModes: ['REMOTE'] }).subscribe();

    const request = http.expectOne(req => req.url === `${api}/market`);
    expect(request.request.method).toBe('GET');
    expect(request.request.params.get('q')).toBe('java');
    expect(request.request.params.getAll('workModes')).toEqual(['REMOTE']);
    request.flush({ offers: 0, rates: { stated: 0 }, rateBins: [], remote: { remote: 0, hybrid: 0, onsite: 0, unstated: 0 },
      skills: [], intermediaries: [], perDay: [] });
  });

  it('reads one offer, changes its state and imports it', () => {
    service.get(7).subscribe();
    http.expectOne(`${api}/7`).flush({});

    service.updateState(7, { saved: true }).subscribe();
    const state = http.expectOne(`${api}/7/state`);
    expect(state.request.method).toBe('PUT');
    expect(state.request.body).toEqual({ saved: true });
    state.flush({});

    service.importOffer(7).subscribe();
    const imported = http.expectOne(`${api}/7/import`);
    expect(imported.request.method).toBe('POST');
    imported.flush({ id: 40 });
  });

  it('loads a publisher by its name quietly using query params safe for slashes', () => {
    service.publisher('Exemple / Conseil').subscribe();
    const publisher = http.expectOne(req => req.url === `${api}/publishers` && req.params.get('name') === 'Exemple / Conseil');
    expect(publisher.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    publisher.flush({});
  });

  it('loads the suggested searches quietly and dismisses one', () => {
    service.searchSuggestions().subscribe();
    const suggestions = http.expectOne(`${api}/searches/suggestions`);
    expect(suggestions.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    suggestions.flush({ suggestions: [], missing: [] });

    service.dismissSuggestion({ skills: ['Java'] }).subscribe();
    const dismissal = http.expectOne(`${api}/searches/suggestions/dismissals`);
    expect(dismissal.request.method).toBe('POST');
    expect(dismissal.request.body).toEqual({ skills: ['Java'] });
    dismissal.flush(null);
  });

  it('finds the offer of a link quietly and imports it as corrected in the form', () => {
    service.resolveLink('https://www.free-work.com/fr/mission/1').subscribe();
    const link = http.expectOne(`${api}/link`);
    expect(link.request.method).toBe('POST');
    expect(link.request.body).toEqual({ url: 'https://www.free-work.com/fr/mission/1' });
    expect(link.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    link.flush({ status: 'GONE', siteName: 'Free-Work' });

    service.importOffer(7, { role: 'Tech lead Java', dailyRate: 700, clientId: 3 }).subscribe();
    const imported = http.expectOne(`${api}/7/import`);
    expect(imported.request.body).toEqual({ role: 'Tech lead Java', dailyRate: 700, clientId: 3 });
    imported.flush({ id: 41 });
  });

  it('adds a posting of another site as corrected in the form', () => {
    const posting = { project: { role: 'Développeur Java', dailyRate: 600 }, clientName: 'Acme', sourceName: 'acme-careers.fr',
      sourceLink: 'https://www.acme-careers.fr' };
    service.importPosting(posting).subscribe();
    const imported = http.expectOne(`${api}/postings/import`);
    expect(imported.request.method).toBe('POST');
    expect(imported.request.body).toEqual(posting);
    imported.flush({ id: 44 });
  });

  it('acts on several offers at once', () => {
    service.updateStates([7, 8], { hidden: true }).subscribe();
    const states = http.expectOne(`${api}/states`);
    expect(states.request.method).toBe('PUT');
    expect(states.request.body).toEqual({ offerIds: [7, 8], hidden: true });
    states.flush([]);

    service.importOffers([7, 8]).subscribe();
    const imported = http.expectOne(`${api}/import`);
    expect(imported.request.method).toBe('POST');
    expect(imported.request.body).toEqual({ offerIds: [7, 8] });
    imported.flush({ imported: [], alreadyInPipeline: [], missing: [] });
  });

  it('records an application and forgets it', () => {
    service.apply(7, { appliedOn: '2026-10-20', via: 'EMAIL', followUpInDays: 7, language: 'FR' }).subscribe();
    const applied = http.expectOne(`${api}/7/application`);
    expect(applied.request.method).toBe('POST');
    expect(applied.request.body).toEqual({ appliedOn: '2026-10-20', via: 'EMAIL', followUpInDays: 7, language: 'FR' });
    applied.flush({ offerId: 7, saved: false, hidden: false, seen: true, importedProjectId: 40 });

    service.withdrawApplication(7).subscribe();
    const withdrawn = http.expectOne(`${api}/7/application`);
    expect(withdrawn.request.method).toBe('DELETE');
    withdrawn.flush({ offerId: 7, saved: false, hidden: false, seen: true });
  });

  it('lists sites, skills and regions', () => {
    service.sites().subscribe();
    const sites = http.expectOne(`${api}/sites`);
    expect(sites.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    sites.flush([]);
    service.sites('FORFAIT').subscribe();
    const forfaitSites = http.expectOne(req => req.url === `${api}/sites`);
    expect(forfaitSites.request.params.get('pricingKind')).toBe('FORFAIT');
    forfaitSites.flush([]);
    service.skills('ja').subscribe();
    const skills = http.expectOne(req => req.url === `${api}/skills`);
    expect(skills.request.params.get('q')).toBe('ja');
    skills.flush([]);
    service.regions().subscribe();
    const regions = http.expectOne(`${api}/regions`);
    expect(regions.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    regions.flush([]);
  });

  it('saves, lists, opens and deletes searches and counts what is new for them', () => {
    service.saveSearch('Java', { ...defaultOfferQuery(), q: 'java' }).subscribe();
    const saved = http.expectOne(`${api}/searches`);
    expect(saved.request.method).toBe('POST');
    expect(saved.request.body).toEqual(jasmine.objectContaining({ name: 'Java', filters: jasmine.objectContaining({ q: 'java' }) }));
    saved.flush({ id: 3 });

    service.savedSearches().subscribe();
    http.expectOne(req => req.method === 'GET' && req.url === `${api}/searches`).flush([]);
    service.openSearch(3).subscribe();
    expect(http.expectOne(`${api}/searches/3/open`).request.method).toBe('POST');
    service.deleteSearch(3).subscribe();
    expect(http.expectOne(`${api}/searches/3`).request.method).toBe('DELETE');
    service.updateSearchEmails(3, { frequency: 'DAILY', hour: 7, language: 'FR' }).subscribe();
    const emails = http.expectOne(`${api}/searches/3/emails`);
    expect(emails.request.method).toBe('PUT');
    expect(emails.request.body).toEqual({ frequency: 'DAILY', hour: 7, language: 'FR' });
    emails.flush({});
    service.searchEmailOpened(3).subscribe();
    const opened = http.expectOne(`${api}/searches/3/emails/opened`);
    expect(opened.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    opened.flush(null);
    // The unsubscribe link's token travels in a header, never in the address.
    service.publicSearchEmails('tok3n').subscribe();
    const shown = http.expectOne(`${environment.apiUrl}/public/saved-search-emails`);
    expect(shown.request.headers.get(EMAIL_TOKEN_HEADER)).toBe('tok3n');
    shown.flush({});
    service.unsubscribeSearchEmails('tok3n').subscribe();
    const stopped = http.expectOne(`${environment.apiUrl}/public/saved-search-emails/unsubscribe`);
    expect(stopped.request.method).toBe('POST');
    expect(stopped.request.headers.get(EMAIL_TOKEN_HEADER)).toBe('tok3n');
    stopped.flush({});
    service.alerts().subscribe(alerts => expect(alerts.newOffers).toBe(4));
    const alerts = http.expectOne(`${api}/searches/alerts`);
    expect(alerts.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    alerts.flush({ newOffers: 4 });
  });

  it('reads the suggestions to block or hide, the skills gap, its trainings and the market\'s trends', () => {
    service.blockSuggestions().subscribe();
    http.expectOne(`${api}/blocked-publishers/suggestions`);
    service.wordSuggestions().subscribe();
    http.expectOne(`${api}/hidden-words/suggestions`);
    service.skillsGap().subscribe();
    expect(http.expectOne(`${api}/skills-gap`).request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    service.skillTrainings('Kafka').subscribe();
    expect(http.expectOne(call => call.url === `${api}/skills-gap/trainings`).request.params.get('skill')).toBe('Kafka');
    service.marketTrends('Kafka', 'IDF').subscribe();
    const trends = http.expectOne(call => call.url === `${api}/market/trends`);
    expect([trends.request.params.get('skill'), trends.request.params.get('region')]).toEqual(['Kafka', 'IDF']);
    service.marketTrends().subscribe();
    expect(http.expectOne(call => call.url === `${api}/market/trends`).request.params.keys()).toEqual([]);
  });

  it('changes an offer\'s state, silently when it is noted in the background, and reads suggestions and opened searches silently', () => {
    service.updateState(3, { saved: true }).subscribe();
    expect(http.expectOne(`${api}/3/state`).request.context.get(SILENT_HTTP_ERRORS)).toBeFalse();
    service.updateState(3, { seen: true }, true).subscribe();
    expect(http.expectOne(`${api}/3/state`).request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    service.skills('ja').subscribe();
    const skills = http.expectOne(call => call.url === `${api}/skills`);
    expect(skills.request.params.get('q')).toBe('ja');
    expect(skills.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    service.openSearch(5).subscribe();
    expect(http.expectOne(`${api}/searches/5/open`).request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
  });

  it('loads offer clusters, updates saved searches, and dismisses block and word suggestions', () => {
    service.cluster(7).subscribe();
    expect(http.expectOne(`${api}/7/cluster`).request.method).toBe('GET');

    service.updateSearch(3, 'Java Senior', { ...defaultOfferQuery(), q: 'java' }).subscribe();
    const updated = http.expectOne(`${api}/searches/3`);
    expect(updated.request.method).toBe('PUT');
    expect(updated.request.body).toEqual(jasmine.objectContaining({ name: 'Java Senior' }));
    updated.flush({ id: 3 });

    service.dismissBlockSuggestion('Acme').subscribe();
    const blockDismiss = http.expectOne(`${api}/blocked-publishers/suggestions/dismiss`);
    expect(blockDismiss.request.method).toBe('POST');
    expect(blockDismiss.request.body).toEqual({ name: 'Acme' });
    expect(blockDismiss.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    blockDismiss.flush(null);

    service.dismissWordSuggestion('stage').subscribe();
    const wordDismiss = http.expectOne(`${api}/hidden-words/suggestions/dismiss`);
    expect(wordDismiss.request.method).toBe('POST');
    expect(wordDismiss.request.body).toEqual({ word: 'stage' });
    expect(wordDismiss.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    wordDismiss.flush(null);
  });
});
