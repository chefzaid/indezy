import { ChangeDetectorRef, DestroyRef } from '@angular/core';
import { FormControl, FormGroup } from '@angular/forms';
import { Subscription } from 'rxjs';
import { NetworkPost } from '../../../models';
import { NetworkService } from '../../../services/network/network.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfidentialityGuardService } from '../confidentiality/confidentiality-guard.service';
import { FilePickerComponent } from '../files/file-picker.component';
import { PostKindFieldsComponent } from '../post-kind/post-kind-fields.component';
import type { FeedTab } from './network-feed.component';
import { FeedComposerHost, FeedStreamHost } from './network-feed-missions.helper';

export interface FeedStreamOwner {
  readonly network: NetworkService;
  readonly notifications: NotificationService;
  readonly changes: ChangeDetectorRef;
  readonly destroyRef: DestroyRef;
  readonly tab: FeedTab;
  readonly missionFilters: FormGroup<{
    skill: FormControl<string>;
    city: FormControl<string>;
    remote: FormControl<number | null>;
    rate: FormControl<number | null>;
    before: FormControl<string>;
    hideTaken: FormControl<boolean>;
    bestMatch: FormControl<boolean>;
  }>;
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
  loadBoardOffers(): void;
  loadMatches(shown: NetworkPost[]): void;
}

export interface FeedComposerOwner {
  readonly confidentiality: ConfidentialityGuardService;
  readonly network: NetworkService;
  readonly notifications: NotificationService;
  readonly draft: FormControl<string>;
  readonly scheduleAt: FormControl<string>;
  readonly kindFields?: PostKindFieldsComponent;
  readonly filePicker?: FilePickerComponent;
  posts: NetworkPost[];
  isPosting: boolean;
  scheduling: boolean;
  closeComposer(): void;
}

export function buildFeedStreamHost(
  owner: Omit<FeedStreamOwner, 'loadBoardOffers' | 'loadMatches'>,
  callbacks: { loadBoardOffers: () => void; loadMatches: (shown: NetworkPost[]) => void }
): FeedStreamHost {
  return {
    network: owner.network,
    notifications: owner.notifications,
    changes: owner.changes,
    destroyRef: owner.destroyRef,
    get tab(): FeedTab { return owner.tab; },
    missionFilterValues: () => owner.missionFilters.getRawValue(),
    get posts(): NetworkPost[] { return owner.posts; },
    set posts(value: NetworkPost[]) { owner.posts = value; },
    get page(): number { return owner.page; },
    set page(value: number) { owner.page = value; },
    get more(): boolean { return owner.more; },
    set more(value: boolean) { owner.more = value; },
    get loading(): boolean { return owner.loading; },
    set loading(value: boolean) { owner.loading = value; },
    get loadFailed(): boolean { return owner.loadFailed; },
    set loadFailed(value: boolean) { owner.loadFailed = value; },
    get loadingMore(): boolean { return owner.loadingMore; },
    set loadingMore(value: boolean) { owner.loadingMore = value; },
    get notMember(): boolean { return owner.notMember; },
    set notMember(value: boolean) { owner.notMember = value; },
    get newer(): number { return owner.newer; },
    set newer(value: number) { owner.newer = value; },
    get feedSub(): Subscription | undefined { return owner.feedSub; },
    set feedSub(value: Subscription | undefined) { owner.feedSub = value; },
    get newerSub(): Subscription | undefined { return owner.newerSub; },
    set newerSub(value: Subscription | undefined) { owner.newerSub = value; },
    loadBoardOffers: callbacks.loadBoardOffers,
    loadMatches: callbacks.loadMatches
  };
}

export function buildFeedComposerHost(owner: FeedComposerOwner): FeedComposerHost {
  return {
    confidentiality: owner.confidentiality,
    network: owner.network,
    notifications: owner.notifications,
    draft: owner.draft,
    scheduleAt: owner.scheduleAt,
    kindFields: owner.kindFields,
    filePicker: owner.filePicker,
    get isPosting(): boolean { return owner.isPosting; },
    set isPosting(value: boolean) { owner.isPosting = value; },
    get scheduling(): boolean { return owner.scheduling; },
    set scheduling(value: boolean) { owner.scheduling = value; },
    prependPost: (post: NetworkPost): void => { owner.posts = [post, ...owner.posts]; },
    closeComposer: () => owner.closeComposer()
  };
}
