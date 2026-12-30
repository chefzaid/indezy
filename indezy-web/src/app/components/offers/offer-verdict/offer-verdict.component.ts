import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, Input, OnChanges, SimpleChanges, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { HttpErrorResponse } from '@angular/common/http';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { Subscription } from 'rxjs';

import { AiOfferVerdict } from '../../../models';
import { AiService, aiErrorKey } from '../../../services/ai/ai.service';
import { documentLanguage } from '../../../shared/locale/app-locale';

/** **Should I apply? (AI)** on a feed offer: one line on whether it fits the profile and its deal-breakers, kept once asked. */
@Component({
  selector: 'app-offer-verdict',
  imports: [MatButtonModule, MatIconModule, MatProgressSpinnerModule, TranslateModule],
  templateUrl: './offer-verdict.component.html',
  styleUrls: ['./offer-verdict.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class OfferVerdictComponent implements OnChanges {
  @Input({ required: true }) offerId!: number;

  private readonly ai = inject(AiService);
  private readonly translate = inject(TranslateService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);
  private loadSub?: Subscription;
  private askSub?: Subscription;

  verdict: AiOfferVerdict | null = null;
  asking = false;
  errorKey: string | null = null;

  ngOnChanges(changes?: SimpleChanges): void {
    if (changes && !changes['offerId']) {
      return;
    }
    this.loadSub?.unsubscribe();
    this.askSub?.unsubscribe();
    this.asking = false;
    this.errorKey = null;
    this.verdict = null;
    this.loadSub = this.ai.offerVerdict(this.offerId).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: verdict => {
        this.verdict = verdict?.verdict ? verdict : null;
        this.changes.markForCheck();
      },
      error: () => undefined
    });
  }

  ask(): void {
    if (this.asking) {
      return;
    }
    this.asking = true;
    this.errorKey = null;
    this.askSub?.unsubscribe();
    this.askSub = this.ai.triageOffer(this.offerId, documentLanguage(this.translate)).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: verdict => {
        this.verdict = verdict;
        this.asking = false;
        this.changes.markForCheck();
      },
      error: (error: HttpErrorResponse) => {
        this.asking = false;
        this.errorKey = aiErrorKey(error);
        this.changes.markForCheck();
      }
    });
  }
}
