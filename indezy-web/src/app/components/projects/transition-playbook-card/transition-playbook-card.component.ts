import { ChangeDetectionStrategy, Component, Input, OnChanges, SimpleChanges, inject, signal } from '@angular/core';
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
                <mat-checkbox [checked]="p.stepRenewalDone" (change)="toggle('stepRenewalDone', $event.checked)">
                  {{ 'transitionPlaybook.steps.renewal' | translate }}
                </mat-checkbox>
              </li>
              <li>
                <mat-checkbox [checked]="p.stepMissionLogDone" (change)="toggle('stepMissionLogDone', $event.checked)">
                  {{ 'transitionPlaybook.steps.missionLog' | translate }}
                </mat-checkbox>
                <a mat-button routerLink="/profile">{{ 'transitionPlaybook.links.dossier' | translate }}</a>
              </li>
              <li>
                <mat-checkbox [checked]="p.stepOutreachDone" (change)="toggle('stepOutreachDone', $event.checked)">
                  {{ 'transitionPlaybook.steps.outreach' | translate }}
                </mat-checkbox>
                <a mat-button routerLink="/contacts">{{ 'transitionPlaybook.links.contacts' | translate }}</a>
              </li>
              <li>
                <mat-checkbox [checked]="p.stepAvailabilityDone" (change)="toggle('stepAvailabilityDone', $event.checked)">
                  {{ 'transitionPlaybook.steps.availability' | translate }}
                </mat-checkbox>
                <a mat-button routerLink="/profile/public">{{ 'transitionPlaybook.links.publicProfile' | translate }}</a>
              </li>
              <li>
                <mat-checkbox [checked]="p.stepAlertsDone" (change)="toggle('stepAlertsDone', $event.checked)">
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
              <button mat-button type="button" (click)="dismiss()">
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

  readonly plan = signal<MissionTransitionPlanView | null>(null);
  readonly flipDate = signal<string>('');

  ngOnChanges(changes: SimpleChanges): void {
    if (changes['projectId'] && this.projectId) {
      this.service.get(this.projectId).subscribe({
        next: (p) => {
          this.plan.set(p);
          this.flipDate.set(p.scheduledAvailabilityFlipDate ?? '');
        },
        error: () => this.plan.set(null)
      });
    }
  }

  toggle(field: keyof MissionTransitionPlanUpdate, checked: boolean): void {
    const current = this.plan();
    if (!current) { return; }
    const body: MissionTransitionPlanUpdate = { [field]: checked, version: current.version };
    this.service.update(this.projectId, body).subscribe({
      next: (updated) => this.plan.set(updated)
    });
  }

  saveFlipDate(date: string): void {
    this.flipDate.set(date);
    const current = this.plan();
    if (!current || !date) { return; }
    this.service.update(this.projectId, { scheduledAvailabilityFlipDate: date, version: current.version }).subscribe({
      next: (updated) => this.plan.set(updated)
    });
  }

  dismiss(): void {
    const current = this.plan();
    if (!current) { return; }
    this.service.update(this.projectId, { dismissed: true, version: current.version }).subscribe({
      next: (updated) => this.plan.set(updated)
    });
  }
}
