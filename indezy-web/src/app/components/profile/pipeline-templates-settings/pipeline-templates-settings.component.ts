import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatTooltipModule } from '@angular/material/tooltip';
import { TranslateModule } from '@ngx-translate/core';
import { Subscription } from 'rxjs';

import { PipelineTemplate, PipelineTemplateStep } from '../../../models';
import { PipelineTemplateService } from '../../../services/pipeline-template/pipeline-template.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { askBeforeClosing } from '../../../shared/guards/ask-before-closing';
import { countKey } from '../../../shared/utils/count-key';

interface EditableStep {
  title: string;
  checklistText: string;
}

/**
 * Standalone management UI for recruitment pipeline templates: list, create, rename/edit steps & checklists,
 * and delete. Works both embedded in Profile settings and inside a dialog opened from an opportunity.
 */
@Component({
  selector: 'app-pipeline-templates-settings',
  imports: [
    FormsModule, MatButtonModule, MatCardModule, MatDialogModule, MatFormFieldModule,
    MatIconModule, MatInputModule, MatTooltipModule, TranslateModule
  ],
  templateUrl: './pipeline-templates-settings.component.html',
  styleUrls: ['./pipeline-templates-settings.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class PipelineTemplatesSettingsComponent implements OnInit {
  readonly countKey = countKey;
  readonly dialogRef = inject(MatDialogRef<PipelineTemplatesSettingsComponent>, { optional: true });

  private readonly templateService = inject(PipelineTemplateService);
  private readonly notifications = inject(NotificationService);
  private readonly confirmDialog = inject(ConfirmDialogService);
  private readonly destroyRef = inject(DestroyRef);
  private loadSub?: Subscription;

  templates: PipelineTemplate[] = [];
  loading = false;
  saving = false;
  readonly deletingIds = new Set<number>();

  constructor() {
    if (this.dialogRef) {
      askBeforeClosing(this.dialogRef, () => this.editingId !== null);
    }
  }

  /** Template being edited, or 'new' when creating one from scratch, or null when browsing the list. */
  editingId: number | 'new' | null = null;
  formName = '';
  formSteps: EditableStep[] = [];

  ngOnInit(): void {
    this.load();
  }

  load(): void {
    this.loadSub?.unsubscribe();
    this.loading = true;
    this.loadSub = this.templateService.list().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: templates => {
        this.templates = templates;
        this.loading = false;
      },
      error: () => {
        this.loading = false;
        this.notifications.error('steps.templates.loadError');
      }
    });
  }

  startNew(): void {
    this.editingId = 'new';
    this.editingVersion = undefined;
    this.formName = '';
    this.formSteps = [{ title: '', checklistText: '' }];
  }

  private editingVersion: number | undefined;

  startEdit(template: PipelineTemplate): void {
    this.editingId = template.id;
    this.editingVersion = template.version;
    this.formName = template.name;
    this.formSteps = template.steps.length > 0
      ? template.steps.map(step => ({ title: step.title, checklistText: (step.checklist ?? []).join('\n') }))
      : [{ title: '', checklistText: '' }];
  }

  cancelEdit(): void {
    this.editingId = null;
    this.editingVersion = undefined;
    this.formName = '';
    this.formSteps = [];
  }

  addStepRow(): void {
    this.formSteps = [...this.formSteps, { title: '', checklistText: '' }];
  }

  removeStepRow(index: number): void {
    if (this.formSteps.length <= 1) {
      return;
    }
    this.formSteps = this.formSteps.filter((_, i) => i !== index);
  }

  moveStepRow(index: number, delta: -1 | 1): void {
    const target = index + delta;
    if (target < 0 || target >= this.formSteps.length) {
      return;
    }
    const next = [...this.formSteps];
    const [item] = next.splice(index, 1);
    next.splice(target, 0, item);
    this.formSteps = next;
  }

  canSave(): boolean {
    return !this.saving && this.formName.trim().length > 0 && this.builtSteps().length > 0;
  }

  save(): void {
    if (!this.canSave() || this.editingId === null) {
      return;
    }
    const name = this.formName.trim();
    const steps = this.builtSteps();
    this.saving = true;
    const request = this.editingId === 'new'
      ? this.templateService.createFromSteps(name, steps)
      : this.editingVersion !== undefined
        ? this.templateService.update(this.editingId, name, steps, this.editingVersion)
        : this.templateService.update(this.editingId, name, steps);

    request.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.saving = false;
        this.notifications.success('steps.templates.saved');
        this.cancelEdit();
        this.load();
      },
      error: (error: HttpErrorResponse) => {
        this.saving = false;
        if (error.status === 409) {
          const msg = String(error.error?.message ?? '');
          if (msg.toLowerCase().includes('changed meanwhile')) {
            this.cancelEdit();
            this.notifications.error('errors.recordChangedMeanwhile');
            this.load();
            return;
          }
          this.notifications.error(msg.includes('50') ? 'steps.templates.limit' : 'steps.templates.nameTaken');
        } else {
          this.notifications.error('steps.templates.saveError');
        }
      }
    });
  }

  remove(template: PipelineTemplate): void {
    if (this.deletingIds.has(template.id)) {
      return;
    }
    this.confirmDialog.confirm({
      messageKey: 'steps.templates.deleteConfirm',
      messageParams: { name: template.name },
      danger: true
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (!confirmed || this.deletingIds.has(template.id)) {
        return;
      }
      this.deletingIds.add(template.id);
      this.templateService.delete(template.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: () => {
          this.deletingIds.delete(template.id);
          this.templates = this.templates.filter(item => item.id !== template.id);
          if (this.editingId === template.id) {
            this.cancelEdit();
          }
          this.notifications.success('steps.templates.deleted');
        },
        error: () => {
          this.deletingIds.delete(template.id);
          this.notifications.error('steps.templates.deleteError');
        }
      });
    });
  }

  close(): void {
    this.dialogRef?.close(true);
  }

  private builtSteps(): PipelineTemplateStep[] {
    return this.formSteps
      .map(row => ({
        title: row.title.trim(),
        checklist: row.checklistText.split(/\r?\n/).map(line => line.trim()).filter(Boolean)
      }))
      .filter(step => step.title.length > 0);
  }
}
