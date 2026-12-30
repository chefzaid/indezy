import { CrossoverResponse, LegalStatus, SimulationResult, SweepResponse } from '../../models';

export function drawSimulatorCompareChart(
  canvas: HTMLCanvasElement,
  results: readonly SimulationResult[],
  statusLabel: (status: LegalStatus) => string,
  pureOperatingExpenses: (r: SimulationResult) => number
): void {
  if (!results.length) {
    return;
  }
  const ctx = canvas.getContext('2d');
  if (!ctx) {
    return;
  }
  const width = canvas.clientWidth || 720;
  const rowHeight = 36;
  const height = Math.max(180, results.length * rowHeight + 48);
  const dpr = Math.min(window.devicePixelRatio || 1, 2);
  canvas.width = width * dpr;
  canvas.height = height * dpr;
  canvas.style.height = `${height}px`;
  ctx.scale(dpr, dpr);
  ctx.clearRect(0, 0, width, height);

  const maxCa = Math.max(...results.map(r => r.annualRevenueHt), 1);
  const labelWidth = 190;
  const barArea = Math.max(120, width - labelWidth - 72);

  results.forEach((r, idx) => {
    const y = 16 + idx * rowHeight;
    ctx.fillStyle = getComputedStyle(canvas).color || '#1f2937';
    ctx.font = '12px system-ui, sans-serif';
    ctx.textBaseline = 'middle';
    const label = statusLabel(r.status);
    ctx.fillText(label.length > 27 ? `${label.slice(0, 26)}…` : label, 4, y + 12);

    let x = labelWidth;
    const segments: { value: number; color: string }[] = [
      { value: r.netImmediateCashAnnual, color: '#10b981' },
      { value: r.taxFreePerksAnnual + r.retirementAndSavingsAnnual, color: '#6366f1' },
      { value: r.retainedCompanyCashAnnual, color: '#0ea5e9' },
      { value: pureOperatingExpenses(r), color: '#14b8a6' },
      { value: r.socialContributions, color: '#f59e0b' },
      { value: r.corporateTax + r.incomeTax + r.flatTaxAndPs + r.pumaTax, color: '#ef4444' }
    ];
    for (const seg of segments) {
      const w = Math.max(0, (seg.value / maxCa) * barArea);
      if (w > 0.5) {
        ctx.fillStyle = seg.color;
        ctx.fillRect(x, y + 4, w, 16);
        x += w;
      }
    }
    ctx.fillStyle = getComputedStyle(canvas).color || '#1f2937';
    ctx.fillText(`${r.effectiveRetentionPercent.toFixed(1)}%`, labelWidth + barArea + 8, y + 12);
  });
}

export function drawSimulatorSweepChart(canvas: HTMLCanvasElement, sweep: SweepResponse): void {
  if (!sweep.points.length) {
    return;
  }
  const ctx = canvas.getContext('2d');
  if (!ctx) {
    return;
  }
  const width = canvas.clientWidth || 720;
  const height = 220;
  const dpr = Math.min(window.devicePixelRatio || 1, 2);
  canvas.width = width * dpr;
  canvas.height = height * dpr;
  canvas.style.height = `${height}px`;
  ctx.scale(dpr, dpr);
  ctx.clearRect(0, 0, width, height);

  const pad = { left: 58, right: 20, top: 20, bottom: 28 };
  const plotW = Math.max(100, width - pad.left - pad.right);
  const plotH = height - pad.top - pad.bottom;
  const maxY = Math.max(...sweep.points.map(p => Math.max(p.totalNetWealthAnnual, p.netImmediateCashAnnual)), 1);
  const xOf = (pct: number): number => pad.left + (pct / 100) * plotW;
  const yOf = (val: number): number => pad.top + plotH - (val / maxY) * plotH;

  const textColor = getComputedStyle(canvas).color || '#1f2937';
  ctx.strokeStyle = 'rgba(148, 163, 184, 0.25)';
  ctx.lineWidth = 1;
  for (let i = 0; i <= 4; i++) {
    const y = pad.top + (plotH * i) / 4;
    ctx.beginPath();
    ctx.moveTo(pad.left, y);
    ctx.lineTo(width - pad.right, y);
    ctx.stroke();
    ctx.fillStyle = textColor;
    ctx.font = '11px system-ui, sans-serif';
    ctx.fillText(`${Math.round(((4 - i) / 4) * maxY / 1000)}k €`, 4, y + 4);
  }

  const markerColors: Record<string, string> = {
    FOUR_QUARTERS: '#f59e0b',
    PUMA_FLOOR: '#ef4444',
    OPTIMAL_WEALTH: '#6366f1',
    OPTIMAL_SAFE: '#10b981'
  };
  for (const m of sweep.markers) {
    const mx = xOf(m.salarySharePercent);
    ctx.save();
    ctx.setLineDash([4, 3]);
    ctx.strokeStyle = markerColors[m.code] ?? '#64748b';
    ctx.beginPath();
    ctx.moveTo(mx, pad.top);
    ctx.lineTo(mx, pad.top + plotH);
    ctx.stroke();
    ctx.restore();
  }

  const drawSeries = (getter: (p: SweepResponse['points'][number]) => number, color: string): void => {
    ctx.strokeStyle = color;
    ctx.lineWidth = 2.5;
    ctx.beginPath();
    sweep.points.forEach((p, idx) => {
      const px = xOf(p.salarySharePercent);
      const py = yOf(getter(p));
      if (idx === 0) {
        ctx.moveTo(px, py);
      } else {
        ctx.lineTo(px, py);
      }
    });
    ctx.stroke();
  };
  drawSeries(p => p.totalNetWealthAnnual, '#6366f1');
  drawSeries(p => p.netImmediateCashAnnual, '#10b981');

  ctx.fillStyle = textColor;
  ctx.font = '11px system-ui, sans-serif';
  for (const pct of [0, 25, 50, 75, 100]) {
    ctx.fillText(`${pct}%`, xOf(pct) - 10, height - 8);
  }
}

export function drawSimulatorCrossoverChart(canvas: HTMLCanvasElement, cross: CrossoverResponse): void {
  if (!cross.series.length || !cross.revenuePointsHt.length) {
    return;
  }
  const ctx = canvas.getContext('2d');
  if (!ctx) {
    return;
  }
  const width = canvas.clientWidth || 720;
  const height = 240;
  const dpr = Math.min(window.devicePixelRatio || 1, 2);
  canvas.width = width * dpr;
  canvas.height = height * dpr;
  canvas.style.height = `${height}px`;
  ctx.scale(dpr, dpr);
  ctx.clearRect(0, 0, width, height);

  const pad = { left: 58, right: 20, top: 20, bottom: 28 };
  const plotW = Math.max(100, width - pad.left - pad.right);
  const plotH = height - pad.top - pad.bottom;
  const revs = cross.revenuePointsHt;
  const minX = revs[0];
  const maxX = Math.max(revs[revs.length - 1], minX + 1);
  const maxY = Math.max(...cross.series.flatMap(s => s.totalWealthByRevenue), 1);
  const xOf = (rev: number): number => pad.left + ((rev - minX) / (maxX - minX)) * plotW;
  const yOf = (val: number): number => pad.top + plotH - (val / maxY) * plotH;

  const textColor = getComputedStyle(canvas).color || '#1f2937';
  ctx.strokeStyle = 'rgba(148, 163, 184, 0.25)';
  ctx.lineWidth = 1;
  for (let i = 0; i <= 4; i++) {
    const y = pad.top + (plotH * i) / 4;
    ctx.beginPath();
    ctx.moveTo(pad.left, y);
    ctx.lineTo(width - pad.right, y);
    ctx.stroke();
    ctx.fillStyle = textColor;
    ctx.font = '11px system-ui, sans-serif';
    ctx.fillText(`${Math.round(((4 - i) / 4) * maxY / 1000)}k €`, 4, y + 4);
  }

  const palette = ['#10b981', '#f59e0b', '#6366f1', '#0ea5e9', '#ef4444', '#8b5cf6'];
  cross.series.forEach((s, sIdx) => {
    ctx.strokeStyle = palette[sIdx % palette.length];
    ctx.lineWidth = 2.2;
    ctx.beginPath();
    s.totalWealthByRevenue.forEach((val, idx) => {
      const px = xOf(revs[idx]);
      const py = yOf(val);
      if (idx === 0) {
        ctx.moveTo(px, py);
      } else {
        ctx.lineTo(px, py);
      }
    });
    ctx.stroke();
  });

  ctx.fillStyle = textColor;
  ctx.font = '11px system-ui, sans-serif';
  for (const r of [40000, 83600, 140000, 200000, 260000]) {
    ctx.fillText(`${Math.round(r / 1000)}k`, xOf(r) - 10, height - 8);
  }
}
