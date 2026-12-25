import { Component, Input } from '@angular/core';
import { DecimalPipe } from '@angular/common';
import { RouterLink } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';
import { MatIconModule } from '@angular/material/icon';
import { BilledDays } from '../../../models/project.models';
import { countKey } from '../../../shared/utils/count-key';

/** This year's days of validated activity reports against the profile's yearly target, and the year at this pace. */
@Component({
  selector: 'app-billed-days',
  imports: [DecimalPipe, RouterLink, TranslateModule, MatIconModule],
  template: `
    <section [attr.aria-label]="'dashboard.billedDays.title' | translate:{ year: days.year }" data-billed-days>
      <h3><mat-icon>event_available</mat-icon>{{ 'dashboard.billedDays.title' | translate:{ year: days.year } }}</h3>
      @if (days.target) {
        <div class="progress-track" role="progressbar" [attr.aria-label]="'dashboard.billedDays.title' | translate:{ year: days.year }"
          [attr.aria-valuenow]="share()" aria-valuemin="0" aria-valuemax="100" data-billed-days-progress>
          <span class="progress-billed" [style.width.%]="billedPercent()"></span>
          @if (submittedPercent() > 0) {
            <span class="progress-submitted" [style.width.%]="submittedPercent()"></span>
          }
        </div>
      }
      <dl>
        <div>
          <dt>{{ 'dashboard.billedDays.billed' | translate }}</dt>
          <dd data-billed-days-billed>{{ days.billed | number:'1.0-1' }}
            @if (days.target) { / {{ days.target }} ({{ share() }} %) }
          </dd>
        </div>
        @if ((days.submitted ?? 0) > 0) {
          <div>
            <dt>{{ 'dashboard.billedDays.submitted' | translate }}</dt>
            <dd class="muted-val" data-billed-days-submitted>+{{ days.submitted | number:'1.0-1' }}</dd>
          </div>
        }
        <div>
          <dt>{{ 'dashboard.billedDays.projected' | translate }}</dt>
          <dd data-billed-days-projected>{{ days.projected ?? '—' }}</dd>
        </div>
      </dl>
      @if (!days.target) {
        <p class="set-target" data-billed-days-set-target>
          <a routerLink="/profile" [queryParams]="{ tab: 'profile' }">{{ 'dashboard.billedDays.setTarget' | translate }}</a>
        </p>
      }
      @if (gap(); as gap) {
        <p [class.short]="gap < 0" data-billed-days-gap>
          {{ countKey(gap < 0 ? 'dashboard.billedDays.short' : 'dashboard.billedDays.ahead', abs(gap)) | translate:{ days: abs(gap) } }}
        </p>
      }
    </section>
  `,
  styles: `
    h3 { display: flex; align-items: center; gap: 8px; margin: 0 0 12px; font-size: 0.9375rem; font-weight: 600; }
    h3 mat-icon { width: 20px; height: 20px; font-size: 20px; color: var(--app-link); }
    .progress-track { display: flex; height: 8px; border-radius: 999px; background: var(--app-subtle); overflow: hidden; margin-bottom: 10px; }
    .progress-billed { background: var(--app-link); height: 100%; }
    .progress-submitted { background: var(--app-warning); opacity: .65; height: 100%; }
    dl { margin: 0; }
    dl div { display: flex; justify-content: space-between; align-items: baseline; gap: 16px; padding: 8px 0; }
    dt { color: var(--app-text-muted); }
    dd { margin: 0; white-space: nowrap; font-weight: 600; font-variant-numeric: tabular-nums; }
    dd.muted-val { color: var(--app-warning); }
    p { margin: 8px 0 0; color: var(--app-positive); }
    p.short { color: var(--app-danger); }
    p.set-target { color: var(--app-text-muted); font-size: 0.875rem; }
    p.set-target a { color: var(--app-link); }
  `
})
export class BilledDaysComponent {
  /** The translation key for a count: its singular, or its form of today ({@link countKey}). */
  readonly countKey = countKey;

  @Input({ required: true }) days!: BilledDays;

  /** The target's share already billed, in whole percents. */
  share(): number {
    return Math.round(this.days.billed / this.days.target! * 100);
  }

  billedPercent(): number {
    return this.days.target ? Math.min(100, Math.max(0, this.days.billed / this.days.target * 100)) : 0;
  }

  submittedPercent(): number {
    if (!this.days.target || !this.days.submitted) {
      return 0;
    }
    const remaining = Math.max(0, 100 - this.billedPercent());
    return Math.min(remaining, Math.max(0, this.days.submitted / this.days.target * 100));
  }

  /** Days the projection exceeds (positive) or misses (negative) the target, null without both or when they match. */
  gap(): number | null {
    return this.days.target && this.days.projected !== null ? this.days.projected - this.days.target || null : null;
  }

  abs(value: number): number {
    return Math.abs(value);
  }
}
