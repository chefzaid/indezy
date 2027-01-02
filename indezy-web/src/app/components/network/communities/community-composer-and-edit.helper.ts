import { ChangeDetectorRef, DestroyRef } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { HttpErrorResponse } from '@angular/common/http';
import { FormControl } from '@angular/forms';
import { Router } from '@angular/router';
import { CommunityPage, NetworkPost } from '../../../models';
import { NetworkCommunitiesService } from '../../../services/network/network-communities.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { ConfidentialityGuardService } from '../confidentiality/confidentiality-guard.service';
import { FilePickerComponent } from '../files/file-picker.component';
import { PostKindFieldsComponent } from '../post-kind/post-kind-fields.component';

export interface CommunityComposerAndEditHost {
  readonly communities: NetworkCommunitiesService;
  readonly confidentiality: ConfidentialityGuardService | null;
  readonly notifications: NotificationService;
  readonly confirm: ConfirmDialogService;
  readonly router: Router;
  readonly changes: ChangeDetectorRef;
  readonly destroyRef: DestroyRef;
  readonly slug: string;
  readonly text: FormControl<string>;
  readonly name: FormControl<string>;
  readonly description: FormControl<string>;
  readonly privateCommunity: FormControl<boolean>;
  readonly kindFields?: PostKindFieldsComponent;
  readonly filePicker?: FilePickerComponent;
  page: CommunityPage | null;
  posts: NetworkPost[];
  posting: boolean;
  editing: boolean;
  savingEdit: boolean;
  deletingCommunity: boolean;
  reload(): void;
}

export function runPublishCommunityPost(host: CommunityComposerAndEditHost): void {
  const raw = host.text.value.trim();
  if (!raw || host.text.invalid || host.posting || (host.kindFields && !host.kindFields.valid) || (host.filePicker && !host.filePicker.valid)) {
    return;
  }
  host.posting = true;
  const facts = host.kindFields?.facts() ?? null;
  const poll = host.kindFields?.poll() ?? null;
  const extras = [facts?.role, facts?.client, facts?.city, ...(poll?.choices ?? [])]
    .filter((part): part is string => !!part && part.trim().length > 0);
  const reviewText = extras.length ? `${raw}\n${extras.join('\n')}` : raw;
  if (!host.confidentiality) {
    submitCommunityPost(host, raw);
    return;
  }
  host.confidentiality.review(reviewText).pipe(takeUntilDestroyed(host.destroyRef)).subscribe(choice => {
    if (choice?.action === 'publish') {
      submitCommunityPost(host, extras.length ? raw : choice.text);
      return;
    }
    host.posting = false;
    if (choice) {
      const lineCount = raw.split('\n').length;
      host.text.setValue(extras.length ? (choice.text.split('\n').slice(0, lineCount).join('\n') || raw) : choice.text);
      host.notifications.success('network.confidentiality.anonymized');
    }
    host.changes.markForCheck();
  });
}

function submitCommunityPost(host: CommunityComposerAndEditHost, text: string): void {
  const kind = host.kindFields?.kind.value ?? 'POST';
  const details = host.kindFields?.facts() ?? null;
  const poll = host.kindFields?.poll() ?? null;
  const files = host.filePicker?.refs() ?? [];
  const payload = kind === 'POST' && !details && !poll && files.length === 0
    ? text
    : { text, kind, details, poll, files };
  host.communities.post(host.slug, payload).pipe(takeUntilDestroyed(host.destroyRef)).subscribe({
    next: post => {
      host.posting = false;
      host.text.reset();
      host.kindFields?.reset();
      host.filePicker?.clear();
      if (post) {
        const pinnedId = host.page?.pinnedPostId ?? null;
        if (pinnedId && host.posts.length > 0 && host.posts[0].id === pinnedId) {
          host.posts = [host.posts[0], post, ...host.posts.slice(1)];
        } else {
          host.posts = [post, ...host.posts];
        }
      } else {
        host.notifications.success('network.feed.held');
      }
      host.changes.markForCheck();
    },
    error: () => {
      host.posting = false;
      host.notifications.error('network.feed.postError');
      host.changes.markForCheck();
    }
  });
}

export function runSaveCommunityEdit(host: CommunityComposerAndEditHost): void {
  if (host.savingEdit || host.name.invalid || host.description.invalid) {
    return;
  }
  host.savingEdit = true;
  host.changes.markForCheck();
  const version = host.page?.community.version;
  const update$ = version !== undefined
    ? host.communities.update(host.slug, host.name.value.trim(), host.description.value.trim() || null, host.privateCommunity.value, version)
    : host.communities.update(host.slug, host.name.value.trim(), host.description.value.trim() || null, host.privateCommunity.value);
  update$.pipe(takeUntilDestroyed(host.destroyRef)).subscribe({
    next: page => {
      host.savingEdit = false;
      host.page = page;
      host.editing = false;
      host.changes.markForCheck();
    },
    error: (error: unknown) => {
      host.savingEdit = false;
      if (error instanceof HttpErrorResponse && error.status === 409) {
        host.editing = false;
        host.notifications.error('errors.recordChangedMeanwhile');
        host.changes.markForCheck();
        host.reload();
        return;
      }
      host.notifications.error('network.communities.saveError');
      host.changes.markForCheck();
    }
  });
}

export function runDeleteCommunity(host: CommunityComposerAndEditHost): void {
  if (host.deletingCommunity) {
    return;
  }
  host.confirm.confirm({ messageKey: 'network.communities.deleteConfirm', confirmKey: 'common.delete', danger: true })
    .pipe(takeUntilDestroyed(host.destroyRef)).subscribe(confirmed => {
      if (!confirmed || host.deletingCommunity) {
        return;
      }
      host.deletingCommunity = true;
      host.changes.markForCheck();
      host.communities.remove(host.slug).pipe(takeUntilDestroyed(host.destroyRef)).subscribe({
        next: () => void host.router.navigate(['/network/communities']),
        error: () => {
          host.deletingCommunity = false;
          host.notifications.error('network.communities.saveError');
          host.changes.markForCheck();
        }
      });
    });
}
