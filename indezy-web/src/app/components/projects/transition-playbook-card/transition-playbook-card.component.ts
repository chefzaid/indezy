import { ChangeDetectionStrategy, Component, DestroyRef, Input, OnChanges, SimpleChanges, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Subscription } from 'rxjs';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { RouterModule } from '@angular/router';
import { MatCardModule } from '@angular/material/card';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { TranslateModule } from '@ngx-translate/core';
import { MissionTransitionService } from '../../../services/mission-transition/mission-transition.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { MissionTransitionPlanUpdate, MissionTransitionPlanView } from '../../../models/mission-transition.models';

@Component({
  selector: 'app-transition-playbook-card',
  standalone: true,
  imports: [
    CommonModule, FormsModule, RouterModule, MatCardModule, MatButtonModule, MatIconModule,
    MatCheckboxModule, MatFormFieldModule, MatInputModule, TranslateModule
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (plan(); as p) {
      @if (p.triggered && !p.dismissed) {
        <mat-card class="info-card transition-card" data-transition-playbook-card>
          <mat-card-header>
            <mat-card-title>
              <mat-icon>hourglass_top</mat-icon>
              {{ 'transitionPlaybook.title' | translate }}
            </mat-card-title>
            <mat-card-subtitle>
              @if (p.daysRemaining !== null && p.daysRemaining <= 60) {
                {{ 'transitionPlaybook.subtitleDays' | translate:{ days: p.daysRemaining } }}
              } @else if (p.poConsumptionPct !== null) {
                {{ 'transitionPlaybook.subtitlePo' | translate:{ pct: p.poConsumptionPct } }}
              }
            </mat-card-subtitle>
          </mat-card-header>
          <mat-card-content>
            <ul class="steps-list">
              <li>
                <mat-checkbox [checked]="p.stepRenewalDone" [disabled]="saving()" (change)="toggle('stepRenewalDone', $event.checked)">
                  {{ 'transitionPlaybook.steps.renewal' | translate }}
                </mat-checkbox>
              </li>
              <li>
                <mat-checkbox [checked]="p.stepMissionLogDone" [disabled]="saving()" (change)="toggle('stepMissionLogDone', $event.checked)">
                  {{ 'transitionPlaybook.steps.missionLog' | translate }}
                </mat-checkbox>
                <a mat-button routerLink="/profile">{{ 'transitionPlaybook.links.dossier' | translate }}</a>
              </li>
              <li>
                <mat-checkbox [checked]="p.stepOutreachDone" [disabled]="saving()" (change)="toggle('stepOutreachDone', $event.checked)">
                  {{ 'transitionPlaybook.steps.outreach' | translate }}
                </mat-checkbox>
                <a mat-button routerLink="/contacts">{{ 'transitionPlaybook.links.contacts' | translate }}</a>
              </li>
              <li>
                <mat-checkbox [checked]="p.stepAvailabilityDone" [disabled]="saving()" (change)="toggle('stepAvailabilityDone', $event.checked)">
                  {{ 'transitionPlaybook.steps.availability' | translate }}
                </mat-checkbox>
                <a mat-button routerLink="/profile" [queryParams]="{ tab: 'public' }">{{ 'transitionPlaybook.links.publicProfile' | translate }}</a>
              </li>
              <li>
                <mat-checkbox [checked]="p.stepAlertsDone" [disabled]="saving()" (change)="toggle('stepAlertsDone', $event.checked)">
                  {{ 'transitionPlaybook.steps.alerts' | translate }}
                </mat-checkbox>
                <a mat-button routerLink="/offers">{{ 'transitionPlaybook.links.offers' | translate }}</a>
              </li>
              @if (clientId) {
                <li class="review-nudge-row" data-transition-review-nudge>
                  <span>{{ 'transitionPlaybook.steps.reviewClient' | translate }}</span>
                  <a mat-button [routerLink]="['/clients', clientId]">{{ 'transitionPlaybook.links.reviewClient' | translate }}</a>
                </li>
              }
            </ul>
            <div class="footer-row">
              <mat-form-field appearance="outline" subscriptSizing="dynamic">
                <mat-label>{{ 'transitionPlaybook.flipDate' | translate }}</mat-label>
                <input matInput type="date" [ngModel]="flipDate()" (ngModelChange)="saveFlipDate($event)" name="flipDate">
              </mat-form-field>
              <button mat-button type="button" (click)="dismiss()" [disabled]="saving()">
                {{ 'transitionPlaybook.dismiss' | translate }}
              </button>
            </div>
          </mat-card-content>
        </mat-card>
      }
    }
  `,
  styles: [`
    .transition-card { border-left: 4px solid var(--mat-sys-tertiary, #d97706); }
    .steps-list { list-style: none; padding: 0; margin: 0 0 12px; display: flex; flex-direction: column; gap: 6px; }
    .steps-list li { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 8px; }
    .footer-row { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 12px; }
  `]
})
export class TransitionPlaybookCardComponent implements OnChanges {
  @Input({ required: true }) projectId!: number;
  @Input() clientId?: number | null;

  private readonly service = inject(MissionTransitionService);
  private readonly notifications = inject(NotificationService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly destroyRef = inject(DestroyRef);
  private loadSub: Subscription | null = null;

  readonly plan = signal<MissionTransitionPlanView | null>(null);
  readonly flipDate = signal<string>('');
  readonly saving = signal<boolean>(false);

  ngOnChanges(changes: SimpleChanges): void {
    if (changes['projectId']) {
      this.plan.set(null);
      this.flipDate.set('');
      this.loadSub?.unsubscribe();
      if (this.projectId) {
        this.loadPlan();
      }
    }
  }

  private loadPlan(): void {
    this.loadSub?.unsubscribe();
    const id = this.projectId;
    this.loadSub = this.service.get(id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: (p) => {
        if (this.projectId === id) {
          this.plan.set(p);
          this.flipDate.set(p.scheduledAvailabilityFlipDate ?? '');
        }
      },
      error: () => {
        if (this.projectId === id) {
          this.plan.set(null);
        }
      }
    });
  }

  toggle(field: keyof MissionTransitionPlanUpdate, checked: boolean): void {
    const current = this.plan();
    if (!current || this.saving()) { return; }
    this.applyUpdate({ [field]: checked, version: current.version });
  }

  saveFlipDate(date: string): void {
    this.flipDate.set(date);
    const current = this.plan();
    if (!current || !date || this.saving()) { return; }
    this.applyUpdate({ scheduledAvailabilityFlipDate: date, version: current.version });
  }

  dismiss(): void {
    const current = this.plan();
    if (!current || this.saving()) { return; }
    this.confirm.confirm({
      messageKey: 'transitionPlaybook.dismissConfirm',
      confirmKey: 'transitionPlaybook.dismiss'
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      const latest = this.plan();
      if (!confirmed || !latest || this.saving()) { return; }
      this.applyUpdate({ dismissed: true, version: latest.version });
    });
  }

  private applyUpdate(body: MissionTransitionPlanUpdate): void {
    const id = this.projectId;
    this.saving.set(true);
    this.service.update(id, body).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: (updated) => {
        this.saving.set(false);
        if (this.projectId === id) {
          this.plan.set(updated);
          this.flipDate.set(updated.scheduledAvailabilityFlipDate ?? '');
        }
      },
      error: (error: { status?: number }) => {
        this.saving.set(false);
        this.notifications.error(error?.status === 409 ? 'errors.recordChangedMeanwhile' : 'transitionPlaybook.saveError');
        if (this.projectId === id) {
          this.loadPlan();
        }
      }
    });
  }
}
