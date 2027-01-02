import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { CommonModule } from '@angular/common';
import { RouterModule } from '@angular/router';
import { MatCardModule } from '@angular/material/card';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { TranslateModule } from '@ngx-translate/core';
import { SkillRoiService } from '../../../services/skill-roi/skill-roi.service';
import { SkillRoiReport } from '../../../models/skill-roi.models';

@Component({
  selector: 'app-skill-roi-card',
  standalone: true,
  imports: [CommonModule, RouterModule, MatCardModule, MatButtonModule, MatIconModule, TranslateModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (report(); as r) {
      <mat-card class="review-section skill-roi-card" data-skill-roi-card>
        <div class="header-row">
          <h2>{{ 'skillRoi.title' | translate }}</h2>
          <a mat-stroked-button routerLink="/documents">{{ 'skillRoi.planTraining' | translate }}</a>
        </div>
        <p class="muted">
          {{ 'skillRoi.baseline' | translate:{ offers: r.baselineOffers, tjm: r.baselineMedianTjm ?? '—', min: r.minSampleThreshold } }}
        </p>
        @if (!r.topAdjacentSkills?.length) {
          <p class="muted">{{ 'skillRoi.empty' | translate:{ min: r.minSampleThreshold } }}</p>
        } @else {
          <ul class="lift-list">
            @for (item of r.topAdjacentSkills; track item.skill) {
              <li>
                <div>
                  <strong>{{ item.skill }}</strong>
                  <span class="muted"> · {{ item.sampleCount }} {{ 'skillRoi.offers' | translate }}</span>
                </div>
                <span class="lift-pill" [class.positive]="(item.medianDeltaEur ?? 0) > 0">
                  @if (item.medianDeltaEur !== null) {
                    {{ item.medianDeltaEur >= 0 ? '+' : '' }}{{ item.medianDeltaEur }} {{ 'common.eurPerDay' | translate }}
                  } @else if (item.medianTjm !== null) {
                    {{ item.medianTjm }} {{ 'common.eurPerDay' | translate }}
                  }
                </span>
              </li>
            }
          </ul>
        }
      </mat-card>
    }
  `,
  styles: [`
    .header-row { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 8px; }
    .header-row h2 { margin: 0; }
    .muted { opacity: 0.75; font-size: 0.9rem; }
    .lift-list { list-style: none; padding: 0; margin: 12px 0 0; display: flex; flex-direction: column; gap: 8px; }
    .lift-list li { display: flex; align-items: center; justify-content: space-between; gap: 8px; padding: 6px 0; border-top: 1px solid var(--app-border); }
    .lift-pill { font-weight: 600; padding: 2px 8px; border-radius: 12px; background: var(--app-subtle); }
    .lift-pill.positive { color: var(--app-positive); }
    :host-context(.dark-theme) .lift-pill.positive { color: #6ee7b7; }
  `]
})
export class SkillRoiCardComponent implements OnInit {
  private readonly service = inject(SkillRoiService, { optional: true });
  private readonly destroyRef = inject(DestroyRef);
  readonly report = signal<SkillRoiReport | null>(null);

  ngOnInit(): void {
    this.service?.analyze().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: (r) => this.report.set(r),
      error: () => undefined
    });
  }
}
