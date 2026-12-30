import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, OnInit, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Subscription } from 'rxjs';
import { FormsModule } from '@angular/forms';
import { MatButtonToggleModule } from '@angular/material/button-toggle';
import { MatIconModule } from '@angular/material/icon';
import { RouterLink } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';
import { CvResult } from '../../../models';
import { CvProfileService } from '../../../services/cv-profile/cv-profile.service';
import { countKey } from '../../../shared/utils/count-key';

/**
 * Which CV works best (see docs/features.md#cv-profiles): the CV profiles the emails from Indezy carried over the last 6
 * or 12 months, those sent often enough ranked by the share of contacts who answered, with the opportunities, calls and
 * missions won since and their average daily rate, and the applications that kept its dossier; shown once a profile went out.
 * An opportunity's CV version follows on its own line, linking to that opportunity.
 */
@Component({
  selector: 'app-cv-results',
  imports: [FormsModule, MatButtonToggleModule, MatIconModule, RouterLink, TranslateModule],
  template: `
    @if (shown) {
      <section class="insight-card" data-cv-results aria-labelledby="cv-results-title">
        <h3 class="insight-title" id="cv-results-title"><mat-icon aria-hidden="true">badge</mat-icon>{{ 'cvResults.title' | translate }}</h3>
        <p class="hint">{{ 'cvResults.hint' | translate }}</p>
        <mat-button-toggle-group [(ngModel)]="months" (ngModelChange)="load()" [attr.aria-label]="'cvResults.months' | translate"
          data-cv-results-months>
          <mat-button-toggle [value]="6">{{ 'cvResults.sixMonths' | translate }}</mat-button-toggle>
          <mat-button-toggle [value]="12">{{ 'cvResults.twelveMonths' | translate }}</mat-button-toggle>
        </mat-button-toggle-group>
        @if (!results.length) {
          <p class="hint" data-cv-results-none>{{ 'cvResults.none' | translate }}</p>
        }
        <ol class="results">
          @for (result of results; track result.versionId ? 'v' + result.versionId : 'p' + result.profileId) {
            <li [class.few]="!result.enough" [attr.data-cv-result]="result.profileId" [attr.data-cv-result-version]="result.versionId">
              <strong>{{ result.name }}
                @if (result.versionId && result.projectId) {
                  <a class="version" [routerLink]="['/projects', result.projectId]">{{ 'cvResults.version' | translate }}</a>
                }
              </strong>
              <span>
                @if (result.enough) {
                  {{ 'cvResults.row' | translate:{ sent: result.sent, rate: rate(result), opportunities: result.opportunities,
                    interviews: result.interviews, won: result.won } }}
                  @if (result.wonRate) {
                    <span class="won-rate" data-cv-result-rate>{{ 'cvResults.wonRate' | translate:{ rate: result.wonRate } }}</span>
                  }
                } @else if (!result.sent) {
                  <!-- Sent by no email: what its applications came to. -->
                  {{ 'cvResults.applied' | translate:{ applications: result.applications ?? 0, interviews: result.interviews, won: result.won } }}
                  @if (result.wonRate) {
                    <span data-cv-result-rate>{{ 'cvResults.wonRate' | translate:{ rate: result.wonRate } }}</span>
                  }
                } @else {
                  {{ 'cvResults.few' | translate:{ sent: result.sent } }}
                }
                @if (result.sent && result.applications) {
                  <span data-cv-result-applications>{{ countKey('cvResults.applications', result.applications) | translate:{ count: result.applications } }}</span>
                }
              </span>
            </li>
          }
        </ol>
      </section>
    }
  `,
  styles: [`
    :host { display: contents; }
    .insight-card { min-width: 0; padding: 16px 20px; border: 1px solid var(--app-border); border-radius: var(--app-radius); background: var(--app-surface); box-shadow: var(--app-card-shadow); }
    .insight-title { display: flex; align-items: center; gap: 8px; margin: 0 0 8px; font-size: 0.9375rem; font-weight: 600; }
    .insight-title mat-icon { width: 20px; height: 20px; font-size: 20px; color: var(--app-link); }
    .hint { margin: 0 0 8px; color: var(--app-text-muted); font-size: .875rem; }
    .results { margin: 12px 0 0; padding-left: 20px; }
    .results li { display: flex; flex-direction: column; padding: 4px 0; overflow-wrap: anywhere; }
    .results li span { color: var(--app-text-muted); font-size: .875rem; }
    .results li.few { list-style: none; }
    .results .version { margin-left: 6px; font-size: .8125rem; font-weight: 400; }
  `],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class CvResultsComponent implements OnInit {
  /** The translation key for a count: its singular for one ({@link countKey}). */
  readonly countKey = countKey;

  private readonly profiles = inject(CvProfileService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);
  private loadSub?: Subscription;

  months: 6 | 12 = 6;
  results: CvResult[] = [];
  /** Shown once a profile went out, then kept to switch between 6 and 12 months. */
  shown = false;

  ngOnInit(): void {
    this.load(true);
  }

  /** The results over the months chosen; at first, over 12 months when nothing went out in the last 6. */
  load(widen = false): void {
    this.loadSub?.unsubscribe();
    this.loadSub = this.profiles.results(this.months).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: results => {
        const found = Array.isArray(results) ? results : [];
        if (widen && !found.length && this.months === 6) {
          this.months = 12;
          this.load();
          return;
        }
        this.results = found;
        this.shown = this.shown || found.length > 0;
        this.changes.markForCheck();
      },
      error: () => this.results = []
    });
  }

  /** The share of the contacts written to who answered, in percent. */
  rate(result: CvResult): number {
    return result.contacts ? Math.round(result.answered / result.contacts * 100) : 0;
  }
}
