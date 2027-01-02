import { TranslateService } from '@ngx-translate/core';
import { ChartConfiguration } from 'chart.js';
import { DashboardStatsDto, PROJECT_STATUS_COLORS } from '../../models';
import { themeColor } from '../../shared/charts/chart-theme';

/**
 * Lifts dark stage colours toward white (60 % colour / 40 % white) on dark theme surfaces so bars
 * retain contrast matching the Kanban columns.
 */
export function liftDarkSurfaceColor(color: string, isDark: boolean): string {
  if (!isDark || !/^#[0-9a-f]{6}$/i.test(color)) {
    return color;
  }
  return '#' + color.slice(1).match(/../g)!
    .map(channel => Math.round(Number.parseInt(channel, 16) * 0.6 + 255 * 0.4).toString(16).padStart(2, '0'))
    .join('');
}

/** Builds the horizontal bar Chart.js configuration for opportunities grouped by pipeline stage. */
export function buildStatusChartConfig(
  stats: DashboardStatsDto,
  translate: TranslateService,
  isDark: boolean
): ChartConfiguration<'bar'> {
  const statusKeys = Object.keys(stats.projectsByStatus);
  const statusLabels = statusKeys.map(s => translate.instant('projects.statuses.' + s));
  const statusData = statusKeys.map(s => stats.projectsByStatus[s]);
  const statusColors = statusKeys.map(s => liftDarkSurfaceColor(PROJECT_STATUS_COLORS[s as keyof typeof PROJECT_STATUS_COLORS] || '#64748b', isDark));

  return {
    type: 'bar',
    data: {
      labels: statusLabels,
      datasets: [{
        label: translate.instant('dashboard.charts.projects'),
        data: statusData,
        backgroundColor: statusColors,
        borderRadius: 6,
        borderSkipped: false,
        maxBarThickness: 28
      }]
    },
    options: {
      indexAxis: 'y',
      responsive: true,
      maintainAspectRatio: false,
      scales: {
        x: { beginAtZero: true, ticks: { precision: 0 } },
        y: { grid: { display: false } }
      },
      plugins: { legend: { display: false } }
    }
  };
}

/** Builds the doughnut Chart.js configuration for opportunities grouped by work mode. */
export function buildWorkModeChartConfig(
  stats: DashboardStatsDto,
  translate: TranslateService,
  chartSurface: string
): ChartConfiguration<'doughnut'> {
  const modeKeys = Object.keys(stats.projectsByWorkMode);
  const modeLabels = modeKeys.map(m => translate.instant('projects.workModes.' + m));
  const modeData = modeKeys.map(m => stats.projectsByWorkMode[m]);
  const modeTokens: Record<string, string> = {
    REMOTE: '--app-mode-remote', HYBRID: '--app-mode-hybrid', ONSITE: '--app-mode-onsite'
  };
  const modeColors = modeKeys.map(m => themeColor(modeTokens[m] ?? '--app-text-faint', '#706e80'));

  return {
    type: 'doughnut',
    data: {
      labels: modeLabels,
      datasets: [{
        data: modeData,
        backgroundColor: modeColors,
        borderWidth: 2,
        borderColor: chartSurface
      }]
    },
    options: {
      responsive: true,
      maintainAspectRatio: false,
      plugins: {
        legend: {
          position: 'bottom',
          labels: { padding: 16, usePointStyle: true, pointStyle: 'circle' }
        }
      }
    }
  };
}
