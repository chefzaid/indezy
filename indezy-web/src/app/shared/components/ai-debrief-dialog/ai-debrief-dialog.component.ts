import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, OnDestroy, OnInit, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { HttpErrorResponse } from '@angular/common/http';
import { FormControl, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MAT_DIALOG_DATA, MatDialog, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { currentLanguage, documentLanguage } from '../../locale/app-locale';
import { catchError, of } from 'rxjs';
import { AiDebrief, InterviewStepDto, ProjectDto, ProjectStatus, StepStatus } from '../../../models';
import { ProjectEmailDialogComponent } from '../../../components/projects/project-email/project-email-dialog.component';
import { AiService, aiErrorKey } from '../../../services/ai/ai.service';
import { InterviewStepService } from '../../../services/interview-step/interview-step.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ProjectService } from '../../../services/project/project.service';
import { DictationService } from '../../services/dictation.service';
import { CopyService } from '../../services/copy.service';
import { askBeforeClosing } from '../../guards/ask-before-closing';
import {
  buildRoundChecklist,
  formatDebriefMarkdownNote,
  resolveSuggestedDebriefMove
} from './ai-debrief-dialog.helper';

/** The longest debrief read, as the server reads it. */
export const DEBRIEF_MAX = 4000;

export interface AiDebriefDialogData {
  projectId: number;
  /** The opportunity, to write the thank-you to one of its contacts. */
  project?: ProjectDto;
  /** The opportunity's stage, for the move the outcome suggests. */
  status?: ProjectStatus;
}

/**
 * Turns the debrief of an interview into what comes next with AI (see docs/features.md#ai-features): its likely
 * outcome, the next round added as a step to plan when one was announced, the next steps, and a thank-you message to
 * copy, and the opportunity moved to the stage the outcome points to; kept as a journal note on request. Closes with true
 * once a step was added or the stage changed, for the opportunity to be read again.
 */
@Component({
  selector: 'app-ai-debrief-dialog',
  imports: [ReactiveFormsModule, MatButtonModule, MatDialogModule, MatFormFieldModule, MatIconModule, MatInputModule,
    MatProgressSpinnerModule, TranslateModule],
  templateUrl: './ai-debrief-dialog.component.html',
  styleUrls: ['./ai-debrief-dialog.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class AiDebriefDialogComponent implements OnInit, OnDestroy {
  readonly data = inject<AiDebriefDialogData>(MAT_DIALOG_DATA);
  readonly StepStatus = StepStatus;
  private readonly dialog = inject(MatDialog);
  private readonly dialogRef = inject<MatDialogRef<AiDebriefDialogComponent, boolean>>(MatDialogRef);
  private readonly ai = inject(AiService);
  private readonly steps = inject(InterviewStepService);
  private readonly projects = inject(ProjectService);
  private readonly notifications = inject(NotificationService);
  private readonly copier = inject(CopyService);
  private readonly translate = inject(TranslateService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly dictation = inject(DictationService);
  private readonly destroyRef = inject(DestroyRef);

  readonly max = DEBRIEF_MAX;
  readonly icons: Record<AiDebrief['outcome'], string> = { NEXT_ROUND: 'event_upcoming', OFFER: 'handshake', REJECTED: 'block', WAITING: 'hourglass_empty' };
  readonly notes = new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.pattern(/\S/), Validators.maxLength(DEBRIEF_MAX)] });
  debrief: AiDebrief | null = null;
  reading = false;
  adding = false;
  roundAdded = false;
  keeping = false;
  moving = false;
  moved = false;
  finishableStep: InterviewStepDto | null = null;
  updatingStep = false;
  stepUpdated = false;
  errorKey: string | null = null;
  readonly canDictate = this.dictation.supported();
  /** What the dictation is still hearing, shown under the debrief until it is final. */
  hearing = '';

  constructor() {
    askBeforeClosing(
      this.dialogRef,
      () => this.notes.dirty && !this.debrief && !this.reading,
      () => this.roundAdded || this.moved || this.stepUpdated
    );
  }

  ngOnInit(): void {
    this.steps.getByProjectIdOrderByDate?.(this.data.projectId)?.pipe(catchError(() => of([])), takeUntilDestroyed(this.destroyRef)).subscribe(list => {
      const candidates = list.filter(s => s.id && (s.status === StepStatus.PLANNED || s.status === StepStatus.WAITING_FEEDBACK));
      this.finishableStep = candidates.at(-1) ?? null;
      this.changes.markForCheck();
    });
  }

  get dictating(): boolean {
    return this.dictation.listening();
  }

  ngOnDestroy(): void {
    this.dictation.stop();
  }

  /** Starts or stops dictating the debrief, in the interface language; the words heard are added to it, within its length. */
  toggleDictation(): void {
    if (this.dictation.listening()) {
      this.dictation.stop();
      return;
    }
    this.dictation.start(currentLanguage(this.translate), {
      final: text => {
        if (text) {
          const written = this.notes.value.trim();
          this.notes.setValue((written ? `${written} ${text}` : text).slice(0, DEBRIEF_MAX));
          this.changes.markForCheck();
        }
      },
      interim: text => {
        this.hearing = text;
        this.changes.markForCheck();
      },
      ended: error => {
        this.hearing = '';
        this.changes.markForCheck();
        if (error === 'not-allowed' || error === 'service-not-allowed') {
          this.notifications.error('projects.notes.dictationDenied');
        } else if (error && error !== 'no-speech' && error !== 'aborted') {
          this.notifications.error('projects.notes.dictationFailed');
        }
      }
    });
  }

  read(): void {
    if (this.notes.invalid || this.reading) {
      return;
    }
    this.dictation.stop();
    this.reading = true;
    this.errorKey = null;
    this.ai.debrief(this.data.projectId, this.notes.value.trim(), documentLanguage(this.translate))
      .pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: debrief => {
        this.reading = false;
        this.debrief = debrief;
        this.roundAdded = false;
        this.moved = false;
        this.changes.markForCheck();
      },
      error: (error: HttpErrorResponse) => {
        this.reading = false;
        this.errorKey = aiErrorKey(error);
        this.changes.markForCheck();
      }
    });
  }

  /** Back to the debrief, to change it and read it again. */
  edit(): void {
    this.debrief = null;
  }

  /** The stage the outcome moves the opportunity to, when it is at one it may come from. */
  move(): ProjectStatus | null {
    return resolveSuggestedDebriefMove(this.debrief, this.data.status);
  }

  /** Moves the opportunity to the stage the outcome points to; turned down, it is abandoned for the reason guessed. */
  moveTo(status: ProjectStatus): void {
    if (this.moving || this.moved) {
      return;
    }
    this.moving = true;
    const reason = status === ProjectStatus.LOST ? this.debrief?.reason ?? undefined : undefined;
    const refusal = reason ? { lostReason: reason } : undefined;
    const request$ = this.data.project?.version !== undefined
      ? this.projects.updateStatus(this.data.projectId, status, refusal, this.data.project.version)
      : this.projects.updateStatus(this.data.projectId, status, refusal);
    request$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.moving = false;
        this.moved = true;
        this.notifications.success('dashboard.suggestions.applied');
        this.changes.markForCheck();
      },
      error: (error: unknown) => {
        this.moving = false;
        this.notifications.error(error instanceof HttpErrorResponse && error.status === 409
          ? 'errors.recordChangedMeanwhile'
          : 'dashboard.suggestions.error');
        this.changes.markForCheck();
      }
    });
  }

  /** Marks the latest finished interview step VALIDATED or FAILED directly from the debrief. */
  markStep(step: InterviewStepDto, status: StepStatus.VALIDATED | StepStatus.FAILED): void {
    if (!step.id || this.updatingStep || this.stepUpdated) {
      return;
    }
    this.updatingStep = true;
    this.steps.updateStatus(step.id, status, step.version).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.updatingStep = false;
        this.stepUpdated = true;
        this.notifications.success('ai.debrief.stepUpdated');
        this.changes.markForCheck();
      },
      error: (error: unknown) => {
        this.updatingStep = false;
        this.notifications.error(error instanceof HttpErrorResponse && error.status === 409
          ? 'errors.recordChangedMeanwhile'
          : 'ai.debrief.stepUpdateError');
        this.changes.markForCheck();
      }
    });
  }

  /** Adds the next round announced as a step to plan, populating its checklist with the debrief's follow-up items. */
  addRound(round: string): void {
    if (this.adding || this.roundAdded) {
      return;
    }
    this.adding = true;
    const checklist = buildRoundChecklist(this.debrief?.nextSteps);
    const payload = checklist.length
      ? { projectId: this.data.projectId, title: round, status: StepStatus.TO_PLAN, checklist }
      : { projectId: this.data.projectId, title: round, status: StepStatus.TO_PLAN };
    this.steps.create(payload).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.adding = false;
        this.roundAdded = true;
        this.notifications.success('ai.debrief.roundAddedToast');
        this.changes.markForCheck();
      },
      error: () => {
        this.adding = false;
        this.notifications.error('ai.debrief.roundError');
        this.changes.markForCheck();
      }
    });
  }

  /** Opens the opportunity's email, the thank-you as its message, to send to one of its contacts or from the mail app. */
  writeThanks(): void {
    const debrief = this.debrief;
    if (debrief && this.data.project) {
      this.dialog.open(ProjectEmailDialogComponent, { data: { ...this.data.project, draft: { subject: debrief.thankYouSubject, body: debrief.thankYouBody } },
        width: '640px', maxWidth: '95vw', autoFocus: 'first-tabbable' });
    }
  }

  copyThanks(): void {
    const debrief = this.debrief;
    if (debrief) {
      this.copier.copy(`${debrief.thankYouSubject}\n\n${debrief.thankYouBody}`, 'ai.debrief.copied');
    }
  }

  /** Keeps the debrief and what comes of it as a Markdown note in the opportunity's journal. */
  keepAsNote(): void {
    const debrief = this.debrief;
    if (!debrief || this.keeping) {
      return;
    }
    const note = formatDebriefMarkdownNote(this.translate, this.notes.value, debrief);
    this.keeping = true;
    this.projects.addProjectNote(this.data.projectId, note).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.keeping = false;
        this.notifications.success('ai.debrief.kept');
        this.changes.markForCheck();
      },
      error: () => {
        this.keeping = false;
        this.notifications.error('ai.debrief.keepError');
        this.changes.markForCheck();
      }
    });
  }

  /** Closes, saying whether a step was added/updated or the stage changed, for the opportunity to be read again. */
  close(): void {
    this.dialogRef.close(this.roundAdded || this.moved || this.stepUpdated);
  }
}
