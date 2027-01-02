import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, OnInit, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { HttpErrorResponse } from '@angular/common/http';
import { DatePipe } from '@angular/common';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { MatTooltipModule } from '@angular/material/tooltip';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatDialog } from '@angular/material/dialog';
import { MatMenuModule } from '@angular/material/menu';
import { TranslateModule } from '@ngx-translate/core';
import { EMPTY, Observable, Subject, catchError, distinctUntilChanged, map, skip, switchMap, takeUntil } from 'rxjs';

import { AuthorActivity, MemberAbout, MemberCard, MemberPage, MutualFollows, NetworkPost } from '../../../models';
import { ShownTestimonial } from '../../../models/testimonial.models';
import { NetworkService } from '../../../services/network/network.service';
import { NetworkMessagesService } from '../../../services/network/network-messages.service';
import { ReportDialogComponent } from '../report-dialog/report-dialog.component';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { MemberCardComponent } from '../member-card/member-card.component';
import { PostCardComponent } from '../post-card/post-card.component';
import { MemberAvatarComponent, memberGradient, openToWork } from '../avatar/member-avatar.component';
import { NetworkNavComponent } from '../nav/network-nav.component';
import { SavedPostsComponent } from '../saved/saved-posts.component';
import { NetworkDraftsComponent } from '../drafts/network-drafts.component';
import { NetworkMeCardComponent } from '../me-card/network-me-card.component';
import { NetworkSideComponent } from '../side/network-side.component';
import { NetworkViewersComponent } from '../viewers/network-viewers.component';
import { CardStrengthComponent } from '../card-strength/card-strength.component';
import { TranslatedTitleStrategy } from '../../../shared/services/translated-title.strategy';

/** Which list of the page is open: the member's followers or follows, or, on the reader's own page, their saved posts or drafts. */
export type MemberList = 'followers' | 'following' | 'saved' | 'drafts' | 'recommendations' | 'viewers';
const LISTS: MemberList[] = ['followers', 'following', 'saved', 'drafts', 'recommendations', 'viewers'];
/** The tabs of the reader's own page alone. */
const OWN_LISTS: MemberList[] = ['saved', 'drafts', 'viewers'];

/**
 * A member's page (`/m/<handle>`): the card, the members following them and they follow, the skills they share with
 * the viewer, and **Follow**; on the viewer's own page, removing a follower.
 */
@Component({
  selector: 'app-member-page',
  imports: [DatePipe, CardStrengthComponent, SavedPostsComponent, NetworkDraftsComponent, NetworkViewersComponent, NetworkMeCardComponent, NetworkSideComponent, NetworkNavComponent, MatTooltipModule, MemberAvatarComponent, RouterLink, MatButtonModule, MatIconModule, MatMenuModule, TranslateModule, MemberCardComponent, PostCardComponent],
  templateUrl: './member-page.component.html',
  styleUrls: ['./member-page.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class MemberPageComponent implements OnInit {
  /** Names the browser tab after what the page shows. */
  private readonly pageTitle = inject(TranslatedTitleStrategy);
  private readonly route = inject(ActivatedRoute);
  private readonly network = inject(NetworkService);
  private readonly dialog = inject(MatDialog);
  private readonly notifications = inject(NotificationService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);
  private readonly messages = inject(NetworkMessagesService);
  private readonly router = inject(Router);

  page: MemberPage | null = null;
  /** Why the page cannot be shown: the viewer is not a member yet, or no member holds the handle. */
  problem: 'notMember' | 'notFound' | 'error' | null = null;
  loading = true;
  list: MemberList | null = null;
  readonly openToWork = openToWork;

  togglingOpenToWork = false;

  /** **Open to work** in one click from one's own page, or back to the availability the won missions tell. */
  toggleOpenToWork(): void {
    if (this.togglingOpenToWork || !this.page) {
      return;
    }
    this.togglingOpenToWork = true;
    const on = !openToWork(this.page.card);
    const version = this.network.resolveMemberVersion?.();
    const req$ = version !== undefined ? this.network.setOpenToWork(on, version) : this.network.setOpenToWork(on);
    req$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: membership => {
        this.togglingOpenToWork = false;
        if (membership.card && this.page) {
          this.page = { ...this.page, card: membership.card };
        }
        this.notifications.success(on ? 'network.openToWork.onDone' : 'network.openToWork.offDone');
        this.changes.markForCheck();
      },
      error: (error: unknown) => {
        this.togglingOpenToWork = false;
        if (error instanceof HttpErrorResponse && error.status === 409) {
          this.notifications.error('errors.recordChangedMeanwhile');
          const handle = this.page?.card.handle;
          if (handle) {
            this.network.page(handle).pipe(takeUntil(this.pageChange$), takeUntilDestroyed(this.destroyRef)).subscribe({
              next: fresh => {
                this.page = fresh;
                this.changes.markForCheck();
              },
              error: () => undefined
            });
          }
        } else {
          this.notifications.error('network.page.followError');
        }
        this.changes.markForCheck();
      }
    });
  }

  /** The member's About section and the missions they list. */
  about: MemberAbout | null = null;
  /** The post the member pinned at the top of their page, when the viewer may read it. */
  pinnedPost: NetworkPost | null = null;
  /** The members the reader follows who follow this member too. */
  mutual: MutualFollows | null = null;
  /** The reader's activity, beside their own page. */
  activity: AuthorActivity | null = null;
  /** The testimonials the member approved, signed by their authors. */
  recommendations: ShownTestimonial[] = [];
  members: MemberCard[] = [];
  isFollowing = false;
  isOpening = false;
  muting = false;
  blocking = false;
  posts: NetworkPost[] = [];
  postsPage = 0;
  morePosts = false;
  loadingMorePosts = false;
  private readonly pageChange$ = new Subject<void>();
  private membersListSub?: import('rxjs').Subscription;
  private postsSub?: import('rxjs').Subscription;

  ngOnInit(): void {
    this.destroyRef.onDestroy(() => {
      this.membersListSub?.unsubscribe();
      this.postsSub?.unsubscribe();
      this.pageChange$.next();
      this.pageChange$.complete();
    });
    this.route.paramMap.pipe(map(params => params.get('handle') ?? ''), switchMap(handle => {
      this.pageChange$.next();
      this.postsSub?.unsubscribe();
      this.loadingMorePosts = false;
      this.loading = true;
      this.list = null;
      return this.network.page(handle).pipe(
        catchError((error: HttpErrorResponse) => {
          this.loading = false;
          this.problem = error.status === 409 ? 'notMember' : error.status === 404 ? 'notFound' : 'error';
          this.changes.markForCheck();
          return EMPTY;
        })
      );
    }), takeUntilDestroyed(this.destroyRef)).subscribe(page => {
      this.page = page;
      this.pageTitle.nameCurrentPage(`${page.card.firstName} ${page.card.lastName}`);
      this.problem = null;
      this.loading = false;
      this.loadPosts(0);
      this.loadRecommendations(page.card.handle);
      this.loadPinned(page.pinnedPostId ?? null);
      this.about = null;
      this.network.memberAbout(page.card.handle).pipe(takeUntil(this.pageChange$), takeUntilDestroyed(this.destroyRef)).subscribe({
        next: about => {
          this.about = about;
          this.changes.markForCheck();
        },
        error: () => this.about = null
      });
      if (!page.own) {
        // Told to the member under **Who viewed my page**, in the background.
        this.network.recordView(page.card.handle).pipe(takeUntil(this.pageChange$), takeUntilDestroyed(this.destroyRef)).subscribe({ error: () => undefined });
        this.mutual = null;
        this.network.mutual(page.card.handle).pipe(takeUntil(this.pageChange$), takeUntilDestroyed(this.destroyRef)).subscribe({
          next: mutual => {
            this.mutual = mutual.count ? mutual : null;
            this.changes.markForCheck();
          },
          error: () => this.mutual = null
        });
      } else {
        this.network.activity(true).pipe(takeUntil(this.pageChange$), takeUntilDestroyed(this.destroyRef)).subscribe({
          next: activity => {
            this.activity = activity;
            this.changes.markForCheck();
          },
          error: () => this.activity = null
        });
      }
      this.openTab(this.route.snapshot.queryParamMap.get('tab'));
      this.changes.markForCheck();
    });
    // A tab asked from elsewhere on the same page (the card beside the feed).
    this.route.queryParamMap.pipe(map(params => params.get('tab')), distinctUntilChanged(), skip(1), takeUntilDestroyed(this.destroyRef))
      .subscribe(tab => {
        if (this.page) {
          this.openTab(tab);
          this.changes.markForCheck();
        }
      });
  }

  /** Follow, Ask to follow a private card, Request sent (to withdraw it), or Unfollow. */
  followLabel(page: MemberPage): string {
    if (page.followed) {
      return 'network.page.unfollow';
    }
    if (page.requested) {
      return 'network.page.requested';
    }
    return page.privateCard ? 'network.page.askToFollow' : 'network.page.follow';
  }

  toggleFollow(): void {
    if (this.isFollowing || !this.page) {
      return;
    }
    const page = this.page;
    const request: Observable<MemberPage> = page.followed || page.requested ? this.network.unfollow(page.card.handle) :
      this.network.follow(page.card.handle);
    this.isFollowing = true;
    request.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: updated => {
        this.page = updated;
        this.isFollowing = false;
        if (this.list === 'followers') {
          this.show('followers');
        }
      },
      error: (error: HttpErrorResponse) => {
        this.isFollowing = false;
        this.notifications.error(error.status === 429 ? 'network.page.tooManyFollows' : 'network.page.followError');
      }
    });
  }

  /** The cover band, in the member's color. */
  get cover(): string {
    return memberGradient(this.page?.card.handle ?? '', 120);
  }

  /** Opens the tab the address names (the saved posts and drafts are the reader's own), else the posts. */
  private openTab(asked: string | null): void {
    const tab = asked as MemberList | null;
    if (tab && LISTS.includes(tab) && (this.page?.own || !OWN_LISTS.includes(tab))) {
      this.show(tab);
    } else {
      this.list = null;
    }
  }

  /** The pinned post, read as the viewer may read it (none when it cannot be, silently: a private community's, a deleted one). */
  private loadPinned(id: number | null): void {
    this.pinnedPost = null;
    if (id === null) {
      return;
    }
    this.network.onePost(id, true).pipe(takeUntil(this.pageChange$), takeUntilDestroyed(this.destroyRef)).subscribe({
      next: post => {
        this.pinnedPost = post;
        this.changes.markForCheck();
      },
      error: () => this.pinnedPost = null
    });
  }

  /** The member's own posts below the pinned one. */
  get listedPosts(): NetworkPost[] {
    return this.pinnedPost ? this.posts.filter(post => post.id !== this.pinnedPost!.id) : this.posts;
  }

  /** The reader pinned a post, or unpinned the one pinned: the page shows it first, or no longer. */
  pinChanged(post: NetworkPost, pinned: boolean): void {
    this.pinnedPost = pinned ? post : null;
    if (this.page) {
      this.page = { ...this.page, pinnedPostId: pinned ? post.id : null };
    }
  }

  /** The member's recommendations, for their tab (shown once there is one, or on one's own page to ask for some). */
  private loadRecommendations(handle: string): void {
    this.recommendations = [];
    this.network.recommendations(handle).pipe(takeUntil(this.pageChange$), takeUntilDestroyed(this.destroyRef)).subscribe({
      next: found => {
        this.recommendations = found;
        this.changes.markForCheck();
      },
      error: () => this.recommendations = []
    });
  }

  /** "Followed by Léo, whom you follow", "… Léo and Inès", or "… Léo and 3 other members you follow". */
  mutualText(mutual: MutualFollows): { key: string; params: Record<string, unknown> } {
    const [first, second] = mutual.members;
    if (mutual.count === 1) {
      return { key: 'network.page.mutualOne', params: { name: first.firstName } };
    }
    return mutual.count === 2 ? { key: 'network.page.mutualTwo', params: { name: first.firstName, other: second.firstName } } :
      { key: 'network.page.mutualMany', params: { name: first.firstName, others: mutual.count - 1 } };
  }

  /** Back to the member's posts from a list. */
  showPosts(): void {
    this.list = null;
  }

  /** Opens a list, or closes it when open. */
  show(list: MemberList): void {
    this.membersListSub?.unsubscribe();
    const handle = this.page!.card.handle;
    this.list = list;
    if (list === 'saved' || list === 'drafts' || list === 'recommendations' || list === 'viewers') {
      return;
    }
    this.members = [];
    this.changes.markForCheck();
    this.membersListSub = (list === 'followers' ? this.network.followers(handle) : this.network.following(handle))
      .pipe(takeUntil(this.pageChange$), takeUntilDestroyed(this.destroyRef)).subscribe({
        next: members => {
          this.members = members;
          this.changes.markForCheck();
        },
        error: () => this.notifications.error('network.page.listError')
      });
  }

  /** Mutes the member, or no longer. */
  toggleMute(): void {
    if (this.muting || !this.page) {
      return;
    }
    const page = this.page;
    this.muting = true;
    this.network.mute(page.card.handle, !page.muted).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: updated => {
        this.muting = false;
        this.page = updated;
        this.notifications.success(updated.muted ? 'network.page.mutedDone' : 'network.page.unmutedDone');
        this.changes.markForCheck();
      },
      error: () => {
        this.muting = false;
        this.notifications.error('network.page.followError');
        this.changes.markForCheck();
      }
    });
  }

  /** Blocks the member once confirmed, or unblocks them. */
  toggleBlock(): void {
    if (this.blocking || !this.page) {
      return;
    }
    const page = this.page;
    const block = (): void => {
      this.blocking = true;
      this.network.block(page.card.handle, !page.blocked).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: updated => {
          this.blocking = false;
          this.page = updated;
          this.list = null;
          this.notifications.success(updated.blocked ? 'network.page.blockedDone' : 'network.page.unblockedDone');
          this.changes.markForCheck();
        },
        error: () => {
          this.blocking = false;
          this.notifications.error('network.page.followError');
          this.changes.markForCheck();
        }
      });
    };
    if (page.blocked) {
      block();
      return;
    }
    this.confirm.confirm({ messageKey: 'network.page.blockConfirm', messageParams: { name: page.card.firstName }, confirmKey: 'network.page.block',
      danger: true }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (confirmed) {
        block();
      }
    });
  }

  loadPosts(page: number): void {
    if (page > 0 && this.loadingMorePosts) {
      return;
    }
    if (page === 0) {
      this.postsSub?.unsubscribe();
    }
    this.loadingMorePosts = page > 0;
    this.postsSub = this.network.memberPosts(this.page!.card.handle, page).pipe(takeUntil(this.pageChange$), takeUntilDestroyed(this.destroyRef)).subscribe({
      next: found => {
        this.loadingMorePosts = false;
        if (page === 0) {
          this.posts = found.posts;
        } else {
          const seen = new Set(this.posts.map(item => item.id));
          this.posts = [...this.posts, ...found.posts.filter(item => !seen.has(item.id))];
        }
        this.postsPage = found.page;
        this.morePosts = found.more;
        this.changes.markForCheck();
      },
      error: () => {
        this.loadingMorePosts = false;
        this.notifications.error('network.feed.loadError');
        this.changes.markForCheck();
      }
    });
  }

  removePost(post: NetworkPost): void {
    this.confirm.confirm({ messageKey: 'network.feed.deleteConfirm', confirmKey: 'common.delete', danger: true })
      .pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (confirmed) {
        this.network.deletePost(post.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
          next: () => {
            this.posts = this.posts.filter(item => item.id !== post.id);
            if (this.pinnedPost?.id === post.id) {
              this.pinnedPost = null;
            }
          },
          error: () => this.notifications.error('common.deleteError')
        });
      }
    });
  }

  readonly removingFollowers = new Set<string>();

  removeFollower(member: MemberCard): void {
    if (this.removingFollowers.has(member.handle)) {
      return;
    }
    this.confirm.confirm({
      messageKey: 'network.page.removeFollowerConfirm',
      messageParams: { name: member.firstName },
      confirmKey: 'common.delete',
      danger: true
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (!confirmed || this.removingFollowers.has(member.handle)) {
        return;
      }
      this.removingFollowers.add(member.handle);
      this.network.removeFollower(member.handle).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: () => {
          this.removingFollowers.delete(member.handle);
          this.members = this.members.filter(item => item.handle !== member.handle);
          this.page = { ...this.page!, followers: this.page!.followers - 1 };
          this.notifications.success('network.page.followerRemoved');
        },
        error: () => {
          this.removingFollowers.delete(member.handle);
          this.notifications.error('network.page.followError');
        }
      });
    });
  }

  /** Opens the conversation with the member, once either follows the other (a follow accepted, not a request waiting). */
  message(): void {
    if (this.isOpening || !this.page) {
      return;
    }
    this.isOpening = true;
    this.messages.open(this.page.card.handle).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: conversation => {
        this.isOpening = false;
        void this.router.navigate(['/network/messages', conversation.id]);
      },
      error: (error: HttpErrorResponse) => {
        this.isOpening = false;
        this.notifications.error(error.status === 429 ? 'network.messages.tooManyNew' : 'network.messages.openError');
      }
    });
  }

  /** Reports the member to the moderators. */
  report(): void {
    ReportDialogComponent.open(this.dialog, { target: 'members', id: this.page!.card.handle })
      .pipe(takeUntilDestroyed(this.destroyRef)).subscribe();
  }
}
