import {
  ChangeDetectionStrategy, Component, DestroyRef, ElementRef, EventEmitter, Injector, Input, OnInit, Output, ViewChild, afterNextRender, inject
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatDialog } from '@angular/material/dialog';
import { MatIconModule } from '@angular/material/icon';
import { MatMenuModule } from '@angular/material/menu';
import { TranslateModule, TranslateService } from '@ngx-translate/core';

import { ProjectBulkUpdate, ProjectStatus, PROJECT_STATUS_COLORS, Refusal } from '../../models/project.models';
import { SourceDto } from '../../models';
import { Season } from '../../models/season.models';
import { AuthService } from '../../services/auth/auth.service';
import { NotificationService } from '../../services/notification/notification.service';
import { ProjectService } from '../../services/project/project.service';
import { SeasonService } from '../../services/season/season.service';
import { SourceService } from '../../services/source/source.service';
import { ConfirmDialogService } from '../../shared/services/confirm-dialog.service';
import { KanbanRefusalDialogComponent } from '../kanban-refusal-dialog/kanban-refusal-dialog.component';
import { OpportunityCompareDialogComponent } from '../projects/opportunity-compare-dialog/opportunity-compare-dialog.component';
import { countKey } from '../../shared/utils/count-key';

/**
 * The opportunities picked on the Kanban board or in the list: how many, and what to do with all of them at once (move
 * them to a column, asking who refused them and why when it is the refused one; give them a source; add a tag; archive them; delete them).
 */
@Component({
  selector: 'app-project-selection-bar',
  imports: [ReactiveFormsModule, MatButtonModule, MatFormFieldModule, MatIconModule, MatInputModule, MatMenuModule, TranslateModule],
  templateUrl: './project-selection-bar.component.html',
  styleUrls: ['./project-selection-bar.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class ProjectSelectionBarComponent implements OnInit {
  /** The translation key for a count: its singular for one ({@link countKey}). */
  readonly countKey = countKey;

  @Input({ required: true }) projectIds: number[] = [];
  /** The opportunities were changed or deleted: the page reloads and clears its selection. */
  @Output() readonly done = new EventEmitter<void>();
  @Output() readonly clear = new EventEmitter<void>();

  readonly statuses = Object.values(ProjectStatus);
  readonly statusColors = PROJECT_STATUS_COLORS;
  readonly tagMax = 60;
  readonly tag = new FormControl('', { nonNullable: true });
  sources: SourceDto[] = [];
  seasons: Season[] = [];
  busy = false;
  tagging = false;

  @ViewChild('tagInput') tagInput?: ElementRef<HTMLInputElement>;
  private readonly injector = inject(Injector);
  private readonly seasonService = inject(SeasonService, { optional: true });
  private readonly destroyRef = inject(DestroyRef);

  constructor(
    private readonly projectService: ProjectService,
    private readonly sourceService: SourceService,
    private readonly authService: AuthService,
    private readonly notificationService: NotificationService,
    private readonly translate: TranslateService,
    private readonly dialog: MatDialog,
    private readonly confirmDialog: ConfirmDialogService
  ) {}

  ngOnInit(): void {
    const freelanceId = this.authService.getUser()?.id;
    if (freelanceId) {
      this.sourceService.getByFreelanceId(freelanceId, true).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: sources => this.sources = [...sources].sort((a, b) => a.name.localeCompare(b.name)),
        error: () => this.sources = []
      });
      this.seasonService?.getByFreelanceId(freelanceId, true).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: seasons => this.seasons = seasons,
        error: () => this.seasons = []
      });
    }
  }

  moveTo(status: ProjectStatus): void {
    if (status !== ProjectStatus.LOST && status !== ProjectStatus.WITHDRAWN) {
      this.apply({ action: 'STATUS', status });
      return;
    }
    const role = this.translate.instant(countKey('kanban.selection.lostRole', this.projectIds.length), { count: this.projectIds.length });
    KanbanRefusalDialogComponent.open(this.dialog, { role, status }).afterClosed().pipe(takeUntilDestroyed(this.destroyRef)).subscribe((refusal?: Refusal) => {
      if (refusal) {
        this.apply({ action: 'STATUS', status, ...refusal });
      }
    });
  }

  assignSource(sourceId: number): void {
    this.apply({ action: 'SOURCE', sourceId });
  }

  assignSeason(seasonId: number | null): void {
    this.apply({ action: 'SEASON', seasonId });
  }

  archive(): void {
    if (this.busy || this.projectIds.length === 0) {
      return;
    }
    this.confirmDialog.confirm({
      messageKey: countKey('kanban.selection.confirmArchive', this.projectIds.length),
      messageParams: { count: this.projectIds.length },
      confirmKey: 'kanban.selection.archive'
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (confirmed) {
        this.apply({ action: 'ARCHIVE' });
      }
    });
  }

  compare(): void {
    if (this.projectIds.length < 2 || this.projectIds.length > 3) {
      return;
    }
    this.dialog.open(OpportunityCompareDialogComponent, {
      data: { projectIds: this.projectIds.slice(0, 3) },
      width: '920px',
      maxWidth: '96vw'
    });
  }

  startTagging(): void {
    this.tag.setValue('');
    this.tagging = true;
    // The field takes the focus once it is shown.
    afterNextRender(() => this.tagInput?.nativeElement.focus(), { injector: this.injector });
  }

  /** Adds the typed tag (commas cannot be part of one) to each tech stack that lacks it. */
  addTag(): void {
    const tag = this.tag.value.replaceAll(',', ' ').trim();
    if (tag) {
      this.tagging = false;
      this.apply({ action: 'TAG', tag });
    }
  }

  delete(): void {
    this.confirmDialog.confirm({
      messageKey: countKey('kanban.selection.confirmDelete', this.projectIds.length),
      messageParams: { count: this.projectIds.length },
      confirmKey: 'common.delete',
      danger: true
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (confirmed) {
        this.apply({ action: 'DELETE' }, 'kanban.selection.deleted');
      }
    });
  }

  private apply(change: Omit<ProjectBulkUpdate, 'projectIds'>, doneKey = 'kanban.selection.done'): void {
    if (this.busy || this.projectIds.length === 0) {
      return;
    }
    this.busy = true;
    this.projectService.bulkUpdate({ ...change, projectIds: this.projectIds }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: ({ updated }) => {
        this.busy = false;
        this.notificationService.successText(this.translate.instant(countKey(doneKey, updated), { count: updated }), 3000);
        this.done.emit();
      },
      error: () => {
        this.busy = false;
        this.notificationService.error('kanban.selection.error');
      }
    });
  }
}
