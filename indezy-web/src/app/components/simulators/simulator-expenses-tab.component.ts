import { ChangeDetectionStrategy, Component, EventEmitter, Input, Output } from '@angular/core';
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
import { MatTooltipModule } from '@angular/material/tooltip';
import { TranslateModule } from '@ngx-translate/core';

import { ExpensesBreakdown, LegalStatus, SimulationInput, VehicleComparison } from '../../models';
import { VehicleType } from '../../models/expense.models';

export type ExpensePeriodMode = 'annual' | 'monthly';
export type NumericExpenseKey =
  | 'accountant'
  | 'bankAndInsurance'
  | 'cfe'
  | 'saasAndHardware'
  | 'telecomInternetAnnual'
  | 'officeAndCoworking'
  | 'travelAndMeals'
  | 'businessMealsAnnual'
  | 'hardwareUnder500Annual'
  | 'trainingAnnual'
  | 'subcontracting'
  | 'otherDeductible'
  | 'homeOfficeUtilitiesAnnual';

/** Simulators Tab 2: interactive deductible expenses, IK vs company vehicle comparator, and VAT/tax-funding KPIs. */
@Component({
  selector: 'app-simulator-expenses-tab',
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
    MatTooltipModule,
    TranslateModule
  ],
  changeDetection: ChangeDetectionStrategy.Eager,
  styleUrls: ['./simulators.component.scss'],
  template: `
    <div class="tab-panel" data-sim-tab-expenses>
      <div class="section-toolbar">
        <div class="toolbar-actions">
          <mat-form-field appearance="outline" subscriptSizing="dynamic">
            <mat-label>{{ 'simulators.lab.status' | translate }}</mat-label>
            <mat-select [(ngModel)]="input.status" (selectionChange)="runExpensesAndCompare.emit()">
              @for (st of allStatuses; track st) {
                <mat-option [value]="st">{{ 'simulators.statuses.' + st | translate }}</mat-option>
              }
            </mat-select>
          </mat-form-field>
          <mat-button-toggle-group [ngModel]="expensePeriodMode" (ngModelChange)="expensePeriodModeChange.emit($event)"
            [attr.aria-label]="'simulators.expenses.periodMode' | translate" data-sim-exp-period>
            <mat-button-toggle value="monthly">{{ 'simulators.expenses.monthly' | translate }}</mat-button-toggle>
            <mat-button-toggle value="annual">{{ 'simulators.expenses.annual' | translate }}</mat-button-toggle>
          </mat-button-toggle-group>
          <mat-checkbox [(ngModel)]="input.expenses.forceStatusOverhead" (ngModelChange)="runExpensesAndCompare.emit()">
            {{ 'simulators.expenses.forceOverhead' | translate }}
          </mat-checkbox>
        </div>
        <button mat-flat-button color="primary" type="button" (click)="runExpensesAndCompare.emit()" [disabled]="loadingExpenses" data-sim-run-expenses>
          <mat-icon>calculate</mat-icon>
          {{ 'simulators.recompute' | translate }}
        </button>
      </div>

      @if (expensesBreakdown; as expB) {
        <div class="kpi-strip" data-sim-expenses-summary>
          <mat-card class="kpi">
            <span class="k-label">{{ 'simulators.expenses.totalOperatingHt' | translate }}</span>
            <strong class="k-val">{{ expB.totalDeductibleHt | number:'1.0-0' }} €</strong>
          </mat-card>
          <mat-card class="kpi">
            <span class="k-label">{{ 'simulators.expenses.taxFreeReimb' | translate }}</span>
            <strong class="k-val">{{ expB.taxFreeReimbursementsTotal | number:'1.0-0' }} €</strong>
          </mat-card>
          @if (input.vatOptIn) {
            <mat-card class="kpi">
              <span class="k-label">{{ 'simulators.expenses.recoverableVat' | translate }}</span>
              <strong class="k-val">{{ expB.recoverableVatAnnual | number:'1.0-0' }} €</strong>
            </mat-card>
          } @else {
            <mat-card class="kpi sev-warning">
              <span class="k-label">{{ 'simulators.expenses.lostVatMicro' | translate }}</span>
              <strong class="k-val">{{ expB.lostVatInMicroAnnual | number:'1.0-0' }} €</strong>
            </mat-card>
          }
          <mat-card class="kpi">
            <span class="k-label">{{ 'simulators.expenses.taxSavings' | translate }}</span>
            <strong class="k-val positive-text">+{{ expB.estimatedTaxSavingsAnnual | number:'1.0-0' }} €</strong>
          </mat-card>
          <mat-card class="kpi">
            <span class="k-label">{{ 'simulators.expenses.realNetCost' | translate }}</span>
            <strong class="k-val">{{ expB.realNetPersonalCostAnnual | number:'1.0-0' }} €</strong>
            <span class="rhythm-hint">{{ 'simulators.expenses.taxFundedHint' | translate: { pct: (expB.taxFundedPercent | number:'1.0-0') } }}</span>
          </mat-card>
        </div>
      }

      <div class="levers-grid">
        <!-- 1. Meals & Restaurants -->
        <mat-card>
          <mat-card-header><mat-card-title>{{ 'simulators.expenses.cards.meals' | translate }}</mat-card-title></mat-card-header>
          <mat-card-content class="form-stack">
            <div class="two-col">
              <mat-form-field appearance="outline" subscriptSizing="dynamic">
                <mat-label>{{ 'simulators.expenses.soloMealDays' | translate }}</mat-label>
                <input matInput type="number" min="0" max="250" [(ngModel)]="input.expenses.mealAloneDays" (ngModelChange)="recompute.emit()" autocomplete="off" data-sim-exp-meal-days>
                <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.soloMealDays' | translate"
                  [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.expenses.soloMealDays' | translate)"
                  (click)="$event.stopPropagation()" data-sim-tip="expSoloMealDays"><mat-icon>info_outline</mat-icon></button>
              </mat-form-field>
              <mat-form-field appearance="outline" subscriptSizing="dynamic">
                <mat-label>{{ 'simulators.expenses.soloMealAvgTtc' | translate }}</mat-label>
                <input matInput type="number" min="0" max="50" step="0.5" [(ngModel)]="input.expenses.soloMealAvgTtc" (ngModelChange)="recompute.emit()" autocomplete="off">
                <span matTextSuffix>€</span>
              </mat-form-field>
            </div>
            <span class="rhythm-hint">{{ 'simulators.expenses.soloMealHint' | translate }}</span>
            <mat-form-field appearance="outline" subscriptSizing="dynamic">
              <mat-label>{{ 'simulators.expenses.businessMeals' | translate }}</mat-label>
              <input matInput type="number" min="0" step="50" [ngModel]="expVal('businessMealsAnnual')" (ngModelChange)="setExpVal('businessMealsAnnual', $event)" autocomplete="off" data-sim-exp-business-meals>
              <span matTextSuffix>{{ (expensePeriodMode === 'monthly' ? 'common.eurPerMonth' : 'common.eurPerYear') | translate }}</span>
              <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.businessMeals' | translate"
                [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.expenses.businessMeals' | translate)"
                (click)="$event.stopPropagation()" data-sim-tip="businessMeals"><mat-icon>info_outline</mat-icon></button>
            </mat-form-field>
          </mat-card-content>
        </mat-card>

        <!-- 2. IK & Company Vehicle + Live Comparator -->
        <mat-card>
          <mat-card-header><mat-card-title>{{ 'simulators.expenses.cards.mobility' | translate }}</mat-card-title></mat-card-header>
          <mat-card-content class="form-stack">
            <div class="two-col">
              <mat-form-field appearance="outline" subscriptSizing="dynamic">
                <mat-label>{{ 'simulators.expenses.vehicleType' | translate }}</mat-label>
                <mat-select [(ngModel)]="input.expenses.vehicleType" (selectionChange)="recompute.emit()">
                  @for (vt of vehicleTypes; track vt) {
                    <mat-option [value]="vt">{{ 'simulators.expenses.vehicleTypes.' + vt | translate }}</mat-option>
                  }
                </mat-select>
              </mat-form-field>
              <mat-form-field appearance="outline" subscriptSizing="dynamic">
                <mat-label>{{ 'simulators.lab.kmPerYear' | translate }}</mat-label>
                <input matInput type="number" min="0" step="500" [(ngModel)]="input.expenses.kmPerYear" (ngModelChange)="recompute.emit()" autocomplete="off" data-sim-exp-km>
                <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.kmPerYear' | translate"
                  [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.lab.kmPerYear' | translate)"
                  (click)="$event.stopPropagation()" data-sim-tip="expKmPerYear"><mat-icon>info_outline</mat-icon></button>
              </mat-form-field>
            </div>
            <div class="two-col">
              <mat-form-field appearance="outline" subscriptSizing="dynamic">
                <mat-label>{{ 'simulators.lab.horsepower' | translate }}</mat-label>
                <input matInput type="number" min="3" max="10" [(ngModel)]="input.expenses.vehicleHorsepower" (ngModelChange)="recompute.emit()" autocomplete="off">
              </mat-form-field>
              <mat-checkbox [(ngModel)]="input.expenses.vehicleElectric" (ngModelChange)="recompute.emit()">{{ 'simulators.lab.vehicleElectric' | translate }}</mat-checkbox>
            </div>
            <div class="two-col">
              <mat-form-field appearance="outline" subscriptSizing="dynamic">
                <mat-label>{{ 'simulators.expenses.companyVehicleCost' | translate }}</mat-label>
                <input matInput type="number" min="0" step="500" [(ngModel)]="input.expenses.companyVehicleAnnualCost" (ngModelChange)="recompute.emit()" autocomplete="off">
                <span matTextSuffix>€</span>
                <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.companyVehicle' | translate"
                  [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.expenses.companyVehicleCost' | translate)"
                  (click)="$event.stopPropagation()" data-sim-tip="companyVehicle"><mat-icon>info_outline</mat-icon></button>
              </mat-form-field>
              <mat-form-field appearance="outline" subscriptSizing="dynamic">
                <mat-label>{{ 'simulators.expenses.companyVehiclePrice' | translate }}</mat-label>
                <input matInput type="number" min="0" step="1000" [(ngModel)]="input.expenses.companyVehiclePurchasePrice" (ngModelChange)="recompute.emit()" autocomplete="off">
                <span matTextSuffix>€</span>
              </mat-form-field>
            </div>
            <div class="two-col">
              <mat-form-field appearance="outline" subscriptSizing="dynamic">
                <mat-label>{{ 'simulators.expenses.companyVehicleCo2' | translate }}</mat-label>
                <input matInput type="number" min="0" max="300" [(ngModel)]="input.expenses.companyVehicleCo2Grams" (ngModelChange)="recompute.emit()" autocomplete="off">
              </mat-form-field>
              <mat-form-field appearance="outline" subscriptSizing="dynamic">
                <mat-label>{{ 'simulators.lab.companyBike' | translate }}</mat-label>
                <input matInput type="number" min="0" step="100" [(ngModel)]="input.expenses.companyBikeLeaseAnnual" (ngModelChange)="recompute.emit()" autocomplete="off">
                <span matTextSuffix>€</span>
                <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.companyBike' | translate"
                  [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.lab.companyBike' | translate)"
                  (click)="$event.stopPropagation()" data-sim-tip="expCompanyBike"><mat-icon>info_outline</mat-icon></button>
              </mat-form-field>
            </div>
            <mat-checkbox [(ngModel)]="input.expenses.companyVehicleElectricEcoScore" (ngModelChange)="recompute.emit()">
              {{ 'simulators.expenses.companyVehicleEv' | translate }}
            </mat-checkbox>
            <button mat-stroked-button type="button" (click)="runVehicleCompare.emit()" [disabled]="loadingVehicle" data-sim-compare-vehicle>
              <mat-icon>directions_car</mat-icon>
              {{ 'simulators.expenses.compareVehicleBtn' | translate }}
            </button>
            @if (vehicleComparison; as vc) {
              <div class="mini-box positive" data-sim-vehicle-result>
                <span>{{ 'simulators.expenses.vehicleWinner' | translate }}: <strong>{{ (vc.recommended === 'IK' ? 'simulators.expenses.vehicleOptionIk' : 'simulators.expenses.vehicleOptionCompany') | translate }}</strong></span>
                <strong>{{ 'simulators.expenses.vehicleAdvantage' | translate: { amount: (vc.annualAdvantage | number:'1.0-0') } }}</strong>
                <small>{{ 'simulators.expenses.vehicleBreakdown' | translate: { ik: (vc.ikAnnualAmount | number:'1.0-0'), aen: (vc.companyVehicleTaxableAen | number:'1.0-0'), and: (vc.companyVehicleAndReintegration | number:'1.0-0'), tvs: (vc.companyVehicleTvs | number:'1.0-0') } }}</small>
              </div>
            }
          </mat-card-content>
        </mat-card>

        <!-- 3. Subscriptions, SaaS & Telecom -->
        <mat-card>
          <mat-card-header><mat-card-title>{{ 'simulators.expenses.cards.subscriptions' | translate }}</mat-card-title></mat-card-header>
          <mat-card-content class="form-stack">
            <mat-form-field appearance="outline" subscriptSizing="dynamic">
              <mat-label>{{ 'simulators.expenses.saas' | translate }}</mat-label>
              <input matInput type="number" min="0" step="50" [ngModel]="expVal('saasAndHardware')" (ngModelChange)="setExpVal('saasAndHardware', $event)" autocomplete="off">
              <span matTextSuffix>{{ (expensePeriodMode === 'monthly' ? 'common.eurPerMonth' : 'common.eurPerYear') | translate }}</span>
            </mat-form-field>
            <mat-form-field appearance="outline" subscriptSizing="dynamic">
              <mat-label>{{ 'simulators.expenses.telecom' | translate }}</mat-label>
              <input matInput type="number" min="0" step="10" [ngModel]="expVal('telecomInternetAnnual')" (ngModelChange)="setExpVal('telecomInternetAnnual', $event)" autocomplete="off">
              <span matTextSuffix>{{ (expensePeriodMode === 'monthly' ? 'common.eurPerMonth' : 'common.eurPerYear') | translate }}</span>
            </mat-form-field>
          </mat-card-content>
        </mat-card>

        <!-- 4. Hardware & Amortization -->
        <mat-card>
          <mat-card-header><mat-card-title>{{ 'simulators.expenses.cards.hardware' | translate }}</mat-card-title></mat-card-header>
          <mat-card-content class="form-stack">
            <mat-form-field appearance="outline" subscriptSizing="dynamic">
              <mat-label>{{ 'simulators.expenses.hwUnder500' | translate }}</mat-label>
              <input matInput type="number" min="0" step="50" [ngModel]="expVal('hardwareUnder500Annual')" (ngModelChange)="setExpVal('hardwareUnder500Annual', $event)" autocomplete="off">
              <span matTextSuffix>{{ (expensePeriodMode === 'monthly' ? 'common.eurPerMonth' : 'common.eurPerYear') | translate }}</span>
              <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.hwUnder500' | translate"
                [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.expenses.hwUnder500' | translate)"
                (click)="$event.stopPropagation()" data-sim-tip="hwUnder500"><mat-icon>info_outline</mat-icon></button>
            </mat-form-field>
            <div class="two-col">
              <mat-form-field appearance="outline" subscriptSizing="dynamic">
                <mat-label>{{ 'simulators.expenses.hwEquipment' | translate }}</mat-label>
                <input matInput type="number" min="0" step="250" [(ngModel)]="input.expenses.hardwareEquipmentPurchaseHt" (ngModelChange)="recompute.emit()" autocomplete="off" data-sim-exp-hardware>
                <span matTextSuffix>€</span>
                <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.hwEquipment' | translate"
                  [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.expenses.hwEquipment' | translate)"
                  (click)="$event.stopPropagation()" data-sim-tip="hwEquipment"><mat-icon>info_outline</mat-icon></button>
              </mat-form-field>
              <mat-form-field appearance="outline" subscriptSizing="dynamic">
                <mat-label>{{ 'simulators.expenses.hwYears' | translate }}</mat-label>
                <input matInput type="number" min="1" max="10" [(ngModel)]="input.expenses.hardwareAmortizationYears" (ngModelChange)="recompute.emit()" autocomplete="off">
              </mat-form-field>
            </div>
            @if (input.expenses.hardwareEquipmentPurchaseHt > 0) {
              <span class="rhythm-hint">{{ 'simulators.expenses.hwAmortPreview' | translate: { amount: (hardwareAmortPreview | number:'1.0-0') } }}</span>
            }
          </mat-card-content>
        </mat-card>

        <!-- 5. Structure, Banking, CFE & Insurance -->
        <mat-card>
          <mat-card-header><mat-card-title>{{ 'simulators.expenses.cards.structure' | translate }}</mat-card-title></mat-card-header>
          <mat-card-content class="form-stack">
            <div class="two-col">
              <mat-form-field appearance="outline" subscriptSizing="dynamic">
                <mat-label>{{ 'simulators.expenses.accountant' | translate }}</mat-label>
                <input matInput type="number" min="0" step="100" [ngModel]="expVal('accountant')" (ngModelChange)="setExpVal('accountant', $event)" autocomplete="off">
                <span matTextSuffix>{{ (expensePeriodMode === 'monthly' ? 'common.eurPerMonth' : 'common.eurPerYear') | translate }}</span>
              </mat-form-field>
              <mat-form-field appearance="outline" subscriptSizing="dynamic">
                <mat-label>{{ 'simulators.expenses.bankInsurance' | translate }}</mat-label>
                <input matInput type="number" min="0" step="50" [ngModel]="expVal('bankAndInsurance')" (ngModelChange)="setExpVal('bankAndInsurance', $event)" autocomplete="off">
                <span matTextSuffix>{{ (expensePeriodMode === 'monthly' ? 'common.eurPerMonth' : 'common.eurPerYear') | translate }}</span>
              </mat-form-field>
            </div>
            <div class="two-col">
              <mat-form-field appearance="outline" subscriptSizing="dynamic">
                <mat-label>{{ 'simulators.expenses.cfe' | translate }}</mat-label>
                <input matInput type="number" min="0" step="50" [(ngModel)]="input.expenses.cfe" (ngModelChange)="recompute.emit()" autocomplete="off">
                <span matTextSuffix>€</span>
              </mat-form-field>
              <mat-form-field appearance="outline" subscriptSizing="dynamic">
                <mat-label>{{ 'simulators.lab.madelin' | translate }}</mat-label>
                <input matInput type="number" min="0" step="200" [(ngModel)]="input.optimizations.madelinMutuellePrevoyance" (ngModelChange)="recompute.emit()" autocomplete="off">
                <span matTextSuffix>€</span>
              </mat-form-field>
            </div>
          </mat-card-content>
        </mat-card>

        <!-- 6. Office, Coworking & Home Office -->
        <mat-card>
          <mat-card-header><mat-card-title>{{ 'simulators.expenses.cards.office' | translate }}</mat-card-title></mat-card-header>
          <mat-card-content class="form-stack">
            <mat-form-field appearance="outline" subscriptSizing="dynamic">
              <mat-label>{{ 'simulators.expenses.coworking' | translate }}</mat-label>
              <input matInput type="number" min="0" step="50" [ngModel]="expVal('officeAndCoworking')" (ngModelChange)="setExpVal('officeAndCoworking', $event)" autocomplete="off">
              <span matTextSuffix>{{ (expensePeriodMode === 'monthly' ? 'common.eurPerMonth' : 'common.eurPerYear') | translate }}</span>
            </mat-form-field>
            <mat-form-field appearance="outline" subscriptSizing="dynamic">
              <mat-label>{{ 'simulators.expenses.homeUtils' | translate }}</mat-label>
              <input matInput type="number" min="0" step="50" [ngModel]="expVal('homeOfficeUtilitiesAnnual')" (ngModelChange)="setExpVal('homeOfficeUtilitiesAnnual', $event)" autocomplete="off">
              <span matTextSuffix>{{ (expensePeriodMode === 'monthly' ? 'common.eurPerMonth' : 'common.eurPerYear') | translate }}</span>
              <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.homeUtils' | translate"
                [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.expenses.homeUtils' | translate)"
                (click)="$event.stopPropagation()" data-sim-tip="homeUtils"><mat-icon>info_outline</mat-icon></button>
            </mat-form-field>
            <mat-form-field appearance="outline" subscriptSizing="dynamic">
              <mat-label>{{ 'simulators.expenses.homeRent' | translate }}</mat-label>
              <input matInput type="number" min="0" step="50" [(ngModel)]="input.expenses.homeOfficeRentMonthly" (ngModelChange)="recompute.emit()" autocomplete="off">
              <span matTextSuffix>{{ 'common.eurPerMonth' | translate }}</span>
              <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.homeRent' | translate"
                [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.expenses.homeRent' | translate)"
                (click)="$event.stopPropagation()" data-sim-tip="homeRent"><mat-icon>info_outline</mat-icon></button>
            </mat-form-field>
            <span class="rhythm-hint">{{ 'simulators.expenses.homeRentHint' | translate }}</span>
          </mat-card-content>
        </mat-card>

        <!-- 7. Travel, Grand Déplacement, Training & Subcontracting -->
        <mat-card>
          <mat-card-header><mat-card-title>{{ 'simulators.expenses.cards.travel' | translate }}</mat-card-title></mat-card-header>
          <mat-card-content class="form-stack">
            <div class="two-col">
              <mat-form-field appearance="outline" subscriptSizing="dynamic">
                <mat-label>{{ 'simulators.expenses.travel' | translate }}</mat-label>
                <input matInput type="number" min="0" step="100" [ngModel]="expVal('travelAndMeals')" (ngModelChange)="setExpVal('travelAndMeals', $event)" autocomplete="off">
                <span matTextSuffix>{{ (expensePeriodMode === 'monthly' ? 'common.eurPerMonth' : 'common.eurPerYear') | translate }}</span>
              </mat-form-field>
              <mat-form-field appearance="outline" subscriptSizing="dynamic">
                <mat-label>{{ 'simulators.expenses.training' | translate }}</mat-label>
                <input matInput type="number" min="0" step="200" [ngModel]="expVal('trainingAnnual')" (ngModelChange)="setExpVal('trainingAnnual', $event)" autocomplete="off">
                <span matTextSuffix>{{ (expensePeriodMode === 'monthly' ? 'common.eurPerMonth' : 'common.eurPerYear') | translate }}</span>
              </mat-form-field>
            </div>
            <div class="two-col">
              <mat-form-field appearance="outline" subscriptSizing="dynamic">
                <mat-label>{{ 'simulators.lab.gdDays' | translate }}</mat-label>
                <input matInput type="number" min="0" max="250" [(ngModel)]="input.expenses.grandDeplacementDays" (ngModelChange)="recompute.emit()" autocomplete="off">
                <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.grandDeplacement' | translate"
                  [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.lab.gdDays' | translate)"
                  (click)="$event.stopPropagation()" data-sim-tip="expGrandDeplacement"><mat-icon>info_outline</mat-icon></button>
              </mat-form-field>
              <mat-checkbox [(ngModel)]="input.expenses.grandDeplacementParis" (ngModelChange)="recompute.emit()">{{ 'simulators.lab.gdParis' | translate }}</mat-checkbox>
            </div>
            <div class="two-col">
              <mat-form-field appearance="outline" subscriptSizing="dynamic">
                <mat-label>{{ 'simulators.expenses.subcontracting' | translate }}</mat-label>
                <input matInput type="number" min="0" step="500" [ngModel]="expVal('subcontracting')" (ngModelChange)="setExpVal('subcontracting', $event)" autocomplete="off">
                <span matTextSuffix>{{ (expensePeriodMode === 'monthly' ? 'common.eurPerMonth' : 'common.eurPerYear') | translate }}</span>
              </mat-form-field>
              <mat-form-field appearance="outline" subscriptSizing="dynamic">
                <mat-label>{{ 'simulators.expenses.other' | translate }}</mat-label>
                <input matInput type="number" min="0" step="100" [ngModel]="expVal('otherDeductible')" (ngModelChange)="setExpVal('otherDeductible', $event)" autocomplete="off">
                <span matTextSuffix>{{ (expensePeriodMode === 'monthly' ? 'common.eurPerMonth' : 'common.eurPerYear') | translate }}</span>
              </mat-form-field>
            </div>
          </mat-card-content>
        </mat-card>
      </div>
    </div>
  `
})
export class SimulatorExpensesTabComponent {
  @Input({ required: true }) input!: SimulationInput;
  @Input({ required: true }) allStatuses: readonly LegalStatus[] = [];
  @Input({ required: true }) vehicleTypes: readonly VehicleType[] = [];
  @Input() expensePeriodMode: ExpensePeriodMode = 'annual';
  @Input() loadingExpenses = false;
  @Input() expensesBreakdown: ExpensesBreakdown | null = null;
  @Input() loadingVehicle = false;
  @Input() vehicleComparison: VehicleComparison | null = null;

  @Output() readonly expensePeriodModeChange = new EventEmitter<ExpensePeriodMode>();
  @Output() readonly recompute = new EventEmitter<void>();
  @Output() readonly runExpensesAndCompare = new EventEmitter<void>();
  @Output() readonly runVehicleCompare = new EventEmitter<void>();

  get hardwareAmortPreview(): number {
    const purchase = Math.max(0, this.input.expenses.hardwareEquipmentPurchaseHt || 0);
    const years = Math.max(1, Math.min(10, this.input.expenses.hardwareAmortizationYears || 3));
    return Math.round(purchase / years);
  }

  expVal(key: NumericExpenseKey): number {
    const annual = Number(this.input.expenses[key] || 0);
    return this.expensePeriodMode === 'monthly' ? Math.round((annual / 12) * 100) / 100 : annual;
  }

  setExpVal(key: NumericExpenseKey, raw: number): void {
    const v = Math.max(0, Number(raw) || 0);
    (this.input.expenses as unknown as Record<string, number>)[key] =
      this.expensePeriodMode === 'monthly' ? Math.round(v * 12) : v;
    this.recompute.emit();
  }
}
