import { DestroyRef } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Subscription, interval } from 'rxjs';
import { MemberCard, MemberSuggestion, NetworkPost, Offer, OfferMatch, TrendingTag } from '../../../models';
import { CapabilitiesService } from '../../../services/admin/capabilities.service';
import { NetworkService } from '../../../services/network/network.service';
import { OfferService } from '../../../services/offer/offer.service';
import { FilePickerComponent } from '../files/file-picker.component';
import { PostKindFieldsComponent } from '../post-kind/post-kind-fields.component';
import { MissionFilterFormValue, buildBoardOffersQuery } from './network-feed-mission-filter.helper';
import { FeedPublishPayload } from './network-feed-publishing.helper';
import { collectUnmatchedMissionIds } from './network-feed-stream.helper';

export interface FeedSideCallbacks {
  onTags: (tags: string[]) => void;
  onSuggestions: (suggestions: MemberSuggestion[]) => void;
  onTrending: (trending: TrendingTag[]) => void;
  onMe: (me: MemberCard | null) => void;
  onTickNewer: () => void;
}

export function subscribeFeedSideData(
  network: NetworkService,
  destroyRef: DestroyRef,
  newerEveryMs: number,
  callbacks: FeedSideCallbacks
): void {
  network.followedTags().pipe(takeUntilDestroyed(destroyRef)).subscribe({
    next: tags => callbacks.onTags(tags),
    error: () => callbacks.onTags([])
  });
  network.suggestions().pipe(takeUntilDestroyed(destroyRef)).subscribe({
    next: suggestions => callbacks.onSuggestions(suggestions),
    error: () => callbacks.onSuggestions([])
  });
  network.trendingTags().pipe(takeUntilDestroyed(destroyRef)).subscribe({
    next: trending => callbacks.onTrending(trending),
    error: () => callbacks.onTrending([])
  });
  interval(newerEveryMs).pipe(takeUntilDestroyed(destroyRef)).subscribe(() => callbacks.onTickNewer());
  network.membership().pipe(takeUntilDestroyed(destroyRef)).subscribe({
    next: membership => callbacks.onMe(membership.card),
    error: () => callbacks.onMe(null)
  });
}

export function fetchUnmatchedMissionScores(
  network: NetworkService,
  destroyRef: DestroyRef,
  shown: NetworkPost[],
  getCurrentMatches: () => Record<number, OfferMatch>,
  onFound: (merged: Record<number, OfferMatch>) => void
): Subscription | undefined {
  const ids = collectUnmatchedMissionIds(shown, getCurrentMatches());
  if (!ids.length) {
    return undefined;
  }
  return network.missionMatches(ids).pipe(takeUntilDestroyed(destroyRef)).subscribe({
    next: found => onFound({ ...getCurrentMatches(), ...found }),
    error: () => undefined
  });
}

export function fetchFeedBoardOffers(
  capabilities: CapabilitiesService,
  offers: OfferService,
  destroyRef: DestroyRef,
  filters: MissionFilterFormValue,
  boardOffersCap: number,
  callbacks: { onAllParams: (params: Record<string, unknown>) => void; onOffers: (list: Offer[] | null) => void }
): Subscription | undefined {
  if (capabilities.snapshot().features.OFFER_FEED !== true) {
    callbacks.onOffers(null);
    return undefined;
  }
  const { query, allParams } = buildBoardOffersQuery(filters, boardOffersCap);
  callbacks.onAllParams(allParams);
  return offers.searchQuietly(query).pipe(takeUntilDestroyed(destroyRef)).subscribe({
    next: found => callbacks.onOffers(found.content),
    error: () => callbacks.onOffers(null)
  });
}

export function buildComposerDraftPayload(
  text: string,
  kindFields?: PostKindFieldsComponent,
  filePicker?: FilePickerComponent
): FeedPublishPayload {
  return {
    text,
    kind: kindFields?.kind.value ?? 'POST',
    facts: kindFields?.facts() ?? null,
    poll: kindFields?.poll() ?? null,
    files: filePicker?.refs() ?? []
  };
}
