import { ChangeDetectionStrategy, Component, ElementRef, EventEmitter, Input, Output, ViewChild } from '@angular/core';
import { DecimalPipe } from '@angular/common';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatTooltipModule } from '@angular/material/tooltip';
import { TranslateModule } from '@ngx-translate/core';

import { ComparisonResponse, ComplianceAlert, CrossoverResponse, SimulationResult } from '../../models';

/** Simulators Tab 1: legal status comparison chart/table, revenue crossover chart, matrix, and formula inspector. */
@Component({
  selector: 'app-simulator-compare-tab',
  imports: [DecimalPipe, MatButtonModule, MatCardModule, MatIconModule, MatProgressSpinnerModule, MatTooltipModule, TranslateModule],
  changeDetection: ChangeDetectionStrategy.Eager,
  styleUrls: ['./simulators.component.scss'],
  template: `
    <div class="tab-panel" data-sim-tab-compare>
      <div class="section-toolbar">
        <div class="toolbar-actions">
          <button mat-stroked-button type="button" (click)="toggleAllStatuses.emit()" data-sim-toggle-statuses>
            <mat-icon>{{ showAllStatuses ? 'unfold_less' : 'unfold_more' }}</mat-icon>
            {{ (showAllStatuses ? 'simulators.compare.showCore' : 'simulators.compare.showAll') | translate }}
          </button>
          <button mat-stroked-button type="button" (click)="toggleChartTable.emit()">
            <mat-icon>{{ showChartTable ? 'bar_chart' : 'table_chart' }}</mat-icon>
            {{ (showChartTable ? 'simulators.compare.showChart' : 'simulators.compare.showChartTable') | translate }}
          </button>
          <button mat-stroked-button type="button" (click)="toggleCrossover.emit()" data-sim-toggle-crossover>
            <mat-icon>show_chart</mat-icon>
            {{ 'simulators.compare.showCrossover' | translate }}
          </button>
        </div>
        @if (comparison; as cmp) {
          <div class="winner-chips">
            @if (cmp.bestByCash) {
              <span class="badge-chip cash">
                <mat-icon aria-hidden="true">payments</mat-icon>
                {{ 'simulators.compare.bestCash' | translate }}: <strong>{{ 'simulators.statuses.' + cmp.bestByCash | translate }}</strong>
              </span>
            }
            @if (cmp.bestByWealth) {
              <span class="badge-chip wealth">
                <mat-icon aria-hidden="true">savings</mat-icon>
                {{ 'simulators.compare.bestWealth' | translate }}: <strong>{{ 'simulators.statuses.' + cmp.bestByWealth | translate }}</strong>
              </span>
            }
          </div>
        }
      </div>

      @if (loadingCompare) {
        <div class="loading-box"><mat-spinner diameter="36" [attr.aria-label]="'common.loading' | translate"></mat-spinner></div>
      } @else if (comparison; as cmp) {
        <mat-card class="chart-card">
          <mat-card-header>
            <mat-card-title>{{ 'simulators.compare.chartTitle' | translate }}</mat-card-title>
            <div class="chart-legend" aria-hidden="true">
              <span><i class="dot cash"></i>{{ 'simulators.cols.netCash' | translate }}</span>
              <span><i class="dot perks"></i>{{ 'simulators.cols.perksSavings' | translate }}</span>
              <span><i class="dot retained"></i>{{ 'simulators.cols.retained' | translate }}</span>
              <span><i class="dot expenses"></i>{{ 'simulators.cols.expenses' | translate }}</span>
              <span><i class="dot social"></i>{{ 'simulators.cols.social' | translate }}</span>
              <span><i class="dot tax"></i>{{ 'simulators.cols.taxes' | translate }}</span>
            </div>
          </mat-card-header>
          <mat-card-content>
            @if (!showChartTable) {
              <canvas #compareChart class="compare-canvas" role="img" [attr.aria-label]="'simulators.compare.chartTitle' | translate"></canvas>
            } @else {
              <div class="table-wrap" tabindex="0">
                <table class="data-table">
                  <thead>
                    <tr>
                      <th scope="col">{{ 'simulators.cols.status' | translate }}</th>
                      <th scope="col" class="num">{{ 'simulators.cols.netCash' | translate }}</th>
                      <th scope="col" class="num">{{ 'simulators.cols.perksSavings' | translate }}</th>
                      <th scope="col" class="num">{{ 'simulators.cols.retained' | translate }}</th>
                      <th scope="col" class="num">{{ 'simulators.cols.expenses' | translate }}</th>
                      <th scope="col" class="num">{{ 'simulators.cols.social' | translate }}</th>
                      <th scope="col" class="num">{{ 'simulators.cols.taxes' | translate }}</th>
                    </tr>
                  </thead>
                  <tbody>
                    @for (r of cmp.results; track r.status) {
                      <tr>
                        <td>{{ 'simulators.statuses.' + r.status | translate }}</td>
                        <td class="num">{{ r.netImmediateCashAnnual | number:'1.0-0' }} €</td>
                        <td class="num">{{ (r.taxFreePerksAnnual + r.retirementAndSavingsAnnual) | number:'1.0-0' }} €</td>
                        <td class="num">{{ r.retainedCompanyCashAnnual | number:'1.0-0' }} €</td>
                        <td class="num">{{ pureOperatingExpenses(r) | number:'1.0-0' }} €</td>
                        <td class="num">{{ r.socialContributions | number:'1.0-0' }} €</td>
                        <td class="num">{{ (r.corporateTax + r.incomeTax + r.flatTaxAndPs + r.pumaTax) | number:'1.0-0' }} €</td>
                      </tr>
                    }
                  </tbody>
                </table>
              </div>
            }
          </mat-card-content>
        </mat-card>

        @if (showCrossover) {
          <mat-card class="chart-card" data-sim-crossover-card>
            <mat-card-header>
              <mat-card-title>{{ 'simulators.compare.crossoverTitle' | translate }}</mat-card-title>
              <mat-card-subtitle>{{ 'simulators.compare.crossoverSubtitle' | translate }}</mat-card-subtitle>
            </mat-card-header>
            <mat-card-content>
              @if (loadingCrossover) {
                <div class="loading-box"><mat-spinner diameter="28" [attr.aria-label]="'common.loading' | translate"></mat-spinner></div>
              } @else if (crossoverResult; as cross) {
                <div class="chart-legend crossover-legend">
                  @for (s of cross.series; track s.status; let i = $index) {
                    <span><i class="dot" [class]="'series-' + i"></i>{{ 'simulators.statuses.' + s.status | translate }}</span>
                  }
                </div>
                @if (!showChartTable) {
                  <canvas #crossoverChart class="compare-canvas" role="img" [attr.aria-label]="'simulators.compare.crossoverTitle' | translate"></canvas>
                } @else {
                  <div class="table-wrap" tabindex="0">
                    <table class="data-table compact">
                      <thead>
                        <tr>
                          <th scope="col">{{ 'simulators.inputs.annualCaHt' | translate }}</th>
                          @for (s of cross.series; track s.status) {
                            <th scope="col" class="num">{{ 'simulators.statuses.' + s.status | translate }}</th>
                          }
                        </tr>
                      </thead>
                      <tbody>
                        @for (rev of cross.revenuePointsHt; track rev; let ri = $index) {
                          <tr>
                            <td><strong>{{ rev | number:'1.0-0' }} €</strong></td>
                            @for (s of cross.series; track s.status) {
                              <td class="num" [class.strong]="cross.bestStatusByRevenue[ri] === s.status">
                                {{ s.totalWealthByRevenue[ri] | number:'1.0-0' }} €
                              </td>
                            }
                          </tr>
                        }
                      </tbody>
                    </table>
                  </div>
                }
              }
            </mat-card-content>
          </mat-card>
        }

        <mat-card class="matrix-card">
          <mat-card-content class="table-wrap" tabindex="0">
            <table class="data-table" data-sim-compare-table>
              <thead>
                <tr>
                  <th scope="col">{{ 'simulators.cols.status' | translate }}</th>
                  <th scope="col" class="num">{{ 'simulators.cols.expenses' | translate }}</th>
                  <th scope="col" class="num">{{ 'simulators.cols.social' | translate }}</th>
                  <th scope="col" class="num">{{ 'simulators.cols.is' | translate }}</th>
                  <th scope="col" class="num">{{ 'simulators.cols.irPfu' | translate }}</th>
                  <th scope="col" class="num">{{ 'simulators.cols.netMonthly' | translate }}</th>
                  <th scope="col" class="num">{{ 'simulators.cols.perksSavings' | translate }}</th>
                  <th scope="col" class="num">{{ 'simulators.cols.retained' | translate }}</th>
                  <th scope="col" class="num">{{ 'simulators.cols.totalWealth' | translate }}</th>
                  <th scope="col" class="num">{{ 'simulators.cols.retention' | translate }}</th>
                  <th scope="col" class="num">{{ 'simulators.cols.cdiEquiv' | translate }}</th>
                  <th scope="col" class="num">{{ 'simulators.cols.quarters' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (r of cmp.results; track r.status) {
                  <tr class="clickable" tabindex="0" role="button" [attr.aria-pressed]="inspectedResult?.status === r.status"
                    [class.selected]="inspectedResult?.status === r.status" (click)="inspectRow.emit(r)"
                    (keydown.enter)="inspectRow.emit(r)" (keydown.space)="$event.preventDefault(); inspectRow.emit(r)"
                    [attr.data-sim-row]="r.status">
                    <td>
                      <div class="status-cell">
                        <strong>{{ 'simulators.statuses.' + r.status | translate }}</strong>
                        @if (r.alerts.length) {
                          <span class="alert-dot" [matTooltip]="r.alerts[0].message">{{ r.alerts.length }}</span>
                        }
                      </div>
                    </td>
                    <td class="num">{{ pureOperatingExpenses(r) | number:'1.0-0' }} €</td>
                    <td class="num">{{ r.socialContributions | number:'1.0-0' }} €</td>
                    <td class="num">{{ r.corporateTax | number:'1.0-0' }} €</td>
                    <td class="num">{{ (r.incomeTax + r.flatTaxAndPs + r.pumaTax) | number:'1.0-0' }} €</td>
                    <td class="num strong">{{ r.netImmediateCashMonthly | number:'1.0-0' }} €</td>
                    <td class="num">{{ (r.taxFreePerksAnnual + r.retirementAndSavingsAnnual) | number:'1.0-0' }} €</td>
                    <td class="num">{{ r.retainedCompanyCashAnnual | number:'1.0-0' }} €</td>
                    <td class="num strong">{{ r.totalNetWealthAnnual | number:'1.0-0' }} €</td>
                    <td class="num">{{ r.effectiveRetentionPercent | number:'1.1-1' }} %</td>
                    <td class="num">{{ r.cdiEquivalentGrossAnnual | number:'1.0-0' }} €</td>
                    <td class="num">{{ r.socialProtection.retirementQuarters }}/4</td>
                  </tr>
                }
              </tbody>
            </table>
          </mat-card-content>
        </mat-card>

        @if (inspectedResult; as detail) {
          <mat-card class="inspector-card" data-sim-inspector>
            <mat-card-header>
              <mat-card-title>{{ 'simulators.inspector.title' | translate }} — {{ 'simulators.statuses.' + detail.status | translate }}</mat-card-title>
              <mat-card-subtitle>
                {{ 'simulators.inspector.protection' | translate: {
                  quarters: detail.socialProtection.retirementQuarters,
                  puma: (detail.socialProtection.pumaAmount | number:'1.0-0')
                } }}
              </mat-card-subtitle>
            </mat-card-header>
            <mat-card-content>
              <div class="protection-scorecard" data-sim-protection-scorecard>
                <span class="badge-chip" [class.cash]="detail.socialProtection.retirementQuarters >= 4" [class.sev-warning]="detail.socialProtection.retirementQuarters < 4">
                  <mat-icon aria-hidden="true">elderly</mat-icon>
                  {{ 'simulators.cols.quarters' | translate }}: <strong>{{ detail.socialProtection.retirementQuarters }}/4</strong>
                </span>
                <span class="badge-chip" [class.cash]="detail.socialProtection.unemploymentCovered">
                  <mat-icon aria-hidden="true">work_history</mat-icon>
                  {{ 'simulators.compare.unemployment' | translate }}:
                  <strong>{{ (detail.socialProtection.unemploymentCovered ? 'simulators.compare.yes' : 'simulators.compare.no') | translate }}</strong>
                </span>
                <span class="badge-chip" [class.cash]="detail.socialProtection.dailyAllowancesCovered">
                  <mat-icon aria-hidden="true">medical_services</mat-icon>
                  {{ 'simulators.compare.dailyAllowances' | translate }}:
                  <strong>{{ (detail.socialProtection.dailyAllowancesCovered ? 'simulators.compare.yes' : 'simulators.compare.no') | translate }}</strong>
                </span>
                <span class="badge-chip" [class.cash]="!detail.socialProtection.pumaTriggered" [class.sev-warning]="detail.socialProtection.pumaTriggered">
                  <mat-icon aria-hidden="true">shield</mat-icon>
                  @if (detail.socialProtection.pumaTriggered) {
                    <strong>{{ 'simulators.compare.pumaWarn' | translate: { amount: (detail.socialProtection.pumaAmount | number:'1.0-0') } }}</strong>
                  } @else {
                    <strong>{{ 'simulators.compare.pumaOk' | translate }}</strong>
                  }
                </span>
              </div>
              @if (detail.alerts.length) {
                <div class="alerts-list">
                  @for (a of detail.alerts; track $index) {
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
              <div class="table-wrap" tabindex="0">
                <table class="data-table compact">
                  <thead>
                    <tr>
                      <th scope="col">{{ 'simulators.inspector.category' | translate }}</th>
                      <th scope="col">{{ 'simulators.inspector.step' | translate }}</th>
                      <th scope="col" class="num">{{ 'simulators.inspector.base' | translate }}</th>
                      <th scope="col" class="num">{{ 'simulators.inspector.rate' | translate }}</th>
                      <th scope="col" class="num">{{ 'simulators.inspector.amount' | translate }}</th>
                      <th scope="col">{{ 'simulators.inspector.ref' | translate }}</th>
                    </tr>
                  </thead>
                  <tbody>
                    @for (line of detail.formulaTrail; track $index) {
                      <tr>
                        <td>{{ ('simulators.inspector.categories.' + line.category) | translate }}</td>
                        <td>{{ line.label }}</td>
                        <td class="num">{{ line.base | number:'1.0-0' }} €</td>
                        <td class="num">{{ line.ratePercent !== null ? (line.ratePercent | number:'1.1-2') + ' %' : '—' }}</td>
                        <td class="num strong">{{ line.amount | number:'1.0-0' }} €</td>
                        <td class="ref">{{ line.reference }}</td>
                      </tr>
                    }
                  </tbody>
                </table>
              </div>
            </mat-card-content>
          </mat-card>
        }
      }
    </div>
  `
})
export class SimulatorCompareTabComponent {
  @ViewChild('compareChart') compareChartRef?: ElementRef<HTMLCanvasElement>;
  @ViewChild('crossoverChart') crossoverChartRef?: ElementRef<HTMLCanvasElement>;

  @Input() showAllStatuses = false;
  @Input() showChartTable = false;
  @Input() showCrossover = false;
  @Input() loadingCompare = false;
  @Input() loadingCrossover = false;
  @Input() comparison: ComparisonResponse | null = null;
  @Input() crossoverResult: CrossoverResponse | null = null;
  @Input() inspectedResult: SimulationResult | null = null;

  @Output() readonly toggleAllStatuses = new EventEmitter<void>();
  @Output() readonly toggleChartTable = new EventEmitter<void>();
  @Output() readonly toggleCrossover = new EventEmitter<void>();
  @Output() readonly inspectRow = new EventEmitter<SimulationResult>();

  pureOperatingExpenses(r: SimulationResult): number {
    return Math.max(0, r.operatingExpenses - r.taxFreePerksAnnual - r.retirementAndSavingsAnnual);
  }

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
