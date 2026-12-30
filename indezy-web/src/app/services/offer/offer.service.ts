import { Injectable } from '@angular/core';
import { HttpClient, HttpContext, HttpHeaders, HttpParams } from '@angular/common/http';
import { Observable } from 'rxjs';
import { environment } from '../../../environments/environment';
import { ProjectDto } from '../../models/project.models';
import {
  Offer,
  OfferAlerts,
  OfferApplicationRequest,
  OfferBulkImport,
  OfferClusterDetail,
  OfferFacet,
  OfferLink,
  OfferMarket,
  OfferPage,
  OfferPricingKind,
  OfferPublisher,
  OfferPublisherBlock, OfferPublisherSuggestion, OfferWordSuggestion,
  OfferQuery,
  OfferRegion,
  OfferSearchSuggestion,
  OfferSearchSuggestions,
  OfferSite,
  OfferSiteHealth,
  PostingImport,
  OfferSiteInfo,
  OfferState,
  OfferStateUpdate,
  OfferSkillsGap,
  OfferTrend,
  PublicSavedSearchEmails,
  SavedOfferSearch,
  SavedSearchEmailsUpdate, CatalogTraining } from '../../models/offer.models';
import { offerQueryToHttpParams } from './offer-query';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';

/** Header carrying an unsubscribe link's token, which the link keeps after its #. */
export const EMAIL_TOKEN_HEADER = 'X-Email-Token';

function emailTokenHeaders(token: string): HttpHeaders {
  return new HttpHeaders({ [EMAIL_TOKEN_HEADER]: token });
}

/** The freelance offer feed: search, per-workspace state and import into the pipeline. */
@Injectable({
  providedIn: 'root'
})
export class OfferService {
  private readonly API_URL = `${environment.apiUrl}/offers`;

  constructor(private readonly http: HttpClient) {}

  /** One page of a search; {@code total}, the count of its filters already known, spares the server counting again. */
  search(query: OfferQuery, total?: number): Observable<OfferPage> {
    const params = offerQueryToHttpParams(query);
    return this.http.get<OfferPage>(this.API_URL, { params: total === undefined ? params : params.set('total', total) });
  }

  /** A search made in the background (a dashboard widget): its failure is not reported. */
  searchQuietly(query: OfferQuery): Observable<OfferPage> {
    return this.http.get<OfferPage>(this.API_URL, { params: offerQueryToHttpParams(query),
      context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  /** The market of the offers the query finds: its sort and page do not matter. */
  market(query: OfferQuery): Observable<OfferMarket> {
    return this.http.get<OfferMarket>(`${this.API_URL}/market`, { params: offerQueryToHttpParams(query) });
  }

  get(id: number): Observable<Offer> {
    return this.http.get<Offer>(`${this.API_URL}/${id}`);
  }

  /** Cross-ESN margin radar comparison for all intermediaries posting the same mission. */
  cluster(id: number): Observable<OfferClusterDetail> {
    return this.http.get<OfferClusterDetail>(`${this.API_URL}/${id}/cluster`);
  }

  /** The offer read again in the background, after a change was refused and told: a failure says nothing more. */
  getQuietly(id: number): Observable<Offer> {
    return this.http.get<Offer>(`${this.API_URL}/${id}`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  /** Changes the workspace's state of an offer; {@code silent} for a change made in the background (an offer opened, seen). */
  updateState(id: number, update: OfferStateUpdate, silent = false): Observable<OfferState> {
    return this.http.put<OfferState>(`${this.API_URL}/${id}/state`, update, { context: new HttpContext().set(SILENT_HTTP_ERRORS, silent) });
  }

  /** The same change to several offers (100 at most). */
  updateStates(offerIds: number[], update: OfferStateUpdate): Observable<OfferState[]> {
    return this.http.put<OfferState[]>(`${this.API_URL}/states`, { offerIds, ...update });
  }

  /** Adds several offers to the pipeline (50 at most), each mission once. */
  importOffers(offerIds: number[]): Observable<OfferBulkImport> {
    return this.http.post<OfferBulkImport>(`${this.API_URL}/import`, { offerIds });
  }

  /** Adds an offer to the pipeline as it says or, given `project` (or partial edits like askedDailyRate), as that says. */
  importOffer(id: number, project?: Partial<ProjectDto>): Observable<ProjectDto> {
    return this.http.post<ProjectDto>(`${this.API_URL}/${id}/import`, project ?? null);
  }
  /** Adds a posting read from a site the feed does not collect to the pipeline, as the project form corrected its draft. */
  importPosting(posting: PostingImport): Observable<ProjectDto> {
    return this.http.post<ProjectDto>(`${this.API_URL}/postings/import`, posting);
  }


  /** The offer of a pasted link with the opportunity it would make. Errors are the caller's to tell. */
  resolveLink(url: string): Observable<OfferLink> {
    return this.http.post<OfferLink>(`${this.API_URL}/link`, { url }, { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  /** Records an application: the mission joins the pipeline (if it has not) with its steps. */
  apply(id: number, request: OfferApplicationRequest): Observable<OfferState> {
    return this.http.post<OfferState>(`${this.API_URL}/${id}/application`, request);
  }

  /** Forgets the application; the opportunity stays in the pipeline. */
  withdrawApplication(id: number): Observable<OfferState> {
    return this.http.delete<OfferState>(`${this.API_URL}/${id}/application`);
  }

  sites(pricingKind?: OfferPricingKind): Observable<OfferSiteInfo[]> {
    const params = pricingKind ? new HttpParams().set('pricingKind', pricingKind) : undefined;
    return this.http.get<OfferSiteInfo[]>(`${this.API_URL}/sites`, { params, context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  skills(prefix: string): Observable<OfferFacet[]> {
    // Suggestions while typing: a failure only leaves none.
    return this.http.get<OfferFacet[]>(`${this.API_URL}/skills`, { params: new HttpParams().set('q', prefix),
      context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  siteHealth(): Observable<OfferSiteHealth> {
    return this.http.get<OfferSiteHealth>(`${this.API_URL}/sites/health`);
  }

  /** Keeps a site out of the workspace's feed, saved searches and market snapshot, or brings it back; errors are the caller's to tell. */
  setSiteExcluded(site: OfferSite, excluded: boolean): Observable<{ site: OfferSite; excluded: boolean }> {
    return this.http.put<{ site: OfferSite; excluded: boolean }>(`${this.API_URL}/sites/${site}/exclusion`, { excluded },
      { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  /** Reads a site now; refused (429, with Retry-After) less than 15 minutes after its last reading. Errors are the caller's to tell. */
  refreshSite(site: OfferSite): Observable<{ site: OfferSite; refreshAvailableAt: string }> {
    return this.http.post<{ site: OfferSite; refreshAvailableAt: string }>(`${this.API_URL}/sites/${site}/refresh`, null,
      { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  blockedPublishers(): Observable<OfferPublisherBlock[]> {
    return this.http.get<OfferPublisherBlock[]>(`${this.API_URL}/blocked-publishers`);
  }

  /** The publishers the workspace keeps hiding offers from, offered to block. */
  blockSuggestions(): Observable<OfferPublisherSuggestion[]> {
    return this.http.get<OfferPublisherSuggestion[]>(`${this.API_URL}/blocked-publishers/suggestions`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  wordSuggestions(): Observable<OfferWordSuggestion[]> {
    return this.http.get<OfferWordSuggestion[]>(`${this.API_URL}/hidden-words/suggestions`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  /** Keeps a publisher's offers out of the feed; blocking one already blocked answers that block. */
  blockPublisher(name: string): Observable<OfferPublisherBlock> {
    return this.http.post<OfferPublisherBlock>(`${this.API_URL}/blocked-publishers`, { name });
  }

  unblockPublisher(id: number): Observable<void> {
    return this.http.delete<void>(`${this.API_URL}/blocked-publishers/${id}`);
  }

  /** Records that the workspace visited a site Indezy does not read; errors are the caller's to tell. */
  visitSite(site: string): Observable<{ site: string; visitedAt: string | null }> {
    return this.http.put<{ site: string; visitedAt: string | null }>(`${this.API_URL}/sites/left-out/${site}/visit`, null,
      { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  clearSiteVisit(site: string): Observable<{ site: string; visitedAt: string | null }> {
    return this.http.delete<{ site: string; visitedAt: string | null }>(`${this.API_URL}/sites/left-out/${site}/visit`,
      { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  regions(): Observable<OfferRegion[]> {
    return this.http.get<OfferRegion[]>(`${this.API_URL}/regions`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  savedSearches(): Observable<SavedOfferSearch[]> {
    return this.http.get<SavedOfferSearch[]>(`${this.API_URL}/searches`);
  }

  /** Saves the query's filters (the server keeps neither its view nor its page) under a name. */
  saveSearch(name: string, query: OfferQuery): Observable<SavedOfferSearch> {
    return this.http.post<SavedOfferSearch>(`${this.API_URL}/searches`, { name, filters: query });
  }

  /** Renames a saved search and/or updates its filters while preserving email settings. */
  updateSearch(id: number, name: string, query: OfferQuery, version?: number): Observable<SavedOfferSearch> {
    const body = version !== undefined ? { name, filters: query, version } : { name, filters: query };
    return this.http.put<SavedOfferSearch>(`${this.API_URL}/searches/${id}`, body);
  }

  /** Marks a saved search opened: what it found so far is no longer new. */
  openSearch(id: number): Observable<SavedOfferSearch> {
    // Noted in the background as the search is opened.
    return this.http.post<SavedOfferSearch>(`${this.API_URL}/searches/${id}/open`, null, { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  deleteSearch(id: number): Observable<void> {
    return this.http.delete<void>(`${this.API_URL}/searches/${id}`);
  }

  /** Sets how often a saved search emails its new offers, in the given language. */
  updateSearchEmails(id: number, emails: SavedSearchEmailsUpdate): Observable<SavedOfferSearch> {
    return this.http.put<SavedOfferSearch>(`${this.API_URL}/searches/${id}/emails`, emails);
  }

  /** Tells that an offer was opened from a saved search's email, so its emails go on. */
  searchEmailOpened(id: number): Observable<void> {
    return this.http.post<void>(`${this.API_URL}/searches/${id}/emails/opened`, null,
      { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  /** The search an unsubscribe link stops the emails of; its token travels in a header, never in the URL. */
  publicSearchEmails(token: string): Observable<PublicSavedSearchEmails> {
    return this.http.get<PublicSavedSearchEmails>(`${environment.apiUrl}/public/saved-search-emails`,
      { headers: emailTokenHeaders(token), context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  unsubscribeSearchEmails(token: string): Observable<PublicSavedSearchEmails> {
    return this.http.post<PublicSavedSearchEmails>(`${environment.apiUrl}/public/saved-search-emails/unsubscribe`, null,
      { headers: emailTokenHeaders(token), context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  /** The skills the open offers matching the profile ask for that it lacks, the most asked first. */
  skillsGap(): Observable<OfferSkillsGap> {
    return this.http.get<OfferSkillsGap>(`${this.API_URL}/skills-gap`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  /** CPF-eligible trainings for a skill, remote ones first; errors are the caller's to tell. */
  skillTrainings(skill: string): Observable<CatalogTraining[]> {
    return this.http.get<CatalogTraining[]>(`${this.API_URL}/skills-gap/trainings`, { params: new HttpParams().set('skill', skill),
      context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  /** How a skill's market moved (the profile's first skill without one, all of France without a region). Errors are the caller's to tell. */
  marketTrends(skill?: string, region?: string): Observable<OfferTrend> {
    let params = new HttpParams();
    if (skill) {
      params = params.set('skill', skill);
    }
    if (region) {
      params = params.set('region', region);
    }
    return this.http.get<OfferTrend>(`${this.API_URL}/market/trends`, { params, context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  /** What a publisher, named however it is written, puts in the feed; 404 when none of its offers is collected. */
  publisher(name: string): Observable<OfferPublisher> {
    return this.http.get<OfferPublisher>(`${this.API_URL}/publishers`, {
      params: new HttpParams().set('name', name),
      context: new HttpContext().set(SILENT_HTTP_ERRORS, true)
    });
  }

  /** Persists a dismissed publisher-block suggestion so it stays dismissed across devices. */
  dismissBlockSuggestion(name: string): Observable<void> {
    return this.http.post<void>(`${this.API_URL}/blocked-publishers/suggestions/dismiss`, { name },
      { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  /** Persists a dismissed sector-word suggestion so it stays dismissed across devices. */
  dismissWordSuggestion(word: string): Observable<void> {
    return this.http.post<void>(`${this.API_URL}/hidden-words/suggestions/dismiss`, { word },
      { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  /** Searches suggested from the profile and the pipeline. Errors are the caller's to tell. */
  searchSuggestions(): Observable<OfferSearchSuggestions> {
    return this.http.get<OfferSearchSuggestions>(`${this.API_URL}/searches/suggestions`,
      { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  /** Dismisses a suggested search: the same filters are not suggested again. */
  dismissSuggestion(filters: OfferSearchSuggestion['filters']): Observable<void> {
    return this.http.post<void>(`${this.API_URL}/searches/suggestions/dismissals`, filters);
  }

  /** Counted in the background for the badge on Offers: a failure is not reported. */
  alerts(): Observable<OfferAlerts> {
    return this.http.get<OfferAlerts>(`${this.API_URL}/searches/alerts`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }
}
