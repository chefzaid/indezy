import { DestroyRef } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { MatDialog } from '@angular/material/dialog';
import { TranslateService } from '@ngx-translate/core';
import { Subscription } from 'rxjs';
import { ProjectDto, User } from '../../../models';
import { Season } from '../../../models/season.models';
import { SourceDto } from '../../../models/source.models';
import { AuthService } from '../../../services/auth/auth.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ProjectService } from '../../../services/project/project.service';
import { SeasonService } from '../../../services/season/season.service';
import { SourceService } from '../../../services/source/source.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { IdSelection } from '../../../shared/utils/id-selection';
import {
  confirmAndDeleteListedProject,
  exportProjectsYearlySummary,
  openProjectListRenameTagDialog
} from './project-list-actions.helper';

/** Host contract for {@link ProjectListDataAndActionsHelper}. */
export interface ProjectListDataAndActionsHost {
  readonly projectService: ProjectService;
  readonly seasonService: SeasonService;
  readonly sourceService: SourceService;
  readonly authService: AuthService;
  readonly notificationService: NotificationService;
  readonly confirmDialog: ConfirmDialogService;
  readonly translate: TranslateService;
  readonly dialog: MatDialog;
  readonly destroyRef: DestroyRef;
  readonly selection: IdSelection;
  readonly deletingIds: Set<number>;
  currentUser: User | null;
  projects: ProjectDto[];
  seasons: Season[];
  sources: SourceDto[];
  isLoading: boolean;
  loadFailed: boolean;
  pageIndex: number;
  readonly allProjectTags: string[];
  applyFilters(): void;
  updatePage(): void;
}

/** Coordinates opportunity list loading, seasons/sources fetching, deletion, CSV export, and tag rename. */
export class ProjectListDataAndActionsHelper {
  private loadSub?: Subscription;
  private seasonsSub?: Subscription;
  private sourcesSub?: Subscription;

  constructor(private readonly host: ProjectListDataAndActionsHost) {}

  loadProjects(quiet = false): void {
    if (!this.host.currentUser?.id) {
      return;
    }
    this.loadSub?.unsubscribe();
    this.host.isLoading = !quiet;
    this.host.loadFailed = false;
    this.loadSub = this.host.projectService.getByFreelanceId(this.host.currentUser.id).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
      next: (projects) => {
        this.host.projects = projects;
        this.host.selection.retain(projects.map(project => project.id));
        this.host.isLoading = false;
        this.host.applyFilters();
      },
      error: (error) => {
        this.host.isLoading = false;
        this.host.loadFailed = !quiet;
        this.host.notificationService.error('projects.loadError');
        console.error('Error loading projects:', error);
      }
    });
  }

  loadSeasons(): void {
    if (!this.host.currentUser?.id) {
      return;
    }
    this.seasonsSub?.unsubscribe();
    this.seasonsSub = this.host.seasonService.getByFreelanceId(this.host.currentUser.id, true)
      .pipe(takeUntilDestroyed(this.host.destroyRef))
      .subscribe({
        next: seasons => this.host.seasons = seasons,
        error: () => this.host.seasons = []
      });
  }

  loadSources(): void {
    if (!this.host.currentUser?.id) {
      return;
    }
    this.sourcesSub?.unsubscribe();
    this.sourcesSub = this.host.sourceService.getByFreelanceId(this.host.currentUser.id, true)
      .pipe(takeUntilDestroyed(this.host.destroyRef))
      .subscribe({
        next: sources => this.host.sources = [...sources].sort((a, b) => a.name.localeCompare(b.name)),
        error: () => this.host.sources = []
      });
  }

  deleteProject(projectId: number): void {
    confirmAndDeleteListedProject(this.host.confirmDialog, this.host.projectService, this.host.notificationService, projectId, () => {
      this.host.projects = this.host.projects.filter(p => p.id !== projectId);
      this.host.selection.retain(this.host.projects.map(project => project.id));
      const pageIndex = this.host.pageIndex;
      this.host.applyFilters();
      this.host.pageIndex = pageIndex;
      this.host.updatePage();
    }, this.host.destroyRef, this.host.deletingIds);
  }

  exportSummary(year: number | null): void {
    if (!this.host.currentUser?.id) {
      return;
    }
    exportProjectsYearlySummary(this.host.projectService, this.host.notificationService, this.host.translate, this.host.currentUser.id, year, this.host.destroyRef);
  }

  openRenameTag(): void {
    const tags = this.host.allProjectTags;
    const freelanceId = this.host.currentUser?.id ?? this.host.authService.getUser()?.id;
    if (tags.length === 0 || !freelanceId) {
      return;
    }
    openProjectListRenameTagDialog(this.host.dialog, this.host.projectService, this.host.notificationService, this.host.destroyRef, freelanceId, tags, () => {
      this.loadProjects();
    });
  }
}
