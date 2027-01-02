import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, Injector, OnInit, ProviderToken, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { HttpErrorResponse } from '@angular/common/http';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatSelectModule } from '@angular/material/select';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { documentLanguage } from '../../locale/app-locale';
import { Subscription, catchError, of } from 'rxjs';
import { AiInterview, InterviewStepDto, StepStatus } from '../../../models';
import { AiService, aiErrorKey } from '../../../services/ai/ai.service';
import { InterviewStepService } from '../../../services/interview-step/interview-step.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ProjectService } from '../../../services/project/project.service';
import { CopyService } from '../../services/copy.service';
import { askBeforeClosing } from '../../guards/ask-before-closing';

export interface AiInterviewDialogData {
  projectId: number;
}

/**
 * Prepares the next interview of an opportunity with AI (see docs/features.md#ai-features): likely technical and
 * behavioural questions with hints, a two-minute pitch to copy, questions to ask, kept as a journal note or appended
 * to an upcoming step's checklist on request.
 */
@Component({
  selector: 'app-ai-interview-dialog',
  imports: [FormsModule, MatButtonModule, MatDialogModule, MatFormFieldModule, MatIconModule, MatProgressSpinnerModule, MatSelectModule, TranslateModule],
  template: `
    <h2 mat-dialog-title>{{ 'ai.interview.title' | translate }}</h2>
    <mat-dialog-content>
      @if (preparing) {
        <div class="busy"><mat-spinner diameter="28" [attr.aria-label]="'ai.interview.busy' | translate"></mat-spinner></div>
      } @else if (preparation; as preparation) {
        <section data-ai-interview>
          <h3>{{ 'ai.interview.technical' | translate }}</h3>
          <ul>
            @for (item of preparation.technical; track $index) {
              <li><strong>{{ item.question }}</strong>@if (item.hint) { <span class="hint">{{ item.hint }}</span> }</li>
            }
          </ul>
          <h3>{{ 'ai.interview.behavioural' | translate }}</h3>
          <ul>
            @for (item of preparation.behavioural; track $index) {
              <li><strong>{{ item.question }}</strong>@if (item.hint) { <span class="hint">{{ item.hint }}</span> }</li>
            }
          </ul>
          <h3>{{ 'ai.interview.pitch' | translate }}</h3>
          <p class="pitch" data-ai-interview-pitch>{{ preparation.pitch }}</p>
          <button mat-stroked-button type="button" (click)="copyPitch()"><mat-icon>content_copy</mat-icon>{{ 'ai.interview.copyPitch' | translate }}</button>
          @if (preparation.toAsk.length) {
            <h3>{{ 'ai.interview.toAsk' | translate }}</h3>
            <ul>
              @for (question of preparation.toAsk; track $index) {
                <li>{{ question }}</li>
              }
            </ul>
          }
          @if (openSteps.length) {
            <div class="checklist-handoff">
              @if (openSteps.length > 1) {
                <mat-form-field appearance="outline" subscriptSizing="dynamic" class="step-select">
                  <mat-label>{{ 'ai.interview.targetStep' | translate }}</mat-label>
                  <mat-select [(ngModel)]="selectedStepId">
                    @for (step of openSteps; track step.id) {
                      <mat-option [value]="step.id">{{ step.title }}</mat-option>
                    }
                  </mat-select>
                </mat-form-field>
              }
              <button mat-stroked-button type="button" (click)="addToChecklist()" [disabled]="addingChecklist || checklistAdded" data-ai-interview-checklist>
                <mat-icon>{{ checklistAdded ? 'check' : 'playlist_add_check' }}</mat-icon>
                {{ (checklistAdded ? 'ai.interview.checklistAdded' : 'ai.interview.addToChecklist') | translate }}
              </button>
            </div>
          }
          <p class="disclaimer">{{ 'ai.disclaimer' | translate }}</p>
        </section>
      } @else if (errorKey) {
        <p class="error" role="alert">{{ errorKey | translate }}</p>
      }
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <button mat-button type="button" (click)="close()">{{ 'common.close' | translate }}</button>
      <button mat-button type="button" (click)="prepare()" [disabled]="preparing">{{ 'ai.interview.again' | translate }}</button>
      <button mat-stroked-button type="button" (click)="keepAsNote()" [disabled]="!preparation || keeping" data-ai-interview-note>
        {{ 'ai.interview.keep' | translate }}
      </button>
    </mat-dialog-actions>
  `,
  styles: [`
    .busy { display: flex; justify-content: center; padding: 24px; }
    h3 { margin: 16px 0 4px; font-size: 1rem; }
    h3:first-child { margin-top: 0; }
    ul { margin: 0 0 8px; padding-left: 20px; }
    li { margin-bottom: 6px; }
    .hint { display: block; color: var(--app-text-muted); font-size: .875rem; }
    .pitch { white-space: pre-line; overflow-wrap: anywhere; margin: 0 0 8px; }
    .checklist-handoff { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; margin-top: 12px; }
    .step-select { min-width: 200px; }
    .disclaimer { margin: 12px 0 0; color: var(--app-text-muted); font-size: .8125rem; }
    .error { color: var(--app-danger); }
  `],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class AiInterviewDialogComponent implements OnInit {
  private readonly data = inject<AiInterviewDialogData>(MAT_DIALOG_DATA);
  private readonly ai = inject(AiService);
  private readonly projects = inject(ProjectService);
  private readonly notifications = inject(NotificationService);
  private readonly copier = inject(CopyService);
  private readonly translate = inject(TranslateService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly injector = inject(Injector);
  private readonly destroyRef = inject(DestroyRef);
  private readonly dialogRef = inject<MatDialogRef<AiInterviewDialogComponent, boolean>>(MatDialogRef, { optional: true });
  private prepareSub?: Subscription;

  preparation: AiInterview | null = null;
  preparing = false;
  keeping = false;
  openSteps: InterviewStepDto[] = [];
  selectedStepId: number | null = null;
  addingChecklist = false;
  checklistAdded = false;
  errorKey: string | null = null;

  constructor() {
    askBeforeClosing(this.dialogRef, () => false, () => this.checklistAdded);
  }

  private optionalService<T>(token: ProviderToken<T>): T | null {
    try {
      return this.injector.get(token);
    } catch {
      return null;
    }
  }

  ngOnInit(): void {
    this.prepare();
    this.loadOpenSteps();
  }

  private stepsSub?: import('rxjs').Subscription;

  private loadOpenSteps(): void {
    this.stepsSub?.unsubscribe();
    this.stepsSub = this.optionalService(InterviewStepService)?.getByProjectIdOrderByDate(this.data.projectId)
      .pipe(catchError(() => of([])), takeUntilDestroyed(this.destroyRef))
      .subscribe(steps => {
        this.openSteps = steps.filter(s => s.id && (s.status === StepStatus.TO_PLAN || s.status === StepStatus.PLANNED));
        this.selectedStepId = this.openSteps[0]?.id ?? null;
        this.changes.markForCheck();
      });
  }

  prepare(): void {
    this.prepareSub?.unsubscribe();
    this.preparing = true;
    this.errorKey = null;
    this.prepareSub = this.ai.interview(this.data.projectId, documentLanguage(this.translate))
      .pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: preparation => {
        this.preparing = false;
        this.preparation = preparation;
        this.checklistAdded = false;
        this.changes.markForCheck();
      },
      error: (error: HttpErrorResponse) => {
        this.preparing = false;
        this.preparation = null;
        this.errorKey = aiErrorKey(error);
        this.changes.markForCheck();
      }
    });
  }

  copyPitch(): void {
    if (this.preparation) {
      this.copier.copy(this.preparation.pitch, 'ai.interview.copied');
    }
  }

  /** Appends prepared questions to the selected interview step's checklist. */
  addToChecklist(): void {
    const stepService = this.optionalService(InterviewStepService);
    const step = this.openSteps.find(s => s.id === this.selectedStepId);
    const prep = this.preparation;
    if (!stepService || !step?.id || !prep || this.addingChecklist || this.checklistAdded) {
      return;
    }
    const existing = step.checklist ?? [];
    const existingLabels = new Set(existing.map(item => item.label.trim().toLowerCase()));
    const candidates = [
      ...prep.toAsk,
      ...prep.technical.slice(0, 3).map(item => item.question),
      ...prep.behavioural.slice(0, 2).map(item => item.question)
    ];
    const additions = candidates
      .map(q => q.trim().slice(0, 200))
      .filter(q => !!q && !existingLabels.has(q.toLowerCase()))
      .map(label => ({ label, done: false }));
    const merged = [...existing, ...additions].slice(0, 20);
    this.addingChecklist = true;
    stepService.update(step.id, {
      id: step.id,
      title: step.title,
      date: step.date,
      status: step.status,
      notes: step.notes,
      projectId: step.projectId,
      checklist: merged,
      version: step.version
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: updated => {
        this.addingChecklist = false;
        this.checklistAdded = true;
        this.openSteps = this.openSteps.map(s => s.id === updated.id ? updated : s);
        this.notifications.success('ai.interview.checklistAddedToast');
        this.changes.markForCheck();
      },
      error: (error: unknown) => {
        this.addingChecklist = false;
        if (error instanceof HttpErrorResponse && error.status === 409) {
          this.notifications.error('errors.recordChangedMeanwhile');
          this.loadOpenSteps();
          return;
        }
        this.notifications.error('ai.interview.checklistError');
        this.changes.markForCheck();
      }
    });
  }

  /** Keeps the preparation as a Markdown note in the opportunity's journal. */
  keepAsNote(): void {
    const preparation = this.preparation;
    if (!preparation || this.keeping) {
      return;
    }
    const t = (key: string): string => this.translate.instant(`ai.interview.${key}`);
    const questions = (items: { question: string; hint: string }[]): string =>
      items.map(item => `- **${item.question}**${item.hint ? ` ${item.hint}` : ''}`).join('\n');
    const note = [`## ${t('title')}`, `### ${t('technical')}`, questions(preparation.technical), `### ${t('behavioural')}`,
      questions(preparation.behavioural), `### ${t('pitch')}`, preparation.pitch,
      ...(preparation.toAsk.length ? [`### ${t('toAsk')}`, preparation.toAsk.map(question => `- ${question}`).join('\n')] : [])].join('\n\n');
    this.keeping = true;
    this.projects.addProjectNote(this.data.projectId, note).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.keeping = false;
        this.notifications.success('ai.interview.kept');
        this.changes.markForCheck();
      },
      error: () => {
        this.keeping = false;
        this.notifications.error('ai.interview.keepError');
        this.changes.markForCheck();
      }
    });
  }

  close(): void {
    this.dialogRef?.close(this.checklistAdded);
  }
}
