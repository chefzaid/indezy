import { ChangeDetectionStrategy, Component, output } from '@angular/core';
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
    <div class="load-failed">
      <mat-icon class="load-failed-icon" aria-hidden="true">cloud_off</mat-icon>
      <h1>{{ 'common.loadFailedTitle' | translate }}</h1>
      <p>{{ 'common.loadFailedMessage' | translate }}</p>
      <button mat-stroked-button type="button" (click)="retry.emit()">{{ 'common.retry' | translate }}</button>
    </div>
  `,
  styles: [`
    .load-failed { display: flex; flex-direction: column; align-items: center; text-align: center; padding: 24px 0; }
    .load-failed-icon { width: 40px; height: 40px; font-size: 40px; color: var(--mat-sys-on-surface-variant); }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class LoadFailedComponent {
  /** Chosen to read the page again. */
  readonly retry = output<void>();
}
