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
  templateUrl: './simulator-lab-tab.component.html'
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
