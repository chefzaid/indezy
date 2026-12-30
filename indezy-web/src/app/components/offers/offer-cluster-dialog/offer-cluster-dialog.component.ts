import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, OnInit, inject } from '@angular/core';
import { DatePipe, DecimalPipe } from '@angular/common';
import { RouterModule } from '@angular/router';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { OfferClusterDetail, OfferClusterSibling } from '../../../models/offer.models';
import { OfferService } from '../../../services/offer/offer.service';
import { CompanyReputationBadgeComponent } from '../../../shared/components/company-reputation-badge/company-reputation-badge.component';

export interface OfferClusterDialogData {
  offerId: number;
  title: string;
}

@Component({
  selector: 'app-offer-cluster-dialog',
  imports: [DatePipe, DecimalPipe, RouterModule, MatDialogModule, MatButtonModule, MatIconModule, MatProgressSpinnerModule, TranslateModule, CompanyReputationBadgeComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>
      <mat-icon aria-hidden="true">radar</mat-icon>
      {{ 'offers.cluster.dialogTitle' | translate }}
    </h2>
    <mat-dialog-content class="cluster-dialog-content" data-offer-cluster-dialog>
      <p class="subtitle">{{ data.title }}</p>

      @if (loading) {
        <div class="center"><mat-spinner diameter="32" [attr.aria-label]="'common.loading' | translate"></mat-spinner></div>
      } @else if (failed) {
        <p class="error">{{ 'offers.cluster.loadError' | translate }}</p>
      } @else if (detail; as d) {
        @if (d.alreadyInPipelineCompany) {
          <div class="doublon-alert" role="alert" data-cluster-doublon-banner>
            <mat-icon aria-hidden="true">warning</mat-icon>
            <div>
              <strong>{{ 'offers.cluster.doublonTitle' | translate }}</strong>
              <p>{{ 'offers.cluster.doublonBody' | translate: { company: d.alreadyInPipelineCompany } }}</p>
            </div>
            @if (d.alreadyInPipelineProjectId) {
              <a mat-stroked-button [routerLink]="['/projects', d.alreadyInPipelineProjectId]" (click)="close()">
                {{ 'offers.cluster.viewOpportunity' | translate }}
              </a>
            }
          </div>
        }

        <div class="spread-summary">
          <span>{{ 'offers.cluster.intermediaries' | translate: { count: d.publisherCount } }}</span>
          @if (d.minDailyRate && d.maxDailyRate) {
            <strong>{{ d.minDailyRate | number:'1.0-0' }} € – {{ d.maxDailyRate | number:'1.0-0' }} {{ 'common.eurPerDay' | translate }}</strong>
            @if (d.rateSpread && d.rateSpread > 0) {
              <span class="delta">+{{ d.rateSpread | number:'1.0-0' }} {{ 'common.eurPerDay' | translate }} {{ 'offers.cluster.spread' | translate }}</span>
            }
          }
        </div>

        <div class="table-wrap">
          <table class="cluster-table">
            <thead>
              <tr>
                <th scope="col">{{ 'offers.cluster.cols.intermediary' | translate }}</th>
                <th scope="col" class="num">{{ 'offers.cluster.cols.rate' | translate }}</th>
                <th scope="col">{{ 'offers.cluster.cols.remote' | translate }}</th>
                <th scope="col">{{ 'offers.cluster.cols.published' | translate }}</th>
                <th scope="col">{{ 'offers.cluster.cols.scorecard' | translate }}</th>
                <th scope="col"><span class="cdk-visually-hidden">{{ 'common.actions' | translate }}</span></th>
              </tr>
            </thead>
            <tbody>
              @for (s of d.siblings; track s.id) {
                <tr [class.current]="s.current">
                  <td>
                    @if (s.company) {
                      <a [routerLink]="['/offers/publishers', s.company]" (click)="close()">{{ s.company }}</a>
                      <app-company-reputation-badge [name]="s.company" [compact]="true" [showMargin]="true" (clicked)="close()"></app-company-reputation-badge>
                    } @else {
                      <span>{{ s.siteName }}</span>
                    }
                    <small class="site">{{ s.siteName }}</small>
                    @if (s.importedProjectId || s.appliedOn) {
                      <span class="in-pipeline-tag">{{ 'offers.cluster.inPipeline' | translate }}</span>
                    }
                  </td>
                  <td class="num strong">{{ rateLabel(s) }}</td>
                  <td>{{ s.workMode ? ('projects.workModes.' + s.workMode | translate) : '—' }}</td>
                  <td>{{ s.publishedAt | date:'mediumDate' }}</td>
                  <td>
                    @if (s.scorecardOfferRate !== null && s.scorecardOfferRate !== undefined) {
                      <span>{{ s.scorecardOfferRate }}%</span>
                    } @else {
                      —
                    }
                  </td>
                  <td class="actions">
                    <a mat-button [routerLink]="['/offers', s.id]" (click)="close()">{{ 'offers.cluster.open' | translate }}</a>
                  </td>
                </tr>
              }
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
    .subtitle { margin: 0 0 12px; opacity: 0.75; font-size: 0.875rem; }
    .center { display: flex; justify-content: center; padding: 24px; }
    .doublon-alert {
      display: flex; align-items: center; gap: 10px; padding: 10px 12px; border-radius: 8px;
      background: rgba(245, 158, 11, 0.16); margin-bottom: 12px; font-size: 0.875rem;
    }
    .doublon-alert p { margin: 2px 0 0; }
    .spread-summary { display: flex; flex-wrap: wrap; align-items: center; gap: 10px; margin-bottom: 12px; font-size: 0.875rem; }
    .delta { padding: 2px 8px; border-radius: 999px; background: rgba(16, 185, 129, 0.16); font-weight: 600; font-size: 0.75rem; }
    .table-wrap { overflow-x: auto; }
    .cluster-table { width: 100%; border-collapse: collapse; font-size: 0.8125rem; }
    .cluster-table th, .cluster-table td { padding: 8px 6px; border-bottom: 1px solid var(--app-border); text-align: left; }
    .cluster-table .num { text-align: right; font-variant-numeric: tabular-nums; }
    .cluster-table .strong { font-weight: 600; }
    .cluster-table tr.current { background: var(--app-chip-indigo-bg); }
    .site { display: block; font-size: 0.72rem; opacity: 0.7; }
    .in-pipeline-tag { display: inline-block; margin-top: 2px; padding: 1px 6px; border-radius: 4px; font-size: 0.7rem; background: rgba(245, 158, 11, 0.2); }
  `]
})
export class OfferClusterDialogComponent implements OnInit {
  readonly data = inject<OfferClusterDialogData>(MAT_DIALOG_DATA);
  private readonly ref = inject(MatDialogRef<OfferClusterDialogComponent>);
  private readonly offers = inject(OfferService);
  private readonly cdr = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);
  private readonly translate = inject(TranslateService);

  loading = true;
  failed = false;
  detail: OfferClusterDetail | null = null;

  ngOnInit(): void {
    this.offers.cluster(this.data.offerId).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: detail => {
        this.detail = detail;
        this.loading = false;
        this.cdr.markForCheck();
      },
      error: () => {
        this.failed = true;
        this.loading = false;
        this.cdr.markForCheck();
      }
    });
  }

  rateLabel(s: OfferClusterSibling): string {
    const unit = this.translate.instant('common.eurPerDay');
    if (s.rateMin && s.rateMax && s.rateMin !== s.rateMax) {
      return `${s.rateMin}–${s.rateMax} ${unit}`;
    }
    if (s.rateMax || s.rateMin) {
      return `${s.rateMax ?? s.rateMin} ${unit}`;
    }
    if (s.budgetMax || s.budgetMin) {
      return `${s.budgetMax ?? s.budgetMin} €`;
    }
    return '—';
  }

  close(): void {
    this.ref.close();
  }
}
