import { CommonModule } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, DestroyRef, EventEmitter, Input, OnChanges, Output, SimpleChanges, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatDialog } from '@angular/material/dialog';
import { MatIconModule } from '@angular/material/icon';
import { MatMenuModule } from '@angular/material/menu';
import { MatTooltipModule } from '@angular/material/tooltip';
import { RouterModule } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';
import { Subscription } from 'rxjs';
import { InterviewStepDto, ProjectDto, STEP_STATUS_COLORS, StepStatus } from '../../../../models';
import { InterviewStepService } from '../../../../services/interview-step/interview-step.service';
import { NotificationService } from '../../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../../shared/services/confirm-dialog.service';
import { countKey } from '../../../../shared/utils/count-key';
import { saveBlob } from '../../../../shared/utils/download-file';
import { InterviewStepDialogComponent, InterviewStepDialogData } from '../../interview-step-dialog/interview-step-dialog.component';
import { StepChecklistComponent } from '../../step-checklist/step-checklist.component';
import { StepTemplatesComponent } from '../../step-templates/step-templates.component';

/** Opportunity detail card owning interview steps timeline, CRUD, reorder, status updates, checklists and ICS download. */
@Component({
  selector: 'app-project-steps-card',
  imports: [
    CommonModule,
    RouterModule,
    MatCardModule,
    MatButtonModule,
    MatIconModule,
    MatMenuModule,
    MatTooltipModule,
    TranslateModule,
    StepChecklistComponent,
    StepTemplatesComponent
  ],
  templateUrl: './project-steps-card.component.html',
  styleUrls: ['./project-steps-card.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class ProjectStepsCardComponent implements OnChanges {
  @Input({ required: true }) project!: ProjectDto;
  @Output() readonly stepsChanged = new EventEmitter<void>();

  readonly countKey = countKey;
  readonly stepStatusColors = STEP_STATUS_COLORS;
  readonly stepStatusOptions: StepStatus[] = [
    StepStatus.TO_PLAN,
    StepStatus.PLANNED,
    StepStatus.WAITING_FEEDBACK,
    StepStatus.VALIDATED,
    StepStatus.FAILED,
    StepStatus.CANCELED
  ];

  private readonly interviewStepService = inject(InterviewStepService);
  private readonly notificationService = inject(NotificationService);
  private readonly confirmDialog = inject(ConfirmDialogService);
  private readonly dialog = inject(MatDialog);
  private readonly destroyRef = inject(DestroyRef);
  private stepsSub?: Subscription;
  private loadedProjectId: number | null = null;

  steps: InterviewStepDto[] = [];

  ngOnChanges(changes: SimpleChanges): void {
    if (changes['project']) {
      const nextId = this.project?.id ?? null;
      if (nextId !== this.loadedProjectId) {
        this.loadedProjectId = nextId;
        this.steps = [];
        if (nextId) {
          this.loadSteps();
        }
      }
    }
  }

  loadSteps(): void {
    const projectId = this.project?.id;
    if (!projectId) {
      return;
    }
    this.stepsSub?.unsubscribe();
    this.stepsSub = this.interviewStepService.getByProjectIdOrderByDate(projectId)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: steps => {
          if (this.project?.id === projectId) {
            this.steps = steps;
          }
        },
        error: () => this.notificationService.error('steps.loadError')
      });
  }

  openStepDialog(step?: InterviewStepDto): void {
    const projectId = this.project?.id;
    if (!projectId) {
      return;
    }
    const data: InterviewStepDialogData = { projectId, step };
    this.dialog.open(InterviewStepDialogComponent, { data, width: '520px', maxWidth: '95vw', autoFocus: 'first-tabbable' })
      .afterClosed()
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(saved => {
        if (saved) {
          this.notifyStepChange();
        }
      });
  }

  setStepStatus(step: InterviewStepDto, status: StepStatus): void {
    if (!step.id || step.status === status) {
      return;
    }
    this.interviewStepService.updateStatus(step.id, status, step.version)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: () => {
          this.notificationService.success('steps.statusUpdated', 2000);
          this.notifyStepChange();
        },
        error: (error: unknown) => {
          if (error instanceof HttpErrorResponse && error.status === 409) {
            this.notificationService.error('errors.recordChangedMeanwhile', 8000);
            this.notifyStepChange();
            return;
          }
          this.notificationService.error('errors.updatingStep');
        }
      });
  }

  /** Reorders steps in place (useful for undated steps) and persists their positions. */
  moveStep(index: number, delta: -1 | 1): void {
    const projectId = this.project?.id;
    const target = index + delta;
    if (!projectId || target < 0 || target >= this.steps.length) {
      return;
    }
    const next = [...this.steps];
    const [moved] = next.splice(index, 1);
    next.splice(target, 0, moved);
    const ids = next.map(step => step.id).filter((id): id is number => id !== undefined);
    this.steps = next;
    this.interviewStepService.reorder(projectId, ids)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: ordered => this.steps = ordered,
        error: () => {
          this.notificationService.error('errors.updatingStep');
          this.loadSteps();
        }
      });
  }

  /** Downloads a dated interview step as a standalone .ics calendar file. */
  downloadStepIcs(step: InterviewStepDto): void {
    if (!step.id || !step.date) {
      return;
    }
    this.interviewStepService.downloadIcs(step.id)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: blob => saveBlob(blob, `interview-step-${step.id}.ics`),
        error: () => this.notificationService.error('calendar.exportError')
      });
  }

  readonly deletingSteps = new Set<number>();

  deleteStep(step: InterviewStepDto): void {
    if (!step.id || this.deletingSteps.has(step.id)) {
      return;
    }
    const stepId = step.id;
    this.confirmDialog.confirm({
      messageKey: 'steps.deleteConfirm',
      messageParams: { title: step.title },
      danger: true
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (!confirmed || this.deletingSteps.has(stepId)) {
        return;
      }
      this.deletingSteps.add(stepId);
      this.interviewStepService.delete(stepId)
        .pipe(takeUntilDestroyed(this.destroyRef))
        .subscribe({
          next: () => {
            this.deletingSteps.delete(stepId);
            this.notificationService.success('steps.deletedSuccess', 2000);
            this.notifyStepChange();
          },
          error: () => {
            this.deletingSteps.delete(stepId);
            this.notificationService.error('errors.updatingStep');
          }
        });
    });
  }

  notifyStepChange(): void {
    this.loadSteps();
    this.stepsChanged.emit();
  }

  /** Keeps a step saved from its checklist, so its dialog opens with it. */
  replaceStep(saved: InterviewStepDto): void {
    this.steps = this.steps.map(step => step.id === saved.id ? saved : step);
  }

  isStepDone(step: InterviewStepDto): boolean {
    return step.status === StepStatus.VALIDATED;
  }
}
