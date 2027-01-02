import { ChangeDetectorRef, DestroyRef } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { HttpErrorResponse } from '@angular/common/http';
import { Router } from '@angular/router';
import { MatDialog } from '@angular/material/dialog';
import { Observable, Subject, takeUntil } from 'rxjs';
import { MemberCard, MemberPage, NetworkPost } from '../../../models';
import { NetworkService } from '../../../services/network/network.service';
import { NetworkMessagesService } from '../../../services/network/network-messages.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { ReportDialogComponent } from '../report-dialog/report-dialog.component';
import { openToWork } from '../avatar/member-avatar.component';
import type { MemberList } from './member-page.component';

export interface MemberPageActionsHost {
  readonly network: NetworkService;
  readonly dialog: MatDialog;
  readonly notifications: NotificationService;
  readonly confirm: ConfirmDialogService;
  readonly changes: ChangeDetectorRef;
  readonly destroyRef: DestroyRef;
  readonly messages: NetworkMessagesService;
  readonly router: Router;
  readonly pageChange$: Subject<void>;
  page: MemberPage | null;
  list: MemberList | null;
  pinnedPost: NetworkPost | null;
  members: MemberCard[];
  posts: NetworkPost[];
  togglingOpenToWork: boolean;
  isFollowing: boolean;
  isOpening: boolean;
  muting: boolean;
  blocking: boolean;
  readonly removingFollowers: Set<string>;
  show(list: MemberList): void;
  loadPosts?(page: number): void;
}

/** Interactive member-page actions (open-to-work, follow, mute, block, moderation, messaging) extracted from MemberPageComponent. */
export class MemberPageActionsHelper {
  constructor(private readonly host: MemberPageActionsHost) {}

  toggleOpenToWork(): void {
    if (this.host.togglingOpenToWork || !this.host.page) {
      return;
    }
    this.host.togglingOpenToWork = true;
    const on = !openToWork(this.host.page.card);
    const version = this.host.network.resolveMemberVersion?.();
    const req$ = version !== undefined ? this.host.network.setOpenToWork(on, version) : this.host.network.setOpenToWork(on);
    req$.pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
      next: membership => {
        this.host.togglingOpenToWork = false;
        if (membership.card && this.host.page) {
          this.host.page = { ...this.host.page, card: membership.card };
        }
        this.host.notifications.success(on ? 'network.openToWork.onDone' : 'network.openToWork.offDone');
        this.host.changes.markForCheck();
      },
      error: (error: unknown) => {
        this.host.togglingOpenToWork = false;
        if (error instanceof HttpErrorResponse && error.status === 409) {
          this.host.notifications.error('errors.recordChangedMeanwhile');
          const handle = this.host.page?.card.handle;
          if (handle) {
            this.host.network.page(handle).pipe(takeUntil(this.host.pageChange$), takeUntilDestroyed(this.host.destroyRef)).subscribe({
              next: fresh => {
                this.host.page = fresh;
                this.host.changes.markForCheck();
              },
              error: () => undefined
            });
          }
        } else {
          this.host.notifications.error('network.page.followError');
        }
        this.host.changes.markForCheck();
      }
    });
  }

  toggleFollow(): void {
    if (this.host.isFollowing || !this.host.page) {
      return;
    }
    const page = this.host.page;
    const request: Observable<MemberPage> = page.followed || page.requested
      ? this.host.network.unfollow(page.card.handle)
      : this.host.network.follow(page.card.handle);
    this.host.isFollowing = true;
    request.pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
      next: updated => {
        this.host.page = updated;
        this.host.isFollowing = false;
        if (this.host.list === 'followers') {
          this.host.show('followers');
        }
      },
      error: (error: HttpErrorResponse) => {
        this.host.isFollowing = false;
        this.host.notifications.error(error.status === 429 ? 'network.page.tooManyFollows' : 'network.page.followError');
      }
    });
  }

  toggleMute(): void {
    if (this.host.muting || !this.host.page) {
      return;
    }
    const page = this.host.page;
    this.host.muting = true;
    this.host.network.mute(page.card.handle, !page.muted).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
      next: updated => {
        this.host.muting = false;
        this.host.page = updated;
        this.host.notifications.success(updated.muted ? 'network.page.mutedDone' : 'network.page.unmutedDone');
        this.host.changes.markForCheck();
      },
      error: () => {
        this.host.muting = false;
        this.host.notifications.error('network.page.followError');
        this.host.changes.markForCheck();
      }
    });
  }

  toggleBlock(): void {
    if (this.host.blocking || !this.host.page) {
      return;
    }
    const page = this.host.page;
    const block = (): void => {
      this.host.blocking = true;
      this.host.network.block(page.card.handle, !page.blocked).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
        next: updated => {
          this.host.blocking = false;
          this.host.page = updated;
          this.host.list = null;
          this.host.notifications.success(updated.blocked ? 'network.page.blockedDone' : 'network.page.unblockedDone');
          this.host.changes.markForCheck();
        },
        error: () => {
          this.host.blocking = false;
          this.host.notifications.error('network.page.followError');
          this.host.changes.markForCheck();
        }
      });
    };
    if (page.blocked) {
      block();
      return;
    }
    this.host.confirm.confirm({
      messageKey: 'network.page.blockConfirm',
      messageParams: { name: page.card.firstName },
      confirmKey: 'network.page.block',
      danger: true
    }).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe(confirmed => {
      if (confirmed) {
        block();
      }
    });
  }

  private readonly deletingPostIds = new Set<number>();

  removePost(post: NetworkPost): void {
    if (this.deletingPostIds.has(post.id)) {
      return;
    }
    this.host.confirm.confirm({
      messageKey: 'network.feed.deleteConfirm',
      confirmKey: 'common.delete',
      danger: true
    }).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe(confirmed => {
      if (!confirmed || this.deletingPostIds.has(post.id)) {
        return;
      }
      this.deletingPostIds.add(post.id);
      const req$ = post.version !== undefined
        ? this.host.network.deletePost(post.id, post.version)
        : this.host.network.deletePost(post.id);
      req$.pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
        next: () => {
          this.deletingPostIds.delete(post.id);
          this.host.posts = this.host.posts.filter(item => item.id !== post.id);
          if (this.host.pinnedPost?.id === post.id) {
            this.host.pinnedPost = null;
          }
          this.host.changes.markForCheck();
        },
        error: (error: unknown) => {
          this.deletingPostIds.delete(post.id);
          if (error instanceof HttpErrorResponse && error.status === 409) {
            this.host.notifications.error('errors.recordChangedMeanwhile');
            this.host.loadPosts?.(0);
          } else {
            this.host.notifications.error('common.deleteError');
          }
          this.host.changes.markForCheck();
        }
      });
    });
  }

  removeFollower(member: MemberCard): void {
    if (this.host.removingFollowers.has(member.handle)) {
      return;
    }
    this.host.confirm.confirm({
      messageKey: 'network.page.removeFollowerConfirm',
      messageParams: { name: member.firstName },
      confirmKey: 'common.delete',
      danger: true
    }).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe(confirmed => {
      if (!confirmed || this.host.removingFollowers.has(member.handle)) {
        return;
      }
      this.host.removingFollowers.add(member.handle);
      this.host.network.removeFollower(member.handle).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
        next: () => {
          this.host.removingFollowers.delete(member.handle);
          this.host.members = this.host.members.filter(item => item.handle !== member.handle);
          this.host.page = { ...this.host.page!, followers: this.host.page!.followers - 1 };
          this.host.notifications.success('network.page.followerRemoved');
        },
        error: () => {
          this.host.removingFollowers.delete(member.handle);
          this.host.notifications.error('network.page.followError');
        }
      });
    });
  }

  message(): void {
    if (this.host.isOpening || !this.host.page) {
      return;
    }
    this.host.isOpening = true;
    this.host.messages.open(this.host.page.card.handle).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
      next: conversation => {
        this.host.isOpening = false;
        void this.host.router.navigate(['/network/messages', conversation.id]);
      },
      error: (error: HttpErrorResponse) => {
        this.host.isOpening = false;
        this.host.notifications.error(error.status === 429 ? 'network.messages.tooManyNew' : 'network.messages.openError');
      }
    });
  }

  report(): void {
    ReportDialogComponent.open(this.host.dialog, { target: 'members', id: this.host.page!.card.handle })
      .pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe();
  }
}
