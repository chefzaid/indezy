import { ChangeDetectionStrategy, Component, ElementRef, EventEmitter, Input, Output, ViewChild } from '@angular/core';
import { DecimalPipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatButtonToggleModule } from '@angular/material/button-toggle';
import { MatCardModule } from '@angular/material/card';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { MatSliderModule } from '@angular/material/slider';
import { MatTooltipModule } from '@angular/material/tooltip';
import { TranslateModule } from '@ngx-translate/core';

import {
  LegalStatus,
  LeversAnalysis,
  OptimizationObjective,
  OptimizeResponse,
  RecommendedLever,
  SimulationInput,
  SimulationResult,
  SweepResponse
} from '../../models';

export type DisclosureTier = 'essential' | 'optimized' | 'expert';

/** Simulators Tab 3: Optimization Lab (remuneration mix, mobility, May/CSE, benefits, savings, expert levers, sweep chart). */
@Component({
  selector: 'app-simulator-lab-tab',
  imports: [
    DecimalPipe,
    FormsModule,
    MatButtonModule,
    MatButtonToggleModule,
    MatCardModule,
    MatCheckboxModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    MatSelectModule,
    MatSliderModule,
    MatTooltipModule,
    TranslateModule
  ],
  changeDetection: ChangeDetectionStrategy.Eager,
  styleUrls: ['./simulators.component.scss'],
  template: `
    <div class="tab-panel" data-sim-tab-lab>
      <div class="lab-controls-bar">
        <div class="toolbar-actions">
          <mat-form-field appearance="outline" subscriptSizing="dynamic" class="status-select">
            <mat-label>{{ 'simulators.lab.status' | translate }}</mat-label>
            <mat-select [(ngModel)]="input.status" (selectionChange)="runLab.emit()" data-sim-lab-status>
              @for (st of allStatuses; track st) {
                <mat-option [value]="st">{{ 'simulators.statuses.' + st | translate }}</mat-option>
              }
            </mat-select>
          </mat-form-field>

          <mat-button-toggle-group [ngModel]="disclosureTier" (ngModelChange)="disclosureTierChange.emit($event)" [attr.aria-label]="'simulators.lab.tier' | translate">
            <mat-button-toggle value="essential">{{ 'simulators.lab.tiers.essential' | translate }}</mat-button-toggle>
            <mat-button-toggle value="optimized">{{ 'simulators.lab.tiers.optimized' | translate }}</mat-button-toggle>
            <mat-button-toggle value="expert">{{ 'simulators.lab.tiers.expert' | translate }}</mat-button-toggle>
          </mat-button-toggle-group>
        </div>

        <div class="toolbar-actions">
          <mat-form-field appearance="outline" subscriptSizing="dynamic" class="objective-select">
            <mat-label>{{ 'simulators.lab.objective' | translate }}</mat-label>
            <mat-select [ngModel]="objective" (ngModelChange)="objectiveChange.emit($event)">
              @for (obj of objectives; track obj) {
                <mat-option [value]="obj">{{ 'simulators.objectives.' + obj | translate }}</mat-option>
              }
            </mat-select>
          </mat-form-field>

          <button mat-flat-button color="primary" type="button" (click)="runAutoOptimize.emit()" [disabled]="loadingLab" data-sim-auto-optimize>
            <mat-icon>auto_awesome</mat-icon>
            {{ 'simulators.lab.autoOptimize' | translate }}
          </button>
          <button mat-stroked-button type="button" (click)="runLab.emit()" [disabled]="loadingLab">
            <mat-icon>play_arrow</mat-icon>
            {{ 'simulators.recompute' | translate }}
          </button>
        </div>
      </div>

      @if (optimizeResult; as opt) {
        <mat-card class="optimize-banner" data-sim-optimize-banner>
          <mat-card-content>
            <mat-icon aria-hidden="true">auto_awesome</mat-icon>
            <span>
              {{ 'simulators.lab.optimizeSummary' | translate: {
                salaryPct: (opt.optimalSalaryShare * 100 | number:'1.0-0'),
                mode: ((opt.optimalBaremeDividends ? 'simulators.lab.dividendBareme' : 'simulators.lab.dividendPfu') | translate),
                gain: (opt.wealthGainAnnual | number:'1.0-0')
              } }}
            </span>
          </mat-card-content>
        </mat-card>
      }

      @if (labResult; as res) {
        <div class="kpi-strip">
          <mat-card class="kpi"><span class="k-label">{{ 'simulators.cols.netMonthly' | translate }}</span><strong class="k-val">{{ res.netImmediateCashMonthly | number:'1.0-0' }} €</strong></mat-card>
          <mat-card class="kpi"><span class="k-label">{{ 'simulators.cols.perksSavings' | translate }}</span><strong class="k-val">{{ (res.taxFreePerksAnnual + res.retirementAndSavingsAnnual) | number:'1.0-0' }} €</strong></mat-card>
          <mat-card class="kpi"><span class="k-label">{{ 'simulators.cols.retained' | translate }}</span><strong class="k-val">{{ res.retainedCompanyCashAnnual | number:'1.0-0' }} €</strong></mat-card>
          <mat-card class="kpi"><span class="k-label">{{ 'simulators.cols.totalWealth' | translate }}</span><strong class="k-val">{{ res.totalNetWealthAnnual | number:'1.0-0' }} €</strong></mat-card>
          <mat-card class="kpi"><span class="k-label">{{ 'simulators.cols.retention' | translate }}</span><strong class="k-val">{{ res.effectiveRetentionPercent | number:'1.1-1' }} %</strong></mat-card>
        </div>
      }

      <div class="levers-grid">
        <mat-card>
          <mat-card-header><mat-card-title>{{ 'simulators.lab.cards.remuneration' | translate }}</mat-card-title></mat-card-header>
          <mat-card-content class="form-stack">
            <div class="label-with-tip">
              <label class="slider-label" for="sim-salary-share">
                {{ 'simulators.lab.salaryShare' | translate }}: <strong>{{ (input.remuneration.salaryShare * 100) | number:'1.0-1' }} %</strong>
              </label>
              <button mat-icon-button type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.salaryShare' | translate"
                [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.lab.salaryShare' | translate)"
                data-sim-tip="salaryShare"><mat-icon>info_outline</mat-icon></button>
            </div>
            <mat-slider min="0" max="1" step="0.01"><input id="sim-salary-share" matSliderThumb (ngModelChange)="recompute.emit()" [(ngModel)]="input.remuneration.salaryShare" autocomplete="off" [attr.aria-label]="'simulators.lab.salaryShare' | translate"></mat-slider>
            <div class="presets-chips">
              <button mat-stroked-button type="button" class="preset-chip" (click)="sweetSpot.emit(0)">{{ 'simulators.lab.sweetSpots.zero' | translate }}</button>
              <button mat-stroked-button type="button" class="preset-chip" (click)="sweetSpot.emit(7212)">{{ 'simulators.lab.sweetSpots.fourQuarters' | translate }}</button>
              <button mat-stroked-button type="button" class="preset-chip" (click)="sweetSpot.emit(9612)">{{ 'simulators.lab.sweetSpots.noPuma' | translate }}</button>
              <button mat-stroked-button type="button" class="preset-chip" (click)="sweetSpot.emit(36045)">{{ 'simulators.lab.sweetSpots.maxAcre' | translate }}</button>
            </div>
            <div class="check-with-tip">
              <mat-checkbox (ngModelChange)="recompute.emit()" [(ngModel)]="input.remuneration.distributeDividends">{{ 'simulators.lab.distributeDividends' | translate }}</mat-checkbox>
              <button mat-icon-button type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.distributeDividends' | translate"
                [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.lab.distributeDividends' | translate)"
                data-sim-tip="distributeDividends"><mat-icon>info_outline</mat-icon></button>
            </div>
            <mat-form-field appearance="outline" subscriptSizing="dynamic">
              <mat-label>{{ 'simulators.lab.dividendMode' | translate }}</mat-label>
              <mat-select [(ngModel)]="input.remuneration.preferBaremeForDividends" (selectionChange)="runLab.emit()">
                <mat-option [value]="null">{{ 'simulators.lab.dividendAuto' | translate }}</mat-option>
                <mat-option [value]="false">{{ 'simulators.lab.dividendPfu' | translate }}</mat-option>
                <mat-option [value]="true">{{ 'simulators.lab.dividendBareme' | translate }}</mat-option>
              </mat-select>
              <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.dividendMode' | translate"
                [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.lab.dividendMode' | translate)"
                (click)="$event.stopPropagation()" data-sim-tip="dividendMode"><mat-icon>info_outline</mat-icon></button>
            </mat-form-field>
            <div class="two-col">
              <mat-form-field appearance="outline" subscriptSizing="dynamic">
                <mat-label>{{ 'simulators.lab.shareCapital' | translate }}</mat-label>
                <input matInput type="number" min="1" (ngModelChange)="recompute.emit()" [(ngModel)]="input.remuneration.shareCapital" autocomplete="off">
                <span matTextSuffix>€</span>
                <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.shareCapital' | translate"
                  [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.lab.shareCapital' | translate)"
                  (click)="$event.stopPropagation()" data-sim-tip="shareCapital"><mat-icon>info_outline</mat-icon></button>
              </mat-form-field>
              <mat-form-field appearance="outline" subscriptSizing="dynamic">
                <mat-label>{{ 'simulators.lab.ccaBalance' | translate }}</mat-label>
                <input matInput type="number" min="0" step="1000" (ngModelChange)="recompute.emit()" [(ngModel)]="input.remuneration.ccaBalance" autocomplete="off">
                <span matTextSuffix>€</span>
                <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.ccaBalance' | translate"
                  [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.lab.ccaBalance' | translate)"
                  (click)="$event.stopPropagation()" data-sim-tip="ccaBalance"><mat-icon>info_outline</mat-icon></button>
              </mat-form-field>
            </div>
            <div class="two-col">
              <mat-form-field appearance="outline" subscriptSizing="dynamic">
                <mat-label>{{ 'simulators.lab.ccaRate' | translate }}</mat-label>
                <input matInput type="number" min="0" max="10" step="0.25" (ngModelChange)="recompute.emit()" [(ngModel)]="input.remuneration.ccaInterestRate" autocomplete="off">
                <span matTextSuffix>%</span>
                <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.ccaRate' | translate"
                  [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.lab.ccaRate' | translate)"
                  (click)="$event.stopPropagation()" data-sim-tip="ccaRate"><mat-icon>info_outline</mat-icon></button>
              </mat-form-field>
              <mat-form-field appearance="outline" subscriptSizing="dynamic">
                <mat-label>{{ 'simulators.lab.accidentRate' | translate }}</mat-label>
                <input matInput type="number" min="0" max="10" step="0.1" (ngModelChange)="recompute.emit()" [(ngModel)]="input.remuneration.accidentWorkRate" autocomplete="off">
                <span matTextSuffix>%</span>
                <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.accidentRate' | translate"
                  [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.lab.accidentRate' | translate)"
                  (click)="$event.stopPropagation()" data-sim-tip="accidentRate"><mat-icon>info_outline</mat-icon></button>
              </mat-form-field>
            </div>
            <mat-form-field appearance="outline" subscriptSizing="dynamic">
              <mat-label>{{ 'simulators.lab.portageFeeRate' | translate }}</mat-label>
              <input matInput type="number" min="0" max="20" step="0.5" (ngModelChange)="recompute.emit()" [(ngModel)]="input.remuneration.portageFeeRate" autocomplete="off">
              <span matTextSuffix>%</span>
              <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.portageFeeRate' | translate"
                [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.lab.portageFeeRate' | translate)"
                (click)="$event.stopPropagation()" data-sim-tip="portageFeeRate"><mat-icon>info_outline</mat-icon></button>
            </mat-form-field>
            <div class="check-with-tip">
              <mat-checkbox (ngModelChange)="recompute.emit()" [(ngModel)]="input.remuneration.hasEmployee">{{ 'simulators.lab.hasEmployee' | translate }}</mat-checkbox>
              <button mat-icon-button type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.hasEmployee' | translate"
                [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.lab.hasEmployee' | translate)"
                data-sim-tip="hasEmployee"><mat-icon>info_outline</mat-icon></button>
            </div>
            @if (input.remuneration.hasEmployee) {
              <mat-form-field appearance="outline" subscriptSizing="dynamic">
                <mat-label>{{ 'simulators.lab.employeeGross' | translate }}</mat-label>
                <input matInput type="number" min="0" step="500" (ngModelChange)="recompute.emit()" [(ngModel)]="input.remuneration.employeeAnnualGross" autocomplete="off">
                <span matTextSuffix>€</span>
              </mat-form-field>
            }
          </mat-card-content>
        </mat-card>

        <mat-card>
          <mat-card-header><mat-card-title>{{ 'simulators.lab.cards.mobility' | translate }}</mat-card-title></mat-card-header>
          <mat-card-content class="form-stack">
            <div class="two-col">
              <mat-form-field appearance="outline" subscriptSizing="dynamic">
                <mat-label>{{ 'simulators.lab.kmPerYear' | translate }}</mat-label>
                <input matInput type="number" min="0" step="500" (ngModelChange)="recompute.emit()" [(ngModel)]="input.expenses.kmPerYear" autocomplete="off">
                <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.kmPerYear' | translate"
                  [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.lab.kmPerYear' | translate)"
                  (click)="$event.stopPropagation()" data-sim-tip="kmPerYear"><mat-icon>info_outline</mat-icon></button>
              </mat-form-field>
              <mat-form-field appearance="outline" subscriptSizing="dynamic">
                <mat-label>{{ 'simulators.lab.horsepower' | translate }}</mat-label>
                <input matInput type="number" min="3" max="10" (ngModelChange)="recompute.emit()" [(ngModel)]="input.expenses.vehicleHorsepower" autocomplete="off">
              </mat-form-field>
            </div>
            <mat-checkbox (ngModelChange)="recompute.emit()" [(ngModel)]="input.expenses.vehicleElectric">{{ 'simulators.lab.vehicleElectric' | translate }}</mat-checkbox>
            <mat-form-field appearance="outline" subscriptSizing="dynamic">
              <mat-label>{{ 'simulators.lab.companyBike' | translate }}</mat-label>
              <input matInput type="number" min="0" step="100" (ngModelChange)="recompute.emit()" [(ngModel)]="input.expenses.companyBikeLeaseAnnual" autocomplete="off">
              <span matTextSuffix>€</span>
              <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.companyBike' | translate"
                [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.lab.companyBike' | translate)"
                (click)="$event.stopPropagation()" data-sim-tip="companyBike"><mat-icon>info_outline</mat-icon></button>
            </mat-form-field>
            <div class="two-col">
              <mat-form-field appearance="outline" subscriptSizing="dynamic">
                <mat-label>{{ 'simulators.lab.gdDays' | translate }}</mat-label>
                <input matInput type="number" min="0" max="250" (ngModelChange)="recompute.emit()" [(ngModel)]="input.expenses.grandDeplacementDays" autocomplete="off">
                <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.grandDeplacement' | translate"
                  [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.lab.gdDays' | translate)"
                  (click)="$event.stopPropagation()" data-sim-tip="grandDeplacement"><mat-icon>info_outline</mat-icon></button>
              </mat-form-field>
              <mat-form-field appearance="outline" subscriptSizing="dynamic">
                <mat-label>{{ 'simulators.lab.mealAloneDays' | translate }}</mat-label>
                <input matInput type="number" min="0" max="250" (ngModelChange)="recompute.emit()" [(ngModel)]="input.expenses.mealAloneDays" autocomplete="off">
                <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.soloMealDays' | translate"
                  [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.lab.mealAloneDays' | translate)"
                  (click)="$event.stopPropagation()" data-sim-tip="mealAloneDays"><mat-icon>info_outline</mat-icon></button>
              </mat-form-field>
            </div>
            <mat-checkbox (ngModelChange)="recompute.emit()" [(ngModel)]="input.expenses.grandDeplacementParis">{{ 'simulators.lab.gdParis' | translate }}</mat-checkbox>
          </mat-card-content>
        </mat-card>

        <mat-card data-sim-may-card>
          <mat-card-header>
            <mat-card-title class="card-title-with-tip">
              <span>{{ 'simulators.lab.cards.may' | translate }}</span>
              <button mat-icon-button type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.mayCse' | translate"
                [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.lab.cards.may' | translate)"
                data-sim-tip="mayCard"><mat-icon>info_outline</mat-icon></button>
            </mat-card-title>
          </mat-card-header>
          <mat-card-content class="form-stack">
            <span class="badge-chip" [class.cash]="isMayEligible" [class.sev-warning]="!isMayEligible" data-sim-may-eligibility>
              <mat-icon aria-hidden="true">{{ isMayEligible ? 'check_circle' : 'warning' }}</mat-icon>
              {{ (isMayEligible ? 'simulators.lab.mayEligible' : 'simulators.lab.mayRequiresStaff') | translate }}
            </span>
            <div class="two-col">
              <mat-form-field appearance="outline" subscriptSizing="dynamic">
                <mat-label>{{ 'simulators.lab.mayBudget' | translate }}</mat-label>
                <input matInput type="number" min="0" step="250" [(ngModel)]="input.optimizations.mayBudgetAnnual" (ngModelChange)="mayBudgetChange.emit($event)" autocomplete="off" data-sim-may-budget>
                <span matTextSuffix>{{ 'common.eurPerYear' | translate }}</span>
                <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.mayBudget' | translate"
                  [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.lab.mayBudget' | translate)"
                  (click)="$event.stopPropagation()" data-sim-tip="mayBudget"><mat-icon>info_outline</mat-icon></button>
              </mat-form-field>
              <mat-form-field appearance="outline" subscriptSizing="dynamic">
                <mat-label>{{ 'simulators.lab.maySaas' | translate }}</mat-label>
                <input matInput type="number" min="0" step="5" (ngModelChange)="recompute.emit()" [(ngModel)]="input.optimizations.maySaasMonthly" autocomplete="off" data-sim-may-saas>
                <span matTextSuffix>{{ 'common.eurPerMonth' | translate }}</span>
              </mat-form-field>
            </div>
            <div class="presets-chips" role="group" [attr.aria-label]="'simulators.lab.mayBudget' | translate">
              <button mat-stroked-button type="button" class="preset-chip" (click)="mayBudgetChange.emit(0)">{{ 0 | number:'1.0-0' }} €</button>
              <button mat-stroked-button type="button" class="preset-chip" (click)="mayBudgetChange.emit(1500)">{{ 1500 | number:'1.0-0' }} €</button>
              <button mat-stroked-button type="button" class="preset-chip" (click)="mayBudgetChange.emit(3000)">{{ 3000 | number:'1.0-0' }} €</button>
              <button mat-stroked-button type="button" class="preset-chip" (click)="mayBudgetChange.emit(5000)">{{ 5000 | number:'1.0-0' }} €</button>
            </div>
            <div class="check-with-tip">
              <mat-checkbox (ngModelChange)="recompute.emit()" [(ngModel)]="input.optimizations.mayCseEnabled">{{ 'simulators.lab.mayCse' | translate }}</mat-checkbox>
            </div>
            @if (input.optimizations.mayCseEnabled || input.optimizations.mayBudgetAnnual > 0) {
              <div class="two-col">
                <mat-form-field appearance="outline" subscriptSizing="dynamic">
                  <mat-label>{{ 'simulators.lab.giftEvents' | translate }}</mat-label>
                  <input matInput type="number" min="0" max="11" (ngModelChange)="recompute.emit()" [(ngModel)]="input.optimizations.chequesCadeauxEvents" autocomplete="off">
                  <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.giftEvents' | translate"
                    [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.lab.giftEvents' | translate)"
                    (click)="$event.stopPropagation()" data-sim-tip="giftEvents"><mat-icon>info_outline</mat-icon></button>
                </mat-form-field>
                <mat-form-field appearance="outline" subscriptSizing="dynamic">
                  <mat-label>{{ 'simulators.lab.trDays' | translate }}</mat-label>
                  <input matInput type="number" min="0" max="230" (ngModelChange)="recompute.emit()" [(ngModel)]="input.optimizations.titresRestaurantDays" autocomplete="off">
                  <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.trDays' | translate"
                    [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.lab.trDays' | translate)"
                    (click)="$event.stopPropagation()" data-sim-tip="trDays"><mat-icon>info_outline</mat-icon></button>
                </mat-form-field>
              </div>
              <mat-form-field appearance="outline" subscriptSizing="dynamic">
                <mat-label>{{ 'simulators.lab.cultureVouchers' | translate }}</mat-label>
                <input matInput type="number" min="0" step="50" (ngModelChange)="recompute.emit()" [(ngModel)]="input.optimizations.chequesCultureAnnual" autocomplete="off">
                <span matTextSuffix>€</span>
                <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.cultureVouchers' | translate"
                  [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.lab.cultureVouchers' | translate)"
                  (click)="$event.stopPropagation()" data-sim-tip="cultureVouchers"><mat-icon>info_outline</mat-icon></button>
              </mat-form-field>
            }
          </mat-card-content>
        </mat-card>

        @if (disclosureTier === 'optimized' || disclosureTier === 'expert') {
          <mat-card>
            <mat-card-header><mat-card-title>{{ 'simulators.lab.cards.benefits' | translate }}</mat-card-title></mat-card-header>
            <mat-card-content class="form-stack">
              <div class="two-col">
                <mat-form-field appearance="outline" subscriptSizing="dynamic">
                  <mat-label>{{ 'simulators.lab.cesu' | translate }}</mat-label>
                  <input matInput type="number" min="0" max="2591" (ngModelChange)="recompute.emit()" [(ngModel)]="input.optimizations.cesuAnnual" autocomplete="off">
                  <span matTextSuffix>€</span>
                  <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.cesu' | translate"
                    [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.lab.cesu' | translate)"
                    (click)="$event.stopPropagation()" data-sim-tip="cesu"><mat-icon>info_outline</mat-icon></button>
                </mat-form-field>
                <mat-form-field appearance="outline" subscriptSizing="dynamic">
                  <mat-label>{{ 'simulators.lab.ancv' | translate }}</mat-label>
                  <input matInput type="number" min="0" max="1867" (ngModelChange)="recompute.emit()" [(ngModel)]="input.optimizations.ancvAnnual" autocomplete="off">
                  <span matTextSuffix>€</span>
                  <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.ancv' | translate"
                    [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.lab.ancv' | translate)"
                    (click)="$event.stopPropagation()" data-sim-tip="ancv"><mat-icon>info_outline</mat-icon></button>
                </mat-form-field>
              </div>
              <div class="two-col">
                <mat-form-field appearance="outline" subscriptSizing="dynamic">
                  <mat-label>{{ 'simulators.lab.fmd' | translate }}</mat-label>
                  <input matInput type="number" min="0" max="900" (ngModelChange)="recompute.emit()" [(ngModel)]="input.optimizations.fmdAnnual" autocomplete="off">
                  <span matTextSuffix>€</span>
                  <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.fmd' | translate"
                    [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.lab.fmd' | translate)"
                    (click)="$event.stopPropagation()" data-sim-tip="fmd"><mat-icon>info_outline</mat-icon></button>
                </mat-form-field>
                <mat-form-field appearance="outline" subscriptSizing="dynamic">
                  <mat-label>{{ 'simulators.lab.remoteDays' | translate }}</mat-label>
                  <input matInput type="number" min="0" max="5" (ngModelChange)="recompute.emit()" [(ngModel)]="input.optimizations.remoteDaysPerWeek" autocomplete="off">
                  <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.remoteDays' | translate"
                    [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.lab.remoteDays' | translate)"
                    (click)="$event.stopPropagation()" data-sim-tip="remoteDays"><mat-icon>info_outline</mat-icon></button>
                </mat-form-field>
              </div>
              <mat-form-field appearance="outline" subscriptSizing="dynamic">
                <mat-label>{{ 'simulators.lab.transitPass' | translate }}</mat-label>
                <input matInput type="number" min="0" step="100" (ngModelChange)="recompute.emit()" [(ngModel)]="input.optimizations.transitPassAnnual" autocomplete="off">
                <span matTextSuffix>€</span>
                <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.transitPass' | translate"
                  [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.lab.transitPass' | translate)"
                  (click)="$event.stopPropagation()" data-sim-tip="transitPass"><mat-icon>info_outline</mat-icon></button>
              </mat-form-field>
              <mat-form-field appearance="outline" subscriptSizing="dynamic">
                <mat-label>{{ 'simulators.lab.creche' | translate }}</mat-label>
                <input matInput type="number" min="0" step="500" (ngModelChange)="recompute.emit()" [(ngModel)]="input.optimizations.crecheAnnual" autocomplete="off">
                <span matTextSuffix>€</span>
                <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.creche' | translate"
                  [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.lab.creche' | translate)"
                  (click)="$event.stopPropagation()" data-sim-tip="creche"><mat-icon>info_outline</mat-icon></button>
              </mat-form-field>
            </mat-card-content>
          </mat-card>

          <mat-card>
            <mat-card-header><mat-card-title>{{ 'simulators.lab.cards.savings' | translate }}</mat-card-title></mat-card-header>
            <mat-card-content class="form-stack">
              <div class="two-col">
                <mat-form-field appearance="outline" subscriptSizing="dynamic">
                  <mat-label>{{ 'simulators.lab.pee' | translate }}</mat-label>
                  <input matInput type="number" min="0" step="200" (ngModelChange)="recompute.emit()" [(ngModel)]="input.optimizations.peeEmployerAbondement" autocomplete="off">
                  <span matTextSuffix>€</span>
                  <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.pee' | translate"
                    [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.lab.pee' | translate)"
                    (click)="$event.stopPropagation()" data-sim-tip="pee"><mat-icon>info_outline</mat-icon></button>
                </mat-form-field>
                <mat-form-field appearance="outline" subscriptSizing="dynamic">
                  <mat-label>{{ 'simulators.lab.percol' | translate }}</mat-label>
                  <input matInput type="number" min="0" step="200" (ngModelChange)="recompute.emit()" [(ngModel)]="input.optimizations.percolEmployerAbondement" autocomplete="off">
                  <span matTextSuffix>€</span>
                  <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.percol' | translate"
                    [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.lab.percol' | translate)"
                    (click)="$event.stopPropagation()" data-sim-tip="percol"><mat-icon>info_outline</mat-icon></button>
                </mat-form-field>
              </div>
              <div class="two-col">
                <mat-form-field appearance="outline" subscriptSizing="dynamic">
                  <mat-label>{{ 'simulators.lab.interessement' | translate }}</mat-label>
                  <input matInput type="number" min="0" step="500" (ngModelChange)="recompute.emit()" [(ngModel)]="input.optimizations.interessementAmount" autocomplete="off">
                  <span matTextSuffix>€</span>
                  <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.interessement' | translate"
                    [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.lab.interessement' | translate)"
                    (click)="$event.stopPropagation()" data-sim-tip="interessement"><mat-icon>info_outline</mat-icon></button>
                </mat-form-field>
                <mat-form-field appearance="outline" subscriptSizing="dynamic">
                  <mat-label>{{ 'simulators.lab.perIn' | translate }}</mat-label>
                  <input matInput type="number" min="0" step="500" (ngModelChange)="recompute.emit()" [(ngModel)]="input.optimizations.perIndividuelContribution" autocomplete="off">
                  <span matTextSuffix>€</span>
                  <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.perIn' | translate"
                    [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.lab.perIn' | translate)"
                    (click)="$event.stopPropagation()" data-sim-tip="perIn"><mat-icon>info_outline</mat-icon></button>
                </mat-form-field>
              </div>
              <div class="two-col">
                <mat-form-field appearance="outline" subscriptSizing="dynamic">
                  <mat-label>{{ 'simulators.lab.perMadelin' | translate }}</mat-label>
                  <input matInput type="number" min="0" step="500" (ngModelChange)="recompute.emit()" [(ngModel)]="input.optimizations.perMadelinContribution" autocomplete="off">
                  <span matTextSuffix>€</span>
                  <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.perMadelin' | translate"
                    [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.lab.perMadelin' | translate)"
                    (click)="$event.stopPropagation()" data-sim-tip="perMadelin"><mat-icon>info_outline</mat-icon></button>
                </mat-form-field>
                <mat-form-field appearance="outline" subscriptSizing="dynamic">
                  <mat-label>{{ 'simulators.lab.perCarryForward' | translate }}</mat-label>
                  <input matInput type="number" min="0" step="1000" (ngModelChange)="recompute.emit()" [(ngModel)]="input.optimizations.perUnusedCarryForward" autocomplete="off">
                  <span matTextSuffix>€</span>
                  <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.perCarryForward' | translate"
                    [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.lab.perCarryForward' | translate)"
                    (click)="$event.stopPropagation()" data-sim-tip="perCarryForward"><mat-icon>info_outline</mat-icon></button>
                </mat-form-field>
              </div>
              <mat-form-field appearance="outline" subscriptSizing="dynamic">
                <mat-label>{{ 'simulators.lab.ppv' | translate }}</mat-label>
                <input matInput type="number" min="0" max="6000" step="500" (ngModelChange)="recompute.emit()" [(ngModel)]="input.optimizations.ppvAmount" autocomplete="off">
                <span matTextSuffix>€</span>
                <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.ppv' | translate"
                  [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.lab.ppv' | translate)"
                  (click)="$event.stopPropagation()" data-sim-tip="ppv"><mat-icon>info_outline</mat-icon></button>
              </mat-form-field>
              <div class="two-col">
                <mat-form-field appearance="outline" subscriptSizing="dynamic">
                  <mat-label>{{ 'simulators.lab.madelin' | translate }}</mat-label>
                  <input matInput type="number" min="0" step="200" (ngModelChange)="recompute.emit()" [(ngModel)]="input.optimizations.madelinMutuellePrevoyance" autocomplete="off">
                  <span matTextSuffix>€</span>
                  <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.madelin' | translate"
                    [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.lab.madelin' | translate)"
                    (click)="$event.stopPropagation()" data-sim-tip="madelin"><mat-icon>info_outline</mat-icon></button>
                </mat-form-field>
                <mat-form-field appearance="outline" subscriptSizing="dynamic">
                  <mat-label>{{ 'simulators.lab.vplrQuarters' | translate }}</mat-label>
                  <input matInput type="number" min="0" max="12" (ngModelChange)="recompute.emit()" [(ngModel)]="input.optimizations.rachatTrimestresCount" autocomplete="off">
                  <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.vplrQuarters' | translate"
                    [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.lab.vplrQuarters' | translate)"
                    (click)="$event.stopPropagation()" data-sim-tip="vplrQuarters"><mat-icon>info_outline</mat-icon></button>
                </mat-form-field>
              </div>
            </mat-card-content>
          </mat-card>
        }

        @if (disclosureTier === 'expert') {
          <mat-card>
            <mat-card-header><mat-card-title>{{ 'simulators.lab.cards.expert' | translate }}</mat-card-title></mat-card-header>
            <mat-card-content class="form-stack">
              <div class="two-col">
                <mat-form-field appearance="outline" subscriptSizing="dynamic">
                  <mat-label>{{ 'simulators.lab.art' | translate }}</mat-label>
                  <input matInput type="number" min="0" step="500" (ngModelChange)="recompute.emit()" [(ngModel)]="input.optimizations.artPurchaseAnnual" autocomplete="off">
                  <span matTextSuffix>€</span>
                  <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.art' | translate"
                    [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.lab.art' | translate)"
                    (click)="$event.stopPropagation()" data-sim-tip="art"><mat-icon>info_outline</mat-icon></button>
                </mat-form-field>
                <mat-form-field appearance="outline" subscriptSizing="dynamic">
                  <mat-label>{{ 'simulators.lab.mecenat' | translate }}</mat-label>
                  <input matInput type="number" min="0" step="500" (ngModelChange)="recompute.emit()" [(ngModel)]="input.optimizations.mecenatAnnual" autocomplete="off">
                  <span matTextSuffix>€</span>
                  <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.mecenat' | translate"
                    [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.lab.mecenat' | translate)"
                    (click)="$event.stopPropagation()" data-sim-tip="mecenat"><mat-icon>info_outline</mat-icon></button>
                </mat-form-field>
              </div>
              <div class="two-col">
                <mat-form-field appearance="outline" subscriptSizing="dynamic">
                  <mat-label>{{ 'simulators.lab.cir' | translate }}</mat-label>
                  <input matInput type="number" min="0" step="1000" (ngModelChange)="recompute.emit()" [(ngModel)]="input.optimizations.cirEligibleExpenses" autocomplete="off">
                  <span matTextSuffix>€</span>
                  <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.cir' | translate"
                    [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.lab.cir' | translate)"
                    (click)="$event.stopPropagation()" data-sim-tip="cir"><mat-icon>info_outline</mat-icon></button>
                </mat-form-field>
                <mat-form-field appearance="outline" subscriptSizing="dynamic">
                  <mat-label>{{ 'simulators.lab.cii' | translate }}</mat-label>
                  <input matInput type="number" min="0" step="1000" (ngModelChange)="recompute.emit()" [(ngModel)]="input.optimizations.ciiEligibleExpenses" autocomplete="off">
                  <span matTextSuffix>€</span>
                  <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.cii' | translate"
                    [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.lab.cii' | translate)"
                    (click)="$event.stopPropagation()" data-sim-tip="cii"><mat-icon>info_outline</mat-icon></button>
                </mat-form-field>
              </div>
              <div class="two-col">
                <mat-form-field appearance="outline" subscriptSizing="dynamic">
                  <mat-label>{{ 'simulators.lab.trademarkRate' | translate }}</mat-label>
                  <input matInput type="number" min="0" max="15" step="0.5" (ngModelChange)="recompute.emit()" [(ngModel)]="input.optimizations.trademarkRoyaltyRate" autocomplete="off">
                  <span matTextSuffix>%</span>
                  <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.trademarkRate' | translate"
                    [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.lab.trademarkRate' | translate)"
                    (click)="$event.stopPropagation()" data-sim-tip="trademarkRate"><mat-icon>info_outline</mat-icon></button>
                </mat-form-field>
                <mat-form-field appearance="outline" subscriptSizing="dynamic">
                  <mat-label>{{ 'simulators.lab.ipBox' | translate }}</mat-label>
                  <input matInput type="number" min="0" step="1000" (ngModelChange)="recompute.emit()" [(ngModel)]="input.optimizations.ipBoxEligibleProfit" autocomplete="off">
                  <span matTextSuffix>€</span>
                  <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.ipBox' | translate"
                    [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.lab.ipBox' | translate)"
                    (click)="$event.stopPropagation()" data-sim-tip="ipBox"><mat-icon>info_outline</mat-icon></button>
                </mat-form-field>
              </div>
              <div class="two-col">
                <mat-form-field appearance="outline" subscriptSizing="dynamic">
                  <mat-label>{{ 'simulators.lab.personalNiches' | translate }}</mat-label>
                  <input matInput type="number" min="0" max="10000" step="500" (ngModelChange)="recompute.emit()" [(ngModel)]="input.optimizations.personalNichesAmount" autocomplete="off">
                  <span matTextSuffix>€</span>
                  <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.personalNiches' | translate"
                    [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.lab.personalNiches' | translate)"
                    (click)="$event.stopPropagation()" data-sim-tip="personalNiches"><mat-icon>info_outline</mat-icon></button>
                </mat-form-field>
                <mat-form-field appearance="outline" subscriptSizing="dynamic">
                  <mat-label>{{ 'simulators.lab.girardin' | translate }}</mat-label>
                  <input matInput type="number" min="0" step="1000" (ngModelChange)="recompute.emit()" [(ngModel)]="input.optimizations.girardinAmount" autocomplete="off">
                  <span matTextSuffix>€</span>
                  <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.girardin' | translate"
                    [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.lab.girardin' | translate)"
                    (click)="$event.stopPropagation()" data-sim-tip="girardin"><mat-icon>info_outline</mat-icon></button>
                </mat-form-field>
              </div>
              <div class="two-col">
                <mat-form-field appearance="outline" subscriptSizing="dynamic">
                  <mat-label>{{ 'simulators.lab.donsPersonal' | translate }}</mat-label>
                  <input matInput type="number" min="0" step="100" (ngModelChange)="recompute.emit()" [(ngModel)]="input.optimizations.donsPersonalAmount" autocomplete="off">
                  <span matTextSuffix>€</span>
                  <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.donsPersonal' | translate"
                    [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.lab.donsPersonal' | translate)"
                    (click)="$event.stopPropagation()" data-sim-tip="donsPersonal"><mat-icon>info_outline</mat-icon></button>
                </mat-form-field>
                <mat-checkbox (ngModelChange)="recompute.emit()" [(ngModel)]="input.optimizations.donsColuche">{{ 'simulators.lab.donsColuche' | translate }}</mat-checkbox>
              </div>
            </mat-card-content>
          </mat-card>
        }
      </div>

      @if (sweepResult; as sw) {
        <mat-card class="chart-card" data-sim-sweep-card>
          <mat-card-header>
            <mat-card-title>{{ 'simulators.lab.sweepTitle' | translate }}</mat-card-title>
            <mat-card-subtitle>{{ 'simulators.lab.sweepSubtitle' | translate }}</mat-card-subtitle>
            <button mat-stroked-button type="button" (click)="runSweep.emit()" [disabled]="loadingSweep">
              <mat-icon>refresh</mat-icon>
              {{ 'simulators.lab.sweepLoad' | translate }}
            </button>
          </mat-card-header>
          <mat-card-content>
            <div class="chart-legend crossover-legend">
              <span><i class="dot perks"></i>{{ 'simulators.cols.totalWealth' | translate }}</span>
              <span><i class="dot cash"></i>{{ 'simulators.cols.netCash' | translate }}</span>
              @for (m of sw.markers; track m.code) {
                <span class="badge-chip">{{ m.label }}: <strong>{{ m.salarySharePercent | number:'1.0-1' }} %</strong></span>
              }
            </div>
            <canvas #sweepChart class="compare-canvas" role="img" [attr.aria-label]="'simulators.lab.sweepTitle' | translate"></canvas>
          </mat-card-content>
        </mat-card>
      }

      @if (leversAnalysis; as la) {
        @if (la.recommendedLevers.length) {
          <mat-card class="deltas-card" data-sim-recommended-levers>
            <mat-card-header><mat-card-title>{{ 'simulators.lab.recommendedTitle' | translate }}</mat-card-title></mat-card-header>
            <mat-card-content>
              <ul class="deltas-list">
                @for (rec of la.recommendedLevers; track rec.code) {
                  <li>
                    <div>
                      <div class="lever-title-row">
                        <strong>{{ rec.label }}</strong>
                        <button mat-icon-button type="button" class="info-tip-btn" [matTooltip]="leverTooltipKey(rec.code) | translate"
                          [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + rec.label"
                          [attr.data-sim-lever-tip]="rec.code"><mat-icon>info_outline</mat-icon></button>
                      </div>
                      <span class="delta-note">{{ rec.rationale }} <span class="ref">({{ rec.reference }})</span></span>
                    </div>
                    <div class="lever-apply-cell">
                      <strong class="delta-gain">+{{ rec.estimatedNetGainAnnual | number:'1.0-0' }} {{ 'common.eurPerYear' | translate }}</strong>
                      <button mat-stroked-button color="primary" type="button" (click)="applyLever.emit(rec)" [attr.data-sim-apply-lever]="rec.code">
                        {{ 'simulators.lab.applyLever' | translate }}
                      </button>
                    </div>
                  </li>
                }
              </ul>
            </mat-card-content>
          </mat-card>
        }
        @if (la.activeLeverDeltas.length) {
          <mat-card class="deltas-card">
            <mat-card-header><mat-card-title>{{ 'simulators.lab.deltasTitle' | translate }}</mat-card-title></mat-card-header>
            <mat-card-content>
              <ul class="deltas-list">
                @for (d of la.activeLeverDeltas; track d.code) {
                  <li [class.ineligible]="!d.eligible">
                    <div>
                      <div class="lever-title-row">
                        <strong>{{ d.label }}</strong>
                        <button mat-icon-button type="button" class="info-tip-btn" [matTooltip]="leverTooltipKey(d.code) | translate"
                          [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + d.label"
                          [attr.data-sim-delta-tip]="d.code"><mat-icon>info_outline</mat-icon></button>
                      </div>
                      <span class="delta-note">{{ d.note }}</span>
                    </div>
                    <strong class="delta-gain">+{{ d.netGainAnnual | number:'1.0-0' }} {{ 'common.eurPerYear' | translate }}</strong>
                  </li>
                }
              </ul>
            </mat-card-content>
          </mat-card>
        }
      } @else if (labResult && labResult.optimizationDeltas.length) {
        <mat-card class="deltas-card">
          <mat-card-header><mat-card-title>{{ 'simulators.lab.deltasTitle' | translate }}</mat-card-title></mat-card-header>
          <mat-card-content>
            <ul class="deltas-list">
              @for (d of labResult.optimizationDeltas; track d.code) {
                <li [class.ineligible]="!d.eligible">
                  <div>
                    <div class="lever-title-row">
                      <strong>{{ d.label }}</strong>
                      <button mat-icon-button type="button" class="info-tip-btn" [matTooltip]="leverTooltipKey(d.code) | translate"
                        [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + d.label"
                        [attr.data-sim-delta-tip]="d.code"><mat-icon>info_outline</mat-icon></button>
                    </div>
                    <span class="delta-note">{{ d.note }}</span>
                  </div>
                  <strong class="delta-gain">+{{ d.netGainAnnual | number:'1.0-0' }} {{ 'common.eurPerYear' | translate }}</strong>
                </li>
              }
            </ul>
          </mat-card-content>
        </mat-card>
      }
    </div>
  `
})
export class SimulatorLabTabComponent {
  @ViewChild('sweepChart') sweepChartRef?: ElementRef<HTMLCanvasElement>;

  @Input({ required: true }) input!: SimulationInput;
  @Input({ required: true }) allStatuses: readonly LegalStatus[] = [];
  @Input({ required: true }) objectives: readonly OptimizationObjective[] = [];
  @Input() disclosureTier: DisclosureTier = 'essential';
  @Input() objective: OptimizationObjective = 'MAX_TOTAL_WEALTH';
  @Input() loadingLab = false;
  @Input() loadingSweep = false;
  @Input() isMayEligible = false;
  @Input() optimizeResult: OptimizeResponse | null = null;
  @Input() labResult: SimulationResult | null = null;
  @Input() sweepResult: SweepResponse | null = null;
  @Input() leversAnalysis: LeversAnalysis | null = null;
  @Input({ required: true }) leverTooltipKey!: (code: string) => string;

  @Output() readonly disclosureTierChange = new EventEmitter<DisclosureTier>();
  @Output() readonly objectiveChange = new EventEmitter<OptimizationObjective>();
  @Output() readonly runLab = new EventEmitter<void>();
  @Output() readonly runAutoOptimize = new EventEmitter<void>();
  @Output() readonly runSweep = new EventEmitter<void>();
  @Output() readonly recompute = new EventEmitter<void>();
  @Output() readonly sweetSpot = new EventEmitter<number>();
  @Output() readonly mayBudgetChange = new EventEmitter<number>();
  @Output() readonly applyLever = new EventEmitter<RecommendedLever>();
}
