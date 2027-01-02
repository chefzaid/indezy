import { ElementRef, NgZone } from '@angular/core';
import { TranslateService } from '@ngx-translate/core';
import { Chart } from 'chart.js';
import { DashboardStatsDto } from '../../models';
import { Season } from '../../models/season.models';
import { applyChartTheme, themeColor } from '../../shared/charts/chart-theme';
import { toIsoDate } from '../../shared/locale/app-locale';
import { buildStatusChartConfig, buildWorkModeChartConfig } from './dashboard-charts.helper';

/** Share of decided opportunities that were accepted, in percent (null before any decision). */
export function computeDashboardSuccessRate(stats: DashboardStatsDto | null): number | null {
  if (!stats) {
    return null;
  }
  const decided = stats.wonProjects + stats.lostProjects;
  return decided > 0 ? Math.round((stats.wonProjects / decided) * 100) : null;
}

/** Whether a season is running today, scheduled in the future, or already closed. */
export function computeSeasonState(season: Season, now = new Date()): 'running' | 'upcoming' | 'closed' {
  if (season.active) {
    return 'running';
  }
  const today = toIsoDate(now)!;
  return !season.closed && season.startDate > today ? 'upcoming' : 'closed';
}

/** Days elapsed since the season started (inclusive), capped at its end date; 0 while upcoming. */
export function computeSeasonDays(season: Season, now = new Date()): number {
  const today = toIsoDate(now)!;
  if (season.startDate > today) {
    return 0;
  }
  const lastIso = season.endDate && season.endDate < today ? season.endDate : today;
  const [sy, sm, sd] = season.startDate.split('-').map(Number);
  const [ey, em, ed] = lastIso.split('-').map(Number);
  return Math.max(1, Math.round((Date.UTC(ey, em - 1, ed) - Date.UTC(sy, sm - 1, sd)) / 86_400_000) + 1);
}

/** Average daily rate of the season compared with its target, in percent of the target. */
export function computeTargetProgress(season: Season, averageDailyRate: number): number | null {
  if (!season.targetDailyRate || !averageDailyRate) {
    return null;
  }
  return Math.round((averageDailyRate / season.targetDailyRate) * 100);
}

/** Returns the localized time-of-day greeting key for the current hour. */
export function resolveGreetingKey(now = new Date()): string {
  const hour = now.getHours();
  if (hour < 12) {
    return 'dashboard.greetingMorning';
  }
  if (hour < 18) {
    return 'dashboard.greetingAfternoon';
  }
  return 'dashboard.greetingEvening';
}

/** Manages Chart.js instances for the Dashboard overview outside Angular's zone. */
export class DashboardChartsLifecycleHelper {
  private statusChart: Chart | null = null;
  private workModeChart: Chart | null = null;
  private chartSurface = '#fff';

  build(
    dashboardStats: DashboardStatsDto | null,
    statusCanvas: ElementRef<HTMLCanvasElement> | undefined,
    workModeCanvas: ElementRef<HTMLCanvasElement> | undefined,
    translate: TranslateService,
    isDark: boolean,
    ngZone: NgZone
  ): void {
    if (!dashboardStats) {
      return;
    }
    this.destroy();
    applyChartTheme();
    this.chartSurface = themeColor('--app-surface', '#fff');
    ngZone.runOutsideAngular(() => {
      if (statusCanvas?.nativeElement) {
        this.statusChart = new Chart(
          statusCanvas.nativeElement,
          buildStatusChartConfig(dashboardStats, translate, isDark)
        );
      }
      if (workModeCanvas?.nativeElement) {
        this.workModeChart = new Chart(
          workModeCanvas.nativeElement,
          buildWorkModeChartConfig(dashboardStats, translate, this.chartSurface)
        );
      }
    });
  }

  destroy(): void {
    this.statusChart?.destroy();
    this.workModeChart?.destroy();
    this.statusChart = null;
    this.workModeChart = null;
  }
}
