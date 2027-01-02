import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, OnInit, ViewChild, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { HttpErrorResponse } from '@angular/common/http';
import { FormControl, ReactiveFormsModule, Validators } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatMenuModule } from '@angular/material/menu';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatSlideToggleModule } from '@angular/material/slide-toggle';
import { TranslateModule } from '@ngx-translate/core';
import { EMPTY, catchError, debounceTime, distinctUntilChanged, map, switchMap } from 'rxjs';

import { CommunityMember, CommunityPage, MemberCard, NetworkPost } from '../../../models';
import { NetworkCommunitiesService } from '../../../services/network/network-communities.service';
import { NetworkService } from '../../../services/network/network.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { LoadFailedComponent } from '../../../shared/components/load-failed/load-failed.component';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { confirmAndDeleteFeedPost } from '../feed/network-feed-stream.helper';
import { MemberAvatarComponent } from '../avatar/member-avatar.component';
import { ConfidentialityGuardService } from '../confidentiality/confidentiality-guard.service';
import { FilePickerComponent } from '../files/file-picker.component';
import { NetworkMeCardComponent } from '../me-card/network-me-card.component';
import { MentionsDirective } from '../mentions/mentions.directive';
import { NetworkNavComponent } from '../nav/network-nav.component';
import { PostCardComponent } from '../post-card/post-card.component';
import { PostKindFieldsComponent } from '../post-kind/post-kind-fields.component';
import { NetworkSideComponent } from '../side/network-side.component';
import { TranslatedTitleStrategy } from '../../../shared/services/translated-title.strategy';
import { CommunityModerationHelper } from './community-moderation.helper';
import {
  CommunityComposerAndEditHost,
  runDeleteCommunity,
  runPublishCommunityPost,
  runSaveCommunityEdit
} from './community-composer-and-edit.helper';

/**
 * A community (`/network/communities/<slug>`): its name and description, **Join** or **Leave**, its feed with a full
 * composer for its members (kinds, polls, files, mentions, confidentiality check), search, pinned post, and its members;
 * its moderators remove posts and members (and can unban them), its creator names co-moderators, and the administrators
 * do all of it in every community.
 */
@Component({
  selector: 'app-network-community',
  imports: [ReactiveFormsModule, RouterLink, MatButtonModule, MatFormFieldModule, MatIconModule, MatInputModule, MatMenuModule, MatProgressSpinnerModule, MatSlideToggleModule,
    TranslateModule, LoadFailedComponent, MemberAvatarComponent, NetworkMeCardComponent, NetworkNavComponent, PostCardComponent, NetworkSideComponent,
    MentionsDirective, FilePickerComponent, PostKindFieldsComponent],
  templateUrl: './network-community.component.html',
  styleUrls: ['./network-community.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class NetworkCommunityComponent implements OnInit {
  /** Names the browser tab after what the page shows. */
  private readonly pageTitle = inject(TranslatedTitleStrategy);
  readonly communities = inject(NetworkCommunitiesService);
  private readonly network = inject(NetworkService);
  readonly confidentiality = inject(ConfidentialityGuardService, { optional: true });
  readonly notifications = inject(NotificationService);
  readonly confirm = inject(ConfirmDialogService);
  private readonly route = inject(ActivatedRoute);
  readonly router = inject(Router);
  readonly changes = inject(ChangeDetectorRef);
  readonly destroyRef = inject(DestroyRef);
  readonly busyKeys = new Set<string>();
  private readonly deletingPostIds = new Set<number>();
  private readonly moderation = new CommunityModerationHelper(this);

  @ViewChild('kindFields') kindFields?: PostKindFieldsComponent;
  @ViewChild('filePicker') filePicker?: FilePickerComponent;

  slug = '';
  page: CommunityPage | null = null;
  missing = false;
  loadFailed = false;
  membersFailed = false;
  requestsFailed = false;
  bannedFailed = false;
  tab: 'posts' | 'members' | 'requests' | 'banned' = 'posts';
  /** The members asking to join a private community, for its moderators. */
  requests: MemberCard[] | null = null;
  /** The members removed/banned from this community, for its moderators. */
  banned: MemberCard[] | null = null;
  posts: NetworkPost[] = [];
  postsPage = 0;
  morePosts = false;
  members: CommunityMember[] | null = null;
  readonly postQuery = new FormControl('', { nonNullable: true });
  readonly text = new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(3000)] });
  posting = false;
  editing = false;
  readonly name = new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(60)] });
  readonly description = new FormControl('', { nonNullable: true, validators: [Validators.maxLength(500)] });
  readonly privateCommunity = new FormControl(false, { nonNullable: true });

  ngOnInit(): void {
    this.postQuery.valueChanges.pipe(debounceTime(250), distinctUntilChanged(), takeUntilDestroyed(this.destroyRef))
      .subscribe(() => {
        if (this.page) {
          this.loadPosts(0);
        }
      });
    this.route.paramMap.pipe(map(params => params.get('slug') ?? ''), switchMap(slug => {
      this.slug = slug;
      this.page = null;
      this.missing = false;
      this.loadFailed = false;
      this.tab = 'posts';
      this.members = null;
      this.membersFailed = false;
      this.requests = null;
      this.requestsFailed = false;
      this.banned = null;
      this.bannedFailed = false;
      this.postQuery.setValue('', { emitEvent: false });
      this.reloadSub?.unsubscribe();
      this.postsSub?.unsubscribe();
      this.moderation.cancelAll();
      return this.communities.page(slug).pipe(
        catchError((error: unknown) => {
          if (error instanceof HttpErrorResponse && error.status !== 404) {
            this.loadFailed = true;
            this.notifications.error('network.communities.loadError');
          } else {
            this.missing = true;
          }
          this.changes.markForCheck();
          return EMPTY;
        })
      );
    }), takeUntilDestroyed(this.destroyRef)).subscribe(page => {
      this.page = page;
      this.loadFailed = false;
      this.pageTitle.nameCurrentPage(page.community.name);
      this.loadPosts(0);
      this.changes.markForCheck();
    });
  }

  reload(): void {
    const slug = this.slug;
    if (!slug) {
      return;
    }
    this.reloadSub?.unsubscribe();
    this.page = null;
    this.missing = false;
    this.loadFailed = false;
    this.changes.markForCheck();
    this.reloadSub = this.communities.page(slug).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: page => {
        if (slug !== this.slug) {
          return;
        }
        this.page = page;
        this.pageTitle.nameCurrentPage(page.community.name);
        this.loadPosts(0);
        this.changes.markForCheck();
      },
      error: (error: unknown) => {
        if (slug !== this.slug) {
          return;
        }
        if (error instanceof HttpErrorResponse && error.status !== 404) {
          this.loadFailed = true;
          this.notifications.error('network.communities.loadError');
        } else {
          this.missing = true;
        }
        this.changes.markForCheck();
      }
    });
  }

  private reloadSub?: import('rxjs').Subscription;
  private postsSub?: import('rxjs').Subscription;
  loadingMorePosts = false;

  loadPosts(page: number): void {
    if (page > 0 && this.loadingMorePosts) {
      return;
    }
    this.postsSub?.unsubscribe();
    this.loadingMorePosts = page > 0;
    const query = this.postQuery.value.trim();
    const request$ = query ? this.communities.posts(this.slug, page, query) : this.communities.posts(this.slug, page);
    this.postsSub = request$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: found => {
        this.loadingMorePosts = false;
        this.posts = page === 0 ? found.posts : [...this.posts, ...found.posts];
        this.postsPage = found.page;
        this.morePosts = found.more;
        this.changes.markForCheck();
      },
      error: () => {
        this.loadingMorePosts = false;
        this.notifications.error('network.communities.loadError');
        this.changes.markForCheck();
      }
    });
  }

  /** A post deleted by its author leaves the community feed once confirmed and removed on the server. */
  removedPost(post: NetworkPost): void {
    confirmAndDeleteFeedPost(this.confirm, this.network, this.notifications, post, () => {
      this.posts = this.posts.filter(item => item.id !== post.id);
      if (this.page?.pinnedPostId === post.id) {
        this.page = { ...this.page, pinnedPostId: null };
      }
      this.changes.markForCheck();
    }, this.destroyRef, {
      deletingIds: this.deletingPostIds,
      onConflict: () => this.loadPosts(0)
    });
  }

  showMembers(): void {
    this.moderation.showMembers();
  }

  /** Lists banned/removed members for moderators so they can unban them. */
  showBanned(): void {
    this.moderation.showBanned();
  }

  togglingMembership = false;
  savingEdit = false;
  deletingCommunity = false;

  isBusy(key: string): boolean {
    return this.busyKeys.has(key);
  }

  unban(member: MemberCard): void {
    this.moderation.unban(member);
  }

  /** Joins (or asks to join a private one), leaves, or withdraws the request. */
  toggleMembership(): void {
    if (this.togglingMembership || !this.page) {
      return;
    }
    const leaving = this.page.community.joined || this.page.community.requested;
    const run = (): void => {
      if (this.togglingMembership) {
        return;
      }
      this.togglingMembership = true;
      this.changes.markForCheck();
      (leaving ? this.communities.leave(this.slug) : this.communities.join(this.slug)).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: page => {
          this.togglingMembership = false;
          this.page = page;
          this.changes.markForCheck();
        },
        error: (error: HttpErrorResponse) => {
          this.togglingMembership = false;
          this.notifications.error(error.status === 409 ? 'network.communities.removedFrom' : 'network.communities.saveError');
          this.changes.markForCheck();
        }
      });
    };
    if (this.page.community.joined) {
      this.confirm.confirm({
        messageKey: 'network.communities.leaveConfirm',
        messageParams: { name: this.page.community.name },
        confirmKey: 'network.communities.leave',
        danger: true
      }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
        if (confirmed) {
          run();
        }
      });
      return;
    }
    run();
  }

  /** The requests to join, for its moderators. */
  showRequests(): void {
    this.moderation.showRequests();
  }

  /** Lets a member in, or declines; the community counts them in. */
  answer(member: MemberCard, accepted: boolean): void {
    this.moderation.answer(member, accepted);
  }

  private composerHost(): CommunityComposerAndEditHost {
    return this;
  }

  /** Posts in the community, on top of its feed (with full kind, poll, files and confidentiality guard). */
  publish(): void {
    runPublishCommunityPost(this.composerHost());
  }

  /** Pins or unpins a post at the top of the community feed (moderators only). */
  togglePin(post: NetworkPost): void {
    this.moderation.togglePin(post);
  }

  /** A moderator takes a post out of the community, deleting it, once confirmed. */
  removePost(post: NetworkPost): void {
    this.moderation.removePost(post);
  }

  /** A moderator removes a member, who cannot join again, once confirmed. */
  removeMember(member: CommunityMember): void {
    this.moderation.removeMember(member);
  }

  /** The creator names a co-moderator, or no longer. */
  toggleModerator(member: CommunityMember): void {
    this.moderation.toggleModerator(member);
  }

  startEditing(): void {
    this.name.setValue(this.page!.community.name);
    this.description.setValue(this.page!.community.description ?? '');
    this.privateCommunity.setValue(this.page!.community.privateCommunity);
    this.editing = true;
  }

  saveEdit(): void {
    runSaveCommunityEdit(this.composerHost());
  }

  /** Its creator (or an administrator) deletes the community, once confirmed; its posts stay as plain posts. */
  deleteCommunity(): void {
    runDeleteCommunity(this.composerHost());
  }
}
