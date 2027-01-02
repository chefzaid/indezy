import { ChangeDetectorRef, DestroyRef } from '@angular/core';
import { HttpErrorResponse } from '@angular/common/http';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Subscription } from 'rxjs';
import { CommunityMember, CommunityPage, MemberCard, NetworkPost } from '../../../models';
import { NetworkCommunitiesService } from '../../../services/network/network-communities.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';

export interface CommunityModerationHost {
  slug: string;
  page: CommunityPage | null;
  tab: 'posts' | 'members' | 'requests' | 'banned';
  posts: NetworkPost[];
  members: CommunityMember[] | null;
  membersFailed: boolean;
  requests: MemberCard[] | null;
  requestsFailed: boolean;
  banned: MemberCard[] | null;
  bannedFailed: boolean;
  readonly busyKeys: Set<string>;
  readonly communities: NetworkCommunitiesService;
  readonly notifications: NotificationService;
  readonly confirm: ConfirmDialogService;
  readonly changes: ChangeDetectorRef;
  readonly destroyRef: DestroyRef;
  reload?(): void;
}

/**
 * Encapsulates community moderation tab loading (members, join requests, banned members) and moderator actions
 * (unban, approve/decline request, pin/unpin post, remove post/member, toggle co-moderator) for
 * {@link NetworkCommunityComponent}.
 */
export class CommunityModerationHelper {
  private membersSub?: Subscription;
  private requestsSub?: Subscription;
  private bannedSub?: Subscription;

  constructor(private readonly host: CommunityModerationHost) {}

  cancelAll(): void {
    this.membersSub?.unsubscribe();
    this.requestsSub?.unsubscribe();
    this.bannedSub?.unsubscribe();
  }

  showMembers(): void {
    this.host.tab = 'members';
    this.host.membersFailed = false;
    this.membersSub?.unsubscribe();
    this.membersSub = this.host.communities.members(this.host.slug).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
      next: members => {
        this.host.members = members;
        this.host.membersFailed = false;
        this.host.changes.markForCheck();
      },
      error: () => {
        this.host.membersFailed = true;
        this.host.notifications.error('network.communities.loadError');
        this.host.changes.markForCheck();
      }
    });
  }

  showBanned(): void {
    this.host.tab = 'banned';
    this.host.bannedFailed = false;
    this.bannedSub?.unsubscribe();
    this.bannedSub = this.host.communities.banned(this.host.slug).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
      next: banned => {
        this.host.banned = banned;
        this.host.bannedFailed = false;
        this.host.changes.markForCheck();
      },
      error: () => {
        this.host.bannedFailed = true;
        this.host.notifications.error('network.communities.loadError');
        this.host.changes.markForCheck();
      }
    });
  }

  showRequests(): void {
    this.host.tab = 'requests';
    this.host.requestsFailed = false;
    this.requestsSub?.unsubscribe();
    this.requestsSub = this.host.communities.requests(this.host.slug).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
      next: requests => {
        this.host.requests = requests;
        this.host.requestsFailed = false;
        this.host.changes.markForCheck();
      },
      error: () => {
        this.host.requestsFailed = true;
        this.host.notifications.error('network.communities.loadError');
        this.host.changes.markForCheck();
      }
    });
  }

  unban(member: MemberCard): void {
    const key = `unban:${member.handle}`;
    if (this.host.busyKeys.has(key)) {
      return;
    }
    this.host.confirm.confirm({
      messageKey: 'network.communities.unbanConfirm',
      messageParams: { name: member.firstName },
      confirmKey: 'network.communities.unban'
    }).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe(confirmed => {
      if (!confirmed || this.host.busyKeys.has(key)) {
        return;
      }
      this.host.busyKeys.add(key);
      this.host.changes.markForCheck();
      this.host.communities.unban(this.host.slug, member.handle).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
        next: () => {
          this.host.busyKeys.delete(key);
          this.host.banned = (this.host.banned ?? []).filter(item => item.handle !== member.handle);
          this.host.notifications.success('network.communities.unbanned');
          this.host.changes.markForCheck();
        },
        error: () => {
          this.host.busyKeys.delete(key);
          this.host.notifications.error('network.communities.saveError');
          this.host.changes.markForCheck();
        }
      });
    });
  }

  answer(member: MemberCard, accepted: boolean): void {
    const key = `answer:${member.handle}`;
    if (this.host.busyKeys.has(key)) {
      return;
    }
    const run = (): void => {
      if (this.host.busyKeys.has(key)) {
        return;
      }
      this.host.busyKeys.add(key);
      this.host.changes.markForCheck();
      this.host.communities.answer(this.host.slug, member.handle, accepted).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
        next: requests => {
          this.host.busyKeys.delete(key);
          this.host.requests = requests;
          if (accepted) {
            this.host.page = { ...this.host.page!, community: { ...this.host.page!.community, members: this.host.page!.community.members + 1 } };
          }
          this.host.changes.markForCheck();
        },
        error: (error: unknown) => {
          this.host.busyKeys.delete(key);
          const stale = (error as { status?: number } | null)?.status === 409;
          this.host.notifications.error(stale ? 'errors.recordChangedMeanwhile' : 'network.communities.saveError');
          if (stale) {
            this.showRequests();
          }
          this.host.changes.markForCheck();
        }
      });
    };
    if (accepted) {
      run();
      return;
    }
    this.host.confirm.confirm({
      messageKey: 'network.communities.declineRequestConfirm',
      messageParams: { name: member.firstName },
      confirmKey: 'common.confirm',
      danger: true
    }).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe(confirmed => {
      if (confirmed) {
        run();
      }
    });
  }

  togglePin(post: NetworkPost): void {
    const key = `pin:${post.id}`;
    if (this.host.busyKeys.has(key)) {
      return;
    }
    this.host.busyKeys.add(key);
    this.host.changes.markForCheck();
    const pinned = this.host.page?.pinnedPostId === post.id;
    const version = this.host.page?.community.version;
    const req$ = version !== undefined
      ? this.host.communities.pinPost(this.host.slug, pinned ? null : post.id, version)
      : this.host.communities.pinPost(this.host.slug, pinned ? null : post.id);
    req$.pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
      next: page => {
        this.host.busyKeys.delete(key);
        this.host.page = page;
        if (page.pinnedPostId === post.id) {
          this.host.posts = [post, ...this.host.posts.filter(item => item.id !== post.id)];
        }
        this.host.notifications.success(pinned ? 'network.communities.unpinned' : 'network.communities.pinned');
        this.host.changes.markForCheck();
      },
      error: (error: unknown) => {
        this.host.busyKeys.delete(key);
        if (error instanceof HttpErrorResponse && error.status === 409) {
          this.host.notifications.error('errors.recordChangedMeanwhile');
          this.host.reload?.();
        } else {
          this.host.notifications.error('network.communities.saveError');
        }
        this.host.changes.markForCheck();
      }
    });
  }

  removePost(post: NetworkPost): void {
    const key = `post:${post.id}`;
    if (this.host.busyKeys.has(key)) {
      return;
    }
    this.host.confirm.confirm({ messageKey: 'network.communities.removePostConfirm', confirmKey: 'common.delete', danger: true })
      .pipe(takeUntilDestroyed(this.host.destroyRef))
      .subscribe(confirmed => {
        if (!confirmed || this.host.busyKeys.has(key)) {
          return;
        }
        this.host.busyKeys.add(key);
        this.host.communities.removePost(this.host.slug, post.id).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
          next: () => {
            this.host.busyKeys.delete(key);
            const wasPinned = this.host.page?.pinnedPostId === post.id;
            this.host.posts = this.host.posts.filter(item => item.id !== post.id);
            if (wasPinned && this.host.page) {
              this.host.page = { ...this.host.page, pinnedPostId: null };
              this.host.communities.page(this.host.slug).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
                next: fresh => {
                  this.host.page = fresh;
                  this.host.changes.markForCheck();
                },
                error: () => undefined
              });
            }
            this.host.changes.markForCheck();
          },
          error: () => {
            this.host.busyKeys.delete(key);
            this.host.notifications.error('network.communities.saveError');
            this.host.changes.markForCheck();
          }
        });
      });
  }

  removeMember(member: CommunityMember): void {
    const key = `member:${member.card.handle}`;
    if (this.host.busyKeys.has(key)) {
      return;
    }
    this.host.confirm.confirm({
      messageKey: 'network.communities.removeMemberConfirm',
      messageParams: { name: member.card.firstName },
      confirmKey: 'common.delete',
      danger: true
    }).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe(confirmed => {
      if (!confirmed || this.host.busyKeys.has(key)) {
        return;
      }
      this.host.busyKeys.add(key);
      this.host.changes.markForCheck();
      const req$ = member.version !== undefined
        ? this.host.communities.removeMember(this.host.slug, member.card.handle, member.version)
        : this.host.communities.removeMember(this.host.slug, member.card.handle);
      req$.pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
        next: () => {
          this.host.busyKeys.delete(key);
          this.host.members = (this.host.members ?? []).filter(item => item !== member);
          this.host.page = { ...this.host.page!, community: { ...this.host.page!.community, members: this.host.page!.community.members - 1 } };
          this.host.changes.markForCheck();
        },
        error: (err: { status?: number }) => {
          this.host.busyKeys.delete(key);
          if (err?.status === 409) {
            this.host.notifications.error('errors.recordChangedMeanwhile');
            this.showMembers();
            this.host.reload?.();
          } else {
            this.host.notifications.error('network.communities.saveError');
          }
          this.host.changes.markForCheck();
        }
      });
    });
  }

  toggleModerator(member: CommunityMember): void {
    const key = `mod:${member.card.handle}`;
    if (this.host.busyKeys.has(key)) {
      return;
    }
    this.host.busyKeys.add(key);
    this.host.changes.markForCheck();
    const req$ = member.version !== undefined
      ? this.host.communities.setModerator(this.host.slug, member.card.handle, !member.moderator, member.version)
      : this.host.communities.setModerator(this.host.slug, member.card.handle, !member.moderator);
    req$.pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
      next: members => {
        this.host.busyKeys.delete(key);
        this.host.members = members;
        this.host.changes.markForCheck();
      },
      error: (error: unknown) => {
        this.host.busyKeys.delete(key);
        if (error instanceof HttpErrorResponse && error.status === 409) {
          this.host.notifications.error('errors.recordChangedMeanwhile');
          this.showMembers();
        } else {
          this.host.notifications.error('network.communities.saveError');
        }
        this.host.changes.markForCheck();
      }
    });
  }
}
