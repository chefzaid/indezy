import { formatDate } from '@angular/common';
import { MatDialog } from '@angular/material/dialog';
import { TranslateService } from '@ngx-translate/core';
import { Observable, Subject, takeUntil } from 'rxjs';
import { OfferMatch, ProjectDto, ProjectStatus, Refusal } from '../../../models';
import { fromIsoDate, resolvedLocale } from '../../../shared/locale/app-locale';
import { KanbanRefusalDialogComponent, KanbanRefusalDialogData } from '../../kanban-refusal-dialog/kanban-refusal-dialog.component';
import {
  openProjectAiDebriefDialog,
  openProjectAiFitDialog,
  openProjectAiInterviewDialog,
  openProjectAiMessageDialog,
  openProjectAiNegotiationDialog
} from './project-detail-ai-and-steps.helper';
import { ProjectDetailHost } from './project-detail-lifecycle.helper';

export interface ProjectDetailHostOwner {
  project?: ProjectDto;
  readonly projectId?: number;
  projectMatch: OfferMatch | null;
  showApplicationPack: boolean;
  isLoading: boolean;
  isUpdatingStatus: boolean;
}

export function buildProjectDetailHost(
  owner: ProjectDetailHostOwner,
  callbacks: { openStatusMenu: () => void; loadProject: () => void; loadProjectMatch: () => void }
): ProjectDetailHost {
  return {
    get project(): ProjectDto | undefined { return owner.project; },
    set project(v: ProjectDto | undefined) { owner.project = v; },
    get projectId(): number | undefined { return owner.projectId; },
    get projectMatch(): OfferMatch | null { return owner.projectMatch; },
    set projectMatch(v: OfferMatch | null) { owner.projectMatch = v; },
    get showApplicationPack(): boolean { return owner.showApplicationPack; },
    set showApplicationPack(v: boolean) { owner.showApplicationPack = v; },
    get isLoading(): boolean { return owner.isLoading; },
    set isLoading(v: boolean) { owner.isLoading = v; },
    get isUpdatingStatus(): boolean { return owner.isUpdatingStatus; },
    set isUpdatingStatus(v: boolean) { owner.isUpdatingStatus = v; },
    openStatusMenu: callbacks.openStatusMenu,
    loadProject: callbacks.loadProject,
    loadProjectMatch: callbacks.loadProjectMatch
  };
}

export function runProjectAiDialog(
  kind: 'fit' | 'interview' | 'debrief' | 'negotiation' | 'message',
  dialog: MatDialog,
  project: ProjectDto | undefined,
  destroy$: Subject<void>,
  callbacks: { onReloadProject: () => void; onReloadSteps: () => void }
): void {
  if (!project?.id) {
    return;
  }
  if (kind === 'message') {
    openProjectAiMessageDialog(dialog, project);
    return;
  }
  const ref = kind === 'fit'
    ? openProjectAiFitDialog(dialog, project.id)
    : kind === 'interview'
      ? openProjectAiInterviewDialog(dialog, project.id)
      : kind === 'debrief'
        ? openProjectAiDebriefDialog(dialog, project)
        : openProjectAiNegotiationDialog(dialog, project.id);
  const closed$: Observable<unknown> | undefined = ref?.afterClosed?.();
  closed$?.pipe(takeUntil(destroy$)).subscribe(changed => {
    if (!changed) {
      return;
    }
    if (kind === 'interview') {
      callbacks.onReloadSteps();
    } else if (kind === 'debrief') {
      callbacks.onReloadProject();
      callbacks.onReloadSteps();
    } else {
      callbacks.onReloadProject();
    }
  });
}

export function handleProjectStatusChange(
  project: ProjectDto | undefined,
  status: ProjectStatus,
  isUpdatingStatus: boolean,
  dialog: MatDialog,
  destroy$: Subject<void>,
  persist: (status: ProjectStatus, refusal?: Refusal) => void
): void {
  if (!project?.id || status === project.status || isUpdatingStatus) {
    return;
  }
  if (status !== ProjectStatus.LOST && status !== ProjectStatus.WITHDRAWN) {
    persist(status);
    return;
  }
  const dialogData: KanbanRefusalDialogData = { role: project.role, status };
  KanbanRefusalDialogComponent.open(dialog, dialogData)
    .afterClosed()
    .pipe(takeUntil(destroy$))
    .subscribe((refusal?: Refusal) => {
      if (refusal) {
        persist(status, refusal);
      }
    });
}

export function formatProjectDetailDate(dateString: string | undefined, translate: TranslateService, locale: string): string {
  const date = fromIsoDate(dateString);
  if (!date) {
    return translate.instant('common.notSpecified');
  }
  return formatDate(date, 'mediumDate', resolvedLocale(translate, locale));
}
