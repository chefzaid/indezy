import { DestroyRef } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { HttpErrorResponse } from '@angular/common/http';
import { finalize } from 'rxjs';
import { NetworkPost } from '../../../models';
import { NetworkService } from '../../../services/network/network.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import * as postEngage from './post-card-poll-and-engagement.helper';

export interface PostAuthorControlHost {
  post: NetworkPost;
  pinned: boolean;
  updatingPreview: boolean;
  togglingClosed: boolean;
  togglingRepostsOff: boolean;
  togglingPin: boolean;
  isVoting: boolean;
  refreshPost(full?: boolean): void;
  markForCheck(): void;
  emitPinChanged(pinned: boolean): void;
}

function isPostBusy(host: PostAuthorControlHost): boolean {
  return host.updatingPreview || host.togglingClosed || host.togglingRepostsOff || host.isVoting;
}

export function runDismissPostPreview(
  host: PostAuthorControlHost,
  confirm: ConfirmDialogService,
  network: NetworkService,
  notifications: NotificationService,
  destroyRef: DestroyRef
): void {
  if (isPostBusy(host)) {
    return;
  }
  postEngage.confirmDismissPreview(confirm).pipe(takeUntilDestroyed(destroyRef)).subscribe(confirmed => {
    if (!confirmed || isPostBusy(host)) {
      return;
    }
    host.updatingPreview = true;
    host.markForCheck();
    const req$ = host.post.version !== undefined
      ? network.dismissPreview(host.post.id, host.post.version)
      : network.dismissPreview(host.post.id);
    req$.pipe(
      finalize(() => { host.updatingPreview = false; host.markForCheck(); }),
      takeUntilDestroyed(destroyRef)
    ).subscribe({
      next: post => host.post = post,
      error: (error: HttpErrorResponse) => handlePostConflictOrError(error, 'network.post.editError', notifications, host)
    });
  });
}

export function runRefreshPostPreview(
  host: PostAuthorControlHost,
  network: NetworkService,
  notifications: NotificationService,
  destroyRef: DestroyRef
): void {
  if (isPostBusy(host)) {
    return;
  }
  host.updatingPreview = true;
  const req$ = host.post.version !== undefined
    ? network.refreshPreview(host.post.id, host.post.version)
    : network.refreshPreview(host.post.id);
  req$
    .pipe(finalize(() => { host.updatingPreview = false; host.markForCheck(); }), takeUntilDestroyed(destroyRef))
    .subscribe({
      next: post => host.post = post,
      error: (error: HttpErrorResponse) => handlePostConflictOrError(error, 'network.post.editError', notifications, host)
    });
}

export function runTogglePostCommentsClosed(
  host: PostAuthorControlHost,
  network: NetworkService,
  notifications: NotificationService,
  destroyRef: DestroyRef
): void {
  if (isPostBusy(host)) {
    return;
  }
  host.togglingClosed = true;
  const closed = !host.post.commentsClosed;
  const req$ = host.post.version !== undefined
    ? network.closeComments(host.post.id, closed, host.post.version)
    : network.closeComments(host.post.id, closed);
  req$.pipe(
    finalize(() => host.togglingClosed = false),
    takeUntilDestroyed(destroyRef)
  ).subscribe({
    next: () => {
      host.post = postEngage.applyPostCommentsClosedPatch(host.post, closed);
    },
    error: (error: HttpErrorResponse) => handlePostConflictOrError(error, 'network.post.commentError', notifications, host)
  });
}

export function runTogglePostRepostsOff(
  host: PostAuthorControlHost,
  network: NetworkService,
  notifications: NotificationService,
  destroyRef: DestroyRef
): void {
  if (isPostBusy(host)) {
    return;
  }
  host.togglingRepostsOff = true;
  const req$ = host.post.version !== undefined
    ? network.repostsOff(host.post.id, !host.post.repostsOff, host.post.version)
    : network.repostsOff(host.post.id, !host.post.repostsOff);
  req$.pipe(
    finalize(() => host.togglingRepostsOff = false),
    takeUntilDestroyed(destroyRef)
  ).subscribe({
    next: post => host.post = post,
    error: (error: HttpErrorResponse) => handlePostConflictOrError(error, 'network.post.editError', notifications, host)
  });
}

export function runClosePostPoll(
  host: PostAuthorControlHost,
  confirm: ConfirmDialogService,
  network: NetworkService,
  notifications: NotificationService,
  destroyRef: DestroyRef
): void {
  if (isPostBusy(host)) {
    return;
  }
  postEngage.confirmClosePoll(confirm).pipe(takeUntilDestroyed(destroyRef)).subscribe(confirmed => {
    if (!confirmed || isPostBusy(host)) {
      return;
    }
    host.isVoting = true;
    const req$ = host.post.version !== undefined
      ? network.closePoll(host.post.id, host.post.version)
      : network.closePoll(host.post.id);
    req$.pipe(takeUntilDestroyed(destroyRef)).subscribe({
      next: updated => {
        host.isVoting = false;
        host.post = updated;
      },
      error: (error: HttpErrorResponse) => {
        host.isVoting = false;
        handlePostConflictOrError(error, 'network.poll.voteError', notifications, host);
      }
    });
  });
}

export function runTogglePostPin(
  host: PostAuthorControlHost,
  network: NetworkService,
  notifications: NotificationService,
  destroyRef: DestroyRef
): void {
  if (host.togglingPin) {
    return;
  }
  host.togglingPin = true;
  const pin = !host.pinned;
  const memberVersion = network.resolveMemberVersion?.();
  const req$ = memberVersion !== undefined
    ? network.pinPost(host.post.id, pin, memberVersion)
    : network.pinPost(host.post.id, pin);
  req$.pipe(
    finalize(() => host.togglingPin = false),
    takeUntilDestroyed(destroyRef)
  ).subscribe({
    next: () => {
      host.pinned = pin;
      host.emitPinChanged(pin);
      notifications.success(pin ? 'network.post.pinnedDone' : 'network.post.unpinnedDone');
      host.markForCheck();
    },
    error: (error: HttpErrorResponse) => handlePostConflictOrError(error, 'network.post.pinError', notifications, host)
  });
}

function handlePostConflictOrError(
  error: HttpErrorResponse,
  fallbackKey: string,
  notifications: NotificationService,
  host: PostAuthorControlHost
): void {
  if (error?.status === 409) {
    notifications.error('errors.recordChangedMeanwhile');
    host.refreshPost(true);
  } else {
    notifications.error(fallbackKey);
  }
}
