import { ChangeDetectionStrategy, Component, EventEmitter, Input, Output } from '@angular/core';
import { DecimalPipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatIconModule } from '@angular/material/icon';
import { TranslateModule } from '@ngx-translate/core';

import { AreMode, ComplianceAlert, LegalStatus, MultiYearProjection, MultiYearStep } from '../../models';

/** Simulators Tab 5: multi-year trajectory configuration, alerts, KPI strip, and yearly wealth table. */
@Component({
  selector: 'app-simulator-projection-tab',
  imports: [DecimalPipe, FormsModule, MatButtonModule, MatCardModule, MatCheckboxModule, MatIconModule, TranslateModule],
  changeDetection: ChangeDetectionStrategy.Eager,
  styleUrls: ['./simulators.component.scss'],
  template: `
    <div class="tab-panel" data-sim-tab-projection>
      <div class="section-toolbar">
        <div class="toolbar-actions">
          <button mat-stroked-button type="button" (click)="addYear.emit()" [disabled]="multiYearSteps.length >= 10">
            <mat-icon>add</mat-icon>
            {{ 'simulators.projection.addYear' | translate }}
          </button>
          <button mat-flat-button color="primary" type="button" (click)="runProjection.emit()" [disabled]="loadingProjection" data-sim-run-projection>
            <mat-icon>timeline</mat-icon>
            {{ 'simulators.recompute' | translate }}
          </button>
        </div>
      </div>

      <mat-card>
        <mat-card-content class="table-wrap" tabindex="0">
          <table class="data-table compact">
            <thead>
              <tr>
                <th scope="col">{{ 'simulators.projection.year' | translate }}</th>
                <th scope="col">{{ 'simulators.cols.status' | translate }}</th>
                <th scope="col">{{ 'simulators.inputs.tjm' | translate }}</th>
                <th scope="col">{{ 'simulators.inputs.billedDays' | translate }}</th>
                <th scope="col">{{ 'simulators.inputs.acre' | translate }}</th>
                <th scope="col">ARE</th>
                <th scope="col"><span class="cdk-visually-hidden">{{ 'common.actions' | translate }}</span></th>
              </tr>
            </thead>
            <tbody>
              @for (step of multiYearSteps; track step.yearOffset; let i = $index) {
                <tr>
                  <td><strong>{{ taxYear + step.yearOffset }}</strong></td>
                  <td>
                    <select class="native-select" [(ngModel)]="step.status" [attr.aria-label]="'simulators.cols.status' | translate">
                      @for (st of allStatuses; track st) {
                        <option [value]="st">{{ 'simulators.statuses.' + st | translate }}</option>
                      }
                    </select>
                  </td>
                  <td><input id="sim-step-tjm-{{ i }}" class="native-num" type="number" min="0" [(ngModel)]="step.tjm" autocomplete="off" [attr.aria-label]="'projects.form.dailyRate' | translate"></td>
                  <td><input id="sim-step-days-{{ i }}" class="native-num" type="number" min="0" max="365" [(ngModel)]="step.billedDays" autocomplete="off" [attr.aria-label]="'publicCalc.tjm.billedDays' | translate"></td>
                  <td><mat-checkbox [(ngModel)]="step.acreEligible" [aria-label]="'simulators.inputs.acre' | translate"></mat-checkbox></td>
                  <td>
                    <select class="native-select" [(ngModel)]="step.areMode" [attr.aria-label]="'simulators.projection.areMode' | translate">
                      @for (m of areModes; track m) {
                        <option [value]="m">{{ m }}</option>
                      }
                    </select>
                  </td>
                  <td>
                    <button mat-icon-button type="button" (click)="removeYear.emit(i)" [disabled]="multiYearSteps.length <= 2"
                      [attr.aria-label]="'common.delete' | translate">
                      <mat-icon>delete_outline</mat-icon>
                    </button>
                  </td>
                </tr>
              }
            </tbody>
          </table>
        </mat-card-content>
      </mat-card>

      @if (multiYearResult; as proj) {
        @if (proj.alerts?.length) {
          <div class="alerts-list" data-sim-projection-alerts>
            @for (a of proj.alerts; track $index) {
              <div class="alert-item" [class]="alertCssClass(a.severity)">
                <mat-icon aria-hidden="true">{{ alertIcon(a.severity) }}</mat-icon>
                <div>
                  <strong>{{ a.code }}</strong> — {{ a.message }}
                  @if (a.reference) { <span class="ref">({{ a.reference }})</span> }
                </div>
              </div>
            }
          </div>
        }
        <div class="kpi-strip">
          <mat-card class="kpi"><span class="k-label">{{ 'simulators.projection.cumCash' | translate }}</span><strong class="k-val">{{ proj.cumulativeCash | number:'1.0-0' }} €</strong></mat-card>
          <mat-card class="kpi"><span class="k-label">{{ 'simulators.projection.cumPerks' | translate }}</span><strong class="k-val">{{ proj.cumulativePerksAndSavings | number:'1.0-0' }} €</strong></mat-card>
          <mat-card class="kpi"><span class="k-label">{{ 'simulators.projection.cumRetained' | translate }}</span><strong class="k-val">{{ proj.cumulativeRetained | number:'1.0-0' }} €</strong></mat-card>
          <mat-card class="kpi"><span class="k-label">{{ 'simulators.projection.cumTotal' | translate }}</span><strong class="k-val">{{ proj.cumulativeTotalWealth | number:'1.0-0' }} €</strong></mat-card>
          <mat-card class="kpi"><span class="k-label">{{ 'simulators.projection.totalQuarters' | translate }}</span><strong class="k-val">{{ proj.totalRetirementQuarters }}</strong></mat-card>
        </div>
        <mat-card>
          <mat-card-content class="table-wrap" tabindex="0">
            <table class="data-table compact" data-sim-projection-table>
              <thead>
                <tr>
                  <th scope="col">{{ 'simulators.projection.year' | translate }}</th>
                  <th scope="col">{{ 'simulators.cols.status' | translate }}</th>
                  <th scope="col" class="num">{{ 'simulators.inputs.annualCaHt' | translate }}</th>
                  <th scope="col" class="num">{{ 'simulators.cols.netCash' | translate }}</th>
                  <th scope="col" class="num">{{ 'simulators.cols.perksSavings' | translate }}</th>
                  <th scope="col" class="num">{{ 'simulators.cols.retained' | translate }}</th>
                  <th scope="col" class="num">{{ 'simulators.cols.totalWealth' | translate }}</th>
                  <th scope="col" class="num">{{ 'simulators.projection.cumTotal' | translate }}</th>
                  <th scope="col" class="num">{{ 'simulators.cols.quarters' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (y of proj.years; track y.calendarYear) {
                  <tr>
                    <td><strong>{{ y.calendarYear }}</strong></td>
                    <td>{{ 'simulators.statuses.' + y.status | translate }}</td>
                    <td class="num">{{ y.annualRevenueHt | number:'1.0-0' }} €</td>
                    <td class="num">{{ y.netImmediateCash | number:'1.0-0' }} €</td>
                    <td class="num">{{ y.perksAndSavings | number:'1.0-0' }} €</td>
                    <td class="num">{{ y.retainedCash | number:'1.0-0' }} €</td>
                    <td class="num strong">{{ y.totalWealthYear | number:'1.0-0' }} €</td>
                    <td class="num strong">{{ y.cumulativeWealth | number:'1.0-0' }} €</td>
                    <td class="num">{{ y.retirementQuarters }}/4</td>
                  </tr>
                }
              </tbody>
            </table>
          </mat-card-content>
        </mat-card>
      }
    </div>
  `
})
export class SimulatorProjectionTabComponent {
  @Input({ required: true }) taxYear!: number;
  @Input({ required: true }) allStatuses: readonly LegalStatus[] = [];
  @Input({ required: true }) areModes: readonly AreMode[] = [];
  @Input({ required: true }) multiYearSteps: MultiYearStep[] = [];
  @Input() multiYearResult: MultiYearProjection | null = null;
  @Input() loadingProjection = false;

  @Output() readonly addYear = new EventEmitter<void>();
  @Output() readonly removeYear = new EventEmitter<number>();
  @Output() readonly runProjection = new EventEmitter<void>();

  alertIcon(severity: ComplianceAlert['severity']): string {
    if (severity === 'RISK' || severity === 'ERROR') {
      return 'error';
    }
    if (severity === 'WARNING' || severity === 'WARN') {
      return 'warning';
    }
    return 'info';
  }

  alertCssClass(severity: ComplianceAlert['severity']): string {
    if (severity === 'RISK' || severity === 'ERROR') {
      return 'sev-risk';
    }
    if (severity === 'WARNING' || severity === 'WARN') {
      return 'sev-warning';
    }
    return 'sev-info';
  }
}
