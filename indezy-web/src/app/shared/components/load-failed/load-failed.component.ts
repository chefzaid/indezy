import { ChangeDetectionStrategy, Component, input, output } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { TranslateModule } from '@ngx-translate/core';

/**
 * A page opened from a link that could not be read (offline, a server error), told apart from a link that leads nowhere:
 * it says so and offers **Retry**, the reader having done nothing wrong.
 */
@Component({
  selector: 'app-load-failed',
  imports: [MatButtonModule, MatIconModule, TranslateModule],
  template: `
    <div class="load-failed" role="alert">
      <mat-icon class="load-failed-icon" aria-hidden="true">cloud_off</mat-icon>
      <h2>{{ 'common.loadFailedTitle' | translate }}</h2>
      <p>{{ (messageKey() ?? 'common.loadFailedMessage') | translate }}</p>
      <button mat-stroked-button type="button" (click)="retry.emit()">{{ 'common.retry' | translate }}</button>
    </div>
  `,
  styles: [`
    .load-failed { display: flex; flex-direction: column; align-items: center; text-align: center; padding: 24px 0; }
    .load-failed-icon { width: 40px; height: 40px; font-size: 40px; color: var(--app-text-muted); }
    h2 { margin: 12px 0 6px; font-size: 1.25rem; font-weight: 600; color: var(--app-text); }
    p { margin: 0 0 16px; color: var(--app-text-muted); }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class LoadFailedComponent {
  /** Optional custom translation key for the error description; falls back to common.loadFailedMessage. */
  readonly messageKey = input<string | null>(null);
  /** Chosen to read the page again. */
  readonly retry = output<void>();
}
