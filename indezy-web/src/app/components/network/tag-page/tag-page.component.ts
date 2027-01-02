import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, OnInit, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatButtonToggleModule } from '@angular/material/button-toggle';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule } from '@ngx-translate/core';
import { EMPTY, Subscription, catchError, map, switchMap } from 'rxjs';

import { NetworkPost, Offer, TagPage, NetworkMeetup } from '../../../models';
import { OfferService } from '../../../services/offer/offer.service';
import { defaultOfferQuery, offerQueryToParams } from '../../../services/offer/offer-query';
import { CapabilitiesService } from '../../../services/admin/capabilities.service';
import { MemberAvatarComponent } from '../avatar/member-avatar.component';
import { NetworkMeetupsService } from '../../../services/network/network-meetups.service';
import { NetworkService } from '../../../services/network/network.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { PageHeaderComponent } from '../../../shared/components/page-header/page-header.component';
import { LoadFailedComponent } from '../../../shared/components/load-failed/load-failed.component';
import { confirmAndDeleteFeedPost } from '../feed/network-feed-stream.helper';
import { PostCardComponent } from '../post-card/post-card.component';
import { EventCardComponent } from '../events/event-card.component';
import { NetworkNavComponent } from '../nav/network-nav.component';

/** How many of the skill's open missions the page shows. */
const MISSIONS_SHOWN = 5;

/**
 * A tag's page (`/network/tags/<tag>`): following it, the posts naming it, the members whose cards show the skill and,
 * while the offer feed is on, its newest open missions for the skill.
 */
@Component({
  selector: 'app-tag-page',
  imports: [EventCardComponent, NetworkNavComponent, MemberAvatarComponent, LoadFailedComponent, MatButtonToggleModule, PageHeaderComponent, RouterLink, MatButtonModule, MatIconModule, MatProgressSpinnerModule, TranslateModule, PostCardComponent],
  templateUrl: './tag-page.component.html',
  styleUrls: ['./tag-page.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class TagPageComponent implements OnInit {
  private readonly route = inject(ActivatedRoute);
  private readonly network = inject(NetworkService);
  private readonly notifications = inject(NotificationService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);
  private readonly offers = inject(OfferService);
  private readonly capabilities = inject(CapabilitiesService);
  private readonly meetups = inject(NetworkMeetupsService);
  private readonly deletingPostIds = new Set<number>();

  page: TagPage | null = null;
  posts: NetworkPost[] = [];
  /** The posts the newest first, or the most liked (whatever the reaction) first. */
  sort: 'recent' | 'liked' = 'recent';
  /** The feed's newest open missions for the skill; none asked while the offer feed is off. */
  missions: Offer[] | null = null;
  /** The coming events naming the tag, three at most; none when they cannot be read. */
  events: NetworkMeetup[] | null = null;
  /** The offer feed's address for every mission of the skill. */
  allMissions: Record<string, unknown> = {};
  private orderSub?: Subscription;
  private moreSub?: Subscription;
  private eventsSub?: Subscription;
  private missionsSub?: Subscription;
  loading = true;
  loadFailed = false;
  loadingMore = false;
  private currentTag = '';

  ngOnInit(): void {
    this.route.paramMap.pipe(
      map(params => params.get('tag') ?? ''),
      switchMap(tag => {
        this.currentTag = tag;
        this.orderSub?.unsubscribe();
        this.moreSub?.unsubscribe();
        this.eventsSub?.unsubscribe();
        this.missionsSub?.unsubscribe();
        this.loading = true;
        this.loadFailed = false;
        this.loadingMore = false;
        return this.network.tagPage(tag).pipe(
          catchError(() => {
            this.loading = false;
            this.loadFailed = true;
            this.notifications.error('network.tags.loadError');
            this.changes.markForCheck();
            return EMPTY;
          })
        );
      }),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe(page => {
      this.loading = false;
      this.loadFailed = false;
      this.show(page);
    });
  }

  private reloadSub?: Subscription;
  togglingFollow = false;

  reload(): void {
    if (!this.currentTag) {
      return;
    }
    this.reloadSub?.unsubscribe();
    this.loading = true;
    this.loadFailed = false;
    this.reloadSub = this.network.tagPage(this.currentTag).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: page => {
        this.loading = false;
        this.loadFailed = false;
        this.show(page);
      },
      error: () => {
        this.loading = false;
        this.loadFailed = true;
        this.notifications.error('network.tags.loadError');
        this.changes.markForCheck();
      }
    });
  }

  more(): void {
    if (this.loadingMore || !this.page) {
      return;
    }
    this.loadingMore = true;
    this.moreSub?.unsubscribe();
    this.moreSub = this.network.tagPage(this.page.tag, this.page.posts.page + 1, this.sort)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
      next: page => {
        this.posts = [...this.posts, ...page.posts.posts];
        this.page = page;
        this.loadingMore = false;
        this.changes.markForCheck();
      },
      error: () => {
        this.loadingMore = false;
        this.notifications.error('network.tags.loadError');
        this.changes.markForCheck();
      }
    });
  }

  /** Lists the posts in the other order, from the first page. */
  order(sort: 'recent' | 'liked'): void {
    if (sort === this.sort || !this.page) {
      return;
    }
    this.sort = sort;
    this.moreSub?.unsubscribe();
    this.loadingMore = false;
    this.orderSub?.unsubscribe();
    this.orderSub = this.network.tagPage(this.page.tag, 0, sort)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
      next: page => this.show(page),
      error: () => this.notifications.error('network.tags.loadError')
    });
  }

  /** A post deleted by its author leaves the tag page once confirmed and removed on the server. */
  removedPost(post: NetworkPost): void {
    confirmAndDeleteFeedPost(this.confirm, this.network, this.notifications, post, () => {
      this.posts = this.posts.filter(item => item.id !== post.id);
      this.changes.markForCheck();
    }, this.destroyRef, {
      deletingIds: this.deletingPostIds,
      onConflict: () => this.reload()
    });
  }

  toggleFollow(): void {
    if (this.togglingFollow) {
      return;
    }
    const page = this.page!;
    this.togglingFollow = true;
    this.network.followTag(page.tag, !page.followed).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: tags => {
        this.togglingFollow = false;
        this.page = { ...page, followed: tags.includes(page.tag) };
        this.changes.markForCheck();
      },
      error: () => {
        this.togglingFollow = false;
        this.notifications.error('network.tags.followError');
        this.changes.markForCheck();
      }
    });
  }

  /** The rate range of an offer, in euros a day. */
  rate(offer: Offer): string {
    const low = offer.rateMin ?? offer.rateMax;
    const high = offer.rateMax ?? offer.rateMin;
    if (low === undefined || low === null) {
      return '';
    }
    return low === high ? `${low} €` : `${low}–${high} €`;
  }

  private show(page: TagPage): void {
    const changed = this.page?.tag !== page.tag;
    this.page = page;
    this.posts = page.posts.posts;
    if (changed) {
      this.loadMissions(page.tag);
      this.loadEvents(page.tag);
    }
    this.changes.markForCheck();
  }

  /** The coming events naming the tag, the soonest first; their failure leaves the section out. */
  private loadEvents(tag: string): void {
    this.eventsSub?.unsubscribe();
    this.events = null;
    this.eventsSub = this.meetups.list('UPCOMING', tag).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: found => {
        this.events = (found?.meetups ?? []).slice(0, 3);
        this.changes.markForCheck();
      },
      error: () => undefined
    });
  }

  /** The offer feed's newest missions naming the skill, while the feed is on; its failure leaves the section out. */
  private loadMissions(tag: string): void {
    this.missionsSub?.unsubscribe();
    if (this.capabilities.snapshot().features.OFFER_FEED !== true) {
      this.missions = null;
      return;
    }
    const query = { ...defaultOfferQuery(), skills: [tag], sort: 'NEWEST' as const, size: MISSIONS_SHOWN };
    this.allMissions = offerQueryToParams({ ...query, size: defaultOfferQuery().size });
    this.missionsSub = this.offers.searchQuietly(query).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: found => {
        this.missions = found.content;
        this.changes.markForCheck();
      },
      error: () => this.missions = null
    });
  }
}
