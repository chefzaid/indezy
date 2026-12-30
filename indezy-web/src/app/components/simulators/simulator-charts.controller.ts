import { ElementRef } from '@angular/core';
import { ComparisonResponse, CrossoverResponse, LegalStatus, SimulationResult, SweepResponse } from '../../models';
import {
  drawSimulatorCompareChart,
  drawSimulatorCrossoverChart,
  drawSimulatorSweepChart
} from './simulator-charts';

export interface SimulatorChartsHost {
  readonly showChartTable: boolean;
  readonly comparison: ComparisonResponse | null;
  readonly crossoverResult: CrossoverResponse | null;
  readonly sweepResult: SweepResponse | null;
  readonly compareChartRef?: ElementRef<HTMLCanvasElement>;
  readonly crossoverChartRef?: ElementRef<HTMLCanvasElement>;
  readonly sweepChartRef?: ElementRef<HTMLCanvasElement>;
  statusLabel(status: LegalStatus): string;
  pureOperatingExpenses(result: SimulationResult): number;
}

/**
 * Manages simulator canvas chart redraw debouncing, ResizeObserver lifecycle, and canvas rendering
 * extracted from {@link SimulatorsComponent}.
 */
export class SimulatorChartsController {
  private redrawTimer: ReturnType<typeof setTimeout> | null = null;
  private resizeObserver: ResizeObserver | null = null;
  private destroyed = false;

  constructor(private readonly host: SimulatorChartsHost) {}

  scheduleRedraw(): void {
    if (this.redrawTimer !== null) {
      clearTimeout(this.redrawTimer);
    }
    this.redrawTimer = setTimeout(() => {
      this.redrawTimer = null;
      if (this.destroyed) {
        return;
      }
      this.drawAll();
      this.observeResize();
    }, 0);
  }

  destroy(): void {
    this.destroyed = true;
    if (this.redrawTimer !== null) {
      clearTimeout(this.redrawTimer);
      this.redrawTimer = null;
    }
    this.resizeObserver?.disconnect();
    this.resizeObserver = null;
  }

  private drawAll(): void {
    if (!this.host.showChartTable) {
      this.drawCompareChart();
      if (this.host.crossoverResult) {
        this.drawCrossoverChart();
      }
    }
    if (this.host.sweepResult) {
      this.drawSweepChart();
    }
  }

  private observeResize(): void {
    if (typeof ResizeObserver === 'undefined') {
      return;
    }
    this.resizeObserver?.disconnect();
    const targets = [
      this.host.compareChartRef?.nativeElement,
      this.host.crossoverChartRef?.nativeElement,
      this.host.sweepChartRef?.nativeElement
    ].filter((el): el is HTMLCanvasElement => Boolean(el));
    if (!targets.length) {
      this.resizeObserver = null;
      return;
    }
    this.resizeObserver = new ResizeObserver(() => this.drawAll());
    targets.forEach(el => this.resizeObserver!.observe(el));
  }

  private drawCompareChart(): void {
    const canvas = this.host.compareChartRef?.nativeElement;
    if (!canvas || !this.host.comparison?.results.length) {
      return;
    }
    drawSimulatorCompareChart(
      canvas,
      this.host.comparison.results,
      status => this.host.statusLabel(status),
      result => this.host.pureOperatingExpenses(result)
    );
  }

  private drawSweepChart(): void {
    const canvas = this.host.sweepChartRef?.nativeElement;
    if (!canvas || !this.host.sweepResult) {
      return;
    }
    drawSimulatorSweepChart(canvas, this.host.sweepResult);
  }

  private drawCrossoverChart(): void {
    const canvas = this.host.crossoverChartRef?.nativeElement;
    if (!canvas || !this.host.crossoverResult) {
      return;
    }
    drawSimulatorCrossoverChart(canvas, this.host.crossoverResult);
  }
}
