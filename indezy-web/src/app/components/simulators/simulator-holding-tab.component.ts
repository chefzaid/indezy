import { ChangeDetectionStrategy, Component, EventEmitter, Input, Output } from '@angular/core';
import { DecimalPipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { MatTooltipModule } from '@angular/material/tooltip';
import { TranslateModule } from '@ngx-translate/core';

import { HoldingProjection, LegalStatus, SimulationInput } from '../../models';

/** Simulators Tab 4: Holding, Mère-Fille, SCPI usufruit & SCI simulation controls and KPIs. */
@Component({
  selector: 'app-simulator-holding-tab',
  imports: [
    DecimalPipe,
    FormsModule,
    MatButtonModule,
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
    <div class="tab-panel" data-sim-tab-holding>
      <mat-card>
        <mat-card-content class="form-stack">
          <div class="inputs-grid">
            <mat-form-field appearance="outline" subscriptSizing="dynamic">
              <mat-label>{{ 'simulators.holding.opCoStatus' | translate }}</mat-label>
              <mat-select [(ngModel)]="input.optimizations.holdingOpCoStatus" (selectionChange)="recompute.emit()">
                @for (op of holdingOpCos; track op) {
                  <mat-option [value]="op">{{ 'simulators.statuses.' + op | translate }}</mat-option>
                }
              </mat-select>
              <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.holdingOpCo' | translate"
                [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.holding.opCoStatus' | translate)"
                (click)="$event.stopPropagation()" data-sim-tip="holdingOpCo"><mat-icon>info_outline</mat-icon></button>
            </mat-form-field>
            <mat-form-field appearance="outline" subscriptSizing="dynamic">
              <mat-label>{{ 'simulators.holding.overhead' | translate }}</mat-label>
              <input matInput type="number" min="0" step="250" [(ngModel)]="input.optimizations.holdingOverheadAnnual" (ngModelChange)="recompute.emit()" autocomplete="off">
              <span matTextSuffix>€</span>
              <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.holdingOverhead' | translate"
                [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.holding.overhead' | translate)"
                (click)="$event.stopPropagation()" data-sim-tip="holdingOverhead"><mat-icon>info_outline</mat-icon></button>
            </mat-form-field>
            <mat-form-field appearance="outline" subscriptSizing="dynamic">
              <mat-label>{{ 'simulators.holding.treasuryYield' | translate }}</mat-label>
              <input matInput type="number" min="0" max="15" step="0.25" [(ngModel)]="input.optimizations.treasuryYieldPercent" (ngModelChange)="recompute.emit()" autocomplete="off">
              <span matTextSuffix>%</span>
              <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.treasuryYield' | translate"
                [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.holding.treasuryYield' | translate)"
                (click)="$event.stopPropagation()" data-sim-tip="treasuryYield"><mat-icon>info_outline</mat-icon></button>
            </mat-form-field>
            <mat-form-field appearance="outline" subscriptSizing="dynamic">
              <mat-label>{{ 'simulators.holding.usufruitAmount' | translate }}</mat-label>
              <input matInput type="number" min="0" step="5000" [(ngModel)]="input.optimizations.usufruitAmount" (ngModelChange)="recompute.emit()" autocomplete="off">
              <span matTextSuffix>€</span>
              <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.usufruit' | translate"
                [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.holding.usufruitAmount' | translate)"
                (click)="$event.stopPropagation()" data-sim-tip="usufruit"><mat-icon>info_outline</mat-icon></button>
            </mat-form-field>
            <mat-form-field appearance="outline" subscriptSizing="dynamic">
              <mat-label>{{ 'simulators.holding.usufruitDuration' | translate }}</mat-label>
              <input matInput type="number" min="3" max="20" [(ngModel)]="input.optimizations.usufruitDurationYears" (ngModelChange)="recompute.emit()" autocomplete="off">
            </mat-form-field>
            <mat-form-field appearance="outline" subscriptSizing="dynamic">
              <mat-label>{{ 'simulators.holding.usufruitYield' | translate }}</mat-label>
              <input matInput type="number" min="0" max="15" step="0.25" [(ngModel)]="input.optimizations.usufruitGrossYieldPercent" (ngModelChange)="recompute.emit()" autocomplete="off">
              <span matTextSuffix>%</span>
            </mat-form-field>
            <mat-form-field appearance="outline" subscriptSizing="dynamic">
              <mat-label>{{ 'simulators.holding.sciPrice' | translate }}</mat-label>
              <input matInput type="number" min="0" step="10000" [(ngModel)]="input.optimizations.sciPurchasePrice" (ngModelChange)="recompute.emit()" autocomplete="off">
              <span matTextSuffix>€</span>
              <button mat-icon-button matSuffix type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.sci' | translate"
                [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.holding.sciPrice' | translate)"
                (click)="$event.stopPropagation()" data-sim-tip="sci"><mat-icon>info_outline</mat-icon></button>
            </mat-form-field>
            <mat-form-field appearance="outline" subscriptSizing="dynamic">
              <mat-label>{{ 'simulators.holding.sciYield' | translate }}</mat-label>
              <input matInput type="number" min="0" max="20" step="0.5" [(ngModel)]="input.optimizations.sciGrossYieldPercent" (ngModelChange)="recompute.emit()" autocomplete="off">
              <span matTextSuffix>%</span>
            </mat-form-field>
          </div>
          <div class="form-actions-bar">
            <div class="options-row">
              <div class="check-with-tip">
                <mat-checkbox [(ngModel)]="input.optimizations.holdingIntegrationFiscale" (ngModelChange)="recompute.emit()">{{ 'simulators.holding.integrationFiscale' | translate }}</mat-checkbox>
                <button mat-icon-button type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.integrationFiscale' | translate"
                  [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.holding.integrationFiscale' | translate)"
                  data-sim-tip="integrationFiscale"><mat-icon>info_outline</mat-icon></button>
              </div>
              <div class="check-with-tip">
                <mat-checkbox [(ngModel)]="input.optimizations.sciIsMode" (ngModelChange)="recompute.emit()">{{ 'simulators.holding.sciIsMode' | translate }}</mat-checkbox>
                <button mat-icon-button type="button" class="info-tip-btn" [matTooltip]="'simulators.tooltips.sci' | translate"
                  [attr.aria-label]="('simulators.tooltips.infoAria' | translate) + ': ' + ('simulators.holding.sciIsMode' | translate)"
                  data-sim-tip="sciIsMode"><mat-icon>info_outline</mat-icon></button>
              </div>
            </div>
            <button mat-flat-button color="primary" type="button" (click)="runHolding.emit()" [disabled]="loadingHolding" data-sim-run-holding>
              <mat-icon>account_tree</mat-icon>
              {{ 'simulators.holding.compute' | translate }}
            </button>
          </div>
        </mat-card-content>
      </mat-card>

      @if (holdingResult; as h) {
        <div class="kpi-strip">
          <mat-card class="kpi"><span class="k-label">{{ 'simulators.holding.upstreamDividend' | translate }}</span><strong class="k-val">{{ h.upstreamDividend | number:'1.0-0' }} €</strong></mat-card>
          <mat-card class="kpi"><span class="k-label">{{ 'simulators.holding.qpfcTax' | translate }}</span><strong class="k-val">{{ h.holdingQpfcTax | number:'1.0-0' }} €</strong></mat-card>
          <mat-card class="kpi"><span class="k-label">{{ 'simulators.holding.netInHolding' | translate }}</span><strong class="k-val">{{ h.netCashInHolding | number:'1.0-0' }} €</strong></mat-card>
          <mat-card class="kpi"><span class="k-label">{{ 'simulators.holding.deferralGain' | translate }}</span><strong class="k-val">{{ h.holdingTaxDeferralGain | number:'1.0-0' }} €</strong></mat-card>
          <mat-card class="kpi"><span class="k-label">{{ 'simulators.holding.breakEven' | translate }}</span><strong class="k-val">{{ h.breakEvenSurplus | number:'1.0-0' }} €</strong></mat-card>
          @if (input.optimizations.sciPurchasePrice > 0) {
            <mat-card class="kpi"><span class="k-label">{{ 'simulators.holding.sci10Yr' | translate }}</span><strong class="k-val">{{ h.sci10YrEquity | number:'1.0-0' }} €</strong></mat-card>
          }
        </div>
      }
    </div>
  `
})
export class SimulatorHoldingTabComponent {
  @Input({ required: true }) input!: SimulationInput;
  @Input({ required: true }) holdingOpCos: readonly LegalStatus[] = [];
  @Input() loadingHolding = false;
  @Input() holdingResult: HoldingProjection | null = null;

  @Output() readonly recompute = new EventEmitter<void>();
  @Output() readonly runHolding = new EventEmitter<void>();
}
