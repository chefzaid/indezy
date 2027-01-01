import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, ElementRef, OnInit, inject, ViewChild } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { A11yModule } from '@angular/cdk/a11y';
import { interval } from 'rxjs';
import { FormBuilder, FormControl, ReactiveFormsModule, Validators } from '@angular/forms';
import { HttpErrorResponse } from '@angular/common/http';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { MatTooltipModule } from '@angular/material/tooltip';
import { MentionsDirective } from '../mentions/mentions.directive';

import { MemberCard, MemberSuggestion, NetworkPost, Offer, TrendingTag, isHeld, OfferMatch } from '../../../models';
import { InViewDirective } from '../../../shared/directives/in-view.directive';
import { NetworkNoticesService } from '../../../services/network/network-notices.service';
import { MemberAvatarComponent } from '../avatar/member-avatar.component';
import { OfferService } from '../../../services/offer/offer.service';
import {
  buildBoardOffersQuery,
  buildFeedUrlParams,
  formatBoardOfferRate,
  hasActiveMissionFilters,
  parseFeedUrlState
} from './network-feed-mission-filter.helper';
import {
  buildFeedConfidentialityReview,
  extractAnonymizedFeedDraft,
  feedDraftErrorKey,
  feedPostErrorKey,
  resolveFeedScheduleIso
} from './network-feed-composer.helper';
import {
  collectUnmatchedMissionIds,
  confirmAndDeleteFeedPost,
  confirmAndResetForYouDismissals,
  dismissFeedPostWithUndo,
  followSuggestedMember,
  preferredFeedScrollBehavior,
  readAndClearSharedDraft,
  resolveCreateDraftRequest,
  resolveFeedPageRequest
} from './network-feed-stream.helper';
import { CapabilitiesService } from '../../../services/admin/capabilities.service';
import { NetworkService } from '../../../services/network/network.service';
import { ConfidentialityGuardService } from '../confidentiality/confidentiality-guard.service';
import { PostKindFieldsComponent } from '../post-kind/post-kind-fields.component';
import { NetworkShare } from '../share/share-to-network.component';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { FilePickerComponent } from '../files/file-picker.component';
import { PostCardComponent } from '../post-card/post-card.component';
import { keepScrollRoom } from '../../../shared/utils/scroll-room';
import { PageHeaderComponent } from '../../../shared/components/page-header/page-header.component';
import { LoadFailedComponent } from '../../../shared/components/load-failed/load-failed.component';
import { NetworkNavComponent } from '../nav/network-nav.component';
import { suggestionReason } from '../side/suggestion-reason';
import { RateBenchmarkCardComponent } from '../rate-benchmark/rate-benchmark-card.component';
import { EsnScorecardsCardComponent } from '../esn-scorecards/esn-scorecards-card.component';
import { NetworkMeCardComponent } from '../me-card/network-me-card.component';

export const POST_MAX = 3000;
/** How often the feed asks whether newer posts reached it. */
export const NEWER_EVERY_MS = 60_000;
/** Where the composer opens full screen. */
const PHONE = '(max-width: 599.98px)';

/** The feed's tabs: the members and tags followed, For you, and the missions members pass on (each to add to the pipeline). */
export type FeedTab = 'following' | 'forYou' | 'missions';
/** How many job-board offers the Missions tab shows after the members' missions. */
const BOARD_OFFERS = 5;

/** The home feed (`/network`): writing a post, then the reader's posts and those of the members they follow, newest first. */
@Component({
  selector: 'app-network-feed',
  imports: [NetworkNavComponent, NetworkMeCardComponent, RateBenchmarkCardComponent, EsnScorecardsCardComponent, PageHeaderComponent, LoadFailedComponent, A11yModule, MentionsDirective, InViewDirective, MatTooltipModule, MemberAvatarComponent, PostKindFieldsComponent, ReactiveFormsModule, RouterLink, MatButtonModule, MatFormFieldModule, MatIconModule, MatInputModule,
    MatProgressSpinnerModule, TranslateModule, PostCardComponent, FilePickerComponent],
  templateUrl: './network-feed.component.html',
  styleUrls: ['./network-feed.component.scss', './network-feed-side.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class NetworkFeedComponent implements OnInit {
  private readonly network = inject(NetworkService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly offers = inject(OfferService);
  private readonly capabilities = inject(CapabilitiesService);
  private readonly confidentiality = inject(ConfidentialityGuardService);
  private readonly notifications = inject(NotificationService);
  private readonly confirm = inject(ConfirmDialogService);
  readonly changes = inject(ChangeDetectorRef);
  private readonly translate = inject(TranslateService);
  private readonly destroyRef = inject(DestroyRef);
  /** The notifications not read yet, counted beside Notifications. */
  readonly unread$ = inject(NetworkNoticesService).unread$;
  /** The conversations with unread messages, counted beside Messages. */
  readonly unreadMessages$ = inject(NetworkNoticesService).messages$;

  readonly max = POST_MAX;
  /** What the post is, and the facts of a mission or an availability. */
  @ViewChild('kindFields') kindFields?: PostKindFieldsComponent;
  @ViewChild('filePicker') filePicker?: FilePickerComponent;
  /** The top of the feed, scrolled back to for the newer posts. */
  @ViewChild('feedTop') feedTop?: ElementRef<HTMLElement>;
  @ViewChild('composerText') composerText?: ElementRef<HTMLTextAreaElement>;
  /** On a phone, the composer is open full screen. */
  composerOpen = false;
  /** What opened the composer, focused again once it closes. */
  private opener: HTMLElement | null = null;
  readonly draft = new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(POST_MAX)] });
  posts: NetworkPost[] = [];
  page = 0;
  more = false;
  loading = true;
  loadFailed = false;
  /** The next page is on its way. */
  loadingMore = false;
  /** How many newer posts reached the feed since it was read. */
  newer = 0;
  /** The tags trending this week. */
  trending: TrendingTag[] = [];
  notMember = false;
  isPosting = false;
  private readonly followingHandles = new Set<string>();
  /** The tags the reader follows, each opening its page. */
  tags: string[] = [];
  /** Members to follow, each with its reason. */
  suggestions: MemberSuggestion[] = [];
  /** The reader's own card, for the composer's avatar and their page. */
  me: MemberCard | null = null;
  /** Whether the composer shows the time to publish the post on its own. */
  scheduling = false;

  constructor() {
    // On a phone, the button that writes a post floats over the bottom right: what the keyboard reaches scrolls above it.
    keepScrollRoom('bottom', host => host.querySelector<HTMLElement>('.fab'));
  }

  ngOnInit(): void {
    this.prefill();
    this.restoreFromUrl();
    this.load(0);
    this.network.followedTags().subscribe({ next: tags => this.tags = tags, error: () => this.tags = [] });
    this.network.suggestions().subscribe({ next: suggestions => this.suggestions = suggestions, error: () => this.suggestions = [] });
    this.network.trendingTags().subscribe({ next: trending => this.trending = trending, error: () => this.trending = [] });
    interval(NEWER_EVERY_MS).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(() => this.checkNewer());
    this.network.membership().subscribe({ next: membership => this.me = membership.card, error: () => this.me = null });
  }

  private restoreFromUrl(): void {
    const parsed = parseFeedUrlState(this.route.snapshot.queryParamMap);
    if (parsed.tab) {
      this.tab = parsed.tab;
    }
    this.missionFilters.patchValue(parsed.filters, { emitEvent: false });
  }

  private syncUrl(): void {
    const queryParams = buildFeedUrlParams(this.tab, this.missionFilters.getRawValue());
    void this.router.navigate([], { relativeTo: this.route, queryParams, queryParamsHandling: 'merge', replaceUrl: true });
  }

  resettingDismissed = false;

  /** Resets all For you "Not interested" dismissals and reloads the For you feed. */
  resetDismissed(): void {
    confirmAndResetForYouDismissals(
      this.confirm,
      this.network,
      this.notifications,
      () => this.resettingDismissed,
      busy => { this.resettingDismissed = busy; },
      () => this.load(0)
    );
  }

  /** Why a member is suggested, in words. */
  reason(suggestion: MemberSuggestion): string {
    return suggestionReason(this.translate, suggestion);
  }

  /** Shows the time to publish on its own, or hides it, the time then forgotten. */
  toggleScheduling(): void {
    this.scheduling = !this.scheduling;
    if (!this.scheduling) {
      this.scheduleAt.reset('');
    }
  }

  /** A draft shared from elsewhere in the app, read once: the text, and the kind with its facts. */
  shared: NetworkShare | null = null;

  /** Fills the composer with what another page shared, to read again before publishing. */
  private prefill(): void {
    const share = readAndClearSharedDraft();
    if (!share) {
      return;
    }
    this.shared = share;
    this.draft.setValue(share.text.slice(0, POST_MAX));
    if (NetworkFeedComponent.onPhone()) {
      this.openComposer();
    }
  }

  /** Whether the screen is a phone's, where the composer opens full screen. */
  static onPhone(): boolean {
    return window.matchMedia(PHONE).matches;
  }

  /** On a phone, opens the composer full screen, its text focused. */
  openComposer(): void {
    this.opener = document.activeElement instanceof HTMLElement ? document.activeElement : null;
    this.composerOpen = true;
    setTimeout(() => this.composerText?.nativeElement.focus());
  }

  closeComposer(): void {
    if (!this.composerOpen) {
      return;
    }
    this.composerOpen = false;
    setTimeout(() => this.opener?.focus());
  }

  /** Follows a suggested member, who leaves the suggestions, and reads the feed again with their posts. */
  follow(suggestion: MemberSuggestion): void {
    followSuggestedMember(this.network, this.notifications, this.followingHandles, suggestion, () => {
      this.suggestions = this.suggestions.filter(item => item !== suggestion);
      this.load(0);
    });
  }

  /** **Not interested**: the post leaves For you at once, **Undo** bringing it back where it was. */
  notInterested(post: NetworkPost): void {
    dismissFeedPostWithUndo(
      this.network,
      this.notifications,
      post,
      this.posts.indexOf(post),
      () => this.posts,
      posts => { this.posts = posts; }
    );
  }

  /** The **Missions** tab's filters; changed, the tab is read again from its first page. */
  readonly missionFilters = inject(FormBuilder).nonNullable.group({
    skill: '', city: '', remote: null as number | null, rate: null as number | null, before: '', hideTaken: false, bestMatch: false
  });
  readonly remoteChoices = [2, 3, 5];

  /** Reads the missions again with the filters chosen and syncs URL query params. */
  filterMissions(): void {
    this.syncUrl();
    this.load(0);
  }

  /** Picks a minimum of remote days (again to drop it). */
  pickRemote(days: number): void {
    this.missionFilters.controls.remote.setValue(this.missionFilters.controls.remote.value === days ? null : days);
    this.filterMissions();
  }

  toggleHideTaken(): void {
    this.missionFilters.controls.hideTaken.setValue(!this.missionFilters.controls.hideTaken.value);
    this.filterMissions();
  }

  /** The missions that fit the profile best first, or the newest first again. */
  toggleBestMatch(): void {
    this.missionFilters.controls.bestMatch.setValue(!this.missionFilters.controls.bestMatch.value);
    this.filterMissions();
  }

  /** How each mission shown fits the profile, by post id; none for a profile without skills. */
  matches: Record<number, OfferMatch> = {};

  /** Reads how the missions just shown fit the profile. */
  private loadMatches(shown: NetworkPost[]): void {
    const ids = collectUnmatchedMissionIds(shown, this.matches);
    if (!ids.length) {
      return;
    }
    this.network.missionMatches(ids).subscribe({
      next: found => {
        this.matches = { ...this.matches, ...found };
        this.changes.markForCheck();
      },
      error: () => undefined
    });
  }

  clearMissionFilters(): void {
    this.missionFilters.reset();
    this.filterMissions();
  }

  get filteringMissions(): boolean {
    return hasActiveMissionFilters(this.missionFilters.getRawValue());
  }

  /** Which tab of the feed is shown: the members and tags followed, For you, or the missions members pass on. */
  tab: FeedTab = 'following';

  /** The job boards' offers matching the reader's profile, after the members' missions; none while the offer feed is off. */
  boardOffers: Offer[] | null = null;
  /** The offer feed's address for all of them. */
  boardAll: Record<string, unknown> = {};

  private feedSub?: import('rxjs').Subscription;
  private boardOffersSub?: import('rxjs').Subscription;
  private newerSub?: import('rxjs').Subscription;

  /** The offer feed's best matches for the reader's profile (forwarding skill, city, remote and rate filters). */
  private loadBoardOffers(): void {
    this.boardOffersSub?.unsubscribe();
    if (this.capabilities.snapshot().features.OFFER_FEED !== true) {
      this.boardOffers = null;
      return;
    }
    const { query, allParams } = buildBoardOffersQuery(this.missionFilters.getRawValue(), BOARD_OFFERS);
    this.boardAll = allParams;
    this.boardOffersSub = this.offers.searchQuietly(query).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: found => {
        this.boardOffers = found.content;
        this.changes.markForCheck();
      },
      error: () => this.boardOffers = null
    });
  }

  /** The rate range of an offer, in euros a day. */
  rate(offer: Offer): string {
    return formatBoardOfferRate(offer);
  }

  /** Shows another tab, from its first page, syncing the active tab to the URL. */
  show(tab: FeedTab): void {
    if (tab === this.tab) {
      return;
    }
    this.tab = tab;
    this.loading = true;
    this.newer = 0;
    this.syncUrl();
    this.load(0);
  }

  /** The next page, once the end of the feed comes near or **More** is pressed. */
  loadMore(): void {
    if (this.more && !this.loading && !this.loadingMore) {
      this.load(this.page + 1);
    }
  }

  /** Asks whether newer posts reached the Following tab, while the page is seen. */
  checkNewer(): void {
    if (this.tab !== 'following' || this.loading || this.posts.length === 0 || document.hidden) {
      return;
    }
    this.newerSub?.unsubscribe();
    this.newerSub = this.network.newerCount(this.posts[0].createdAt).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: count => {
        if (this.tab === 'following') {
          this.newer = count;
          this.changes.markForCheck();
        }
      },
      error: () => this.newer = 0
    });
  }

  /** Reads the feed again from the top, with the newer posts. */
  showNewer(): void {
    this.newer = 0;
    this.load(0);
    this.feedTop?.nativeElement.scrollIntoView({ behavior: preferredFeedScrollBehavior(), block: 'start' });
  }

  load(page: number): void {
    this.feedSub?.unsubscribe();
    this.newerSub?.unsubscribe();
    const activeTab = this.tab;
    this.loadingMore = page > 0;
    if (page === 0) {
      this.loadFailed = false;
    }
    if (activeTab === 'missions' && page === 0) {
      this.loadBoardOffers();
    }
    const req$ = resolveFeedPageRequest(this.network, activeTab, page, this.missionFilters.getRawValue());
    this.feedSub = req$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: found => {
        if (this.tab !== activeTab) {
          return;
        }
        this.posts = page === 0 ? found.posts : [...this.posts, ...found.posts];
        if (activeTab === 'missions') {
          this.loadMatches(found.posts);
        }
        this.page = found.page;
        this.more = found.more;
        this.loading = false;
        this.loadingMore = false;
        this.loadFailed = false;
        this.changes.markForCheck();
      },
      error: (error: HttpErrorResponse) => {
        this.loading = false;
        this.loadingMore = false;
        this.notMember = error.status === 409;
        if (!this.notMember) {
          if (page === 0 && this.posts.length === 0) {
            this.loadFailed = true;
          }
          this.notifications.error('network.feed.loadError');
        }
        this.changes.markForCheck();
      }
    });
  }

  publish(): void {
    const text = this.draft.value.trim();
    if (!text || this.draft.invalid || this.isPosting || (this.kindFields && !this.kindFields.valid) || (this.filePicker && !this.filePicker.valid)) {
      this.draft.markAsTouched();
      return;
    }
    this.isPosting = true;
    const { reviewText, hasExtras } = buildFeedConfidentialityReview(text, this.kindFields?.facts() ?? null, this.kindFields?.poll() ?? null);
    this.confidentiality.review(reviewText).subscribe(choice => {
      if (choice?.action === 'publish') {
        this.postNow(hasExtras ? text : choice.text);
        return;
      }
      this.isPosting = false;
      if (choice) {
        this.draft.setValue(extractAnonymizedFeedDraft(text, choice.text, hasExtras));
        this.notifications.success('network.confidentiality.anonymized');
      }
    });
  }

  /** Posts the text checked for the workspace's names. */
  private postNow(text: string): void {
    const kind = this.kindFields?.kind.value ?? 'POST';
    this.network.post(text, kind, this.kindFields?.facts() ?? null, this.kindFields?.poll() ?? null, this.filePicker?.refs() ?? []).subscribe({
      next: post => {
        this.isPosting = false;
        this.draft.reset('');
        this.kindFields?.reset();
        this.filePicker?.clear();
        if (isHeld(post)) {
          this.closeComposer();
          this.notifications.success('network.feed.held');
          return;
        }
        this.posts = [post, ...this.posts];
        this.closeComposer();
        this.notifications.success('network.feed.posted');
      },
      error: (error: HttpErrorResponse) => {
        this.isPosting = false;
        this.notifications.error(feedPostErrorKey(error.status));
      }
    });
  }

  /** The time chosen to publish the post on its own, as a local date and time; none to post now or keep a draft. */
  readonly scheduleAt = new FormControl('', { nonNullable: true });

  /** Keeps the text (plus any kind, structured details, poll and files) as a draft, scheduled when a time is chosen. */
  keep(): void {
    const text = this.draft.value.trim();
    if (!text || this.isPosting || (this.kindFields && !this.kindFields.valid) || (this.filePicker && !this.filePicker.valid)) {
      return;
    }
    const at = resolveFeedScheduleIso(this.scheduleAt.value);
    this.isPosting = true;
    const save$ = resolveCreateDraftRequest(
      this.network,
      text,
      at,
      this.kindFields?.kind.value ?? 'POST',
      this.kindFields?.facts() ?? null,
      this.kindFields?.poll() ?? null,
      this.filePicker?.refs() ?? []
    );
    save$.subscribe({
      next: () => {
        this.isPosting = false;
        this.draft.reset('');
        this.kindFields?.reset();
        this.filePicker?.clear();
        this.scheduleAt.reset('');
        this.scheduling = false;
        this.closeComposer();
        this.notifications.success(at ? 'network.drafts.scheduledDone' : 'network.drafts.keptDone');
      },
      error: (error: HttpErrorResponse) => {
        this.isPosting = false;
        this.notifications.error(feedDraftErrorKey(error.status));
      }
    });
  }

  remove(post: NetworkPost): void {
    confirmAndDeleteFeedPost(this.confirm, this.network, this.notifications, post, () => {
      this.posts = this.posts.filter(item => item.id !== post.id);
    });
  }
}
