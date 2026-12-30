import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, Input, OnChanges, SimpleChanges, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { TranslateModule } from '@ngx-translate/core';
import { Subscription } from 'rxjs';

import { CompanyScorecard } from '../../../models/client.models';
import { ClientService } from '../../../services/client/client.service';
import { countKey } from '../../utils/count-key';

/**
 * How a company dealt with the workspace, on its page: the opportunities with it, the offer rate, the process length,
 * an ESN's margin and its answer time, each figure shown once something backs it; nothing without an opportunity.
 */
@Component({
  selector: 'app-company-scorecard',
  imports: [TranslateModule],
  template: `
    @if (scorecard && scorecard.opportunities) {
      <section class="scorecard" data-company-scorecard [attr.aria-label]="'clients.detail.scorecard.title' | translate">
        <h2>{{ 'clients.detail.scorecard.title' | translate }}</h2>
        <p data-scorecard-opportunities>{{ 'clients.detail.scorecard.opportunities' | translate:scorecard }}</p>
        <dl>
          @if (scorecard.offerRate !== null) {
            <div data-scorecard-offer-rate>
              <dt>{{ 'clients.detail.scorecard.offerRate' | translate }}</dt>
              <dd>{{ 'clients.detail.scorecard.offerRateValue' | translate:{ rate: scorecard.offerRate } }}</dd>
            </div>
          }
          @if (scorecard.processDays !== null) {
            <div data-scorecard-process>
              <dt>{{ 'clients.detail.scorecard.process' | translate }}</dt>
              <dd>{{ countKey('clients.detail.scorecard.processValue', scorecard.processDays) | translate:{ days: scorecard.processDays, count: scorecard.processes } }}</dd>
            </div>
          }
          @if (scorecard.marginMin !== null) {
            <div data-scorecard-margin>
              <dt>{{ 'clients.detail.scorecard.margin' | translate }}</dt>
              <dd>{{ (scorecard.margins > 1 ? 'clients.detail.scorecard.marginValue' : 'clients.detail.scorecard.marginOne') | translate:{
                min: scorecard.marginMin, max: scorecard.marginMax, count: scorecard.margins } }}</dd>
            </div>
          }
          @if (scorecard.answerDays !== null) {
            <div data-scorecard-answer>
              <dt>{{ 'clients.detail.scorecard.answer' | translate }}</dt>
              <dd>{{ countKey('clients.detail.scorecard.answerValue', scorecard.answerDays) | translate:{ days: scorecard.answerDays } }}</dd>
            </div>
          }
          @if (scorecard.paymentDays !== null && scorecard.paymentDays !== undefined) {
            <div data-scorecard-payment>
              <dt>{{ 'clients.detail.scorecard.payment' | translate }}</dt>
              <dd>{{ countKey('clients.detail.scorecard.paymentValue', scorecard.paymentDays) | translate:{ days: scorecard.paymentDays, count: scorecard.paidInvoices ?? 0 } }}</dd>
            </div>
          }
        </dl>
        <p class="hint">{{ 'clients.detail.scorecard.private' | translate }}</p>
      </section>
    }
  `,
  styles: [`
    .scorecard {
      margin-top: 12px;

      h2 {
        margin: 0 0 4px;
        font-size: 1rem;
      }

      p {
        margin: 0 0 4px;
      }

      dl {
        display: grid;
        grid-template-columns: repeat(auto-fit, minmax(min(180px, 100%), 1fr));
        gap: 8px 16px;
        margin: 8px 0;
      }

      dt {
        color: var(--app-text-muted);
        font-size: 0.8125rem;
      }

      dd {
        margin: 0;
      }

      .hint {
        color: var(--app-text-muted);
        font-size: 0.8125rem;
      }
    }
  `],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class CompanyScorecardComponent implements OnChanges {
  /** The translation key for a count: its singular for one ({@link countKey}). */
  readonly countKey = countKey;

  /** The client or ESN. */
  @Input() clientId?: number | null;
  scorecard?: CompanyScorecard;

  private readonly clients = inject(ClientService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);
  private loadSub?: Subscription;

  ngOnChanges(changes?: SimpleChanges): void {
    if (changes && !changes['clientId']) {
      return;
    }
    this.loadSub?.unsubscribe();
    this.scorecard = undefined;
    if (!this.clientId) {
      return;
    }
    this.loadSub = this.clients.getScorecard(this.clientId).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: scorecard => {
        this.scorecard = scorecard;
        this.changes.markForCheck();
      },
      error: () => {
        this.scorecard = undefined;
        this.changes.markForCheck();
      }
    });
  }
}
