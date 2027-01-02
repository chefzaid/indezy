import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, Injector, ProviderToken, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DecimalPipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { documentLanguage } from '../../locale/app-locale';
import { switchMap } from 'rxjs';

import { AiFit, DocumentLanguage } from '../../../models';
import { AiService, aiErrorKey } from '../../../services/ai/ai.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ProjectService } from '../../../services/project/project.service';
import { CopyService } from '../../services/copy.service';
import { askBeforeClosing } from '../../guards/ask-before-closing';

export interface AiFitDialogData {
  projectId: number;
}

/**
 * Weighs an opportunity against the profile with AI: a score, a verdict, the pros and cons, the soft criteria to check,
 * the questions to ask and what to think of the rate, from the opportunity, the profile and what matters to the freelancer.
 */
@Component({
  selector: 'app-ai-fit-dialog',
  imports: [DecimalPipe, ReactiveFormsModule, MatButtonModule, MatDialogModule, MatFormFieldModule, MatIconModule, MatInputModule,
    MatProgressSpinnerModule, TranslateModule],
  templateUrl: './ai-fit-dialog.component.html',
  styleUrls: ['./ai-fit-dialog.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class AiFitDialogComponent {
  readonly data = inject<AiFitDialogData>(MAT_DIALOG_DATA);
  private readonly ai = inject(AiService);
  private readonly fb = inject(FormBuilder);
  private readonly translate = inject(TranslateService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly injector = inject(Injector);
  private readonly destroyRef = inject(DestroyRef);
  private readonly dialogRef = inject<MatDialogRef<AiFitDialogComponent, boolean>>(MatDialogRef, { optional: true });

  readonly form = this.fb.nonNullable.group({ priorities: ['', Validators.maxLength(1000)] });
  fit: AiFit | null = null;
  weighing = false;
  keeping = false;
  applyingRate = false;
  rateApplied = false;
  errorKey: string | null = null;

  constructor() {
    askBeforeClosing(this.dialogRef, () => !!this.form.controls.priorities.value.trim(), () => this.rateApplied);
  }

  private optionalService<T>(token: ProviderToken<T>): T | null {
    try {
      return this.injector.get(token);
    } catch {
      return null;
    }
  }

  /** The groups of points, in the order they read. */
  readonly groups: { key: 'pros' | 'cons' | 'softCriteria' | 'questions'; icon: string }[] = [
    { key: 'pros', icon: 'thumb_up' }, { key: 'cons', icon: 'thumb_down' }, { key: 'softCriteria', icon: 'groups' },
    { key: 'questions', icon: 'help' }];

  weigh(): void {
    if (this.weighing) {
      return;
    }
    const language: DocumentLanguage = documentLanguage(this.translate);
    this.weighing = true;
    this.errorKey = null;
    this.ai.weigh(this.data.projectId, language, this.form.getRawValue().priorities.trim() || null).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: fit => {
        this.fit = fit;
        this.weighing = false;
        this.changes.markForCheck();
      },
      error: (error: HttpErrorResponse) => {
        this.weighing = false;
        this.errorKey = aiErrorKey(error);
        this.changes.markForCheck();
      }
    });
  }

  /** The score's band, for its colour: good from 70, mixed from 40. */
  band(score: number): 'good' | 'mixed' | 'poor' {
    return score >= 70 ? 'good' : score >= 40 ? 'mixed' : 'poor';
  }

  private formatFit(fit: AiFit): string {
    const sections = [
      `## ${this.translate.instant('ai.fit.title')} (${fit.score}/100)`,
      fit.verdict,
      ...this.groups
        .filter(g => fit[g.key].length)
        .map(g => `### ${this.translate.instant('ai.fit.groups.' + g.key)}\n${fit[g.key].map(p => `- ${p}`).join('\n')}`),
      ...(fit.rateAdvice ? [`### ${this.translate.instant('ai.fit.groups.rate')}\n${fit.rateAdvice}`] : []),
      ...(fit.suggestedRate > 0 ? [this.translate.instant('ai.fit.suggestedRate', { rate: fit.suggestedRate })] : [])
    ];
    return sections.filter(Boolean).join('\n\n');
  }

  copy(): void {
    const copier = this.optionalService(CopyService);
    if (this.fit && copier) {
      copier.copy(this.formatFit(this.fit), 'ai.fit.copied');
    }
  }

  keepAsNote(): void {
    const projects = this.optionalService(ProjectService);
    const notifications = this.optionalService(NotificationService);
    if (!this.fit || !projects || this.keeping) {
      return;
    }
    this.keeping = true;
    projects.addProjectNote(this.data.projectId, this.formatFit(this.fit)).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.keeping = false;
        notifications?.success('ai.fit.kept');
        this.changes.markForCheck();
      },
      error: () => {
        this.keeping = false;
        notifications?.error('ai.fit.keepError');
        this.changes.markForCheck();
      }
    });
  }

  applySuggestedRate(): void {
    const projects = this.optionalService(ProjectService);
    const notifications = this.optionalService(NotificationService);
    const rate = this.fit?.suggestedRate ?? 0;
    if (!projects || rate <= 0 || this.applyingRate || this.rateApplied) {
      return;
    }
    this.applyingRate = true;
    projects.getById(this.data.projectId).pipe(
      switchMap(project => projects.update(this.data.projectId, { ...project, askedDailyRate: rate })),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe({
      next: () => {
        this.applyingRate = false;
        this.rateApplied = true;
        notifications?.success('ai.fit.rateApplied', undefined, { rate });
        this.changes.markForCheck();
      },
      error: (error: HttpErrorResponse) => {
        this.applyingRate = false;
        notifications?.error(error.status === 409 ? 'errors.recordChangedMeanwhile' : 'ai.fit.rateApplyError');
        this.changes.markForCheck();
      }
    });
  }

  close(): void {
    this.dialogRef?.close(this.rateApplied);
  }
}
