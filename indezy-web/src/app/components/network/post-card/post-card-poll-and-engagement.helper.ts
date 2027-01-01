import { HttpErrorResponse } from '@angular/common/http';
import { Observable } from 'rxjs';
import { NetworkPost, POST_EDIT_WINDOW, PostDetails } from '../../../models';
import { NetworkService } from '../../../services/network/network.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { POST_URL_CHECK } from './post-card-actions.helper';

export function isPostEditableWithinWindow(post: NetworkPost): boolean {
  return post.own && Date.now() - Date.parse(post.createdAt) < POST_EDIT_WINDOW;
}

export function hasEditablePostDetails(post: NetworkPost): boolean {
  return post.kind === 'MISSION' || post.kind === 'AVAILABLE';
}

export function hasPostPreviewLink(post: NetworkPost): boolean {
  return POST_URL_CHECK.test(post.text ?? '');
}

export function requestEditPost(
  network: NetworkService,
  post: NetworkPost,
  text: string,
  details?: PostDetails | null
): Observable<NetworkPost> {
  return post.version !== undefined
    ? network.editPost(post.id, text, details, post.version)
    : network.editPost(post.id, text, details);
}

export function handleEditPostError(
  error: HttpErrorResponse,
  notifications: NotificationService,
  refreshFull: () => void
): void {
  if (error.status === 409) {
    const msg = String(error.error?.message ?? '');
    if (msg.startsWith('A post can only be') || msg === '') {
      notifications.error('network.post.editTooLate');
      return;
    }
    notifications.error('errors.recordChangedMeanwhile');
    refreshFull();
    return;
  }
  notifications.error('network.post.editError');
}

export function resolveRepostErrorKey(error: HttpErrorResponse): string {
  if (error.status === 409) {
    return 'network.post.repostsOffError';
  }
  if (error.status === 429) {
    return 'network.feed.tooManyPosts';
  }
  return 'network.post.editError';
}

export function applyPostCommentsClosedPatch(post: NetworkPost, closed: boolean): NetworkPost {
  return {
    ...post,
    commentsClosed: closed,
    ...(post.version !== undefined ? { version: post.version + 1 } : {})
  };
}

export function buildPostPermalink(postId: number): string {
  return `${window.location.origin}/network/posts/${postId}`;
}

export function resolvePostSendSuccessKey(sentCount: number): string {
  return sentCount === 1 ? 'network.send.doneOne' : 'network.send.done';
}

export function confirmClosePoll(confirm: ConfirmDialogService): Observable<boolean> {
  return confirm.confirm({
    messageKey: 'network.poll.closeConfirm',
    confirmKey: 'network.poll.closeEarly',
    danger: true
  });
}

export function confirmDismissPreview(confirm: ConfirmDialogService): Observable<boolean> {
  return confirm.confirm({
    messageKey: 'network.post.dismissPreviewConfirm',
    confirmKey: 'network.post.dismissPreview',
    danger: true
  });
}

export function copyPostPermalink(postId: number, notifications: NotificationService): void {
  navigator.clipboard.writeText(buildPostPermalink(postId)).then(
    () => notifications.success('network.post.linkCopied'),
    () => notifications.error('network.post.linkCopyError')
  );
}

export function mergeRefreshedPost(current: NetworkPost, fresh: NetworkPost, full: boolean): NetworkPost {
  if (full) {
    return fresh;
  }
  return fresh.version !== undefined ? { ...current, version: fresh.version } : current;
}
