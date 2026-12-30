import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Subscription } from 'rxjs';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { HttpClient } from '@angular/common/http';
import { ActivatedRoute, RouterModule } from '@angular/router';
import { MatCardModule } from '@angular/material/card';
import { MatButtonModule } from '@angular/material/button';
import { MatButtonToggleModule } from '@angular/material/button-toggle';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { environment } from '../../../environments/environment';
import { currentLanguage, getAppLocale } from '../../shared/locale/app-locale';
import { PublicPageHeaderComponent } from '../../shared/components/public-page-header/public-page-header.component';
import { ComparisonResponse, ReverseTjmResult } from '../../models/simulator.models';

export interface PublicTjmResponse {
  taxYear: number;
  comparison: ComparisonResponse;
  reverse: ReverseTjmResult | null;
}

@Component({
  selector: 'app-public-tjm-calculator',
  standalone: true,
  imports: [
    CommonModule, FormsModule, RouterModule, MatCardModule, MatButtonModule, MatButtonToggleModule,
    MatFormFieldModule, MatInputModule, MatIconModule, MatProgressSpinnerModule, TranslateModule,
    PublicPageHeaderComponent
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <app-public-page-header></app-public-page-header>
    <div class="calc-page" data-public-tjm-calculator>
      <header class="hero">
        <h1>{{ 'publicCalc.tjm.title' | translate }}</h1>
        <p class="lead">{{ 'publicCalc.tjm.subtitle' | translate }}</p>
      </header>

      <mat-card class="controls-card">
        <mat-card-content>
          <div class="mode-row">
            <mat-button-toggle-group [value]="mode()" (change)="mode.set($event.value); calculate()" [attr.aria-label]="'publicCalc.tjm.title' | translate">
              <mat-button-toggle value="forward">{{ 'publicCalc.tjm.modeForward' | translate }}</mat-button-toggle>
              <mat-button-toggle value="reverse">{{ 'publicCalc.tjm.modeReverse' | translate }}</mat-button-toggle>
            </mat-button-toggle-group>
          </div>
          <form class="inputs-grid" (ngSubmit)="calculate()">
            @if (mode() === 'forward') {
              <mat-form-field appearance="outline" subscriptSizing="dynamic">
                <mat-label>{{ 'publicCalc.tjm.dailyRate' | translate }}</mat-label>
                <input matInput type="number" min="50" max="10000" [(ngModel)]="tjm" name="tjm">
                <span matTextSuffix>{{ 'common.eurPerDay' | translate }}</span>
              </mat-form-field>
            } @else {
              <mat-form-field appearance="outline" subscriptSizing="dynamic">
                <mat-label>{{ 'publicCalc.tjm.targetNet' | translate }}</mat-label>
                <input matInput type="number" min="500" max="50000" [(ngModel)]="targetNetMonthly" name="targetNet">
                <span matTextSuffix>{{ 'common.eurPerMonth' | translate }}</span>
              </mat-form-field>
            }
            <mat-form-field appearance="outline" subscriptSizing="dynamic">
              <mat-label>{{ 'publicCalc.tjm.billedDays' | translate }}</mat-label>
              <input matInput type="number" min="20" max="300" [(ngModel)]="billedDays" name="billedDays">
            </mat-form-field>
            <mat-form-field appearance="outline" subscriptSizing="dynamic">
              <mat-label>{{ 'publicCalc.tjm.annualExpenses' | translate }}</mat-label>
              <input matInput type="number" min="0" max="200000" [(ngModel)]="annualExpenses" name="annualExpenses">
              <span matTextSuffix>€</span>
            </mat-form-field>
            <button mat-flat-button color="primary" type="submit" [disabled]="loading()" data-run-tjm-calc>
              <mat-icon>calculate</mat-icon>
              {{ 'publicCalc.tjm.calculate' | translate }}
            </button>
          </form>
        </mat-card-content>
      </mat-card>

      @if (loading()) {
        <div class="center-state"><mat-spinner diameter="32" [attr.aria-label]="'common.loading' | translate"></mat-spinner></div>
      } @else if (error()) {
        <mat-card class="results-card error-card" role="alert" data-tjm-calc-error>
          <mat-card-content class="error-row">
            <mat-icon aria-hidden="true">error_outline</mat-icon>
            <span>{{ 'common.loadError' | translate }}</span>
            <button mat-stroked-button type="button" (click)="calculate()">{{ 'common.retry' | translate }}</button>
          </mat-card-content>
        </mat-card>
      } @else if (result(); as res) {
        @if (mode() === 'forward') {
          <mat-card class="results-card" data-tjm-comparison-table>
            <mat-card-header>
              <mat-card-title>{{ 'publicCalc.tjm.resultsTitle' | translate:{ year: res.taxYear } }}</mat-card-title>
            </mat-card-header>
            <mat-card-content>
              <div class="table-wrap" tabindex="0">
                <table>
                  <thead>
                    <tr>
                      <th scope="col">{{ 'publicCalc.tjm.colStatus' | translate }}</th>
                      <th scope="col">{{ 'publicCalc.tjm.colRevenue' | translate }}</th>
                      <th scope="col">{{ 'publicCalc.tjm.colNetMonthly' | translate }}</th>
                      <th scope="col">{{ 'publicCalc.tjm.colNetAnnual' | translate }}</th>
                      <th scope="col">{{ 'publicCalc.tjm.colEffectiveRate' | translate }}</th>
                    </tr>
                  </thead>
                  <tbody>
                    @for (row of res.comparison.results; track row.status) {
                      <tr [class.best]="row.status === res.comparison.bestByCash">
                        <td><strong>{{ 'simulators.statuses.' + row.status | translate }}</strong></td>
                        <td>{{ row.annualRevenueHt | number:'1.0-0':activeLocale }} €</td>
                        <td><strong>{{ row.netImmediateCashMonthly | number:'1.0-0':activeLocale }} {{ 'common.eurPerMonth' | translate }}</strong></td>
                        <td>{{ row.netImmediateCashAnnual | number:'1.0-0':activeLocale }} €</td>
                        <td>{{ row.effectiveRetentionPercent | number:'1.1-1':activeLocale }} %</td>
                      </tr>
                    }
                  </tbody>
                </table>
              </div>
            </mat-card-content>
          </mat-card>
        } @else if (res.reverse; as rev) {
          <mat-card class="results-card" data-tjm-reverse-table>
            <mat-card-header>
              <mat-card-title>{{ 'publicCalc.tjm.reverseTitle' | translate:{ target: (computedTargetNet() | number:'1.0-0':activeLocale) } }}</mat-card-title>
            </mat-card-header>
            <mat-card-content>
              <ul class="reverse-list">
                @for (item of rev.byStatus; track item.status) {
                  <li>
                    <strong>{{ 'simulators.statuses.' + item.status | translate }}</strong>
                    <span>{{ item.requiredTjm | number:'1.0-0':activeLocale }} {{ 'common.eurPerDay' | translate }}</span>
                  </li>
                }
              </ul>
            </mat-card-content>
          </mat-card>
        }
      }

      <mat-card class="cta-card">
        <mat-card-content class="cta-row">
          <div>
            <h2>{{ 'publicCalc.tjm.ctaTitle' | translate }}</h2>
            <p>{{ 'publicCalc.tjm.ctaText' | translate }}</p>
          </div>
          <a mat-flat-button color="primary" routerLink="/register">{{ 'publicCalc.tjm.ctaButton' | translate }}</a>
        </mat-card-content>
      </mat-card>
    </div>
  `,
  styles: [`
    .calc-page { max-width: 980px; margin: 0 auto; padding: 24px 16px 48px; display: flex; flex-direction: column; gap: 20px; box-sizing: border-box; }
    .hero h1 { margin: 0 0 8px; font-size: 1.9rem; overflow-wrap: anywhere; }
    .lead { margin: 0; opacity: 0.8; }
    .mode-row { margin-bottom: 16px; max-width: 100%; }
    .mode-row mat-button-toggle-group { max-width: 100%; flex-wrap: wrap; }
    .inputs-grid { display: flex; flex-wrap: wrap; gap: 12px; align-items: center; }
    .center-state { display: flex; justify-content: center; padding: 32px; }
    .error-row { display: flex; align-items: center; gap: 12px; color: var(--app-danger); flex-wrap: wrap; }
    .table-wrap { overflow-x: auto; max-width: 100%; }
    table { width: 100%; border-collapse: collapse; }
    th, td { text-align: left; padding: 10px 12px; border-bottom: 1px solid var(--app-border); }
    tr.best { background: var(--app-subtle); }
    .reverse-list { list-style: none; padding: 0; margin: 0; display: flex; flex-direction: column; gap: 8px; }
    .reverse-list li { display: flex; justify-content: space-between; padding: 8px 0; border-bottom: 1px solid var(--app-border); }
    .cta-row { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 16px; }
    .cta-row h2 { margin: 0 0 4px; font-size: 1.2rem; }
    .cta-row p { margin: 0; opacity: 0.8; }
    @media (max-width: 599.98px) {
      .mode-row mat-button-toggle-group { width: 100%; }
      .mode-row mat-button-toggle { flex: 1 1 100%; }
      .inputs-grid mat-form-field { width: 100%; }
    }
  `]
})
export class PublicTjmCalculatorComponent implements OnInit {
  private readonly http = inject(HttpClient);
  private readonly route = inject(ActivatedRoute);
  private readonly translate = inject(TranslateService);

  readonly mode = signal<'forward' | 'reverse'>('forward');
  private readonly destroyRef = inject(DestroyRef);
  private calcSub: Subscription | null = null;
  readonly loading = signal(false);
  readonly error = signal(false);
  readonly result = signal<PublicTjmResponse | null>(null);
  readonly computedTargetNet = signal(5000);

  tjm = 650;
  billedDays = 210;
  annualExpenses = 7200;
  targetNetMonthly = 5000;

  get activeLocale(): string {
    return getAppLocale(currentLanguage(this.translate));
  }

  ngOnInit(): void {
    const lang = this.route.snapshot.data['language'];
    if (lang === 'en' || lang === 'fr') {
      this.translate.use(lang);
    }
    this.calculate();
  }

  calculate(): void {
    this.calcSub?.unsubscribe();
    this.loading.set(true);
    this.error.set(false);
    this.calcSub = this.http.post<PublicTjmResponse>(`${environment.apiUrl}/public/calculators/tjm`, {
      taxYear: 2026,
      tjm: this.tjm,
      billedDays: this.billedDays,
      annualExpenses: this.annualExpenses,
      sasuSalaryShare: 0.4,
      targetNetMonthly: this.mode() === 'reverse' ? this.targetNetMonthly : null
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: (res) => {
        this.result.set(res);
        this.computedTargetNet.set(this.targetNetMonthly);
        this.loading.set(false);
      },
      error: () => {
        this.error.set(true);
        this.loading.set(false);
      }
    });
  }
}
