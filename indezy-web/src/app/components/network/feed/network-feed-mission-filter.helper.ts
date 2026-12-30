import { ParamMap, Params } from '@angular/router';
import { Offer, OfferQuery } from '../../../models';
import { defaultOfferQuery, offerQueryToParams } from '../../../services/offer/offer-query';
import { FeedTab } from './network-feed.component';

/** Values held in the Missions tab filter form. */
export interface MissionFilterFormValue {
  skill: string;
  city: string;
  remote: number | null;
  rate: number | null;
  before: string;
  hideTaken: boolean;
  bestMatch: boolean;
}

/** Parses URL query parameters into the active feed tab and initial mission filter values. */
export function parseFeedUrlState(params: ParamMap): { tab: FeedTab | null; filters: MissionFilterFormValue } {
  const rawTab = params.get('tab');
  const tab: FeedTab | null = rawTab === 'following' || rawTab === 'forYou' || rawTab === 'missions' ? rawTab : null;
  const remoteRaw = params.get('remote');
  const rateRaw = params.get('rate');
  const remote = remoteRaw !== null && Number.isFinite(Number(remoteRaw)) ? Number(remoteRaw) : null;
  const rate = rateRaw !== null && Number.isFinite(Number(rateRaw)) ? Number(rateRaw) : null;
  return {
    tab,
    filters: {
      skill: params.get('skill') ?? '',
      city: params.get('city') ?? '',
      remote,
      rate,
      before: params.get('before') ?? '',
      hideTaken: params.get('hideTaken') === 'true',
      bestMatch: params.get('bestMatch') === 'true'
    }
  };
}

/** Serializes the active feed tab and mission filters into URL query parameters. */
export function buildFeedUrlParams(tab: FeedTab, filters: MissionFilterFormValue): Params {
  const queryParams: Params = {
    tab: tab === 'following' ? null : tab,
    skill: null, city: null, remote: null, rate: null, before: null, hideTaken: null, bestMatch: null
  };
  if (tab === 'missions') {
    queryParams['skill'] = filters.skill.trim() || null;
    queryParams['city'] = filters.city.trim() || null;
    queryParams['remote'] = filters.remote ?? null;
    queryParams['rate'] = filters.rate ?? null;
    queryParams['before'] = filters.before || null;
    queryParams['hideTaken'] = filters.hideTaken ? 'true' : null;
    queryParams['bestMatch'] = filters.bestMatch ? 'true' : null;
  }
  return queryParams;
}

/** Builds the job-board offer query and link params matching the Missions tab filters. */
export function buildBoardOffersQuery(
  filters: MissionFilterFormValue,
  boardOffersLimit: number
): { query: OfferQuery; allParams: Record<string, unknown> } {
  const skill = filters.skill.trim();
  const city = filters.city.trim();
  const remote = filters.remote;
  const rate = filters.rate;
  const query: OfferQuery = {
    ...defaultOfferQuery(),
    matchesProfile: true,
    sort: 'MATCH',
    size: boardOffersLimit,
    skills: skill ? [skill] : [],
    q: city || '',
    rateMin: rate ?? undefined,
    minRemoteDays: remote !== null && remote < 5 ? remote : undefined,
    workModes: remote === 5 ? ['REMOTE'] : []
  };
  return {
    query,
    allParams: offerQueryToParams({ ...query, size: defaultOfferQuery().size })
  };
}

export function hasActiveMissionFilters(value: MissionFilterFormValue): boolean {
  return !!(value.skill || value.city || value.remote || value.rate || value.before || value.hideTaken);
}

/** The rate range of an offer, in euros a day. */
export function formatBoardOfferRate(offer: Offer): string {
  const low = offer.rateMin ?? offer.rateMax;
  const high = offer.rateMax ?? offer.rateMin;
  return low === high ? `${low} €` : `${low}–${high} €`;
}
