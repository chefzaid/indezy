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

export function followSuggestedMember(
  network: NetworkService,
  notifications: NotificationService,
  followingHandles: Set<string>,
  suggestion: MemberSuggestion,
  onFollowed: () => void
): void {
  const handle = suggestion.card.handle;
  if (followingHandles.has(handle)) {
    return;
  }
  followingHandles.add(handle);
  network.follow(handle).subscribe({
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
  setPosts: (posts: NetworkPost[]) => void
): void {
  network.notInterested(post.id, true).subscribe({
    next: () => {
      setPosts(getPosts().filter(item => item !== post));
      notifications.successWithAction('network.post.notInterestedDone', 'network.post.undo').subscribe(() =>
        network.notInterested(post.id, false).subscribe({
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
  onReset: () => void
): void {
  if (isBusy()) {
    return;
  }
  confirm.confirm({
    messageKey: 'network.feed.resetDismissedConfirm',
    confirmKey: 'common.confirm'
  }).subscribe(confirmed => {
    if (!confirmed || isBusy()) {
      return;
    }
    setBusy(true);
    network.resetForYouDismissals().subscribe({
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
  onDeleted: () => void
): void {
  confirm.confirm({ messageKey: 'network.feed.deleteConfirm', confirmKey: 'common.delete', danger: true }).subscribe(confirmed => {
    if (!confirmed) {
      return;
    }
    network.deletePost(post.id).subscribe({
      next: () => {
        onDeleted();
        notifications.success('network.feed.deleted');
      },
      error: () => notifications.error('common.deleteError')
    });
  });
}
