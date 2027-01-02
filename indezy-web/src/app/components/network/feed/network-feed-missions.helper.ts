import { ChangeDetectorRef, DestroyRef } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { HttpErrorResponse } from '@angular/common/http';
import { Subscription } from 'rxjs';

import { NetworkPost } from '../../../models';
import { NetworkService } from '../../../services/network/network.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfidentialityGuardService } from '../confidentiality/confidentiality-guard.service';
import { FilePickerComponent } from '../files/file-picker.component';
import { PostKindFieldsComponent } from '../post-kind/post-kind-fields.component';
import { MissionFilterFormValue } from './network-feed-mission-filter.helper';
import { resolveFeedPageRequest } from './network-feed-stream.helper';
import { buildComposerDraftPayload } from './network-feed-composer-ui.helper';
import { runKeepFeedDraft, runPublishFeedPost } from './network-feed-publishing.helper';
import type { FeedTab } from './network-feed.component';

export interface FeedStreamHost {
  readonly network: NetworkService;
  readonly notifications: NotificationService;
  readonly changes: ChangeDetectorRef;
  readonly destroyRef: DestroyRef;
  readonly tab: FeedTab;
  readonly missionFilterValues: () => MissionFilterFormValue;
  posts: NetworkPost[];
  page: number;
  more: boolean;
  loading: boolean;
  loadFailed: boolean;
  loadingMore: boolean;
  notMember: boolean;
  newer: number;
  feedSub?: Subscription;
  newerSub?: Subscription;
  loadBoardOffers: () => void;
  loadMatches: (shown: NetworkPost[]) => void;
}

export interface FeedComposerHost {
  readonly confidentiality: ConfidentialityGuardService;
  readonly network: NetworkService;
  readonly notifications: NotificationService;
  readonly draft: FormControl<string>;
  readonly scheduleAt: FormControl<string>;
  readonly kindFields?: PostKindFieldsComponent;
  readonly filePicker?: FilePickerComponent;
  isPosting: boolean;
  scheduling: boolean;
  prependPost: (post: NetworkPost) => void;
  closeComposer: () => void;
}

/** Loads one page of the active feed tab, cancelling any in-flight feed/newer requests. */
export function loadFeedPage(host: FeedStreamHost, page: number): void {
  host.feedSub?.unsubscribe();
  host.newerSub?.unsubscribe();
  const activeTab = host.tab;
  host.loadingMore = page > 0;
  if (page === 0) {
    host.loadFailed = false;
  }
  if (activeTab === 'missions' && page === 0) {
    host.loadBoardOffers();
  }
  const req$ = resolveFeedPageRequest(host.network, activeTab, page, host.missionFilterValues());
  host.feedSub = req$.pipe(takeUntilDestroyed(host.destroyRef)).subscribe({
    next: found => {
      if (host.tab !== activeTab) {
        return;
      }
      host.posts = page === 0 ? found.posts : [...host.posts, ...found.posts];
      if (activeTab === 'missions') {
        host.loadMatches(found.posts);
      }
      host.page = found.page;
      host.more = found.more;
      host.loading = false;
      host.loadingMore = false;
      host.loadFailed = false;
      host.changes.markForCheck();
    },
    error: (error: HttpErrorResponse) => {
      host.loading = false;
      host.loadingMore = false;
      host.notMember = error.status === 409;
      if (!host.notMember) {
        if (page === 0 && host.posts.length === 0) {
          host.loadFailed = true;
        }
        host.notifications.error('network.feed.loadError');
      }
      host.changes.markForCheck();
    }
  });
}

/** Checks whether newer posts arrived on the Following tab while visible. */
export function checkNewerFeedPosts(host: FeedStreamHost): void {
  if (host.tab !== 'following' || host.loading || host.posts.length === 0 || document.hidden) {
    return;
  }
  host.newerSub?.unsubscribe();
  host.newerSub = host.network.newerCount(host.posts[0].createdAt).pipe(takeUntilDestroyed(host.destroyRef)).subscribe({
    next: count => {
      if (host.tab === 'following') {
        host.newer = count;
        host.changes.markForCheck();
      }
    },
    error: () => { host.newer = 0; }
  });
}

/** Validates the composer form and publishes a post through confidentiality screening. */
export function publishFeedComposerPost(host: FeedComposerHost): void {
  const text = host.draft.value.trim();
  if (!text || host.draft.invalid || host.isPosting || (host.kindFields && !host.kindFields.valid) || (host.filePicker && !host.filePicker.valid)) {
    host.draft.markAsTouched();
    return;
  }
  host.isPosting = true;
  runPublishFeedPost(
    host.confidentiality,
    host.network,
    host.notifications,
    buildComposerDraftPayload(text, host.kindFields, host.filePicker),
    {
      onAnonymized: anonymized => host.draft.setValue(anonymized),
      onPosted: post => {
        host.draft.reset('');
        host.kindFields?.reset();
        host.filePicker?.clear();
        if (post) {
          host.prependPost(post);
        }
        host.closeComposer();
      },
      onFinished: () => { host.isPosting = false; }
    }
  );
}

/** Saves the current composer state as a draft (optionally scheduled). */
export function keepFeedComposerDraft(host: FeedComposerHost): void {
  const text = host.draft.value.trim();
  if (!text || host.isPosting || (host.kindFields && !host.kindFields.valid) || (host.filePicker && !host.filePicker.valid)) {
    return;
  }
  host.isPosting = true;
  runKeepFeedDraft(
    host.network,
    host.notifications,
    buildComposerDraftPayload(text, host.kindFields, host.filePicker),
    host.scheduleAt.value,
    {
      onSaved: () => {
        host.draft.reset('');
        host.kindFields?.reset();
        host.filePicker?.clear();
        host.scheduleAt.reset('');
        host.scheduling = false;
        host.closeComposer();
      },
      onFinished: () => { host.isPosting = false; }
    }
  );
}
