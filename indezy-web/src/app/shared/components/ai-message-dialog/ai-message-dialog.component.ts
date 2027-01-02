import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, Injector, ProviderToken, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { HttpErrorResponse } from '@angular/common/http';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MAT_DIALOG_DATA, MatDialog, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatSelectModule } from '@angular/material/select';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { documentLanguage } from '../../locale/app-locale';
import { catchError, of } from 'rxjs';

import { AI_MESSAGE_KINDS, AiMessageKind, DocumentLanguage, ProjectDto } from '../../../models';
import { AiService, aiErrorKey } from '../../../services/ai/ai.service';
import { ProjectService } from '../../../services/project/project.service';
import { ProjectEmailDialogComponent } from '../../../components/projects/project-email/project-email-dialog.component';
import { CopyService } from '../../services/copy.service';
import { askBeforeClosing } from '../../guards/ask-before-closing';

export interface AiMessageDialogData {
  projectId: number;
  /** The kind to start with, as the opportunity's stage suggests. */
  kind?: AiMessageKind;
  /** Optional opportunity snapshot to pass directly into the email composer. */
  project?: ProjectDto;
}

/**
 * Drafts a message about an opportunity with AI, for the freelancer to read, change and copy: an application, a
 * follow-up, a thank-you or a decline, in French or English, with a few words on what to say.
 */
@Component({
  selector: 'app-ai-message-dialog',
  imports: [ReactiveFormsModule, MatButtonModule, MatDialogModule, MatFormFieldModule, MatIconModule, MatInputModule, MatProgressSpinnerModule,
    MatSelectModule, TranslateModule],
  templateUrl: './ai-message-dialog.component.html',
  styleUrls: ['./ai-message-dialog.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class AiMessageDialogComponent {
  readonly data = inject<AiMessageDialogData>(MAT_DIALOG_DATA);
  private readonly ai = inject(AiService);
  private readonly fb = inject(FormBuilder);
  private readonly copier = inject(CopyService);
  private readonly translate = inject(TranslateService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly injector = inject(Injector);
  private readonly dialogRef = inject(MatDialogRef<AiMessageDialogComponent>, { optional: true });

  private optionalService<T>(token: ProviderToken<T>): T | null {
    try {
      return this.injector.get(token);
    } catch {
      return null;
    }
  }

  readonly kinds = AI_MESSAGE_KINDS;
  readonly form = this.fb.nonNullable.group({
    kind: [this.data.kind ?? 'FOLLOW_UP' as AiMessageKind, Validators.required],
    language: [documentLanguage(this.translate) as DocumentLanguage],
    notes: ['', Validators.maxLength(1000)]
  });
  readonly draft = this.fb.nonNullable.group({
    subject: ['', Validators.maxLength(200)],
    body: ['', Validators.maxLength(5000)]
  });
  private readonly destroyRef = inject(DestroyRef);
  drafted = false;
  writing = false;
  errorKey: string | null = null;

  constructor() {
    askBeforeClosing(this.dialogRef, () => this.drafted || !!this.form.controls.notes.value.trim());
  }

  write(): void {
    if (this.writing) {
      return;
    }
    const { kind, language, notes } = this.form.getRawValue();
    this.writing = true;
    this.errorKey = null;
    this.ai.draftMessage(this.data.projectId, kind, language, notes.trim() || null).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: message => {
        this.draft.setValue({ subject: message.subject, body: message.body });
        this.drafted = true;
        this.writing = false;
        this.changes.markForCheck();
      },
      error: (error: HttpErrorResponse) => {
        this.writing = false;
        this.errorKey = aiErrorKey(error);
        this.changes.markForCheck();
      }
    });
  }

  copy(): void {
    const { subject, body } = this.draft.getRawValue();
    this.copier.copy(subject ? `${subject}\n\n${body}` : body, 'ai.message.copied');
  }

  /** Opens the Indezy email composer pre-populated with this AI draft. */
  writeFromIndezy(): void {
    const dialog = this.optionalService(MatDialog);
    if (!dialog) {
      return;
    }
    const { subject, body } = this.draft.getRawValue();
    const open = (project: Partial<ProjectDto>): void => {
      dialog.open(ProjectEmailDialogComponent, {
        width: '640px',
        maxWidth: '95vw',
        autoFocus: 'first-tabbable',
        data: { ...project, draft: { subject, body } }
      });
    };
    if (this.data.project) {
      open(this.data.project);
      return;
    }
    const projects = this.optionalService(ProjectService);
    if (projects) {
      projects.getById(this.data.projectId).pipe(catchError(() => of({ id: this.data.projectId } as Partial<ProjectDto>)), takeUntilDestroyed(this.destroyRef))
        .subscribe(project => open(project));
    } else {
      open({ id: this.data.projectId });
    }
  }
}
