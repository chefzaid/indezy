import { Component, DestroyRef, OnInit, ChangeDetectionStrategy, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterModule } from '@angular/router';
import { MatCardModule } from '@angular/material/card';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatIconModule } from '@angular/material/icon';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { MatButtonModule } from '@angular/material/button';
import { Subscription, forkJoin } from 'rxjs';
import { TranslateModule } from '@ngx-translate/core';

import { ProjectService } from '../../services/project/project.service';
import { AuthService } from '../../services/auth/auth.service';
import { LOST_REASONS, LostReason, PROJECT_STATUS_COLORS, ProjectDto, ProjectStatus, isClosedStatus } from '../../models';
import { LoadingComponent } from '../../shared/components/loading/loading.component';
import { NotificationService } from '../../services/notification/notification.service';
import { ConfirmDialogService } from '../../shared/services/confirm-dialog.service';
import { IdSelection } from '../../shared/utils/id-selection';
import { countKey } from '../../shared/utils/count-key';
import { EnterOpensDirective } from '../../shared/directives/enter-opens.directive';
import { PageHeaderComponent } from '../../shared/components/page-header/page-header.component';
import { LoadFailedComponent } from '../../shared/components/load-failed/load-failed.component';

/**
 * Archive of closed opportunities (won or lost) and of the ones taken out of the pipeline, by hand or after the
 * inactivity period, with a full-text search across their role, description, tech stack, notes and client. An archived
 * opportunity can be restored to its pipeline column.
 */
@Component({
  selector: 'app-archive',
  imports: [PageHeaderComponent, LoadFailedComponent,
    CommonModule, FormsModule, RouterModule, MatCardModule, MatCheckboxModule, MatIconModule, EnterOpensDirective,
    MatFormFieldModule, MatInputModule, MatSelectModule, MatButtonModule, TranslateModule, LoadingComponent
  ],
  templateUrl: './archive.component.html',
  changeDetection: ChangeDetectionStrategy.Eager,
  styleUrls: ['./archive.component.scss']
})
export class ArchiveComponent implements OnInit {
  readonly countKey = countKey;
  readonly lostReasons = LOST_REASONS;
  readonly statusColors = PROJECT_STATUS_COLORS;
  readonly statusOptions: (ProjectStatus | 'ARCHIVED')[] = [
    ProjectStatus.WON, ProjectStatus.LOST, ProjectStatus.WITHDRAWN, 'ARCHIVED'
  ];

  filteredProjects: ProjectDto[] = [];
  searchQuery = '';
  statusFilter: '' | ProjectStatus | 'ARCHIVED' = '';
  lostReasonFilter: '' | LostReason = '';
  isLoading = false;
  loadFailed = false;
  bulkBusy = false;
  readonly restoringIds = new Set<number>();
  readonly selection = new IdSelection();

  private archivedProjects: ProjectDto[] = [];
  private readonly confirmDialog = inject(ConfirmDialogService);
  private readonly route = inject(ActivatedRoute, { optional: true });
  private readonly router = inject(Router, { optional: true });

  constructor(
    private readonly projectService: ProjectService,
    private readonly authService: AuthService,
    private readonly notificationService: NotificationService
  ) {}

  ngOnInit(): void {
    const params = this.route?.snapshot.queryParamMap;
    if (params) {
      this.searchQuery = params.get('q') ?? '';
      const status = params.get('status') ?? '';
      if ((this.statusOptions as string[]).includes(status)) {
        this.statusFilter = status as ProjectStatus | 'ARCHIVED';
      }
      const lostReason = params.get('lostReason') ?? '';
      if ((this.lostReasons as string[]).includes(lostReason)) {
        this.lostReasonFilter = lostReason as LostReason;
      }
    }
    this.loadArchive();
  }

  private readonly destroyRef = inject(DestroyRef);
  private loadSub?: Subscription;

  loadArchive(): void {
    const freelanceId = this.authService.getUser()?.id;
    if (!freelanceId) {
      return;
    }
    this.loadSub?.unsubscribe();
    this.isLoading = true;
    this.loadFailed = false;
    this.loadSub = this.projectService.getByFreelanceId(freelanceId).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: projects => {
        this.archivedProjects = this.toArchived(projects);
        this.selection.retain(this.archivedProjects.map(item => item.id));
        this.applySearch();
        this.isLoading = false;
      },
      error: () => {
        this.loadFailed = true;
        this.isLoading = false;
      }
    });
  }

  onSearch(): void {
    this.syncQueryParams();
    this.applySearch();
  }

  hasActiveFilters(): boolean {
    return !!this.searchQuery.trim() || !!this.statusFilter || !!this.lostReasonFilter;
  }

  clearFilters(): void {
    this.searchQuery = '';
    this.statusFilter = '';
    this.lostReasonFilter = '';
    this.syncQueryParams();
    this.applySearch();
  }

  private syncQueryParams(): void {
    if (!this.router || !this.route) {
      return;
    }
    void this.router.navigate([], {
      relativeTo: this.route,
      queryParams: {
        q: this.searchQuery.trim() || null,
        status: this.statusFilter || null,
        lostReason: this.lostReasonFilter || null
      },
      queryParamsHandling: 'merge',
      replaceUrl: true
    });
  }

  get filteredIds(): (number | undefined)[] {
    return this.filteredProjects.map(project => project.id);
  }

  get selectedRestorableIds(): number[] {
    return this.filteredProjects
      .filter(project => project.id !== undefined && this.selection.has(project.id) && !!project.archivedAt)
      .map(project => project.id!);
  }

  /** Keeps closed (won/lost) and archived opportunities, most recent first: archived ones by when they were archived. */
  toArchived(projects: ProjectDto[]): ProjectDto[] {
    return projects
      .filter(project => !!project.archivedAt || isClosedStatus(project.status))
      .sort((a, b) => this.time(b) - this.time(a));
  }

  /** Puts an archived opportunity back in its pipeline column, and takes it off this list unless it is closed. */
  restore(project: ProjectDto, event: Event): void {
    event.stopPropagation();
    const id = project.id;
    if (!id || this.restoringIds.has(id)) {
      return;
    }
    this.restoringIds.add(id);
    const restore$ = project.version !== undefined
      ? this.projectService.restore(id, project.version)
      : this.projectService.restore(id);
    restore$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: saved => {
        this.restoringIds.delete(id);
        this.archivedProjects = this.toArchived(this.archivedProjects.map(item => item.id === saved.id ? saved : item));
        this.selection.retain(this.archivedProjects.map(item => item.id));
        this.applySearch();
        this.notificationService.success('archive.restoredSuccess');
      },
      error: (error: { status?: number }) => {
        this.restoringIds.delete(id);
        if (error?.status === 409) {
          this.notificationService.error('errors.recordChangedMeanwhile');
          this.loadArchive();
          return;
        }
        this.notificationService.error('archive.restoreError');
      }
    });
  }

  restoreSelected(): void {
    const ids = this.selectedRestorableIds;
    if (!ids.length || this.bulkBusy) {
      return;
    }
    this.bulkBusy = true;
    this.projectService.bulkUpdate({ projectIds: ids, action: 'RESTORE' }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        const restored = new Set(ids);
        this.archivedProjects = this.toArchived(
          this.archivedProjects.map(item => item.id && restored.has(item.id) ? { ...item, archivedAt: undefined } : item)
        );
        this.selection.clear();
        this.applySearch();
        this.bulkBusy = false;
        this.notificationService.success('archive.restoredSuccess');
      },
      error: () => {
        this.bulkBusy = false;
        this.notificationService.error('archive.restoreError');
        this.loadArchive();
      }
    });
  }

  deleteSelected(): void {
    const ids = this.selection.ids;
    if (!ids.length || this.bulkBusy) {
      return;
    }
    this.confirmDialog.confirm({
      messageKey: countKey('archive.confirmBulkDelete', ids.length),
      messageParams: { count: ids.length },
      confirmKey: 'common.delete',
      danger: true
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (!confirmed) {
        return;
      }
      this.bulkBusy = true;
      forkJoin(ids.map(id => this.projectService.delete(id))).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: () => {
          const removed = new Set(ids);
          this.archivedProjects = this.archivedProjects.filter(item => !item.id || !removed.has(item.id));
          this.selection.clear();
          this.applySearch();
          this.bulkBusy = false;
          this.notificationService.success(countKey('archive.bulkDeleted', ids.length), 3000, { count: ids.length });
        },
        error: () => {
          this.bulkBusy = false;
          this.notificationService.error('errors.deletingProject');
          this.loadArchive();
        }
      });
    });
  }

  /** Filters projects whose searchable text fields contain the query (case-insensitive). */
  matchQuery(projects: ProjectDto[], query: string): ProjectDto[] {
    const normalized = query.trim().toLowerCase();
    if (!normalized) {
      return projects;
    }
    return projects.filter(project =>
      [project.role, project.description, project.techStack, project.notes, project.clientName, project.middlemanName]
        .some(field => (field ?? '').toLowerCase().includes(normalized)));
  }

  private applySearch(): void {
    let list = this.matchQuery(this.archivedProjects, this.searchQuery);
    if (this.statusFilter === 'ARCHIVED') {
      list = list.filter(project => !!project.archivedAt);
    } else if (this.statusFilter) {
      list = list.filter(project => project.status === this.statusFilter);
    }
    if (this.lostReasonFilter) {
      list = list.filter(project => project.lostReason === this.lostReasonFilter);
    }
    this.filteredProjects = list;
    this.selection.retain(this.filteredProjects.map(item => item.id));
  }

  private time(project: ProjectDto): number {
    const date = project.archivedAt ?? project.startDate;
    return date ? new Date(date).getTime() : 0;
  }
}
