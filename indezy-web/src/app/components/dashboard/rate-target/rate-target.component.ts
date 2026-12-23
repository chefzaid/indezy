import { Component, Input, inject } from '@angular/core';
import { CurrencyPipe } from '@angular/common';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { NetworkShare, ShareToNetworkComponent } from '../../network/share/share-to-network.component';
import { MatIconModule } from '@angular/material/icon';

/** Compares the profile objective with recorded rates of accepted missions in the current view. */
@Component({
  selector: 'app-rate-target',
  imports: [CurrencyPipe, TranslateModule, MatIconModule, ShareToNetworkComponent],
  template: `
    <section [attr.aria-label]="'dashboard.rateTargetComparison' | translate">
      <div class="head">
        <h3><mat-icon>flag</mat-icon>{{ 'dashboard.rateTargetComparison' | translate }}</h3>
        @if (obtained != null) {
          <app-share-to-network [build]="share" data-share-rate></app-share-to-network>
        }
      </div>
      <dl>
        <div>
          <dt>{{ 'profile.targetDailyRate' | translate }}</dt>
          <dd>{{ target | currency:'EUR':'symbol':'1.0-0' }}</dd>
        </div>
        <div>
          <dt>{{ 'dashboard.averageObtainedDailyRate' | translate }}</dt>
          <dd>{{ obtained == null ? '—' : (obtained | currency:'EUR':'symbol':'1.0-0') }}</dd>
        </div>
        @if (delta() !== null) {
          <div>
            <dt>{{ 'dashboard.rateDelta' | translate }}</dt>
            <dd [class.positive]="delta()! >= 0" [class.negative]="delta()! < 0" data-rate-delta>
              {{ delta()! >= 0 ? '+' : '' }}{{ delta() | currency:'EUR':'symbol':'1.0-0' }}
              @if (deltaPercent() !== null) {
                ({{ deltaPercent()! >= 0 ? '+' : '' }}{{ deltaPercent() }} %)
              }
            </dd>
          </div>
        }
        @if (netEstimate() !== null) {
          <div>
            <dt>{{ 'dashboard.estimatedNetRate' | translate }}</dt>
            <dd data-rate-net>{{ netEstimate() | currency:'EUR':'symbol':'1.0-0' }}</dd>
          </div>
        }
      </dl>
    </section>
  `,
  styles: `
    .head { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 8px; margin: 0 0 12px; }
    h3 { display: flex; align-items: center; gap: 8px; margin: 0; font-size: 0.9375rem; font-weight: 600; }
    h3 mat-icon { width: 20px; height: 20px; font-size: 20px; color: var(--app-link); }
    dl { margin: 0; }
    dl div { display: flex; justify-content: space-between; align-items: baseline; gap: 16px; padding: 8px 0; }
    dt { color: var(--app-text-muted); }
    dd { margin: 0; white-space: nowrap; font-weight: 600; font-variant-numeric: tabular-nums; }
    dd.positive { color: var(--app-positive); }
    dd.negative { color: var(--app-danger); }
  `
})
export class RateTargetComponent {
  @Input({ required: true }) target!: number;
  @Input() obtained: number | null | undefined = null;
  @Input() reversionRate: number | null | undefined = null;
  private readonly translate = inject(TranslateService);

  delta(): number | null {
    return this.obtained === null || this.obtained === undefined ? null : Math.round(this.obtained - this.target);
  }

  deltaPercent(): number | null {
    return this.obtained === null || this.obtained === undefined || this.target <= 0
      ? null
      : Math.round((this.obtained - this.target) * 100 / this.target);
  }

  netEstimate(): number | null {
    if (this.reversionRate === null || this.reversionRate === undefined || this.reversionRate <= 0) {
      return null;
    }
    const base = this.obtained ?? this.target;
    return base > 0 ? Math.round(base * this.reversionRate / 100) : null;
  }

  /** The average rate obtained against the objective, as a post to read again before publishing. */
  readonly share = (): NetworkShare => ({ text: this.translate.instant('dashboard.rateShare', { obtained: Math.round(this.obtained ?? 0),
    target: Math.round(this.target) }), kind: 'POST', details: null });
}
