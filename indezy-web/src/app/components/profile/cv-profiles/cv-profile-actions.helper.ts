import { DestroyRef } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { HttpErrorResponse } from '@angular/common/http';
import { filter, switchMap } from 'rxjs';
import { CvProfile } from '../../../models';
import { aiErrorKey } from '../../../services/ai/ai.service';
import { CvProfileService } from '../../../services/cv-profile/cv-profile.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { dashedWords } from '../../../shared/utils/dashed-words';
import { saveBlob } from '../../../shared/utils/download-file';

export interface CvProfileActionsHost {
  profiles: CvProfile[];
  readonly active: CvProfile[];
  readonly archived: CvProfile[];
  readonly busyProfileIds: Set<number>;
  translating: boolean;
  reordering: boolean;
  load(silent?: boolean): void;
  markForCheck(): void;
}

export function orderCvProfiles(profiles: CvProfile[]): CvProfile[] {
  const placed: CvProfile[] = [];
  for (const profile of profiles) {
    if (!placed.includes(profile)) {
      placed.push(profile);
      const twin = profile.twinId ? profiles.find(candidate => candidate.id === profile.twinId) : undefined;
      if (twin && !placed.includes(twin)) {
        placed.push(twin);
      }
    }
  }
  return placed;
}

export function runDuplicateCvProfile(
  host: CvProfileActionsHost,
  service: CvProfileService,
  notifications: NotificationService,
  destroyRef: DestroyRef,
  profile: CvProfile
): void {
  if (host.busyProfileIds.has(profile.id)) {
    return;
  }
  host.busyProfileIds.add(profile.id);
  host.markForCheck();
  service.duplicate(profile.id).pipe(takeUntilDestroyed(destroyRef)).subscribe({
    next: () => {
      host.busyProfileIds.delete(profile.id);
      host.load();
    },
    error: (error: HttpErrorResponse) => {
      host.busyProfileIds.delete(profile.id);
      notifications.error(error.status === 409 ? 'cvProfiles.limit' : 'cvProfiles.saveError');
      host.markForCheck();
    }
  });
}

export function runArchiveCvProfile(
  host: CvProfileActionsHost,
  service: CvProfileService,
  notifications: NotificationService,
  destroyRef: DestroyRef,
  profile: CvProfile,
  archived: boolean
): void {
  if (host.busyProfileIds.has(profile.id)) {
    return;
  }
  host.busyProfileIds.add(profile.id);
  host.markForCheck();
  const req$ = profile.version !== undefined
    ? service.archive(profile.id, archived, profile.version)
    : service.archive(profile.id, archived);
  req$.pipe(takeUntilDestroyed(destroyRef)).subscribe({
    next: () => {
      host.busyProfileIds.delete(profile.id);
      host.load();
    },
    error: (error: HttpErrorResponse) => {
      host.busyProfileIds.delete(profile.id);
      if (error.status === 409 && !isCvProfileLimit(error)) {
        notifications.error('errors.recordChangedMeanwhile');
        host.load();
      } else {
        notifications.error(!archived && error.status === 409 ? 'cvProfiles.limit' : 'cvProfiles.archiveError');
        host.markForCheck();
      }
    }
  });
}

export function runMarkCvProfileReviewed(
  host: CvProfileActionsHost,
  service: CvProfileService,
  notifications: NotificationService,
  destroyRef: DestroyRef,
  profile: CvProfile
): void {
  if (host.busyProfileIds.has(profile.id)) {
    return;
  }
  host.busyProfileIds.add(profile.id);
  host.markForCheck();
  const review$ = profile.version !== undefined
    ? service.reviewed(profile.id, profile.version)
    : service.reviewed(profile.id);
  review$.pipe(takeUntilDestroyed(destroyRef)).subscribe({
    next: () => {
      host.busyProfileIds.delete(profile.id);
      host.load();
    },
    error: (error: { status?: number }) => {
      host.busyProfileIds.delete(profile.id);
      if (error?.status === 409) {
        notifications.error('errors.recordChangedMeanwhile');
        host.load();
        return;
      }
      notifications.error('cvProfiles.saveError');
      host.markForCheck();
    }
  });
}

export function runMoveCvProfile(
  host: CvProfileActionsHost,
  service: CvProfileService,
  notifications: NotificationService,
  destroyRef: DestroyRef,
  index: number,
  delta: -1 | 1
): void {
  const list = [...host.active];
  const target = index + delta;
  if (target < 0 || target >= list.length || host.reordering) {
    return;
  }
  [list[index], list[target]] = [list[target], list[index]];
  const ids = [...list.map(p => p.id), ...host.archived.map(p => p.id)];
  host.reordering = true;
  service.reorder(ids).pipe(takeUntilDestroyed(destroyRef)).subscribe({
    next: updated => {
      host.reordering = false;
      host.profiles = updated;
      service.changed.next();
      host.markForCheck();
    },
    error: () => {
      host.reordering = false;
      notifications.error('cvProfiles.saveError');
      host.markForCheck();
    }
  });
}

export function runTranslateCvProfile(
  host: CvProfileActionsHost,
  service: CvProfileService,
  notifications: NotificationService,
  destroyRef: DestroyRef,
  profile: CvProfile
): void {
  if (host.translating) {
    return;
  }
  host.translating = true;
  host.markForCheck();
  service.translate(profile.id).pipe(takeUntilDestroyed(destroyRef)).subscribe({
    next: twin => {
      host.translating = false;
      notifications.success('cvProfiles.translated', undefined, { name: twin.name });
      host.load();
    },
    error: (error: HttpErrorResponse) => {
      host.translating = false;
      notifications.error(isCvProfileLimit(error) ? 'cvProfiles.limit' : aiErrorKey(error));
      host.markForCheck();
    }
  });
}

export function runMakeCvProfileDefault(
  host: CvProfileActionsHost,
  service: CvProfileService,
  notifications: NotificationService,
  destroyRef: DestroyRef,
  profile: CvProfile
): void {
  if (host.busyProfileIds.has(profile.id)) {
    return;
  }
  host.busyProfileIds.add(profile.id);
  const req$ = profile.version !== undefined
    ? service.makeDefault(profile.id, profile.version)
    : service.makeDefault(profile.id);
  req$.pipe(takeUntilDestroyed(destroyRef)).subscribe({
    next: () => {
      host.busyProfileIds.delete(profile.id);
      host.load();
    },
    error: (error: HttpErrorResponse) => {
      host.busyProfileIds.delete(profile.id);
      if (error.status === 409) {
        notifications.error('errors.recordChangedMeanwhile');
        host.load();
      } else {
        notifications.error('cvProfiles.saveError');
        host.markForCheck();
      }
    }
  });
}

export function runRemoveCvProfile(
  host: CvProfileActionsHost,
  confirm: ConfirmDialogService,
  service: CvProfileService,
  notifications: NotificationService,
  destroyRef: DestroyRef,
  profile: CvProfile
): void {
  if (host.busyProfileIds.has(profile.id)) {
    return;
  }
  confirm.confirm({
    titleKey: 'cvProfiles.removeTitle',
    messageKey: 'cvProfiles.removeMessage',
    messageParams: { name: profile.name },
    confirmKey: 'common.delete',
    danger: true
  })
    .pipe(filter(Boolean), switchMap(() => {
      host.busyProfileIds.add(profile.id);
      return service.remove(profile.id);
    }), takeUntilDestroyed(destroyRef)).subscribe({
      next: () => {
        host.busyProfileIds.delete(profile.id);
        host.load();
      },
      // An email went out with it: kept for what it was sent with, to archive instead.
      error: (error: HttpErrorResponse) => {
        host.busyProfileIds.delete(profile.id);
        notifications.error(error.status === 409 ? 'cvProfiles.sentKept' : 'cvProfiles.saveError', 8000);
      }
    });
}

export function downloadCvProfileDossier(
  service: CvProfileService,
  notifications: NotificationService,
  profile: CvProfile,
  layout: 'NAMED' | 'ANONYMOUS',
  format: 'PDF' | 'DOCX',
  language?: 'FR' | 'EN',
  destroyRef?: DestroyRef
): void {
  const request$ = language
    ? service.dossier(profile.id, layout, format, language)
    : service.dossier(profile.id, layout, format);
  (destroyRef ? request$.pipe(takeUntilDestroyed(destroyRef)) : request$).subscribe({
    next: file => saveBlob(file, `${fileWord(profile.name)}${language ? '-' + language.toLowerCase() : ''}${layout === 'ANONYMOUS' ? '-anonymous' : ''}.${format === 'DOCX' ? 'docx' : 'pdf'}`),
    error: () => notifications.error('profile.dossier.error')
  });
}

/** The profile's name as a file name word: "backend-kafka"; "cv" without one. */
function fileWord(name: string): string {
  return 'cv-' + (dashedWords(name) || 'profile');
}

/** The answer of a request refused because the workspace keeps as many CV profiles as it may. */
export function isCvProfileLimit(error: HttpErrorResponse): boolean {
  return error.status === 409 && String(error.error?.message ?? '').startsWith('You already keep');
}
