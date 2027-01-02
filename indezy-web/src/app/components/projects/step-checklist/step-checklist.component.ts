import { ChangeDetectionStrategy, Component, DestroyRef, EventEmitter, Input, Output, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { TranslateModule } from '@ngx-translate/core';

import { HttpErrorResponse } from '@angular/common/http';
import { InterviewStepDto } from '../../../models';
import { InterviewStepService } from '../../../services/interview-step/interview-step.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { countKey } from '../../../shared/utils/count-key';

/**
 * A step's preparation checklist on the project's timeline: how much is ready, and each item ticked at once and saved
 * with the step, put back if the save fails.
 */
@Component({
  selector: 'app-step-checklist',
  imports: [MatCheckboxModule, TranslateModule],
  templateUrl: './step-checklist.component.html',
  styleUrls: ['./step-checklist.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class StepChecklistComponent {
  /** The translation key for a count: its singular for one ({@link countKey}). */
  readonly countKey = countKey;

  @Input({ required: true }) step!: InterviewStepDto;
  /** The step as saved, with its checklist. */
  @Output() readonly saved = new EventEmitter<InterviewStepDto>();

  private saving = false;
  private dirty = false;
  private lastSaved?: InterviewStepDto;

  private readonly destroyRef = inject(DestroyRef);

  constructor(
    private readonly interviewStepService: InterviewStepService,
    private readonly notificationService: NotificationService
  ) {}

  get items(): { label: string; done: boolean }[] {
    return this.step.checklist ?? [];
  }

  get done(): number {
    return this.items.filter(item => item.done).length;
  }

  toggle(index: number): void {
    if (!this.step.id) {
      return;
    }
    if (!this.saving) {
      this.lastSaved = this.step;
    }
    const checklist = this.items.map((item, i) => i === index ? { ...item, done: !item.done } : item);
    this.step = { ...this.step, checklist };
    if (this.saving) {
      this.dirty = true;
      return;
    }
    this.flush();
  }

  private flush(): void {
    if (!this.step.id) {
      return;
    }
    this.saving = true;
    this.dirty = false;
    const payload = { ...this.step, id: this.step.id, checklist: this.items };
    this.interviewStepService.update(this.step.id, payload).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: saved => {
        this.lastSaved = saved;
        this.saved.emit(saved);
        if (this.dirty) {
          this.step = { ...saved, checklist: this.items };
          this.flush();
          return;
        }
        this.saving = false;
        this.step = saved;
      },
      error: (error: HttpErrorResponse) => {
        this.saving = false;
        this.dirty = false;
        if (this.lastSaved) {
          this.step = this.lastSaved;
        }
        if (error.status === 409) {
          this.notificationService.error('errors.recordChangedMeanwhile', 8000);
        } else {
          this.notificationService.error('steps.checklist.saveError');
        }
      }
    });
  }
}
