import { HttpErrorResponse } from '@angular/common/http';
import { MatDialog, MatDialogRef } from '@angular/material/dialog';
import { Observable, Subject, takeUntil } from 'rxjs';
import {
  AiMessageKind,
  OfferMatch,
  ProjectDto,
  ProjectStatus,
  Refusal,
  isRefusedStatus
} from '../../../models';
import { NotificationService } from '../../../services/notification/notification.service';
import { ProjectService } from '../../../services/project/project.service';
import { AiAvailabilityDialogComponent } from '../../../shared/components/ai-availability-dialog/ai-availability-dialog.component';
import { AiDebriefDialogComponent, AiDebriefDialogData } from '../../../shared/components/ai-debrief-dialog/ai-debrief-dialog.component';
import { AiFitDialogComponent, AiFitDialogData } from '../../../shared/components/ai-fit-dialog/ai-fit-dialog.component';
import { AiInterviewDialogComponent, AiInterviewDialogData } from '../../../shared/components/ai-interview-dialog/ai-interview-dialog.component';
import { AiMessageDialogComponent, AiMessageDialogData } from '../../../shared/components/ai-message-dialog/ai-message-dialog.component';
import { AiNegotiationDialogComponent, AiNegotiationDialogData } from '../../../shared/components/ai-negotiation-dialog/ai-negotiation-dialog.component';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { countKey } from '../../../shared/utils/count-key';
import { ProjectEmailDialogComponent } from '../project-email/project-email-dialog.component';
import { RenameTagDialogComponent, RenameTagResult } from '../rename-tag-dialog/rename-tag-dialog.component';

export function resolveAiMessageKind(status?: ProjectStatus): AiMessageKind {
  if (status === ProjectStatus.CONTACT) {
    return 'APPLICATION';
  }
  return isRefusedStatus(status) ? 'DECLINE' : 'FOLLOW_UP';
}

export function openProjectAiFitDialog(dialog: MatDialog, projectId: number): MatDialogRef<AiFitDialogComponent, boolean> | undefined {
  const data: AiFitDialogData = { projectId };
  return dialog.open<AiFitDialogComponent, AiFitDialogData, boolean>(
    AiFitDialogComponent,
    { data, width: '720px', maxWidth: '95vw', autoFocus: false }
  );
}

export function openProjectAiInterviewDialog(dialog: MatDialog, projectId: number): MatDialogRef<AiInterviewDialogComponent, boolean> | undefined {
  const data: AiInterviewDialogData = { projectId };
  return dialog.open<AiInterviewDialogComponent, AiInterviewDialogData, boolean>(
    AiInterviewDialogComponent,
    { data, width: '720px', maxWidth: '95vw', autoFocus: false }
  );
}

export function openProjectAiDebriefDialog(dialog: MatDialog, project: ProjectDto): MatDialogRef<AiDebriefDialogComponent, boolean> {
  const data: AiDebriefDialogData = { projectId: project.id!, status: project.status, project };
  return dialog.open<AiDebriefDialogComponent, AiDebriefDialogData, boolean>(
    AiDebriefDialogComponent,
    { data, width: '720px', maxWidth: '95vw', autoFocus: 'first-tabbable' }
  );
}

export function openProjectAiNegotiationDialog(dialog: MatDialog, projectId: number): MatDialogRef<AiNegotiationDialogComponent, boolean> | undefined {
  const data: AiNegotiationDialogData = { projectId };
  return dialog.open<AiNegotiationDialogComponent, AiNegotiationDialogData, boolean>(
    AiNegotiationDialogComponent,
    { data, width: '640px', maxWidth: '95vw', autoFocus: false }
  );
}

export function openProjectAiMessageDialog(dialog: MatDialog, project: ProjectDto): void {
  const data: AiMessageDialogData = { projectId: project.id!, kind: resolveAiMessageKind(project.status) };
  dialog.open(AiMessageDialogComponent, { data, width: '720px', maxWidth: '95vw', autoFocus: false });
}

export function resolveProjectStatusUpdateRequest(
  projectService: ProjectService,
  project: ProjectDto,
  status: ProjectStatus,
  refusal?: Refusal
): Observable<ProjectDto> {
  return project.version !== undefined
    ? projectService.updateStatus(project.id!, status, refusal, project.version)
    : projectService.updateStatus(project.id!, status, refusal);
}

export function normalizeProjectMatch(match: OfferMatch | null | undefined): OfferMatch | null {
  return match && typeof match.score === 'number' && Array.isArray(match.skills) ? match : null;
}

export function openProjectRenameTagDialog(
  dialog: MatDialog,
  projectService: ProjectService,
  notificationService: NotificationService,
  destroy$: Subject<void>,
  freelanceId: number,
  tags: string[],
  onRenamed: () => void
): void {
  dialog.open(RenameTagDialogComponent, { data: { tags }, width: '440px', maxWidth: '95vw', autoFocus: false })
    .afterClosed()
    .pipe(takeUntil(destroy$))
    .subscribe((result: RenameTagResult | undefined) => {
      if (!result) {
        return;
      }
      projectService.renameTag(freelanceId, result.from, result.to)
        .pipe(takeUntil(destroy$))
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

export function openProjectReminderEmailDialog(dialog: MatDialog, project: ProjectDto, emailTemplate: string): void {
  dialog.open(ProjectEmailDialogComponent, {
    data: { ...project, emailTemplate },
    width: '640px',
    maxWidth: '95vw',
    autoFocus: 'first-tabbable'
  });
}

export function openProjectProspectDialog(dialog: MatDialog): void {
  dialog.open(AiAvailabilityDialogComponent, {
    width: '720px',
    maxWidth: '95vw',
    autoFocus: false,
    data: { prospect: true }
  });
}

export function confirmAndDeleteProject(
  confirmDialog: ConfirmDialogService,
  projectService: ProjectService,
  notificationService: NotificationService,
  destroy$: Subject<void>,
  project: ProjectDto,
  isDeleting: () => boolean,
  setDeleting: (deleting: boolean) => void,
  onDeleted: () => void
): void {
  if (isDeleting()) {
    return;
  }
  confirmDialog.confirm({
    messageKey: 'projects.confirmDelete',
    messageParams: { name: project.role },
    danger: true
  }).pipe(takeUntil(destroy$)).subscribe(confirmed => {
    if (!confirmed || isDeleting()) {
      return;
    }
    setDeleting(true);
    projectService.delete(project.id!)
      .pipe(takeUntil(destroy$))
      .subscribe({
        next: () => {
          setDeleting(false);
          notificationService.success('projects.deleteSuccess');
          onDeleted();
        },
        error: (error) => {
          setDeleting(false);
          console.error('Error deleting project:', error);
          notificationService.error('errors.deletingProject');
        }
      });
  });
}
