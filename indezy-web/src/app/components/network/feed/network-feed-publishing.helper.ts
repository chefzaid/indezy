import { HttpErrorResponse } from '@angular/common/http';
import { FileRef, NetworkPost, NewPoll, PostDetails, PostKind, isHeld } from '../../../models';
import { NetworkService } from '../../../services/network/network.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfidentialityGuardService } from '../confidentiality/confidentiality-guard.service';
import {
  buildFeedConfidentialityReview,
  extractAnonymizedFeedDraft,
  feedDraftErrorKey,
  feedPostErrorKey,
  resolveFeedScheduleIso
} from './network-feed-composer.helper';
import { resolveCreateDraftRequest } from './network-feed-stream.helper';

export interface FeedPublishPayload {
  text: string;
  kind: PostKind;
  facts: PostDetails | null;
  poll: NewPoll | null;
  files: FileRef[];
}

export interface FeedPublishCallbacks {
  onAnonymized: (draftText: string) => void;
  onPosted: (post: NetworkPost | null) => void;
  onFinished: () => void;
}

/** Reviews a feed post for client/contact confidentiality leaks, then publishes it if approved. */
export function runPublishFeedPost(
  confidentiality: ConfidentialityGuardService,
  network: NetworkService,
  notifications: NotificationService,
  payload: FeedPublishPayload,
  callbacks: FeedPublishCallbacks
): void {
  const { reviewText, hasExtras } = buildFeedConfidentialityReview(payload.text, payload.facts, payload.poll);
  confidentiality.review(reviewText).subscribe(choice => {
    if (choice?.action === 'publish') {
      const finalText = hasExtras ? payload.text : choice.text;
      network.post(finalText, payload.kind, payload.facts, payload.poll, payload.files).subscribe({
        next: post => {
          callbacks.onFinished();
          if (isHeld(post)) {
            callbacks.onPosted(null);
            notifications.success('network.feed.held');
            return;
          }
          callbacks.onPosted(post);
          notifications.success('network.feed.posted');
        },
        error: (error: HttpErrorResponse) => {
          callbacks.onFinished();
          notifications.error(feedPostErrorKey(error.status));
        }
      });
      return;
    }
    callbacks.onFinished();
    if (choice) {
      callbacks.onAnonymized(extractAnonymizedFeedDraft(payload.text, choice.text, hasExtras));
      notifications.success('network.confidentiality.anonymized');
    }
  });
}

/** Saves a feed post draft (optionally scheduled for later) and notifies the user. */
export function runKeepFeedDraft(
  network: NetworkService,
  notifications: NotificationService,
  payload: FeedPublishPayload,
  scheduleValue: string,
  callbacks: { onSaved: () => void; onFinished: () => void }
): void {
  const at = resolveFeedScheduleIso(scheduleValue);
  resolveCreateDraftRequest(network, payload.text, at, payload.kind, payload.facts, payload.poll, payload.files).subscribe({
    next: () => {
      callbacks.onFinished();
      callbacks.onSaved();
      notifications.success(at ? 'network.drafts.scheduledDone' : 'network.drafts.keptDone');
    },
    error: (error: HttpErrorResponse) => {
      callbacks.onFinished();
      notifications.error(feedDraftErrorKey(error.status));
    }
  });
}
