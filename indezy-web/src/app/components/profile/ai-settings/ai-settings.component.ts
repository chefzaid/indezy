import { finalize } from 'rxjs';
import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, EventEmitter, OnInit, Output, ViewChild, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DecimalPipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { FormBuilder, FormGroupDirective, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { MatSlideToggleChange, MatSlideToggleModule } from '@angular/material/slide-toggle';
import { TranslateModule } from '@ngx-translate/core';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';


import { AI_MODELS, AI_TASKS, AiModel, AiStatus, AiTask } from '../../../models';
import { AiService, aiErrorKey } from '../../../services/ai/ai.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { UserManagementService } from '../../../services/user-management/user-management.service';

/**
 * Profile → Preferences → **AI**: whether the AI features can be used, this month's allowance on Indezy's key, and the
 * member's own Anthropic key, which lifts the allowance, with the model it uses.
 */
@Component({
  selector: 'app-ai-settings',
  imports: [DecimalPipe, ReactiveFormsModule, MatButtonModule, MatCardModule, MatFormFieldModule, MatIconModule, MatInputModule, MatSelectModule,
    MatSlideToggleModule, TranslateModule],
  templateUrl: './ai-settings.component.html',
  styleUrls: ['./ai-settings.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class AiSettingsComponent implements OnInit {
  /** The form's directive, reset with it after a send so its emptied fields show no error. */
  @ViewChild('keyForm') private keyForm?: FormGroupDirective;
  /** Emitted after saving autopilot so the parent Profile tab refreshes its cached User @Version. */
  @Output() readonly userMutated = new EventEmitter<void>();

  private readonly ai = inject(AiService);
  private readonly fb = inject(FormBuilder);
  private readonly notifications = inject(NotificationService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly users = inject(UserManagementService);
  private readonly destroyRef = inject(DestroyRef);

  readonly models = AI_MODELS;
  readonly tasks = AI_TASKS;
  status: AiStatus | null = null;
  /** Whether the daily autopilot run triages the new offers overnight; null until read. */
  autopilot: boolean | null = null;
  private preferencesVersion?: number;
  /** While the autopilot's change is saved: its switch waits for the answer. */
  savingAutopilot = false;
  saving = false;
  readonly form = this.fb.nonNullable.group({
    apiKey: ['', [Validators.required, Validators.pattern(/^sk-ant-[A-Za-z0-9_-]+$/), Validators.maxLength(300)]],
    // Null: each task on its own model.
    model: [null as AiModel | null]
  });

  private statusSub?: import('rxjs').Subscription;
  private preferencesSub?: import('rxjs').Subscription;

  ngOnInit(): void {
    this.loadStatus();
    this.loadPreferences();
  }

  private loadStatus(): void {
    this.statusSub?.unsubscribe();
    this.statusSub = this.ai.status().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: status => this.show(status),
      error: () => undefined
    });
  }

  private loadPreferences(): void {
    this.preferencesSub?.unsubscribe();
    this.preferencesSub = this.users.getUserPreferences().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: preferences => {
        this.autopilot = preferences.autopilot === true;
        this.preferencesVersion = preferences.version;
        this.changes.markForCheck();
      },
      error: () => undefined
    });
  }

  get busy(): boolean {
    return this.saving || this.savingAutopilot;
  }

  /** Turns the daily autopilot run on or off; failing, the switch goes back. */
  setAutopilot(event: MatSlideToggleChange): void {
    if (this.busy) {
      event.source.checked = !event.checked;
      return;
    }
    const on = event.checked;
    const version = this.users.resolveUserVersion
      ? this.users.resolveUserVersion(this.preferencesVersion)
      : (this.users.currentUserVersion?.() ?? this.preferencesVersion);
    const payload = version !== undefined ? { autopilot: on, version } : { autopilot: on };
    this.savingAutopilot = true;
    this.users.updateUserPreferences(payload).pipe(
      finalize(() => {
        this.savingAutopilot = false;
        this.changes.markForCheck();
      }),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe({
      next: preferences => {
        this.autopilot = preferences.autopilot === true;
        this.preferencesVersion = preferences.version ?? this.preferencesVersion;
        this.userMutated.emit();
        this.notifications.success(on ? 'ai.settings.autopilotOn' : 'ai.settings.autopilotOff');
        this.changes.markForCheck();
      },
      error: (error: unknown) => {
        event.source.checked = !on;
        if (error instanceof HttpErrorResponse && error.status === 409) {
          this.notifications.error('errors.recordChangedMeanwhile');
          this.loadStatus();
          this.loadPreferences();
          this.userMutated.emit();
        } else {
          this.notifications.error('ai.settings.autopilotError');
        }
        this.changes.markForCheck();
      }
    });
  }

  /** The share of the allowance used, for the bar. */
  get used(): number {
    return this.status && this.status.limitUsd > 0 ? Math.min(100, Math.round(this.status.spentUsd * 100 / this.status.limitUsd)) : 0;
  }

  /** Whether leaving would lose a key typed and not saved. */
  hasUnsavedChanges(): boolean {
    return this.form.controls.apiKey.value.trim() !== '';
  }

  saveKey(): void {
    if (this.form.invalid || this.busy) {
      this.form.markAllAsTouched();
      return;
    }
    const { apiKey, model } = this.form.getRawValue();
    this.saving = true;
    const version = this.status?.userVersion;
    const setKey$ = version !== undefined ? this.ai.setKey(apiKey.trim(), model, version) : this.ai.setKey(apiKey.trim(), model);
    setKey$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: status => {
        this.resetAfterSubmit(this.keyForm, { apiKey: '', model });
        this.preferencesVersion = undefined;
        this.show(status);
        this.userMutated.emit();
        this.notifications.success('ai.settings.keySaved');
      },
      error: (error: HttpErrorResponse) => {
        this.saving = false;
        if (isStaleConflict(error)) {
          this.notifications.error('errors.recordChangedMeanwhile');
          this.loadStatus();
          this.loadPreferences();
          this.userMutated.emit();
        } else {
          this.notifications.error(error.status === 400 ? 'ai.settings.keyInvalid' : aiErrorKey(error));
        }
        this.changes.markForCheck();
      }
    });
  }

  /** Uses {@code model} for the task with the member's own key; null brings back the key's model or the task's own. */
  chooseModel(task: AiTask, model: AiModel | null): void {
    if (this.busy) {
      return;
    }
    const chosen: Partial<Record<AiTask, AiModel>> = { ...(this.status?.chosen ?? {}) };
    if (model) {
      chosen[task] = model;
    } else {
      delete chosen[task];
    }
    this.saving = true;
    const version = this.status?.userVersion;
    const setModels$ = version !== undefined ? this.ai.setTaskModels(chosen, version) : this.ai.setTaskModels(chosen);
    setModels$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: status => {
        this.preferencesVersion = undefined;
        this.show(status);
        this.userMutated.emit();
        this.notifications.success('ai.settings.taskModelSaved');
      },
      error: (error: HttpErrorResponse) => {
        this.saving = false;
        if (isStaleConflict(error)) {
          this.notifications.error('errors.recordChangedMeanwhile');
          this.loadStatus();
          this.loadPreferences();
          this.userMutated.emit();
        } else {
          this.notifications.error(aiErrorKey(error));
        }
        this.changes.markForCheck();
      }
    });
  }

  removeKey(): void {
    if (this.busy) {
      return;
    }
    this.confirm.confirm({ messageKey: 'ai.settings.removeKeyConfirm', danger: true })
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(confirmed => confirmed && !this.busy && this.dropKey());
  }

  private dropKey(): void {
    if (this.busy) {
      return;
    }
    this.saving = true;
    const version = this.status?.userVersion;
    const removeKey$ = version !== undefined ? this.ai.removeKey(version) : this.ai.removeKey();
    removeKey$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: status => {
        this.preferencesVersion = undefined;
        this.show(status);
        this.userMutated.emit();
        this.notifications.success('ai.settings.keyRemoved');
      },
      error: (error: HttpErrorResponse) => {
        this.saving = false;
        if (isStaleConflict(error)) {
          this.notifications.error('errors.recordChangedMeanwhile');
          this.loadStatus();
          this.loadPreferences();
          this.userMutated.emit();
        } else {
          this.notifications.error(aiErrorKey(error));
        }
        this.changes.markForCheck();
      }
    });
  }

  private show(status: AiStatus): void {
    this.status = status;
    this.saving = false;
    this.changes.markForCheck();
  }

  /** Empties the form after a send: its submitted state too, or its required fields show an error at once. */
  private resetAfterSubmit(directive: FormGroupDirective | undefined, value?: Parameters<typeof this.form.reset>[0]): void {
    if (directive) {
      directive.resetForm(value);
    } else {
      this.form.reset(value);
    }
  }
}

function isStaleConflict(error: HttpErrorResponse): boolean {
  return error.status === 409 && /changed|modifi|concurrent|optimistic|stale/i.test(String((error.error as { message?: string } | null)?.message ?? ''));
}
