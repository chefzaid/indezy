import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, ElementRef, OnInit, inject, ViewChild } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { A11yModule } from '@angular/cdk/a11y';
import { interval } from 'rxjs';
import { FormBuilder, FormControl, ReactiveFormsModule, Validators } from '@angular/forms';
import { HttpErrorResponse } from '@angular/common/http';
import { ActivatedRoute, Params, Router, RouterLink } from '@angular/router';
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
import { defaultOfferQuery, offerQueryToParams } from '../../../services/offer/offer-query';
import { CapabilitiesService } from '../../../services/admin/capabilities.service';
import { NetworkService } from '../../../services/network/network.service';
import { ConfidentialityGuardService } from '../confidentiality/confidentiality-guard.service';
import { PostKindFieldsComponent } from '../post-kind/post-kind-fields.component';
import { NetworkShare, SHARE_STATE } from '../share/share-to-network.component';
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
    const params = this.route.snapshot.queryParamMap;
    const rawTab = params.get('tab');
    if (rawTab === 'following' || rawTab === 'forYou' || rawTab === 'missions') {
      this.tab = rawTab;
    }
    const remoteRaw = params.get('remote');
    const rateRaw = params.get('rate');
    const remote = remoteRaw !== null && Number.isFinite(Number(remoteRaw)) ? Number(remoteRaw) : null;
    const rate = rateRaw !== null && Number.isFinite(Number(rateRaw)) ? Number(rateRaw) : null;
    this.missionFilters.patchValue({
      skill: params.get('skill') ?? '',
      city: params.get('city') ?? '',
      remote,
      rate,
      before: params.get('before') ?? '',
      hideTaken: params.get('hideTaken') === 'true',
      bestMatch: params.get('bestMatch') === 'true'
    }, { emitEvent: false });
  }

  private syncUrl(): void {
    const queryParams: Params = {
      tab: this.tab === 'following' ? null : this.tab,
      skill: null, city: null, remote: null, rate: null, before: null, hideTaken: null, bestMatch: null
    };
    if (this.tab === 'missions') {
      const value = this.missionFilters.getRawValue();
      queryParams['skill'] = value.skill.trim() || null;
      queryParams['city'] = value.city.trim() || null;
      queryParams['remote'] = value.remote ?? null;
      queryParams['rate'] = value.rate ?? null;
      queryParams['before'] = value.before || null;
      queryParams['hideTaken'] = value.hideTaken ? 'true' : null;
      queryParams['bestMatch'] = value.bestMatch ? 'true' : null;
    }
    void this.router.navigate([], { relativeTo: this.route, queryParams, queryParamsHandling: 'merge', replaceUrl: true });
  }

  resettingDismissed = false;

  /** Resets all For you "Not interested" dismissals and reloads the For you feed. */
  resetDismissed(): void {
    if (this.resettingDismissed) {
      return;
    }
    this.confirm.confirm({
      messageKey: 'network.feed.resetDismissedConfirm',
      confirmKey: 'common.confirm'
    }).subscribe(confirmed => {
      if (!confirmed || this.resettingDismissed) {
        return;
      }
      this.resettingDismissed = true;
      this.network.resetForYouDismissals().subscribe({
        next: () => {
          this.resettingDismissed = false;
          this.notifications.success('network.feed.dismissalsReset');
          this.load(0);
        },
        error: () => {
          this.resettingDismissed = false;
          this.notifications.error('network.feed.postError');
        }
      });
    });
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
    const state = history.state as Record<string, unknown> | null;
    const share = state?.[SHARE_STATE] as NetworkShare | undefined;
    if (!share) {
      return;
    }
    this.shared = share;
    this.draft.setValue(share.text.slice(0, POST_MAX));
    if (NetworkFeedComponent.onPhone()) {
      this.openComposer();
    }
    history.replaceState({ ...state, [SHARE_STATE]: null }, '');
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
    const handle = suggestion.card.handle;
    if (this.followingHandles.has(handle)) {
      return;
    }
    this.followingHandles.add(handle);
    this.network.follow(handle).subscribe({
      next: () => {
        this.followingHandles.delete(handle);
        this.suggestions = this.suggestions.filter(item => item !== suggestion);
        this.load(0);
      },
      error: (error: HttpErrorResponse) => {
        this.followingHandles.delete(handle);
        this.notifications.error(error.status === 429 ? 'network.page.tooManyFollows' : 'network.page.followError');
      }
    });
  }

  /** **Not interested**: the post leaves For you at once, **Undo** bringing it back where it was. */
  notInterested(post: NetworkPost): void {
    const at = this.posts.indexOf(post);
    this.network.notInterested(post.id, true).subscribe({
      next: () => {
        this.posts = this.posts.filter(item => item !== post);
        this.notifications.successWithAction('network.post.notInterestedDone', 'network.post.undo').subscribe(() =>
          this.network.notInterested(post.id, false).subscribe({
            next: () => {
              const posts = [...this.posts];
              posts.splice(Math.max(0, at), 0, post);
              this.posts = posts;
            },
            error: () => this.notifications.error('network.feed.postError')
          }));
      },
      error: () => this.notifications.error('network.feed.postError')
    });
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
    const ids = shown.filter(post => post.kind === 'MISSION' && !(post.id in this.matches)).map(post => post.id);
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
    const value = this.missionFilters.getRawValue();
    return !!(value.skill || value.city || value.remote || value.rate || value.before || value.hideTaken);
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
    const filters = this.missionFilters.getRawValue();
    const skill = filters.skill.trim();
    const city = filters.city.trim();
    const remote = filters.remote;
    const rate = filters.rate;
    const query = {
      ...defaultOfferQuery(),
      matchesProfile: true,
      sort: 'MATCH' as const,
      size: BOARD_OFFERS,
      skills: skill ? [skill] : [],
      q: city || '',
      rateMin: rate ?? undefined,
      minRemoteDays: remote !== null && remote < 5 ? remote : undefined,
      workModes: remote === 5 ? ['REMOTE' as const] : []
    };
    this.boardAll = offerQueryToParams({ ...query, size: defaultOfferQuery().size });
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
    const low = offer.rateMin ?? offer.rateMax;
    const high = offer.rateMax ?? offer.rateMin;
    return low === high ? `${low} €` : `${low}–${high} €`;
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
    const reducedMotion = typeof window !== 'undefined' && window.matchMedia?.('(prefers-reduced-motion: reduce)').matches;
    this.feedTop?.nativeElement.scrollIntoView({ behavior: reducedMotion ? 'auto' : 'smooth', block: 'start' });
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
    const req$ = activeTab === 'forYou'
      ? this.network.forYou(page)
      : activeTab === 'missions'
        ? this.network.missions(page, this.missionFilters.getRawValue())
        : this.network.feed(page);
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
    const facts = this.kindFields?.facts() ?? null;
    const poll = this.kindFields?.poll() ?? null;
    const extras = [facts?.role, facts?.client, facts?.city, ...(poll?.choices ?? [])]
      .filter((part): part is string => !!part && part.trim().length > 0);
    const reviewText = extras.length ? `${text}\n${extras.join('\n')}` : text;
    this.confidentiality.review(reviewText).subscribe(choice => {
      if (choice?.action === 'publish') {
        this.postNow(extras.length ? text : choice.text);
        return;
      }
      this.isPosting = false;
      if (choice) {
        const lineCount = text.split('\n').length;
        this.draft.setValue(extras.length ? (choice.text.split('\n').slice(0, lineCount).join('\n') || text) : choice.text);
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
        this.notifications.error(error.status === 429 ? 'network.feed.tooManyPosts' : 'network.feed.postError');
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
    const at = this.scheduleAt.value ? new Date(this.scheduleAt.value).toISOString() : null;
    this.isPosting = true;
    const kind = this.kindFields?.kind.value ?? 'POST';
    const facts = this.kindFields?.facts() ?? null;
    const poll = this.kindFields?.poll() ?? null;
    const refs = this.filePicker?.refs() ?? [];
    const save$ = kind === 'POST' && !facts && !poll && refs.length === 0
      ? this.network.createDraft(text, at)
      : this.network.createDraft(text, at, kind, facts, poll, refs);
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
        this.notifications.error(error.status === 400 ? 'network.drafts.scheduleError' :
          error.status === 409 ? 'network.drafts.limit' : 'network.drafts.saveError');
      }
    });
  }

  remove(post: NetworkPost): void {
    this.confirm.confirm({ messageKey: 'network.feed.deleteConfirm', confirmKey: 'common.delete', danger: true }).subscribe(confirmed => {
      if (!confirmed) {
        return;
      }
      this.network.deletePost(post.id).subscribe({
        next: () => {
          this.posts = this.posts.filter(item => item.id !== post.id);
          this.notifications.success('network.feed.deleted');
        },
        error: () => this.notifications.error('common.deleteError')
      });
    });
  }
}
