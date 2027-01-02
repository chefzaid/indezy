import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, EventEmitter, OnInit, Output, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { TranslateModule } from '@ngx-translate/core';
import { OfferPublisherSuggestion } from '../../../models';
import { NotificationService } from '../../../services/notification/notification.service';
import { OfferService } from '../../../services/offer/offer.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';

/** Suggestions declined on this device, by publisher name, so they are not offered again here. */
const DECLINED_KEY = 'indezy.offers.declinedBlockSuggestions';

/**
 * Proposes to hide every offer of a publisher whose offers the workspace keeps hiding (see
 * docs/features.md#freelance-offer-feed): five in 30 days or more, never kept nor applied to. **Hide its offers** blocks
 * it, as Profile → Offer feed does; **Not now** leaves it, and it is not offered again on this device.
 */
@Component({
  selector: 'app-offer-block-suggestions',
  imports: [MatButtonModule, MatIconModule, TranslateModule],
  template: `
    @for (suggestion of suggestions; track suggestion.name) {
      <p class="suggestion" role="status" [attr.data-block-suggestion]="suggestion.name">
        <mat-icon aria-hidden="true">visibility_off</mat-icon>
        <span>{{ 'offers.blockSuggestion.text' | translate:{ count: suggestion.hidden, name: suggestion.name } }}</span>
        <button mat-button type="button" (click)="block(suggestion)" [disabled]="blocking.has(suggestion.name)" data-block-suggestion-accept>
          {{ 'offers.blockSuggestion.accept' | translate }}
        </button>
        <button mat-button type="button" [disabled]="blocking.has(suggestion.name)" (click)="decline(suggestion)" data-block-suggestion-decline>
          {{ 'offers.blockSuggestion.decline' | translate }}
        </button>
      </p>
    }
  `,
  styles: [`
    .suggestion { display: flex; flex-wrap: wrap; align-items: center; gap: 4px 8px; margin: 0 0 12px; padding: 8px 12px; border-radius: 12px;
      background: var(--app-chip-info-bg); color: var(--app-chip-info-text); }
    .suggestion span { flex: 1 1 240px; }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class OfferBlockSuggestionsComponent implements OnInit {
  /** A publisher's offers left the feed. */
  @Output() readonly blocked = new EventEmitter<string>();

  private readonly offers = inject(OfferService);
  private readonly notifications = inject(NotificationService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);

  suggestions: OfferPublisherSuggestion[] = [];
  readonly blocking = new Set<string>();

  ngOnInit(): void {
    const declined = new Set(readDeclined());
    this.offers.blockSuggestions().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: suggestions => {
        this.suggestions = (Array.isArray(suggestions) ? suggestions : []).filter(suggestion => !declined.has(suggestion.name));
        this.changes.markForCheck();
      },
      error: () => undefined
    });
  }

  block(suggestion: OfferPublisherSuggestion): void {
    if (this.blocking.has(suggestion.name)) {
      return;
    }
    this.confirm.confirm({
      messageKey: 'offers.confirmBlockPublisher',
      messageParams: { publisher: suggestion.name },
      confirmKey: 'offers.blockSuggestion.accept',
      danger: true
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (!confirmed || this.blocking.has(suggestion.name)) {
        return;
      }
      this.blocking.add(suggestion.name);
      this.changes.markForCheck();
      this.offers.blockPublisher(suggestion.name).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: () => {
          this.blocking.delete(suggestion.name);
          this.suggestions = this.suggestions.filter(other => other !== suggestion);
          this.notifications.success('offers.blockSuggestion.done', 4000, { name: suggestion.name });
          this.blocked.emit(suggestion.name);
          this.changes.markForCheck();
        },
        error: () => {
          this.blocking.delete(suggestion.name);
          this.notifications.error('offers.blockSuggestion.error');
          this.changes.markForCheck();
        }
      });
    });
  }

  decline(suggestion: OfferPublisherSuggestion): void {
    this.suggestions = this.suggestions.filter(other => other !== suggestion);
    this.offers.dismissBlockSuggestion?.(suggestion.name)?.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({ error: () => undefined });
    try {
      localStorage.setItem(DECLINED_KEY, JSON.stringify([...readDeclined(), suggestion.name].slice(-50)));
    } catch {
      // Storage refused (private browsing): persisted server-side.
    }
  }
}

function readDeclined(): string[] {
  try {
    const stored = JSON.parse(localStorage.getItem(DECLINED_KEY) ?? '[]');
    return Array.isArray(stored) ? stored.filter((name): name is string => typeof name === 'string') : [];
  } catch {
    return [];
  }
}
