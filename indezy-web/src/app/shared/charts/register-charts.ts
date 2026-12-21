import {
  ArcElement,
  BarController,
  BarElement,
  CategoryScale,
  Chart,
  DoughnutController,
  Filler,
  Legend,
  LineController,
  LineElement,
  LinearScale,
  PointElement,
  Tooltip
} from 'chart.js';

let registered = false;

/**
 * Registers only the Chart.js controllers, elements, scales, and plugins used by Indezy
 * so unused chart types (radar, polarArea, bubble, scatter, radial scales) are tree-shaken.
 */
export function registerAppCharts(): void {
  if (registered) {
    return;
  }
  Chart.register(
    BarController,
    BarElement,
    DoughnutController,
    ArcElement,
    LineController,
    LineElement,
    PointElement,
    CategoryScale,
    LinearScale,
    Tooltip,
    Legend,
    Filler
  );
  registered = true;
}
