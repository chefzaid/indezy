import { ParamMap, Params } from '@angular/router';
import { SourceDto, SourceType } from '../../../models/source.models';

export type SourceSortKey = 'name' | 'type' | 'projects' | 'conversion' | 'rate' | 'usefulness';
export type ListingFilter = '' | 'listing' | 'direct';

export const VALID_SOURCE_SORTS: SourceSortKey[] = ['name', 'type', 'projects', 'conversion', 'rate', 'usefulness'];

export interface SourceListFilterState {
  searchQuery: string;
  typeFilter: SourceType | '';
  listingFilter: ListingFilter;
  minRating: number;
  sortBy: SourceSortKey;
  pageIndex: number;
  pageSize: number;
}

export function readSourceFiltersFromUrl(
  params: ParamMap,
  sourceTypes: readonly SourceType[],
  pageSizeOptions: readonly number[],
  current: SourceListFilterState
): SourceListFilterState {
  const next = { ...current };
  const q = params.get('q');
  if (q) {
    next.searchQuery = q;
  }
  const type = params.get('type') as SourceType | null;
  if (type && sourceTypes.includes(type)) {
    next.typeFilter = type;
  }
  const listing = params.get('listing');
  if (listing === 'listing' || listing === 'direct') {
    next.listingFilter = listing;
  }
  const min = Number(params.get('minRating'));
  if (Number.isInteger(min) && min >= 1 && min <= 5) {
    next.minRating = min;
  }
  const sort = params.get('sort') as SourceSortKey | null;
  if (sort && VALID_SOURCE_SORTS.includes(sort)) {
    next.sortBy = sort;
  }
  const page = Number(params.get('page'));
  if (Number.isInteger(page) && page >= 0) {
    next.pageIndex = page;
  }
  const size = Number(params.get('size'));
  if (pageSizeOptions.includes(size)) {
    next.pageSize = size;
  }
  return next;
}

export function buildSourceFilterQueryParams(state: SourceListFilterState): Params {
  const queryParams: Params = {};
  if (state.searchQuery.trim()) {
    queryParams['q'] = state.searchQuery.trim();
  }
  if (state.typeFilter) {
    queryParams['type'] = state.typeFilter;
  }
  if (state.listingFilter) {
    queryParams['listing'] = state.listingFilter;
  }
  if (state.minRating > 0) {
    queryParams['minRating'] = state.minRating;
  }
  if (state.sortBy !== 'name') {
    queryParams['sort'] = state.sortBy;
  }
  if (state.pageIndex > 0) {
    queryParams['page'] = state.pageIndex;
  }
  if (state.pageSize !== 20) {
    queryParams['size'] = state.pageSize;
  }
  return queryParams;
}

export function filterAndSortSources(
  sources: SourceDto[],
  state: Pick<SourceListFilterState, 'searchQuery' | 'typeFilter' | 'listingFilter' | 'minRating' | 'sortBy'>
): SourceDto[] {
  const search = state.searchQuery.trim().toLowerCase();
  const matches = sources.filter(source =>
    matchesSearch(source, search) &&
    (!state.typeFilter || source.type === state.typeFilter) &&
    matchesListing(source, state.listingFilter) &&
    (source.usefulnessRating ?? 0) >= state.minRating
  );
  return matches.sort((a, b) => compareSources(a, b, state.sortBy));
}

function matchesSearch(source: SourceDto, search: string): boolean {
  if (!search) {
    return true;
  }
  const haystack = [source.name, source.notes, source.link].filter(Boolean).join(' ').toLowerCase();
  return haystack.includes(search);
}

function matchesListing(source: SourceDto, listingFilter: ListingFilter): boolean {
  if (!listingFilter) {
    return true;
  }
  return listingFilter === 'listing' ? !!source.isListing : !source.isListing;
}

function compareSources(a: SourceDto, b: SourceDto, sortBy: SourceSortKey): number {
  if (sortBy === 'type') {
    const cmp = (a.type ?? '').localeCompare(b.type ?? '');
    return cmp !== 0 ? cmp : a.name.localeCompare(b.name);
  }
  if (sortBy === 'projects') {
    const cmp = (b.totalProjects ?? 0) - (a.totalProjects ?? 0);
    return cmp !== 0 ? cmp : a.name.localeCompare(b.name);
  }
  if (sortBy === 'conversion') {
    const cmp = (b.conversionRate ?? 0) - (a.conversionRate ?? 0);
    return cmp !== 0 ? cmp : (b.wonProjects ?? 0) - (a.wonProjects ?? 0) || a.name.localeCompare(b.name);
  }
  if (sortBy === 'rate') {
    const cmp = (b.averageDailyRate ?? 0) - (a.averageDailyRate ?? 0);
    return cmp !== 0 ? cmp : a.name.localeCompare(b.name);
  }
  if (sortBy === 'usefulness') {
    const cmp = (b.usefulnessRating ?? 0) - (a.usefulnessRating ?? 0);
    return cmp !== 0 ? cmp : a.name.localeCompare(b.name);
  }
  return a.name.localeCompare(b.name);
}

export function getSourceTypeIcon(type: SourceType): string {
  const icons: Record<SourceType, string> = {
    JOB_BOARD: 'work',
    SOCIAL_MEDIA: 'share',
    EMAIL: 'email',
    CALL: 'phone',
    SMS: 'sms',
    REFERRAL: 'handshake',
    NETWORK: 'hub'
  };
  return icons[type] || 'source';
}

export function formatSourceRating(rating?: number): string {
  if (!rating) {
    return '-';
  }
  return '★'.repeat(rating) + '☆'.repeat(5 - rating);
}
