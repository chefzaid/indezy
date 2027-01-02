import { HttpErrorResponse } from '@angular/common/http';
import { DestroyRef } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { MatDialog } from '@angular/material/dialog';
import { TranslateService } from '@ngx-translate/core';
import { NotificationService } from '../../../services/notification/notification.service';
import { ProjectService } from '../../../services/project/project.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { countKey } from '../../../shared/utils/count-key';
import { saveBlob } from '../../../shared/utils/download-file';
import { RenameTagDialogComponent, RenameTagResult } from '../rename-tag-dialog/rename-tag-dialog.component';

/** Confirms and deletes an opportunity from the project list. */
export function confirmAndDeleteListedProject(
  confirmDialog: ConfirmDialogService,
  projectService: ProjectService,
  notificationService: NotificationService,
  projectId: number,
  onDeleted: () => void,
  destroyRef?: DestroyRef,
  deletingIds?: Set<number>
): void {
  if (deletingIds?.has(projectId)) {
    return;
  }
  const confirm$ = confirmDialog.confirm({
    messageKey: 'projects.deleteConfirm',
    danger: true
  });
  (destroyRef ? confirm$.pipe(takeUntilDestroyed(destroyRef)) : confirm$).subscribe(confirmed => {
    if (!confirmed || deletingIds?.has(projectId)) {
      return;
    }
    deletingIds?.add(projectId);
    const delete$ = projectService.delete(projectId);
    (destroyRef ? delete$.pipe(takeUntilDestroyed(destroyRef)) : delete$).subscribe({
      next: () => {
        deletingIds?.delete(projectId);
        onDeleted();
        notificationService.success('projects.deleteSuccess');
      },
      error: (error) => {
        deletingIds?.delete(projectId);
        notificationService.error('projects.deleteError');
        console.error('Error deleting project:', error);
      }
    });
  });
}

/** Downloads a CSV summary of a year's (or all) projects in the current UI language. */
export function exportProjectsYearlySummary(
  projectService: ProjectService,
  notificationService: NotificationService,
  translate: TranslateService,
  freelanceId: number,
  year: number | null,
  destroyRef?: DestroyRef
): void {
  const language = translate.getCurrentLang() === 'en' ? 'EN' : 'FR';
  const req$ = projectService.downloadYearlySummary(freelanceId, year, language);
  (destroyRef ? req$.pipe(takeUntilDestroyed(destroyRef)) : req$).subscribe({
    next: (blob) => saveBlob(blob, `indezy-summary-${year ?? 'all'}.csv`),
    error: () => notificationService.error('projects.exportError')
  });
}

/** Opens the tag-rename dialog and applies the rename across the workspace when confirmed. */
export function openProjectListRenameTagDialog(
  dialog: MatDialog,
  projectService: ProjectService,
  notificationService: NotificationService,
  destroyRef: DestroyRef,
  freelanceId: number,
  tags: string[],
  onRenamed: () => void
): void {
  dialog.open(RenameTagDialogComponent, { data: { tags }, width: '440px', maxWidth: '95vw', autoFocus: false })
    .afterClosed()
    .pipe(takeUntilDestroyed(destroyRef))
    .subscribe((result: RenameTagResult | undefined) => {
      if (!result) {
        return;
      }
      projectService.renameTag(freelanceId, result.from, result.to)
        .pipe(takeUntilDestroyed(destroyRef))
        .subscribe({
          next: count => {
            notificationService.success(countKey('projects.skills.renameSuccess', count), 3000, { count });
            onRenamed();
          },
          error: (error: HttpErrorResponse) =>
            notificationService.error(error.status === 400 ? 'projects.skills.renameRefused' : 'projects.skills.renameError')
        });
    });
}
