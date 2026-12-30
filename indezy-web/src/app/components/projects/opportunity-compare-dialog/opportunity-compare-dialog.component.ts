import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, OnInit, inject } from '@angular/core';
import { DecimalPipe } from '@angular/common';
import { RouterModule } from '@angular/router';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Observable, catchError, forkJoin, map, of, switchMap } from 'rxjs';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule } from '@ngx-translate/core';
import { CompanyHealth, ProjectDto } from '../../../models';
import { CommuteInfoDto } from '../../../models/commute.models';
import { ProjectService } from '../../../services/project/project.service';
import { CommuteService } from '../../../services/commute/commute.service';
import { ClientService } from '../../../services/client/client.service';
import { CompanyReputationService, CompanyReputationSummary } from '../../../services/company-reputation/company-reputation.service';
import { ExternalBenchmarks, ExternalBenchmarksService } from '../../../services/external-benchmarks/external-benchmarks.service';

export interface OpportunityCompareDialogData {
  projectIds: number[];
}

export interface ComparedOpportunity {
  project: ProjectDto;
  effectiveDailyRate: number | null;
  commuteMinutes: number | null;
  clientReputation: CompanyReputationSummary | null;
  esnReputation: CompanyReputationSummary | null;
  clientHealth: CompanyHealth | null;
  benchmarks: ExternalBenchmarks | null;
}

const WORKING_DAYS_PER_MONTH = 20;
const HOURS_PER_DAY = 7;

/**
 * Side-by-side Decision Comparator (Phase 4): compares 2–3 shortlisted opportunities across
 * TJM / Effective Net TJM after commute, Indezy Freelancer Rating, Verified Payment Delay,
 * ESN Margin Range, BODACC Financial Health, and private External Glassdoor Snapshot (strictly separate lens).
 */
@Component({
  selector: 'app-opportunity-compare-dialog',
  imports: [DecimalPipe, RouterModule, MatDialogModule, MatButtonModule, MatIconModule, MatProgressSpinnerModule, TranslateModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>
      <mat-icon aria-hidden="true">compare_arrows</mat-icon>
      {{ 'projects.compare.title' | translate }}
    </h2>
    <mat-dialog-content class="compare-content" data-opportunity-compare-dialog>
      @if (loading) {
        <div class="center"><mat-spinner diameter="32" [attr.aria-label]="'common.loading' | translate"></mat-spinner></div>
      } @else if (items.length === 0) {
        <p class="muted">{{ 'projects.compare.empty' | translate }}</p>
      } @else {
        <div class="table-wrap" tabindex="0" role="region" [attr.aria-label]="'projects.compare.title' | translate">
          <table class="compare-table">
            <thead>
              <tr>
                <th scope="col">{{ 'projects.compare.criteria' | translate }}</th>
                @for (item of items; track item.project.id) {
                  <th scope="col">
                    <a [routerLink]="['/projects', item.project.id]" (click)="close()" class="role-link">{{ item.project.role }}</a>
                    <small class="sub">{{ item.project.clientName }}@if (item.project.middlemanName) { · {{ item.project.middlemanName }} }</small>
                  </th>
                }
              </tr>
            </thead>
            <tbody>
              <tr>
                <th scope="row" class="label">{{ 'projects.compare.rate' | translate }}</th>
                @for (item of items; track item.project.id) {
                  <td class="num strong">
                    @if (item.project.pricingKind === 'FORFAIT' && item.project.fixedBudget) {
                      {{ item.project.fixedBudget | number:'1.0-0' }} € ({{ 'offers.pricing.FORFAIT' | translate }})
                    } @else if (item.project.dailyRate) {
                      {{ item.project.dailyRate | number:'1.0-0' }} €{{ 'common.perDay' | translate }}
                    } @else { — }
                  </td>
                }
              </tr>
              <tr>
                <th scope="row" class="label">{{ 'projects.compare.effectiveRate' | translate }}</th>
                @for (item of items; track item.project.id) {
                  <td class="num" [class.best]="item.effectiveDailyRate !== null && item.effectiveDailyRate === bestEffectiveRate">
                    @if (item.effectiveDailyRate !== null) {
                      <strong>{{ item.effectiveDailyRate | number:'1.0-0' }} €{{ 'common.perDay' | translate }}</strong>
                    } @else { — }
                  </td>
                }
              </tr>
              <tr>
                <th scope="row" class="label">{{ 'projects.compare.workMode' | translate }}</th>
                @for (item of items; track item.project.id) {
                  <td>
                    @if (item.project.workMode) {
                      {{ 'projects.workModes.' + item.project.workMode | translate }}
                    } @else { — }
                    @if (item.commuteMinutes !== null) {
                      <small class="sub">≈ {{ item.commuteMinutes }} min</small>
                    }
                  </td>
                }
              </tr>
              <tr>
                <th scope="row" class="label">{{ 'projects.compare.indezyRating' | translate }}</th>
                @for (item of items; track item.project.id) {
                  <td>
                    @if (bestRating(item); as rep) {
                      <a [routerLink]="['/network/companies', rep.companyKey]" (click)="close()" class="rep-link">
                        ★ {{ (rep.missionOverall ?? rep.interviewOverall) | number:'1.1-1' }}/5
                        <small>({{ rep.reviewCount }})</small>
                      </a>
                    } @else { — }
                  </td>
                }
              </tr>
              <tr>
                <th scope="row" class="label">{{ 'projects.compare.paymentDelay' | translate }}</th>
                @for (item of items; track item.project.id) {
                  <td class="num">
                    @if (paymentDays(item) !== null) {
                      {{ paymentDays(item) }} {{ 'network.companies.badgeDaysUnit' | translate }}
                    } @else { — }
                  </td>
                }
              </tr>
              <tr>
                <th scope="row" class="label">{{ 'projects.compare.esnMargin' | translate }}</th>
                @for (item of items; track item.project.id) {
                  <td class="num">
                    @if (item.esnReputation?.marginLow !== null && item.esnReputation?.marginLow !== undefined && item.esnReputation?.marginHigh !== null && item.esnReputation?.marginHigh !== undefined) {
                      {{ item.esnReputation!.marginLow }}–{{ item.esnReputation!.marginHigh }}%
                    } @else { — }
                  </td>
                }
              </tr>
              <tr>
                <th scope="row" class="label">{{ 'projects.compare.bodaccHealth' | translate }}</th>
                @for (item of items; track item.project.id) {
                  <td>
                    @if (item.clientHealth?.closed || item.clientHealth?.procedure) {
                      <span class="pill warn">{{ 'projects.compare.healthAlert' | translate }}</span>
                    } @else if (item.clientHealth?.checked) {
                      <span class="pill ok">{{ 'projects.compare.healthOk' | translate }}</span>
                    } @else { — }
                  </td>
                }
              </tr>
              <tr>
                <th scope="row" class="label">
                  {{ 'projects.compare.glassdoor' | translate }}
                  <small class="sub">{{ 'clients.externalBenchmarks.lensBadge' | translate }}</small>
                </th>
                @for (item of items; track item.project.id) {
                  <td>
                    @if (item.benchmarks?.snapshot; as snap) {
                      <strong>{{ snap.overallRating | number:'1.1-1' }}/5</strong>
                      @if (snap.reviewCount) { <small class="sub">({{ snap.reviewCount }})</small> }
                    } @else { — }
                  </td>
                }
              </tr>
            </tbody>
          </table>
        </div>
      }
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <button mat-button type="button" mat-dialog-close>{{ 'common.close' | translate }}</button>
    </mat-dialog-actions>
  `,
  styles: [`
    h2[mat-dialog-title] { display: flex; align-items: center; gap: 8px; }
    .center { display: flex; justify-content: center; padding: 24px; }
    .muted { opacity: 0.72; font-size: 0.875rem; }
    .table-wrap { overflow-x: auto; }
    .compare-table { width: 100%; border-collapse: collapse; font-size: 0.85rem; }
    .compare-table th, .compare-table td {
      padding: 10px 8px; border-bottom: 1px solid var(--app-border-subtle, rgba(128, 128, 128, 0.2));
      text-align: left; vertical-align: top;
    }
    .compare-table .label { font-weight: 600; min-width: 150px; }
    .compare-table .num { font-variant-numeric: tabular-nums; }
    .compare-table .strong { font-weight: 600; }
    .compare-table .best { color: #059669; }
    .role-link, .rep-link { font-weight: 600; text-decoration: none; color: inherit; }
    .role-link:hover, .rep-link:hover { text-decoration: underline; }
    .sub { display: block; font-size: 0.74rem; opacity: 0.72; font-weight: 400; }
    .pill { display: inline-block; padding: 2px 8px; border-radius: 999px; font-size: 0.75rem; font-weight: 600; }
    .pill.ok { background: rgba(16, 185, 129, 0.14); color: #047857; }
    .pill.warn { background: rgba(239, 68, 68, 0.16); color: #b91c1c; }
    :host-context(.dark-theme) .compare-table .best { color: #34d399; }
    :host-context(.dark-theme) .pill.ok { background: rgba(16, 185, 129, 0.22); color: #6ee7b7; }
    :host-context(.dark-theme) .pill.warn { background: rgba(239, 68, 68, 0.24); color: #fca5a5; }
  `]
})
export class OpportunityCompareDialogComponent implements OnInit {
  readonly data = inject<OpportunityCompareDialogData>(MAT_DIALOG_DATA);
  private readonly ref = inject(MatDialogRef<OpportunityCompareDialogComponent>);
  private readonly projects = inject(ProjectService);
  private readonly commute = inject(CommuteService);
  private readonly clients = inject(ClientService);
  private readonly reputation = inject(CompanyReputationService);
  private readonly benchmarks = inject(ExternalBenchmarksService);
  private readonly cdr = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);

  loading = true;
  items: ComparedOpportunity[] = [];
  bestEffectiveRate: number | null = null;

  ngOnInit(): void {
    const ids = (this.data.projectIds ?? []).slice(0, 3);
    if (ids.length === 0) {
      this.loading = false;
      return;
    }
    forkJoin(ids.map(id => this.loadOne(id)))
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: loaded => {
          this.items = loaded.filter((x): x is ComparedOpportunity => x !== null);
          const rates = this.items.map(i => i.effectiveDailyRate).filter((r): r is number => r !== null);
          this.bestEffectiveRate = rates.length ? Math.max(...rates) : null;
          this.loading = false;
          this.cdr.markForCheck();
        },
        error: () => {
          this.items = [];
          this.loading = false;
          this.cdr.markForCheck();
        }
      });
  }

  bestRating(item: ComparedOpportunity): CompanyReputationSummary | null {
    const c = item.clientReputation;
    if (c && (c.missionOverall !== null || c.interviewOverall !== null)) {
      return c;
    }
    const e = item.esnReputation;
    if (e && (e.missionOverall !== null || e.interviewOverall !== null)) {
      return e;
    }
    return null;
  }

  paymentDays(item: ComparedOpportunity): number | null {
    return item.esnReputation?.paymentDays ?? item.clientReputation?.paymentDays ?? null;
  }

  close(): void {
    this.ref.close();
  }

  private loadOne(projectId: number): Observable<ComparedOpportunity | null> {
    return this.projects.getById(projectId).pipe(
      switchMap(project => forkJoin({
        project: of(project),
        trips: this.commute.getProjectCommute(projectId).pipe(catchError(() => of([] as CommuteInfoDto[]))),
        clientReputation: project.clientName
          ? this.reputation.lookupCached(project.clientName).pipe(catchError(() => of(null)))
          : of(null),
        esnReputation: project.middlemanName
          ? this.reputation.lookupCached(project.middlemanName).pipe(catchError(() => of(null)))
          : of(null),
        clientHealth: project.clientId
          ? this.clients.getHealth(project.clientId).pipe(catchError(() => of(null)))
          : of(null),
        benchmarks: project.clientId
          ? this.benchmarks.get(project.clientId).pipe(catchError(() => of(null)))
          : of(null)
      })),
      map(({ project, trips, clientReputation, esnReputation, clientHealth, benchmarks }) => {
        const bestTrip = trips.find(t => t.monthlySeconds !== undefined && t.monthlySeconds !== null) ?? trips[0];
        const commuteMinutes = bestTrip?.durationInSeconds ? Math.round(bestTrip.durationInSeconds / 60) : null;
        const effectiveDailyRate = this.computeEffectiveRate(project, bestTrip);
        return { project, effectiveDailyRate, commuteMinutes, clientReputation, esnReputation, clientHealth, benchmarks };
      }),
      catchError(() => of(null))
    );
  }

  private computeEffectiveRate(project: ProjectDto, trip?: CommuteInfoDto): number | null {
    if (project.pricingKind === 'FORFAIT' || !project.dailyRate) {
      return null;
    }
    if (!trip || trip.remote || !trip.monthlySeconds) {
      return project.dailyRate;
    }
    const monthlyHours = trip.monthlySeconds / 3600;
    const hourly = project.dailyRate / HOURS_PER_DAY;
    const monthlyCommuteCost = monthlyHours * hourly;
    return Math.max(0, Math.round(project.dailyRate - monthlyCommuteCost / WORKING_DAYS_PER_MONTH));
  }
}
