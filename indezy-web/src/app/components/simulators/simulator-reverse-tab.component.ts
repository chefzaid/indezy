import { ChangeDetectionStrategy, Component, EventEmitter, Input, Output } from '@angular/core';
import { DecimalPipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatTooltipModule } from '@angular/material/tooltip';
import { TranslateModule } from '@ngx-translate/core';

import { AreArceComparison, ReverseTjmResult, SimulationInput, StaffRoiResult } from '../../models';

/** Simulators Tab 5: Reverse TJM calculator, ARE vs ARCE comparison, and employee Staff ROI. */
@Component({
  selector: 'app-simulator-reverse-tab',
  imports: [
    DecimalPipe,
    FormsModule,
    MatButtonModule,
    MatCardModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    MatTooltipModule,
    TranslateModule
  ],
  changeDetection: ChangeDetectionStrategy.Eager,
  styleUrls: ['./simulators.component.scss'],
  template: `
    <div class="tab-panel" data-sim-tab-reverse>
      <div class="levers-grid">
        <mat-card>
          <mat-card-header><mat-card-title>{{ 'simulators.reverse.tjmTitle' | translate }}</mat-card-title></mat-card-header>
          <mat-card-content>
            <div class="inline-row">
              <mat-form-field appearance="outline" subscriptSizing="dynamic">
                <mat-label>{{ 'simulators.reverse.targetNet' | translate }}</mat-label>
                <input matInput type="number" min="500" max="100000" step="250" [ngModel]="targetNetMonthly" (ngModelChange)="targetNetMonthlyChange.emit($event)" autocomplete="off" data-sim-target-net>
                <span matTextSuffix>{{ 'common.eurPerMonth' | translate }}</span>
              </mat-form-field>
              <button mat-flat-button color="primary" type="button" (click)="runReverse.emit()" [disabled]="loadingReverse" data-sim-run-reverse>
                {{ 'simulators.recompute' | translate }}
              </button>
            </div>
            @if (reverseResult; as rev) {
              <div class="table-wrap" tabindex="0">
                <table class="data-table compact">
                  <thead>
                    <tr>
                      <th scope="col">{{ 'simulators.cols.status' | translate }}</th>
                      <th scope="col" class="num">{{ 'simulators.reverse.requiredTjm' | translate }}</th>
                      <th scope="col" class="num">{{ 'simulators.reverse.requiredCa' | translate }}</th>
                      <th scope="col" class="num">{{ 'simulators.cols.retention' | translate }}</th>
                    </tr>
                  </thead>
                  <tbody>
                    @for (row of rev.byStatus; track row.status) {
                      <tr>
                        <td>{{ 'simulators.statuses.' + row.status | translate }}</td>
                        <td class="num strong">{{ row.requiredTjm | number:'1.0-0' }} {{ 'common.eurPerDay' | translate }}</td>
                        <td class="num">{{ row.requiredAnnualCaHt | number:'1.0-0' }} €</td>
                        <td class="num">{{ row.effectiveRetentionPercent | number:'1.1-1' }} %</td>
                      </tr>
                    }
                  </tbody>
                </table>
              </div>
            }
          </mat-card-content>
        </mat-card>

        <mat-card>
          <mat-card-header>
            <mat-card-title class="card-title-with-tip">
              <span>{{ 'simulators.reverse.areTitle' | translate }}</span>
              <button mat-icon-button type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.areArce' | translate"
                [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.reverse.areTitle' | translate)"
                data-sim-tip="areArce"><mat-icon>info_outline</mat-icon></button>
            </mat-card-title>
          </mat-card-header>
          <mat-card-content class="form-stack">
            <div class="two-col">
              <mat-form-field appearance="outline" subscriptSizing="dynamic">
                <mat-label>{{ 'simulators.reverse.areDaily' | translate }}</mat-label>
                <input matInput type="number" min="0" step="5" [(ngModel)]="input.remuneration.areDailyAmount" autocomplete="off">
                <span matTextSuffix>{{ 'common.eurPerDay' | translate }}</span>
              </mat-form-field>
              <mat-form-field appearance="outline" subscriptSizing="dynamic">
                <mat-label>{{ 'simulators.reverse.areDays' | translate }}</mat-label>
                <input matInput type="number" min="0" max="730" [(ngModel)]="input.remuneration.areRemainingDays" autocomplete="off">
              </mat-form-field>
            </div>
            <div class="inline-row">
              <mat-form-field appearance="outline" subscriptSizing="dynamic">
                <mat-label>{{ 'simulators.reverse.horizonMonths' | translate }}</mat-label>
                <input matInput type="number" min="12" max="36" [ngModel]="areHorizonMonths" (ngModelChange)="areHorizonMonthsChange.emit($event)" autocomplete="off">
              </mat-form-field>
              <button mat-flat-button color="primary" type="button" (click)="runAreArce.emit()" [disabled]="loadingAre" data-sim-run-are>
                {{ 'simulators.recompute' | translate }}
              </button>
            </div>
            @if (areResult; as are) {
              <div class="are-summary" data-sim-are-result>
                <p class="winner">{{ 'simulators.reverse.recommended' | translate }}: <strong>{{ (are.recommended === 'ARCE' ? 'simulators.reverse.optionArce' : 'simulators.reverse.optionMaintien') | translate }}</strong></p>
                <div class="two-col">
                  <div class="mini-box">
                    <span>{{ 'simulators.reverse.maintienTotal' | translate }}</span>
                    <strong>{{ are.maintienTotalWealth | number:'1.0-0' }} €</strong>
                    <small>{{ 'simulators.reverse.maintienBreakdown' | translate: { are: (are.maintienAreReceived | number:'1.0-0'), retained: (are.maintienCorporateRetained | number:'1.0-0') } }}</small>
                  </div>
                  <div class="mini-box">
                    <span>{{ 'simulators.reverse.arceTotal' | translate }}</span>
                    <strong>{{ are.arceTotalWealth | number:'1.0-0' }} €</strong>
                    <small>{{ 'simulators.reverse.arceBreakdown' | translate: { capital: (are.arceGrossCapital | number:'1.0-0'), reliquat: (are.arceReliquatRights | number:'1.0-0') } }}</small>
                  </div>
                </div>
              </div>
            }
          </mat-card-content>
        </mat-card>

        <mat-card>
          <mat-card-header>
            <mat-card-title class="card-title-with-tip">
              <span>{{ 'simulators.reverse.staffTitle' | translate }}</span>
              <button mat-icon-button type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.staffRoi' | translate"
                [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.reverse.staffTitle' | translate)"
                data-sim-tip="staffRoi"><mat-icon>info_outline</mat-icon></button>
            </mat-card-title>
          </mat-card-header>
          <mat-card-content class="form-stack">
            <div class="inline-row">
              <mat-form-field appearance="outline" subscriptSizing="dynamic">
                <mat-label>{{ 'simulators.lab.employeeGross' | translate }}</mat-label>
                <input matInput type="number" min="0" step="500" [(ngModel)]="input.remuneration.employeeAnnualGross" autocomplete="off">
                <span matTextSuffix>{{ 'common.eurPerYear' | translate }}</span>
              </mat-form-field>
              <button mat-flat-button color="primary" type="button" (click)="runStaffRoi.emit()" [disabled]="loadingStaff" data-sim-run-staff>
                {{ 'simulators.recompute' | translate }}
              </button>
            </div>
            @if (staffRoiResult; as staff) {
              <div class="mini-box" [class.positive]="staff.netPositive" data-sim-staff-result>
                <span>{{ 'simulators.reverse.staffNetImpact' | translate }}</span>
                <strong>{{ staff.netFinancialImpact > 0 ? '+' : '' }}{{ staff.netFinancialImpact | number:'1.0-0' }} {{ 'common.eurPerYear' | translate }}</strong>
                <small>
                  {{ 'simulators.reverse.staffBreakdown' | translate: {
                    cost: (staff.employeeTotalEmployerCost | number:'1.0-0'),
                    unlocked: (staff.unlockedPerksAndSavings | number:'1.0-0'),
                    tax: (staff.unlockedTaxSavings | number:'1.0-0')
                  } }}
                </small>
              </div>
            }
          </mat-card-content>
        </mat-card>
      </div>
    </div>
  `
})
export class SimulatorReverseTabComponent {
  @Input({ required: true }) input!: SimulationInput;
  @Input() targetNetMonthly = 6000;
  @Input() areHorizonMonths = 24;
  @Input() loadingReverse = false;
  @Input() loadingAre = false;
  @Input() loadingStaff = false;
  @Input() reverseResult: ReverseTjmResult | null = null;
  @Input() areResult: AreArceComparison | null = null;
  @Input() staffRoiResult: StaffRoiResult | null = null;

  @Output() readonly targetNetMonthlyChange = new EventEmitter<number>();
  @Output() readonly areHorizonMonthsChange = new EventEmitter<number>();
  @Output() readonly runReverse = new EventEmitter<void>();
  @Output() readonly runAreArce = new EventEmitter<void>();
  @Output() readonly runStaffRoi = new EventEmitter<void>();
}
