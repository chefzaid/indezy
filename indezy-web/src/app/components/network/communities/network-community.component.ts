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
import { NotificationService } from '../../../services/notification/notification.service';
import { LoadFailedComponent } from '../../../shared/components/load-failed/load-failed.component';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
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
  private readonly communities = inject(NetworkCommunitiesService);
  private readonly confidentiality = inject(ConfidentialityGuardService, { optional: true });
  private readonly notifications = inject(NotificationService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);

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
      this.membersSub?.unsubscribe();
      this.requestsSub?.unsubscribe();
      this.bannedSub?.unsubscribe();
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
  private membersSub?: import('rxjs').Subscription;
  private requestsSub?: import('rxjs').Subscription;
  private bannedSub?: import('rxjs').Subscription;

  loadPosts(page: number): void {
    this.postsSub?.unsubscribe();
    const query = this.postQuery.value.trim();
    const request$ = query ? this.communities.posts(this.slug, page, query) : this.communities.posts(this.slug, page);
    this.postsSub = request$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: found => {
        this.posts = page === 0 ? found.posts : [...this.posts, ...found.posts];
        this.postsPage = found.page;
        this.morePosts = found.more;
        this.changes.markForCheck();
      },
      error: () => this.notifications.error('network.communities.loadError')
    });
  }

  /** A post deleted by its author leaves the community feed. */
  removedPost(post: NetworkPost): void {
    this.posts = this.posts.filter(item => item.id !== post.id);
    if (this.page?.pinnedPostId === post.id) {
      this.page = { ...this.page, pinnedPostId: null };
    }
    this.changes.markForCheck();
  }

  showMembers(): void {
    this.tab = 'members';
    this.membersFailed = false;
    this.membersSub?.unsubscribe();
    this.membersSub = this.communities.members(this.slug).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: members => {
        this.members = members;
        this.membersFailed = false;
        this.changes.markForCheck();
      },
      error: () => {
        this.membersFailed = true;
        this.notifications.error('network.communities.loadError');
        this.changes.markForCheck();
      }
    });
  }

  /** Lists banned/removed members for moderators so they can unban them. */
  showBanned(): void {
    this.tab = 'banned';
    this.bannedFailed = false;
    this.bannedSub?.unsubscribe();
    this.bannedSub = this.communities.banned(this.slug).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: banned => {
        this.banned = banned;
        this.bannedFailed = false;
        this.changes.markForCheck();
      },
      error: () => {
        this.bannedFailed = true;
        this.notifications.error('network.communities.loadError');
        this.changes.markForCheck();
      }
    });
  }

  private readonly busyKeys = new Set<string>();
  togglingMembership = false;
  savingEdit = false;
  deletingCommunity = false;

  isBusy(key: string): boolean {
    return this.busyKeys.has(key);
  }

  unban(member: MemberCard): void {
    const key = `unban:${member.handle}`;
    if (this.busyKeys.has(key)) {
      return;
    }
    this.busyKeys.add(key);
    this.changes.markForCheck();
    this.communities.unban(this.slug, member.handle).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.busyKeys.delete(key);
        this.banned = (this.banned ?? []).filter(item => item.handle !== member.handle);
        this.notifications.success('network.communities.unbanned');
        this.changes.markForCheck();
      },
      error: () => {
        this.busyKeys.delete(key);
        this.notifications.error('network.communities.saveError');
        this.changes.markForCheck();
      }
    });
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
    this.tab = 'requests';
    this.requestsFailed = false;
    this.requestsSub?.unsubscribe();
    this.requestsSub = this.communities.requests(this.slug).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: requests => {
        this.requests = requests;
        this.requestsFailed = false;
        this.changes.markForCheck();
      },
      error: () => {
        this.requestsFailed = true;
        this.notifications.error('network.communities.loadError');
        this.changes.markForCheck();
      }
    });
  }

  /** Lets a member in, or declines; the community counts them in. */
  answer(member: MemberCard, accepted: boolean): void {
    const key = `answer:${member.handle}`;
    if (this.busyKeys.has(key)) {
      return;
    }
    this.busyKeys.add(key);
    this.changes.markForCheck();
    this.communities.answer(this.slug, member.handle, accepted).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: requests => {
        this.busyKeys.delete(key);
        this.requests = requests;
        if (accepted) {
          this.page = { ...this.page!, community: { ...this.page!.community, members: this.page!.community.members + 1 } };
        }
        this.changes.markForCheck();
      },
      error: () => {
        this.busyKeys.delete(key);
        this.notifications.error('network.communities.saveError');
        this.changes.markForCheck();
      }
    });
  }

  /** Posts in the community, on top of its feed (with full kind, poll, files and confidentiality guard). */
  publish(): void {
    const raw = this.text.value.trim();
    if (!raw || this.text.invalid || this.posting || (this.kindFields && !this.kindFields.valid) || (this.filePicker && !this.filePicker.valid)) {
      return;
    }
    this.posting = true;
    const facts = this.kindFields?.facts() ?? null;
    const poll = this.kindFields?.poll() ?? null;
    const extras = [facts?.role, facts?.client, facts?.city, ...(poll?.choices ?? [])]
      .filter((part): part is string => !!part && part.trim().length > 0);
    const reviewText = extras.length ? `${raw}\n${extras.join('\n')}` : raw;
    if (!this.confidentiality) {
      this.submitPost(raw);
      return;
    }
    this.confidentiality.review(reviewText).subscribe(choice => {
      if (choice?.action === 'publish') {
        this.submitPost(extras.length ? raw : choice.text);
        return;
      }
      this.posting = false;
      if (choice) {
        const lineCount = raw.split('\n').length;
        this.text.setValue(extras.length ? (choice.text.split('\n').slice(0, lineCount).join('\n') || raw) : choice.text);
        this.notifications.success('network.confidentiality.anonymized');
      }
      this.changes.markForCheck();
    });
  }

  private submitPost(text: string): void {
    const kind = this.kindFields?.kind.value ?? 'POST';
    const details = this.kindFields?.facts() ?? null;
    const poll = this.kindFields?.poll() ?? null;
    const files = this.filePicker?.refs() ?? [];
    const payload = kind === 'POST' && !details && !poll && files.length === 0
      ? text
      : { text, kind, details, poll, files };
    this.communities.post(this.slug, payload).subscribe({
      next: post => {
        this.posting = false;
        this.text.reset();
        this.kindFields?.reset();
        this.filePicker?.clear();
        if (post) {
          const pinnedId = this.page?.pinnedPostId ?? null;
          if (pinnedId && this.posts.length > 0 && this.posts[0].id === pinnedId) {
            this.posts = [this.posts[0], post, ...this.posts.slice(1)];
          } else {
            this.posts = [post, ...this.posts];
          }
        } else {
          this.notifications.success('network.feed.held');
        }
        this.changes.markForCheck();
      },
      error: () => {
        this.posting = false;
        this.notifications.error('network.feed.postError');
        this.changes.markForCheck();
      }
    });
  }

  /** Pins or unpins a post at the top of the community feed (moderators only). */
  togglePin(post: NetworkPost): void {
    const key = `pin:${post.id}`;
    if (this.busyKeys.has(key)) {
      return;
    }
    this.busyKeys.add(key);
    this.changes.markForCheck();
    const pinned = this.page?.pinnedPostId === post.id;
    this.communities.pinPost(this.slug, pinned ? null : post.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: page => {
        this.busyKeys.delete(key);
        this.page = page;
        if (page.pinnedPostId === post.id) {
          this.posts = [post, ...this.posts.filter(item => item.id !== post.id)];
        }
        this.notifications.success(pinned ? 'network.communities.unpinned' : 'network.communities.pinned');
        this.changes.markForCheck();
      },
      error: () => {
        this.busyKeys.delete(key);
        this.notifications.error('network.communities.saveError');
        this.changes.markForCheck();
      }
    });
  }

  /** A moderator takes a post out of the community, deleting it, once confirmed. */
  removePost(post: NetworkPost): void {
    const key = `post:${post.id}`;
    if (this.busyKeys.has(key)) {
      return;
    }
    this.confirm.confirm({ messageKey: 'network.communities.removePostConfirm', confirmKey: 'common.delete', danger: true })
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(confirmed => {
        if (!confirmed || this.busyKeys.has(key)) {
          return;
        }
        this.busyKeys.add(key);
        this.communities.removePost(this.slug, post.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
          next: () => {
            this.busyKeys.delete(key);
            const wasPinned = this.page?.pinnedPostId === post.id;
            this.posts = this.posts.filter(item => item.id !== post.id);
            if (wasPinned && this.page) {
              this.page = { ...this.page, pinnedPostId: null };
              this.communities.page(this.slug).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
                next: fresh => {
                  this.page = fresh;
                  this.changes.markForCheck();
                },
                error: () => undefined
              });
            }
            this.changes.markForCheck();
          },
          error: () => {
            this.busyKeys.delete(key);
            this.notifications.error('network.communities.saveError');
            this.changes.markForCheck();
          }
        });
      });
  }

  /** A moderator removes a member, who cannot join again, once confirmed. */
  removeMember(member: CommunityMember): void {
    const key = `member:${member.card.handle}`;
    if (this.busyKeys.has(key)) {
      return;
    }
    this.confirm.confirm({ messageKey: 'network.communities.removeMemberConfirm', messageParams: { name: member.card.firstName },
      confirmKey: 'common.delete', danger: true }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (!confirmed || this.busyKeys.has(key)) {
        return;
      }
      this.busyKeys.add(key);
      this.changes.markForCheck();
      this.communities.removeMember(this.slug, member.card.handle).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: () => {
          this.busyKeys.delete(key);
          this.members = (this.members ?? []).filter(item => item !== member);
          this.page = { ...this.page!, community: { ...this.page!.community, members: this.page!.community.members - 1 } };
          this.changes.markForCheck();
        },
        error: () => {
          this.busyKeys.delete(key);
          this.notifications.error('network.communities.saveError');
          this.changes.markForCheck();
        }
      });
    });
  }

  /** The creator names a co-moderator, or no longer. */
  toggleModerator(member: CommunityMember): void {
    const key = `mod:${member.card.handle}`;
    if (this.busyKeys.has(key)) {
      return;
    }
    this.busyKeys.add(key);
    this.changes.markForCheck();
    this.communities.setModerator(this.slug, member.card.handle, !member.moderator).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: members => {
        this.busyKeys.delete(key);
        this.members = members;
        this.changes.markForCheck();
      },
      error: () => {
        this.busyKeys.delete(key);
        this.notifications.error('network.communities.saveError');
        this.changes.markForCheck();
      }
    });
  }

  startEditing(): void {
    this.name.setValue(this.page!.community.name);
    this.description.setValue(this.page!.community.description ?? '');
    this.privateCommunity.setValue(this.page!.community.privateCommunity);
    this.editing = true;
  }

  saveEdit(): void {
    if (this.savingEdit || this.name.invalid || this.description.invalid) {
      return;
    }
    this.savingEdit = true;
    this.changes.markForCheck();
    const version = this.page?.community.version;
    const update$ = version !== undefined
      ? this.communities.update(this.slug, this.name.value.trim(), this.description.value.trim() || null, this.privateCommunity.value, version)
      : this.communities.update(this.slug, this.name.value.trim(), this.description.value.trim() || null, this.privateCommunity.value);
    update$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: page => {
        this.savingEdit = false;
        this.page = page;
        this.editing = false;
        this.changes.markForCheck();
      },
      error: (error: unknown) => {
        this.savingEdit = false;
        if (error instanceof HttpErrorResponse && error.status === 409) {
          this.editing = false;
          this.notifications.error('errors.recordChangedMeanwhile');
          this.changes.markForCheck();
          this.reload();
          return;
        }
        this.notifications.error('network.communities.saveError');
        this.changes.markForCheck();
      }
    });
  }

  /** Its creator (or an administrator) deletes the community, once confirmed; its posts stay as plain posts. */
  deleteCommunity(): void {
    if (this.deletingCommunity) {
      return;
    }
    this.confirm.confirm({ messageKey: 'network.communities.deleteConfirm', confirmKey: 'common.delete', danger: true })
      .pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (!confirmed || this.deletingCommunity) {
        return;
      }
      this.deletingCommunity = true;
      this.changes.markForCheck();
      this.communities.remove(this.slug).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: () => void this.router.navigate(['/network/communities']),
        error: () => {
          this.deletingCommunity = false;
          this.notifications.error('network.communities.saveError');
          this.changes.markForCheck();
        }
      });
    });
  }
}
