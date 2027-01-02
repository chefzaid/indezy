import { Injector, afterNextRender } from '@angular/core';
import { HttpErrorResponse } from '@angular/common/http';
import { MatDialog } from '@angular/material/dialog';
import { ActivatedRoute, Router } from '@angular/router';
import { TranslateService } from '@ngx-translate/core';
import { Subject, Subscription, takeUntil } from 'rxjs';
import { OfferMatch, ProjectDto, ProjectStatus, Refusal } from '../../../models';
import { NotificationService } from '../../../services/notification/notification.service';
import { ProjectService } from '../../../services/project/project.service';
import { TranslatedTitleStrategy } from '../../../shared/services/translated-title.strategy';
import { mergeProjectStatusUpdate } from './project-detail-actions.helper';
import {
  normalizeProjectMatch,
  openProjectReminderEmailDialog,
  resolveProjectStatusUpdateRequest
} from './project-detail-ai-and-steps.helper';

export interface ProjectDetailHost {
  project?: ProjectDto;
  projectId?: number;
  projectMatch: OfferMatch | null;
  showApplicationPack: boolean;
  isLoading: boolean;
  isUpdatingStatus: boolean;
  openStatusMenu(): void;
  loadProject(): void;
  loadProjectMatch(): void;
}

export interface ProjectLoadDeps {
  projectService: ProjectService;
  pageTitle: TranslatedTitleStrategy;
  route: ActivatedRoute;
  router: Router;
  dialog: MatDialog;
  notifications: NotificationService;
  injector: Injector;
  destroy$: Subject<void>;
}

export function runLoadProjectDetail(
  host: ProjectDetailHost,
  deps: ProjectLoadDeps
): Subscription | undefined {
  if (!host.projectId) {
    return undefined;
  }
  host.isLoading = true;
  host.projectMatch = null;
  host.showApplicationPack = false;
  return deps.projectService.getById(host.projectId)
    .pipe(takeUntil(deps.destroy$))
    .subscribe({
      next: project => {
        if (project) {
          host.project = project;
          deps.pageTitle.nameCurrentPage(project.role, project.clientName);
          host.loadProjectMatch();
          if (deps.route.snapshot.queryParamMap.get('focus') === 'status') {
            afterNextRender(() => host.openStatusMenu(), { injector: deps.injector });
          }
          // A reminder's link (the rate review before a renewal) opens the email on its template once, then clears the URL param.
          const emailTemplate = deps.route.snapshot.queryParamMap.get('email');
          if (emailTemplate) {
            openProjectReminderEmailDialog(deps.dialog, project, emailTemplate);
            void deps.router.navigate([], {
              relativeTo: deps.route,
              queryParams: { email: null },
              queryParamsHandling: 'merge',
              replaceUrl: true
            });
          }
        } else {
          deps.notifications.error('errors.projectNotFound');
          void deps.router.navigate(['/projects']);
        }
        host.isLoading = false;
      },
      error: error => {
        // The session ended: the login page opens, back to this page once signed in again.
        if (error?.status === 401) {
          host.isLoading = false;
          return;
        }
        console.error('Error loading project:', error);
        deps.notifications.error(error?.status === 404 ? 'errors.projectNotFound' : 'errors.loadingProject');
        host.isLoading = false;
        // Nothing to show or edit: go back to the list instead of an empty page.
        void deps.router.navigate(['/projects']);
      }
    });
}

export function runLoadProjectMatch(
  host: ProjectDetailHost,
  projectService: ProjectService,
  destroy$: Subject<void>
): Subscription | undefined {
  if (!host.projectId) {
    return undefined;
  }
  const id = host.projectId;
  return projectService.getMatch?.(id)
    ?.pipe(takeUntil(destroy$))
    .subscribe({
      next: match => {
        if (host.projectId === id) {
          host.projectMatch = normalizeProjectMatch(match);
        }
      },
      error: () => {
        if (host.projectId === id) {
          host.projectMatch = null;
        }
      }
    });
}

export function runPersistProjectStatus(
  host: ProjectDetailHost,
  projectService: ProjectService,
  notifications: NotificationService,
  translate: TranslateService,
  destroy$: Subject<void>,
  status: ProjectStatus,
  refusal?: Refusal
): void {
  host.isUpdatingStatus = true;
  resolveProjectStatusUpdateRequest(projectService, host.project!, status, refusal)
    .pipe(takeUntil(destroy$))
    .subscribe({
      next: updated => {
        host.project = mergeProjectStatusUpdate(host.project!, updated);
        host.isUpdatingStatus = false;
        notifications.success('projects.detail.statusUpdated', 2500, {
          status: translate.instant('projects.statuses.' + updated.status)
        });
      },
      error: (error: unknown) => {
        host.isUpdatingStatus = false;
        if (error instanceof HttpErrorResponse && error.status === 409) {
          notifications.error('errors.recordChangedMeanwhile');
          host.loadProject();
          return;
        }
        notifications.error('errors.movingCard');
      }
    });
}

export function runRefreshProjectAfterStep(
  host: ProjectDetailHost,
  projectService: ProjectService,
  notifications: NotificationService,
  destroy$: Subject<void>
): Subscription | undefined {
  if (!host.projectId) {
    return undefined;
  }
  return projectService.getById(host.projectId)
    .pipe(takeUntil(destroy$))
    .subscribe({
      // The step is saved: a failed reload keeps the project shown and says its figures may be stale.
      next: project => host.project = project ?? host.project,
      error: () => notifications.error('errors.loadingProject')
    });
}
