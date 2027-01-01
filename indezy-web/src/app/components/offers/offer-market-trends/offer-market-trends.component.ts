import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, Input, LOCALE_ID, OnChanges, SimpleChanges, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatSelectModule } from '@angular/material/select';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { Subject, catchError, of, switchMap, tap } from 'rxjs';
import { OfferTrend, OfferTrendNight } from '../../../models/offer.models';
import { OfferService } from '../../../services/offer/offer.service';
import { resolvedLocale } from '../../../shared/locale/app-locale';

/** A row of the trends table: a figure now and its change over each span. */
interface TrendRow {
  label: string;
  now: string;
  changes: { text: string; tone: 'up' | 'down' | 'flat' | 'none' }[];
}

/** Precomputed SVG sparkline coordinates for the nightly median-rate history. */
interface TrendChart {
  points: string;
  areaPoints: string;
  minLabel: string;
  maxLabel: string;
  startLabel: string;
  endLabel: string;
  count: number;
}

/**
 * How the market of one of the profile's skills moved over 30, 90 and 365 days, in the region the feed is narrowed to
 * or in all of France (see docs/features.md#market-trends).
 */
@Component({
  selector: 'app-offer-market-trends',
  imports: [RouterLink, MatButtonModule, MatFormFieldModule, MatProgressSpinnerModule, MatSelectModule, TranslateModule],
  templateUrl: './offer-market-trends.component.html',
  styleUrls: ['./offer-market-trends.component.scss'],
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class OfferMarketTrendsComponent implements OnChanges {
  /** The one region the feed is narrowed to; all of France otherwise. */
  @Input() region?: string;
  /** Optional active skill filter from the feed, preselecting the trend skill. */
  @Input() skill?: string;

  trend: OfferTrend | null = null;
  rows: TrendRow[] = [];
  spans: number[] = [];
  chart: TrendChart | null = null;
  skillOptions: string[] = [];
  loading = true;
  failed = false;

  private readonly offerService = inject(OfferService);
  private readonly translate = inject(TranslateService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly fallbackLocale = inject(LOCALE_ID);
  private readonly load$ = new Subject<{ skill?: string; region?: string }>();
  private chosenSkill?: string;

  private get activeLocale(): string {
    return resolvedLocale(this.translate, this.fallbackLocale);
  }

  private formatEuros(value: number): string {
    return new Intl.NumberFormat(this.activeLocale, { style: 'currency', currency: 'EUR', maximumFractionDigits: 0 }).format(value);
  }

  constructor() {
    const destroyRef = inject(DestroyRef);
    this.load$.pipe(
      tap(() => {
        this.loading = true;
        this.failed = false;
        this.changes.markForCheck();
      }),
      switchMap(({ skill, region }) => this.offerService.marketTrends(skill, region).pipe(catchError(() => of(null)))),
      takeUntilDestroyed(destroyRef)
    ).subscribe(trend => {
      this.trend = trend;
      this.failed = trend === null;
      this.loading = false;
      this.present(trend);
      this.changes.markForCheck();
    });
    this.translate.onLangChange?.pipe(takeUntilDestroyed(destroyRef)).subscribe(() => {
      if (this.trend) {
        this.present(this.trend);
        this.changes.markForCheck();
      }
    });
  }

  ngOnChanges(changes: SimpleChanges): void {
    if (changes['skill']) {
      this.chosenSkill = this.skill;
    }
    this.load();
  }

  choose(skill: string): void {
    this.chosenSkill = skill;
    this.load();
  }

  load(): void {
    this.load$.next({ skill: this.chosenSkill ?? this.skill, region: this.region });
  }

  /** Where the market is read: the region, or all of France. */
  get where(): string {
    const region = this.trend?.regionName;
    return region ? this.translate.instant('offers.card.market.inRegion', { region }) : this.translate.instant('offers.card.market.inFrance');
  }

  private present(trend: OfferTrend | null): void {
    const baseSkills = trend?.skills ?? [];
    this.skillOptions = trend?.skill && !baseSkills.some(item => item.toLowerCase() === trend.skill!.toLowerCase())
      ? [trend.skill, ...baseSkills]
      : baseSkills;
    const latest = trend?.latest;
    if (!trend || !latest) {
      this.rows = [];
      this.spans = [];
      this.chart = null;
      return;
    }
    const changes = trend.changes ?? [];
    this.spans = changes.map(change => change.days);
    this.rows = [
      { label: this.translate.instant('offers.trends.median'), now: this.formatEuros(latest.median),
        changes: changes.map(change => this.change(change.medianPercent)) },
      { label: this.translate.instant('offers.trends.offers'), now: new Intl.NumberFormat(this.activeLocale).format(latest.offers),
        changes: changes.map(change => this.change(change.offersPercent)) }
    ];
    this.chart = this.buildChart(trend.nights ?? []);
  }

  private buildChart(nights: OfferTrendNight[]): TrendChart | null {
    if (nights.length < 2) {
      return null;
    }
    const width = 360;
    const height = 84;
    const padX = 4;
    const padY = 8;
    const medians = nights.map(night => night.median);
    const min = Math.min(...medians);
    const max = Math.max(...medians);
    const span = max - min || 1;
    const coords = nights.map((night, index) => {
      const x = padX + (index / (nights.length - 1)) * (width - padX * 2);
      const y = height - padY - ((night.median - min) / span) * (height - padY * 2);
      return `${x.toFixed(1)},${y.toFixed(1)}`;
    });
    const points = coords.join(' ');
    const areaPoints = `${padX.toFixed(1)},${(height - padY).toFixed(1)} ${points} ${(width - padX).toFixed(1)},${(height - padY).toFixed(1)}`;
    return {
      points,
      areaPoints,
      minLabel: this.formatEuros(min),
      maxLabel: this.formatEuros(max),
      startLabel: this.formatDay(nights[0].day),
      endLabel: this.formatDay(nights[nights.length - 1].day),
      count: nights.length
    };
  }

  private formatDay(day: string): string {
    const [year, month, date] = day.split('-').map(Number);
    return new Intl.DateTimeFormat(this.activeLocale, { day: 'numeric', month: 'short' }).format(new Date(year, month - 1, date));
  }

  private change(percent: number | undefined): TrendRow['changes'][number] {
    if (percent === undefined || percent === null) {
      return { text: '—', tone: 'none' };
    }
    const text = this.translate.instant('offers.trends.percent', { sign: percent > 0 ? '+' : percent < 0 ? '−' : '', value: Math.abs(percent) });
    return { text, tone: percent > 0 ? 'up' : percent < 0 ? 'down' : 'flat' };
  }
}
