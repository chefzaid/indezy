import {
  ChangeDetectionStrategy,
  ChangeDetectorRef,
  Component,
  DestroyRef,
  ElementRef,
  OnInit,
  ViewChild,
  inject
} from '@angular/core';
import { DatePipe, DecimalPipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Subscription } from 'rxjs';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatSelectModule } from '@angular/material/select';
import { TranslateModule } from '@ngx-translate/core';
import {
  CashflowForecast,
  CashflowMonth,
  CashflowSimulationRequest,
  CashflowSimulationResponse
} from '../../models';
import { AuthService } from '../../services/auth/auth.service';
import { CashflowService } from '../../services/cashflow/cashflow.service';
import { NotificationService } from '../../services/notification/notification.service';
import { PageHeaderComponent } from '../../shared/components/page-header/page-header.component';
import { LoadFailedComponent } from '../../shared/components/load-failed/load-failed.component';

const BALANCE_STORAGE_KEY = 'indezy.cashflow.startingBalance';

@Component({
  selector: 'app-cashflow',
  imports: [
    DatePipe,
    DecimalPipe,
    FormsModule,
    MatButtonModule,
    MatCardModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    MatProgressSpinnerModule,
    MatSelectModule,
    TranslateModule,
    PageHeaderComponent,
    LoadFailedComponent
  ],
  templateUrl: './cashflow.component.html',
  styleUrls: ['./cashflow.component.scss'],
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class CashflowComponent implements OnInit {
  private readonly api = inject(CashflowService);
  private readonly auth = inject(AuthService, { optional: true });
  private readonly notifications = inject(NotificationService);
  private readonly cdr = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);

  private resizeObserver: ResizeObserver | null = null;
  private forecastSub?: Subscription;
  private simulateSub?: Subscription;
  private chartTimer: ReturnType<typeof setTimeout> | null = null;
  private destroyed = false;
  loadFailed = false;

  @ViewChild('cashflowCanvas') canvasRef?: ElementRef<HTMLCanvasElement>;

  months = 12;
  startingBalance = this.loadSavedBalance();
  loading = false;
  simulating = false;
  showTableView = false;
  expandedMonth: string | null = null;

  forecast: CashflowForecast | null = null;
  simulation: CashflowSimulationResponse | null = null;

  simRequest: CashflowSimulationRequest = {
    startingBalance: this.startingBalance,
    months: 12,
    dailyRateOverride: null,
    renewalShiftMonths: 0,
    benchWeeks: 0,
    vacationWeeks: 0,
    plannedLargeExpense: 0,
    plannedExpenseMonth: null,
    monthlyRemunerationDraw: 0
  };

  get activeForecast(): CashflowForecast | null {
    return this.simulation ? this.simulation.simulated : this.forecast;
  }

  ngOnInit(): void {
    this.destroyRef.onDestroy(() => {
      this.destroyed = true;
      this.clearChartTimer();
      this.disconnectResizeObserver();
      this.forecastSub?.unsubscribe();
      this.simulateSub?.unsubscribe();
    });
    this.loadForecast();
  }

  loadForecast(): void {
    this.saveBalance(this.startingBalance);
    this.simRequest.startingBalance = this.startingBalance;
    this.simRequest.months = this.months;
    this.loading = true;
    this.loadFailed = false;
    this.simulation = null;
    this.cdr.markForCheck();
    this.forecastSub?.unsubscribe();
    this.simulateSub?.unsubscribe();
    this.simulating = false;
    this.forecastSub = this.api.forecast(this.months, this.startingBalance)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: res => {
          this.forecast = res;
          this.loading = false;
          this.loadFailed = false;
          this.cdr.markForCheck();
          this.scheduleChartDraw();
        },
        error: () => {
          this.loading = false;
          this.loadFailed = !this.forecast;
          this.notifications.error('cashflow.loadError');
          this.cdr.markForCheck();
        }
      });
  }

  runSimulation(): void {
    this.saveBalance(this.startingBalance);
    this.simRequest.startingBalance = this.startingBalance;
    this.simRequest.months = this.months;
    this.simulating = true;
    this.cdr.markForCheck();
    this.forecastSub?.unsubscribe();
    this.simulateSub?.unsubscribe();
    this.loading = false;
    this.simulateSub = this.api.simulate(this.simRequest)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: res => {
          this.simulation = res;
          this.forecast = res.baseline;
          this.simulating = false;
          this.loadFailed = false;
          this.cdr.markForCheck();
          this.scheduleChartDraw();
        },
        error: () => {
          this.simulating = false;
          this.notifications.error('cashflow.simulateError');
          this.cdr.markForCheck();
        }
      });
  }

  resetSimulation(): void {
    this.simulateSub?.unsubscribe();
    this.simulating = false;
    this.simRequest = {
      startingBalance: this.startingBalance,
      months: this.months,
      dailyRateOverride: null,
      renewalShiftMonths: 0,
      benchWeeks: 0,
      vacationWeeks: 0,
      plannedLargeExpense: 0,
      plannedExpenseMonth: null,
      monthlyRemunerationDraw: 0
    };
    this.simulation = null;
    this.cdr.markForCheck();
    this.scheduleChartDraw();
  }

  toggleTableView(): void {
    this.showTableView = !this.showTableView;
    this.cdr.markForCheck();
    if (this.showTableView) {
      this.clearChartTimer();
      this.disconnectResizeObserver();
    } else {
      this.scheduleChartDraw();
    }
  }

  toggleMonth(month: CashflowMonth): void {
    this.expandedMonth = this.expandedMonth === month.month ? null : month.month;
    this.cdr.markForCheck();
  }

  totalOut(m: CashflowMonth): number {
    return m.taxOut + m.contributionsOut + m.expensesOut + m.remunerationOut;
  }

  private storageKey(): string {
    const userId = this.auth?.getUser?.()?.id;
    return userId ? `${BALANCE_STORAGE_KEY}.${userId}` : BALANCE_STORAGE_KEY;
  }

  private loadSavedBalance(): number {
    try {
      const raw = globalThis.localStorage?.getItem(this.storageKey())
        ?? globalThis.localStorage?.getItem(BALANCE_STORAGE_KEY);
      const parsed = raw ? Number(raw) : 15000;
      return Number.isFinite(parsed) && parsed >= 0 ? parsed : 15000;
    } catch {
      return 15000;
    }
  }

  private saveBalance(value: number): void {
    try {
      globalThis.localStorage?.setItem(this.storageKey(), String(Math.max(0, value || 0)));
    } catch {
      // ignore storage errors in restricted environments
    }
  }

  private clearChartTimer(): void {
    if (this.chartTimer !== null) {
      clearTimeout(this.chartTimer);
      this.chartTimer = null;
    }
  }

  private scheduleChartDraw(): void {
    if (this.showTableView || this.destroyed) {
      return;
    }
    this.clearChartTimer();
    this.chartTimer = setTimeout(() => {
      this.chartTimer = null;
      if (this.destroyed || this.showTableView) {
        return;
      }
      this.drawChart();
      this.observeCanvasResize();
    }, 0);
  }

  private observeCanvasResize(): void {
    const canvas = this.canvasRef?.nativeElement;
    if (!canvas || typeof ResizeObserver === 'undefined') {
      return;
    }
    this.disconnectResizeObserver();
    this.resizeObserver = new ResizeObserver(() => this.drawChart());
    this.resizeObserver.observe(canvas);
  }

  private disconnectResizeObserver(): void {
    this.resizeObserver?.disconnect();
    this.resizeObserver = null;
  }

  private formatTick(val: number): string {
    const abs = Math.abs(val);
    if (abs >= 1000) {
      const k = val / 1000;
      return `${Number.isInteger(k) ? k : k.toFixed(1)}k€`;
    }
    return `${Math.round(val)}€`;
  }

  private drawChart(): void {
    const canvas = this.canvasRef?.nativeElement;
    const active = this.activeForecast;
    if (!canvas || !active || active.timeline.length === 0) {
      return;
    }
    const ctx = canvas.getContext('2d');
    if (!ctx) {
      return;
    }
    const timeline = active.timeline;
    const width = canvas.clientWidth || 760;
    const height = 260;
    const dpr = Math.min(window.devicePixelRatio || 1, 2);
    canvas.width = width * dpr;
    canvas.height = height * dpr;
    canvas.style.height = `${height}px`;
    ctx.scale(dpr, dpr);
    ctx.clearRect(0, 0, width, height);

    const padLeft = 56;
    const padRight = 20;
    const padTop = 20;
    const padBottom = 32;
    const chartW = Math.max(100, width - padLeft - padRight);
    const chartH = height - padTop - padBottom;

    const maxBar = Math.max(
      ...timeline.map(m => Math.max(m.cashIn, this.totalOut(m), Math.abs(m.endingBalance))),
      1000
    );
    const minVal = Math.min(0, ...timeline.map(m => m.endingBalance));
    const span = Math.max(1, maxBar - minVal);
    const yOf = (val: number): number => padTop + ((maxBar - val) / span) * chartH;
    const zeroY = yOf(0);
    const labelColor = getComputedStyle(canvas).color || '#1f2937';

    // Y-axis ticks & faint gridlines
    const ticks = minVal < 0 ? [maxBar, maxBar / 2, 0, minVal] : [maxBar, maxBar / 2, 0];
    ctx.font = '11px system-ui, sans-serif';
    ctx.textAlign = 'right';
    ctx.textBaseline = 'middle';
    ticks.forEach(t => {
      const y = yOf(t);
      ctx.strokeStyle = t === 0 ? 'rgba(128,128,128,0.45)' : 'rgba(128,128,128,0.16)';
      ctx.lineWidth = 1;
      ctx.beginPath();
      ctx.moveTo(padLeft, y);
      ctx.lineTo(width - padRight, y);
      ctx.stroke();
      ctx.fillStyle = labelColor;
      ctx.fillText(this.formatTick(t), padLeft - 6, y);
    });
    ctx.textBaseline = 'alphabetic';

    const step = chartW / timeline.length;
    const barW = Math.max(6, Math.min(18, step * 0.28));

    timeline.forEach((m, i) => {
      const cx = padLeft + i * step + step / 2;
      const inH = Math.abs(yOf(m.cashIn) - zeroY);
      ctx.fillStyle = '#10b981';
      ctx.fillRect(cx - barW - 1, zeroY - inH, barW, inH);

      const outVal = this.totalOut(m);
      const outH = Math.abs(yOf(outVal) - zeroY);
      ctx.fillStyle = '#ef4444';
      ctx.fillRect(cx + 1, zeroY - outH, barW, outH);

      ctx.fillStyle = labelColor;
      ctx.font = '11px system-ui, sans-serif';
      ctx.textAlign = 'center';
      ctx.fillText(m.month.slice(2), cx, height - 10);
    });

    // Ending balance line
    ctx.strokeStyle = '#6366f1';
    ctx.lineWidth = 2.5;
    ctx.beginPath();
    timeline.forEach((m, i) => {
      const cx = padLeft + i * step + step / 2;
      const y = yOf(m.endingBalance);
      if (i === 0) {
        ctx.moveTo(cx, y);
      } else {
        ctx.lineTo(cx, y);
      }
    });
    ctx.stroke();
  }
}
