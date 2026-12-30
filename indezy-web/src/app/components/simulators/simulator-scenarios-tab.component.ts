import { ChangeDetectionStrategy, Component, EventEmitter, Input, Output } from '@angular/core';
import { DecimalPipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { TranslateModule } from '@ngx-translate/core';

import { AiReviewResponse, SimulationResult, SimulationScenario } from '../../models';

export interface ScenarioDiffItem {
  scenario: SimulationScenario;
  result: SimulationResult;
}

/** Simulators Tab 6: saving scenarios, managing saved scenarios, side-by-side diff, CPA exports, and AI review. */
@Component({
  selector: 'app-simulator-scenarios-tab',
  imports: [
    DecimalPipe, FormsModule, MatButtonModule, MatCardModule, MatCheckboxModule,
    MatFormFieldModule, MatIconModule, MatInputModule, TranslateModule
  ],
  changeDetection: ChangeDetectionStrategy.Eager,
  styleUrls: ['./simulators.component.scss'],
  template: `
    <div class="tab-panel" data-sim-tab-scenarios>
      <mat-card>
        <mat-card-header><mat-card-title>{{ 'simulators.scenarios.saveCurrent' | translate }}</mat-card-title></mat-card-header>
        <mat-card-content class="inline-form-row">
          <mat-form-field appearance="outline" subscriptSizing="dynamic">
            <mat-label>{{ 'simulators.scenarios.name' | translate }}</mat-label>
            <input matInput type="text" maxlength="120" [ngModel]="scenarioName" (ngModelChange)="scenarioNameChange.emit($event)" autocomplete="off" data-sim-scenario-name>
          </mat-form-field>
          <mat-form-field appearance="outline" subscriptSizing="dynamic" class="wide-field">
            <mat-label>{{ 'simulators.scenarios.description' | translate }}</mat-label>
            <input matInput type="text" maxlength="500" [ngModel]="scenarioDescription" (ngModelChange)="scenarioDescriptionChange.emit($event)" autocomplete="off">
          </mat-form-field>
          <button mat-flat-button color="primary" type="button" (click)="saveScenario.emit()" [disabled]="savingScenario" data-sim-save-scenario>
            <mat-icon>save</mat-icon>
            {{ (editingScenarioId ? 'common.update' : 'common.save') | translate }}
          </button>
        </mat-card-content>
      </mat-card>

      <mat-card>
        <mat-card-header><mat-card-title>{{ 'simulators.scenarios.savedList' | translate }}</mat-card-title></mat-card-header>
        <mat-card-content>
          @if (scenarios.length === 0) {
            <p class="empty-note">{{ 'simulators.scenarios.empty' | translate }}</p>
          } @else {
            <ul class="scenarios-list" data-sim-scenarios-list>
              @for (s of scenarios; track s.id) {
                <li>
                  <div class="sc-main">
                    <mat-checkbox [checked]="selectedDiffIds.includes(s.id)" (change)="toggleDiffSelection.emit(s.id)"
                      [attr.aria-label]="'simulators.scenarios.selectDiff' | translate"></mat-checkbox>
                    <button mat-icon-button type="button" (click)="toggleFavorite.emit(s)" [attr.aria-pressed]="s.favorite" [attr.aria-label]="'simulators.scenarios.favorite' | translate">
                      <mat-icon>{{ s.favorite ? 'star' : 'star_border' }}</mat-icon>
                    </button>
                    <div>
                      <strong>{{ s.name }}</strong>
                      <span class="sc-meta">{{ s.taxYear }} · {{ 'simulators.statuses.' + s.input.status | translate }} · {{ s.input.tjm }} {{ 'common.eurPerDay' | translate }} × {{ s.input.billedDays }} {{ 'common.days' | translate }}</span>
                      @if (s.description) { <p class="sc-desc">{{ s.description }}</p> }
                    </div>
                  </div>
                  <div class="sc-actions">
                    <button mat-stroked-button type="button" (click)="loadScenario.emit(s)">{{ 'simulators.scenarios.load' | translate }}</button>
                    <button mat-stroked-button type="button" (click)="exportPdf.emit(s)" [disabled]="exportingId === s.id" data-sim-export-pdf>
                      <mat-icon>picture_as_pdf</mat-icon> PDF
                    </button>
                    <button mat-stroked-button type="button" (click)="exportCsv.emit(s)" [disabled]="exportingId === s.id">
                      <mat-icon>table_view</mat-icon> CSV
                    </button>
                    <button mat-stroked-button type="button" (click)="runAiReview.emit(s)" [disabled]="aiLoadingId === s.id" data-sim-ai-review>
                      <mat-icon>psychology</mat-icon> {{ 'simulators.scenarios.aiReview' | translate }}
                    </button>
                    <button mat-icon-button type="button" (click)="deleteScenario.emit(s)" [attr.aria-label]="'common.delete' | translate">
                      <mat-icon>delete_outline</mat-icon>
                    </button>
                  </div>
                </li>
              }
            </ul>
          }
        </mat-card-content>
      </mat-card>

      @if (diffResults.length >= 2) {
        <mat-card>
          <mat-card-header><mat-card-title>{{ 'simulators.scenarios.diffTitle' | translate }}</mat-card-title></mat-card-header>
          <mat-card-content class="table-wrap" tabindex="0">
            <table class="data-table compact">
              <thead>
                <tr>
                  <th scope="col">{{ 'simulators.scenarios.metric' | translate }}</th>
                  @for (d of diffResults; track d.scenario.id) {
                    <th scope="col" class="num">{{ d.scenario.name }}</th>
                  }
                </tr>
              </thead>
              <tbody>
                <tr>
                  <td>{{ 'simulators.cols.status' | translate }}</td>
                  @for (d of diffResults; track d.scenario.id) {
                    <td class="num">{{ 'simulators.statuses.' + d.result.status | translate }}</td>
                  }
                </tr>
                <tr>
                  <td>{{ 'simulators.cols.netMonthly' | translate }}</td>
                  @for (d of diffResults; track d.scenario.id) {
                    <td class="num strong">{{ d.result.netImmediateCashMonthly | number:'1.0-0' }} €</td>
                  }
                </tr>
                <tr>
                  <td>{{ 'simulators.cols.totalWealth' | translate }}</td>
                  @for (d of diffResults; track d.scenario.id) {
                    <td class="num strong">{{ d.result.totalNetWealthAnnual | number:'1.0-0' }} €</td>
                  }
                </tr>
                <tr>
                  <td>{{ 'simulators.cols.retention' | translate }}</td>
                  @for (d of diffResults; track d.scenario.id) {
                    <td class="num">{{ d.result.effectiveRetentionPercent | number:'1.1-1' }} %</td>
                  }
                </tr>
              </tbody>
            </table>
          </mat-card-content>
        </mat-card>
      }

      @if (aiReview; as review) {
        <mat-card class="ai-review-card" data-sim-ai-result>
          <mat-card-header>
            <mat-card-title>{{ 'simulators.scenarios.aiReviewTitle' | translate }} — {{ aiReviewScenarioName }}</mat-card-title>
          </mat-card-header>
          <mat-card-content class="form-stack">
            <p>{{ review.summary }}</p>
            @if (review.traps.length) {
              <h4>{{ 'simulators.scenarios.aiTraps' | translate }}</h4>
              <ul>@for (t of review.traps; track $index) { <li>{{ t }}</li> }</ul>
            }
            @if (review.cpaQuestions.length) {
              <h4>{{ 'simulators.scenarios.aiCpaQuestions' | translate }}</h4>
              <ul>@for (q of review.cpaQuestions; track $index) { <li>{{ q }}</li> }</ul>
            }
            @if (review.nextActions.length) {
              <h4>{{ 'simulators.scenarios.aiNextActions' | translate }}</h4>
              <ul>@for (n of review.nextActions; track $index) { <li>{{ n }}</li> }</ul>
            }
          </mat-card-content>
        </mat-card>
      }
    </div>
  `
})
export class SimulatorScenariosTabComponent {
  @Input() scenarioName = '';
  @Input() scenarioDescription = '';
  @Input() editingScenarioId: number | null = null;
  @Input() savingScenario = false;
  @Input() scenarios: SimulationScenario[] = [];
  @Input() selectedDiffIds: number[] = [];
  @Input() diffResults: ScenarioDiffItem[] = [];
  @Input() exportingId: number | null = null;
  @Input() aiLoadingId: number | null = null;
  @Input() aiReview: AiReviewResponse | null = null;
  @Input() aiReviewScenarioName = '';

  @Output() readonly scenarioNameChange = new EventEmitter<string>();
  @Output() readonly scenarioDescriptionChange = new EventEmitter<string>();
  @Output() readonly saveScenario = new EventEmitter<void>();
  @Output() readonly toggleDiffSelection = new EventEmitter<number>();
  @Output() readonly toggleFavorite = new EventEmitter<SimulationScenario>();
  @Output() readonly loadScenario = new EventEmitter<SimulationScenario>();
  @Output() readonly exportPdf = new EventEmitter<SimulationScenario>();
  @Output() readonly exportCsv = new EventEmitter<SimulationScenario>();
  @Output() readonly runAiReview = new EventEmitter<SimulationScenario>();
  @Output() readonly deleteScenario = new EventEmitter<SimulationScenario>();
}
