import { DestroyRef } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { HttpErrorResponse } from '@angular/common/http';
import { Observable } from 'rxjs';
import {
  FileRef,
  MemberSuggestion,
  MissionFilters,
  NetworkPost,
  NetworkPosts,
  NewPoll,
  OfferMatch,
  PostDetails,
  PostKind
} from '../../../models';
import { NetworkService } from '../../../services/network/network.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { NetworkShare, SHARE_STATE } from '../share/share-to-network.component';
import { FeedTab } from './network-feed.component';

export function resolveFeedPageRequest(
  network: NetworkService,
  tab: FeedTab,
  page: number,
  missionFilters: MissionFilters
): Observable<NetworkPosts> {
  if (tab === 'forYou') {
    return network.forYou(page);
  }
  if (tab === 'missions') {
    return network.missions(page, missionFilters);
  }
  return network.feed(page);
}

export function collectUnmatchedMissionIds(shown: NetworkPost[], known: Record<number, OfferMatch>): number[] {
  return shown
    .filter(post => post.kind === 'MISSION' && !(post.id in known))
    .map(post => post.id);
}

export function insertRestoredFeedPost(posts: NetworkPost[], post: NetworkPost, at: number): NetworkPost[] {
  const next = [...posts];
  next.splice(Math.max(0, at), 0, post);
  return next;
}

export function resolveCreateDraftRequest(
  network: NetworkService,
  text: string,
  scheduledAt: string | null,
  kind: PostKind,
  facts: PostDetails | null,
  poll: NewPoll | null,
  refs: FileRef[]
): Observable<unknown> {
  if (kind === 'POST' && !facts && !poll && refs.length === 0) {
    return network.createDraft(text, scheduledAt);
  }
  return network.createDraft(text, scheduledAt, kind, facts, poll, refs);
}

export function readAndClearSharedDraft(): NetworkShare | null {
  const state = history.state as Record<string, unknown> | null;
  const share = state?.[SHARE_STATE] as NetworkShare | undefined;
  if (!share) {
    return null;
  }
  history.replaceState({ ...state, [SHARE_STATE]: null }, '');
  return share;
}

export function preferredFeedScrollBehavior(): ScrollBehavior {
  const reducedMotion = typeof window !== 'undefined' && window.matchMedia?.('(prefers-reduced-motion: reduce)').matches;
  return reducedMotion ? 'auto' : 'smooth';
}

function managed<T>(obs$: Observable<T>, destroyRef?: DestroyRef): Observable<T> {
  return destroyRef ? obs$.pipe(takeUntilDestroyed(destroyRef)) : obs$;
}

export function followSuggestedMember(
  network: NetworkService,
  notifications: NotificationService,
  followingHandles: Set<string>,
  suggestion: MemberSuggestion,
  onFollowed: () => void,
  destroyRef?: DestroyRef
): void {
  const handle = suggestion.card.handle;
  if (followingHandles.has(handle)) {
    return;
  }
  followingHandles.add(handle);
  managed(network.follow(handle), destroyRef).subscribe({
    next: () => {
      followingHandles.delete(handle);
      onFollowed();
    },
    error: (error: HttpErrorResponse) => {
      followingHandles.delete(handle);
      notifications.error(error.status === 429 ? 'network.page.tooManyFollows' : 'network.page.followError');
    }
  });
}

export function dismissFeedPostWithUndo(
  network: NetworkService,
  notifications: NotificationService,
  post: NetworkPost,
  at: number,
  getPosts: () => NetworkPost[],
  setPosts: (posts: NetworkPost[]) => void,
  destroyRef?: DestroyRef
): void {
  managed(network.notInterested(post.id, true), destroyRef).subscribe({
    next: () => {
      setPosts(getPosts().filter(item => item !== post));
      managed(notifications.successWithAction('network.post.notInterestedDone', 'network.post.undo'), destroyRef).subscribe(() =>
        managed(network.notInterested(post.id, false), destroyRef).subscribe({
          next: () => setPosts(insertRestoredFeedPost(getPosts(), post, at)),
          error: () => notifications.error('network.feed.postError')
        }));
    },
    error: () => notifications.error('network.feed.postError')
  });
}

export function confirmAndResetForYouDismissals(
  confirm: ConfirmDialogService,
  network: NetworkService,
  notifications: NotificationService,
  isBusy: () => boolean,
  setBusy: (busy: boolean) => void,
  onReset: () => void,
  destroyRef?: DestroyRef
): void {
  if (isBusy()) {
    return;
  }
  managed(confirm.confirm({
    messageKey: 'network.feed.resetDismissedConfirm',
    confirmKey: 'common.confirm'
  }), destroyRef).subscribe(confirmed => {
    if (!confirmed || isBusy()) {
      return;
    }
    setBusy(true);
    managed(network.resetForYouDismissals(), destroyRef).subscribe({
      next: () => {
        setBusy(false);
        notifications.success('network.feed.dismissalsReset');
        onReset();
      },
      error: () => {
        setBusy(false);
        notifications.error('network.feed.postError');
      }
    });
  });
}

export function confirmAndDeleteFeedPost(
  confirm: ConfirmDialogService,
  network: NetworkService,
  notifications: NotificationService,
  post: NetworkPost,
  onDeleted: () => void,
  destroyRef?: DestroyRef,
  options?: { deletingIds?: Set<number>; onConflict?: () => void }
): void {
  if (options?.deletingIds?.has(post.id)) {
    return;
  }
  managed(confirm.confirm({ messageKey: 'network.feed.deleteConfirm', confirmKey: 'common.delete', danger: true }), destroyRef).subscribe(confirmed => {
    if (!confirmed || options?.deletingIds?.has(post.id)) {
      return;
    }
    options?.deletingIds?.add(post.id);
    const req$ = post.version !== undefined ? network.deletePost(post.id, post.version) : network.deletePost(post.id);
    managed(req$, destroyRef).subscribe({
      next: () => {
        options?.deletingIds?.delete(post.id);
        onDeleted();
        notifications.success('network.feed.deleted');
      },
      error: (error: unknown) => {
        options?.deletingIds?.delete(post.id);
        if (error instanceof HttpErrorResponse && error.status === 409) {
          notifications.error('errors.recordChangedMeanwhile');
          options?.onConflict?.();
          return;
        }
        notifications.error('common.deleteError');
      }
    });
  });
}
