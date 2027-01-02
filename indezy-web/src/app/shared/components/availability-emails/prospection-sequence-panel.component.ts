import { ChangeDetectionStrategy, Component, DestroyRef, Input, OnInit, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Subscription } from 'rxjs';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { TranslateModule } from '@ngx-translate/core';
import { ProspectionSequenceView, SequenceRecipientView, SequenceStepDraft } from '../../../models';
import { ProspectionSequenceService } from '../../../services/prospection-sequence/prospection-sequence.service';
import { NotificationService } from '../../../services/notification/notification.service';

@Component({
  selector: 'app-prospection-sequence-panel',
  standalone: true,
  imports: [FormsModule, MatButtonModule, MatCheckboxModule, MatFormFieldModule, MatIconModule, MatInputModule, TranslateModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <details class="seq-panel" data-prospection-sequence-panel>
      <summary>
        <mat-icon aria-hidden="true">alt_route</mat-icon>
        {{ 'prospectionSequences.title' | translate }}
      </summary>
      <div class="seq-body">
        <p class="seq-hint">{{ 'prospectionSequences.hint' | translate }}</p>

        <mat-form-field appearance="outline" class="full-w">
          <mat-label>{{ 'prospectionSequences.name' | translate }}</mat-label>
          <input matInput autocomplete="off" maxlength="200" [ngModel]="name()" (ngModelChange)="name.set($event)" data-seq-name>
        </mat-form-field>

        @for (step of steps(); track step.stepOrder; let i = $index) {
          <div class="seq-step">
            <div class="seq-step-head">
              <strong>{{ 'prospectionSequences.step' | translate:{ n: step.stepOrder } }}</strong>
              @if (i > 0) {
                <button mat-icon-button type="button" (click)="removeStep(i)" [attr.aria-label]="'common.delete' | translate">
                  <mat-icon>delete_outline</mat-icon>
                </button>
              }
            </div>
            @if (i > 0) {
              <mat-form-field appearance="outline">
                <mat-label>{{ 'prospectionSequences.delayBusinessDays' | translate }}</mat-label>
                <input matInput type="number" min="1" max="30" [ngModel]="step.delayBusinessDays"
                  (ngModelChange)="updateStep(i, 'delayBusinessDays', $event)">
              </mat-form-field>
            }
            <mat-form-field appearance="outline" class="full-w">
              <mat-label>{{ 'availabilityEmails.subject' | translate }}</mat-label>
              <input matInput autocomplete="off" maxlength="200" [ngModel]="step.subjectTemplate"
                (ngModelChange)="updateStep(i, 'subjectTemplate', $event)">
            </mat-form-field>
            <mat-form-field appearance="outline" class="full-w">
              <mat-label>{{ 'availabilityEmails.body' | translate }}</mat-label>
              <textarea matInput rows="2" maxlength="5000" [ngModel]="step.bodyTemplate"
                (ngModelChange)="updateStep(i, 'bodyTemplate', $event)"></textarea>
            </mat-form-field>
            <mat-checkbox [ngModel]="step.includeBookingLink" (ngModelChange)="updateStep(i, 'includeBookingLink', $event)">
              {{ 'prospectionSequences.includeBooking' | translate }}
            </mat-checkbox>
          </div>
        }

        <div class="seq-actions">
          @if (steps().length < 3) {
            <button mat-stroked-button type="button" (click)="addStep()" data-seq-add-step>
              <mat-icon>add</mat-icon>{{ 'prospectionSequences.addFollowUp' | translate }}
            </button>
          }
          <button mat-raised-button color="primary" type="button"
            [disabled]="!canLaunch()"
            (click)="launch()" data-seq-launch>
            <mat-icon>send</mat-icon>{{ 'prospectionSequences.launch' | translate:{ count: selectedContactIds.length } }}
          </button>
        </div>

        @if (sequences().length > 0) {
          <h4>{{ 'prospectionSequences.activeTitle' | translate }}</h4>
          @for (seq of sequences(); track seq.campaignId) {
            <div class="seq-card">
              <strong>{{ seq.campaignName }}</strong> ({{ seq.steps.length }} {{ 'prospectionSequences.stepsCount' | translate }})
              <ul class="seq-recs">
                @for (r of seq.recipients; track r.id) {
                  <li>
                    <span>{{ r.contactName }} {{ r.companyName ? '· ' + r.companyName : '' }} — <strong>{{ 'prospectionSequences.statuses.' + r.status | translate }}</strong></span>
                    @if (r.status === 'ACTIVE') {
                      <button mat-button type="button" [disabled]="actingRecipientIds().has(r.id)" (click)="pause(seq.campaignId, r)" data-seq-pause>
                        {{ 'prospectionSequences.pause' | translate }}
                      </button>
                    } @else if (r.status === 'PAUSED') {
                      <button mat-button color="primary" type="button" [disabled]="actingRecipientIds().has(r.id)" (click)="resume(seq.campaignId, r)" data-seq-resume>
                        {{ 'prospectionSequences.resume' | translate }}
                      </button>
                    }
                  </li>
                }
              </ul>
            </div>
          }
        }
      </div>
    </details>
  `,
  styles: `
    .seq-panel { margin-top: 14px; border: 1px solid var(--app-border); border-radius: 10px; padding: 10px 12px; }
    .seq-panel summary { display: flex; align-items: center; gap: 6px; font-weight: 600; cursor: pointer; }
    .seq-body { display: flex; flex-direction: column; gap: 10px; margin-top: 10px; }
    .seq-hint { margin: 0; font-size: .8125rem; color: var(--app-text-muted); }
    .full-w { width: 100%; }
    .seq-step, .seq-card { border: 1px solid var(--app-border); border-radius: 8px; padding: 10px; display: flex; flex-direction: column; gap: 8px; }
    .seq-step-head { display: flex; justify-content: space-between; align-items: center; }
    .seq-actions { display: flex; flex-wrap: wrap; gap: 8px; }
    .seq-recs { list-style: none; padding: 0; margin: 6px 0 0; display: flex; flex-direction: column; gap: 4px; font-size: .8125rem; }
    .seq-recs li { display: flex; justify-content: space-between; align-items: center; }
  `
})
export class ProspectionSequencePanelComponent implements OnInit {
  @Input() selectedContactIds: number[] = [];

  private readonly service = inject(ProspectionSequenceService);
  private readonly notifications = inject(NotificationService);
  private readonly destroyRef = inject(DestroyRef);
  private loadSub?: Subscription;

  readonly sequences = signal<ProspectionSequenceView[]>([]);
  readonly saving = signal(false);
  readonly actingRecipientIds = signal<ReadonlySet<number>>(new Set());
  readonly name = signal('');
  readonly steps = signal<SequenceStepDraft[]>([
    { stepOrder: 1, delayBusinessDays: 0, subjectTemplate: '', bodyTemplate: '', includeBookingLink: false }
  ]);

  ngOnInit(): void {
    this.load();
  }

  canLaunch(): boolean {
    return !this.saving()
      && this.selectedContactIds.length > 0
      && this.name().trim().length > 0
      && this.steps().length > 0
      && this.steps().every((s, idx) =>
        s.subjectTemplate.trim().length > 0
        && s.bodyTemplate.trim().length > 0
        && (idx === 0 || s.delayBusinessDays >= 1)
      );
  }

  load(): void {
    this.loadSub?.unsubscribe();
    this.loadSub = this.service.list().pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({ next: rows => this.sequences.set(rows), error: () => undefined });
  }

  addStep(): void {
    const curr = this.steps();
    if (curr.length >= 3) { return; }
    this.steps.set([
      ...curr,
      { stepOrder: curr.length + 1, delayBusinessDays: 4, subjectTemplate: '', bodyTemplate: '', includeBookingLink: false }
    ]);
  }

  removeStep(index: number): void {
    const next = this.steps().filter((_, i) => i !== index).map((s, idx) => ({ ...s, stepOrder: idx + 1 }));
    this.steps.set(next);
  }

  updateStep<K extends keyof SequenceStepDraft>(index: number, key: K, value: SequenceStepDraft[K]): void {
    const next = this.steps().map((s, i) => i === index ? { ...s, [key]: value } : s);
    this.steps.set(next);
  }

  launch(): void {
    if (!this.canLaunch()) { return; }
    this.saving.set(true);
    this.service.create(this.name().trim(), this.steps(), this.selectedContactIds)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: created => {
          this.sequences.set([created, ...this.sequences()]);
          this.name.set('');
          this.saving.set(false);
          this.notifications.success('prospectionSequences.created');
        },
        error: () => {
          this.saving.set(false);
          this.notifications.error('prospectionSequences.createError');
        }
      });
  }

  pause(campaignId: number, rec: SequenceRecipientView): void {
    if (this.actingRecipientIds().has(rec.id)) { return; }
    this.setActing(rec.id, true);
    const req$ = rec.version !== undefined
      ? this.service.pause(campaignId, rec.id, rec.version)
      : this.service.pause(campaignId, rec.id);
    req$.pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: () => {
          this.setActing(rec.id, false);
          this.load();
        },
        error: (err: unknown) => {
          this.setActing(rec.id, false);
          if ((err as { status?: number })?.status === 409) {
            this.notifications.error('errors.recordChangedMeanwhile');
            this.load();
          } else {
            this.notifications.error('prospectionSequences.actionError');
          }
        }
      });
  }

  resume(campaignId: number, rec: SequenceRecipientView): void {
    if (this.actingRecipientIds().has(rec.id)) { return; }
    this.setActing(rec.id, true);
    const req$ = rec.version !== undefined
      ? this.service.resume(campaignId, rec.id, rec.version)
      : this.service.resume(campaignId, rec.id);
    req$.pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: () => {
          this.setActing(rec.id, false);
          this.load();
        },
        error: (err: unknown) => {
          this.setActing(rec.id, false);
          if ((err as { status?: number })?.status === 409) {
            this.notifications.error('errors.recordChangedMeanwhile');
            this.load();
          } else {
            this.notifications.error('prospectionSequences.actionError');
          }
        }
      });
  }

  private setActing(id: number, active: boolean): void {
    const next = new Set(this.actingRecipientIds());
    if (active) { next.add(id); } else { next.delete(id); }
    this.actingRecipientIds.set(next);
  }
}
