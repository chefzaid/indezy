import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, OnDestroy, OnInit, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Subscription } from 'rxjs';
import { DatePipe, DecimalPipe } from '@angular/common';
import { HttpClient, HttpContext, HttpParams } from '@angular/common/http';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatSelectModule } from '@angular/material/select';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { currentLanguage, getAppLocale } from '../../shared/locale/app-locale';
import { environment } from '../../../environments/environment';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { AuthService } from '../../services/auth/auth.service';
import { PublicPageHeaderComponent } from '../../shared/components/public-page-header/public-page-header.component';
import { LoadFailedComponent } from '../../shared/components/load-failed/load-failed.component';
import { PublicSeoService } from '../../shared/services/public-seo.service';
import { saveBlob } from '../../shared/utils/download-file';

/** A figure: how many missions back it, their median daily rate and middle half. */
export interface MarketFigure {
  offers: number;
  median: number;
  low: number;
  high: number;
}

export interface MarketReport {
  quarter: string;
  from: string;
  to: string;
  offers: number;
  threshold: number;
  overall: MarketFigure | null;
  skills: { skill: string; figure: MarketFigure; previousMedian: number | null; bySeniority: Record<string, number>;
    byRegion: Record<string, number> }[];
  regions: { regionCode: string; name: string; figure: MarketFigure }[];
  quarters: string[];
}

const SENIORITIES = ['JUNIOR', 'CONFIRMED', 'SENIOR', 'EXPERT'];

/**
 * The quarterly market report (`/market-report`, open without an account, see docs/features.md#market-report): the daily
 * rates the feed's offers published in a quarter state, by skill, seniority and region, each figure backed by enough
 * missions or not given.
 */
@Component({
  selector: 'app-market-report',
  imports: [DatePipe, DecimalPipe, FormsModule, RouterLink, MatFormFieldModule, MatIconModule, MatInputModule, MatProgressSpinnerModule,
    MatSelectModule, TranslateModule, MatButtonModule, PublicPageHeaderComponent, LoadFailedComponent],
  template: `
    @if (!auth.isAuthenticated()) {
      <app-public-page-header></app-public-page-header>
    }
    <div class="report" data-market-report>
      <header>
        <h1>{{ 'marketReport.title' | translate }}</h1>
        <p class="intro">{{ 'marketReport.intro' | translate:{ threshold: report?.threshold ?? 10 } }}</p>
        @if (report) {
          <div class="header-controls">
            <mat-form-field appearance="outline" subscriptSizing="dynamic" class="quarter">
              <mat-label>{{ 'marketReport.quarter' | translate }}</mat-label>
              <mat-select [ngModel]="report.quarter" (ngModelChange)="selectQuarter($event)" data-market-report-quarter>
                @for (quarter of report.quarters; track quarter) {
                  <mat-option [value]="quarter">{{ quarter }}</mat-option>
                }
              </mat-select>
            </mat-form-field>
            @if (report.skills.length) {
              <button mat-stroked-button type="button" (click)="exportCsv()" data-market-report-csv>
                <mat-icon>download</mat-icon>{{ 'marketReport.exportCsv' | translate }}
              </button>
            }
          </div>
        }
      </header>
      @if (loading) {
        <div class="loading-container"><mat-spinner diameter="36" [attr.aria-label]="'common.loading' | translate"></mat-spinner></div>
      } @else if (report) {
        <p class="period">{{ 'marketReport.period' | translate:{ from: (report.from | date:'longDate':undefined:activeLocale), to: (report.to | date:'longDate':undefined:activeLocale),
          count: (report.offers | number:undefined:activeLocale) } }}</p>
        @if (report.overall; as overall) {
          <section class="card overall" data-market-report-overall>
            <h2>{{ 'marketReport.overall' | translate }}</h2>
            <p class="big">{{ overall.median | number:undefined:activeLocale }} €</p>
            <p class="range">{{ 'marketReport.range' | translate:{ low: (overall.low | number:undefined:activeLocale), high: (overall.high | number:undefined:activeLocale) } }}</p>
          </section>
        }
        @if (report.skills.length) {
          <section class="card">
            <div class="section-head">
              <h2>{{ 'marketReport.bySkill' | translate }}</h2>
              <div class="filters">
                <mat-form-field appearance="outline" subscriptSizing="dynamic" class="filter-field">
                  <mat-label>{{ 'marketReport.searchSkill' | translate }}</mat-label>
                  <input matInput maxlength="100" [(ngModel)]="skillFilter" [placeholder]="'marketReport.searchSkillHint' | translate" data-market-report-skill-search>
                </mat-form-field>
                @if (report.regions.length) {
                  <mat-form-field appearance="outline" subscriptSizing="dynamic" class="filter-field">
                    <mat-label>{{ 'marketReport.regionFilter' | translate }}</mat-label>
                    <mat-select [(ngModel)]="selectedRegion" data-market-report-region-filter>
                      <mat-option [value]="null">{{ 'marketReport.allRegions' | translate }}</mat-option>
                      @for (region of report.regions; track region.regionCode) {
                        <mat-option [value]="region.regionCode">{{ region.name }}</mat-option>
                      }
                    </mat-select>
                  </mat-form-field>
                }
              </div>
            </div>
            <div class="scroll" tabindex="0" role="region" [attr.aria-label]="'marketReport.bySkill' | translate">
              <table data-market-report-skills>
                <thead>
                  <tr>
                    <th scope="col">{{ 'marketReport.skill' | translate }}</th>
                    <th scope="col">{{ 'marketReport.missions' | translate }}</th>
                    <th scope="col">{{ 'marketReport.median' | translate }}</th>
                    <th scope="col">{{ 'marketReport.middleHalf' | translate }}</th>
                    <th scope="col">{{ 'marketReport.change' | translate }}</th>
                    @if (selectedRegion) {
                      <th scope="col" data-market-report-region-col>{{ selectedRegionName() }}</th>
                    }
                    @for (seniority of seniorities; track seniority) {
                      <th scope="col">{{ 'marketReport.seniorities.' + seniority | translate }}</th>
                    }
                  </tr>
                </thead>
                <tbody>
                  @for (skill of filteredSkills(); track skill.skill) {
                    <tr [attr.data-market-report-skill]="skill.skill">
                      <th scope="row">
                        @if (auth.isAuthenticated()) {
                          <a class="drilldown" [routerLink]="['/offers']"
                            [queryParams]="selectedRegion ? { skills: skill.skill, regions: selectedRegion } : { skills: skill.skill }">
                            {{ skill.skill }}
                          </a>
                        } @else {
                          {{ skill.skill }}
                        }
                      </th>
                      <td>{{ skill.figure.offers | number:undefined:activeLocale }}</td>
                      <td>{{ skill.figure.median | number:undefined:activeLocale }} €</td>
                      <td>{{ skill.figure.low | number:undefined:activeLocale }}–{{ skill.figure.high | number:undefined:activeLocale }} €</td>
                      <td>{{ change(skill.figure.median, skill.previousMedian) }}</td>
                      @if (selectedRegion) {
                        <td data-market-report-skill-region>{{ skill.byRegion[selectedRegion] ? (skill.byRegion[selectedRegion] | number:undefined:activeLocale) + ' €' : '—' }}</td>
                      }
                      @for (seniority of seniorities; track seniority) {
                        <td>{{ skill.bySeniority[seniority] ? (skill.bySeniority[seniority] | number:undefined:activeLocale) + ' €' : '—' }}</td>
                      }
                    </tr>
                  }
                </tbody>
              </table>
            </div>
          </section>
        }
        @if (report.regions.length) {
          <section class="card">
            <h2>{{ 'marketReport.byRegion' | translate }}</h2>
            <ul class="regions" data-market-report-regions>
              @for (region of report.regions; track region.regionCode) {
                <li [class.active]="selectedRegion === region.regionCode">
                  <button type="button" class="region-pick" [attr.aria-pressed]="selectedRegion === region.regionCode" (click)="toggleRegion(region.regionCode)">
                    <span>{{ region.name }}</span>
                    <strong>{{ region.figure.median | number:undefined:activeLocale }} €</strong>
                  </button>
                  <small>
                    {{ 'marketReport.missionsCount' | translate:{ count: region.figure.offers } }} ·
                    {{ region.figure.low | number:undefined:activeLocale }}–{{ region.figure.high | number:undefined:activeLocale }} €
                    @if (auth.isAuthenticated()) {
                      · <a class="drilldown" [routerLink]="['/offers']" [queryParams]="{ regions: region.regionCode }">{{ 'marketReport.viewOffers' | translate }}</a>
                    }
                  </small>
                </li>
              }
            </ul>
          </section>
        }
        @if (!report.overall) {
          <p class="empty" data-market-report-empty>{{ 'marketReport.empty' | translate:{ threshold: report.threshold } }}</p>
        }
        <p class="method">{{ 'marketReport.method' | translate }}</p>
      } @else {
        <div data-market-report-failed>
          <app-load-failed messageKey="marketReport.loadError" (retry)="retry()"></app-load-failed>
        </div>
      }
    </div>
  `,
  styles: [`
    .report { display: flex; flex-direction: column; gap: 16px; width: 100%; max-width: 1080px; margin: 0 auto; padding: 0 16px 24px;
      box-sizing: border-box; }
    header { display: flex; flex-wrap: wrap; align-items: flex-end; gap: 8px 16px; }
    header h1 { flex-basis: 100%; margin: 8px 0 0; font-size: 1.75rem; }
    .intro { flex: 1 1 320px; margin: 0; color: var(--app-text-muted); }
    .header-controls { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
    .quarter { width: 160px; }
    .section-head { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 8px 16px; margin-bottom: 12px; }
    .section-head h2 { margin: 0; }
    .filters { display: flex; flex-wrap: wrap; gap: 8px; }
    .filter-field { width: 200px; }
    .period, .method, .empty { margin: 0; color: var(--app-text-muted); font-size: .875rem; }
    .card { padding: 16px 20px; border: 1px solid var(--app-border); border-radius: var(--app-radius); background: var(--app-surface); box-shadow: var(--app-card-shadow); }
    .card h2 { margin: 0 0 12px; font-size: 1.1rem; }
    .big { margin: 0; font-size: 2rem; font-weight: 700; }
    .range { margin: 4px 0 0; color: var(--app-text-muted); }
    .scroll { overflow-x: auto; border-radius: 8px; }
    .scroll:focus-visible { outline: 2px solid var(--app-link); outline-offset: 2px; }
    table { width: 100%; border-collapse: collapse; font-size: .875rem; }
    th, td { padding: 6px 8px; text-align: right; white-space: nowrap; border-bottom: 1px solid var(--app-border); }
    th:first-child, td:first-child { text-align: left; }
    .drilldown { color: var(--app-link); text-decoration: none; }
    .drilldown:hover { text-decoration: underline; }
    .regions { display: grid; grid-template-columns: repeat(auto-fill, minmax(min(240px, 100%), 1fr)); gap: 10px; margin: 0; padding: 0; list-style: none; }
    .regions li { display: flex; flex-direction: column; gap: 4px; padding: 8px 10px; border-radius: 8px; border: 1px solid var(--app-border); }
    .regions li.active { border-color: var(--app-link); background: color-mix(in srgb, var(--app-link) 6%, var(--app-surface)); }
    .region-pick { display: flex; align-items: baseline; justify-content: space-between; gap: 8px; padding: 0; border: none; background: none; font: inherit; color: inherit; cursor: pointer; text-align: left; }
    .regions small { color: var(--app-text-muted); }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class MarketReportComponent implements OnInit, OnDestroy {
  readonly auth = inject(AuthService);
  private readonly http = inject(HttpClient);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly seo = inject(PublicSeoService);
  private readonly translate = inject(TranslateService);
  private readonly changes = inject(ChangeDetectorRef);
  readonly seniorities = SENIORITIES;
  report: MarketReport | null = null;
  loading = true;
  skillFilter = '';
  selectedRegion: string | null = null;
  /** The quarter last asked for, read again on **Retry**. */
  private quarter: string | null = null;

  get activeLocale(): string {
    return getAppLocale(currentLanguage(this.translate));
  }

  ngOnInit(): void {
    const initialQuarter = this.route.snapshot?.queryParamMap?.get('quarter') ?? null;
    this.load(initialQuarter);
    this.applySeo();
    this.translate.onLangChange?.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(() => this.changes.markForCheck());
  }

  ngOnDestroy(): void {
    this.seo.clear();
  }

  selectQuarter(quarter: string): void {
    void this.router.navigate([], {
      relativeTo: this.route,
      queryParams: { quarter },
      queryParamsHandling: 'merge',
      replaceUrl: true
    });
    this.load(quarter);
  }

  retry(): void {
    this.load(this.quarter);
  }

  private readonly destroyRef = inject(DestroyRef);
  private loadSub?: Subscription;

  load(quarter: string | null): void {
    this.loading = true;
    this.quarter = quarter;
    this.loadSub?.unsubscribe();
    const params = quarter ? new HttpParams().set('quarter', quarter) : new HttpParams();
    // The page says itself that the report could not be read.
    this.loadSub = this.http.get<MarketReport>(`${environment.apiUrl}/public/market-report`, { params,
      context: new HttpContext().set(SILENT_HTTP_ERRORS, true) })
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
      next: report => {
        this.report = report;
        if (this.selectedRegion && !report.regions.some(r => r.regionCode === this.selectedRegion)) {
          this.selectedRegion = null;
        }
        this.loading = false;
        this.applySeo();
        this.changes.markForCheck();
      },
      error: () => {
        this.report = null;
        this.loading = false;
        this.changes.markForCheck();
      }
    });
  }

  filteredSkills(): MarketReport['skills'] {
    const skills = this.report?.skills ?? [];
    const term = this.skillFilter.trim().toLowerCase();
    return skills.filter(item => {
      if (term && !item.skill.toLowerCase().includes(term)) {
        return false;
      }
      return true;
    });
  }

  selectedRegionName(): string {
    return this.report?.regions.find(r => r.regionCode === this.selectedRegion)?.name ?? this.selectedRegion ?? '';
  }

  toggleRegion(regionCode: string): void {
    this.selectedRegion = this.selectedRegion === regionCode ? null : regionCode;
    this.changes.markForCheck();
  }

  exportCsv(): void {
    if (!this.report) {
      return;
    }
    const headers = ['Skill', 'Offers', 'Median (EUR)', 'P25 (EUR)', 'P75 (EUR)', 'Previous Median (EUR)', ...SENIORITIES,
      ...(this.selectedRegion ? [this.selectedRegionName()] : [])];
    const rows = this.filteredSkills().map(skill => [
      skill.skill,
      String(skill.figure.offers),
      String(skill.figure.median),
      String(skill.figure.low),
      String(skill.figure.high),
      skill.previousMedian === null ? '' : String(skill.previousMedian),
      ...SENIORITIES.map(level => skill.bySeniority[level] ? String(skill.bySeniority[level]) : ''),
      ...(this.selectedRegion ? [skill.byRegion[this.selectedRegion] ? String(skill.byRegion[this.selectedRegion]) : ''] : [])
    ]);
    const csv = '\uFEFF' + [headers, ...rows].map(row => row.map(cell => this.csvCell(cell)).join(',')).join('\r\n');
    saveBlob(new Blob([csv], { type: 'text/csv;charset=utf-8' }), `indezy-market-report-${this.report.quarter}.csv`);
  }

  /** The change of the median since the previous quarter, as a signed percentage; a dash without one. */
  change(median: number, previous: number | null): string {
    if (!previous) {
      return '—';
    }
    const percent = Math.round((median - previous) * 100 / previous);
    return (percent > 0 ? '+' : '') + percent + ' %';
  }

  private csvCell(value: string): string {
    const safe = /^[=+\-@\t\r]/.test(value) ? `'${value}` : value;
    return `"${safe.replace(/"/g, '""')}"`;
  }

  private applySeo(): void {
    const lang = currentLanguage(this.translate);
    const title = this.translate.instant('marketReport.title');
    const description = this.translate.instant('marketReport.intro', { threshold: this.report?.threshold ?? 10 });
    this.seo.apply({
      title: this.report ? `${title} (${this.report.quarter}) — Indezy` : `${title} — Indezy`,
      description,
      canonicalPath: '/market-report',
      language: lang,
      ogType: 'website'
    });
  }
}
