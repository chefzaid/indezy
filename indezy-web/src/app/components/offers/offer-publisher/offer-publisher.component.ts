import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, LOCALE_ID, OnInit, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Subscription } from 'rxjs';
import { DatePipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { ActivatedRoute, RouterModule } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { OfferPublisher } from '../../../models/offer.models';
import { NotificationService } from '../../../services/notification/notification.service';
import { OfferService } from '../../../services/offer/offer.service';
import { offerBudget, offerRate } from '../../../shared/utils/offer-format';
import { resolvedLocale } from '../../../shared/locale/app-locale';
import { PageHeaderComponent } from '../../../shared/components/page-header/page-header.component';
import { CompanyReputationBadgeComponent } from '../../../shared/components/company-reputation-badge/company-reputation-badge.component';
import { BackNavigationService } from '../../../shared/services/back-navigation.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { countKey } from '../../../shared/utils/count-key';

/**
 * What a publisher puts in the feed (`/offers/publishers/{name}`, see docs/features.md#publisher-page): its open
 * missions and their rates, how often it publishes a mission again, the sites it posts on, its client record in the CRM,
 * and a switch to keep its offers out of the feed.
 */
@Component({
  selector: 'app-offer-publisher',
  imports: [PageHeaderComponent, CompanyReputationBadgeComponent, DatePipe, RouterModule, MatButtonModule, MatCardModule, MatIconModule, MatProgressSpinnerModule, TranslateModule],
  templateUrl: './offer-publisher.component.html',
  styleUrls: ['./offer-publisher.component.scss'],
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class OfferPublisherComponent implements OnInit {
  /** The translation key for a count: its singular for one ({@link countKey}). */
  readonly countKey = countKey;

  publisher?: OfferPublisher;
  /** The record being read, dropped when another one is asked: its answer coming later never shows it in the other's place. */
  private reading?: Subscription;
  loading = true;
  missing = false;
  failed = false;
  busy = false;

  private readonly route = inject(ActivatedRoute);
  private readonly offerService = inject(OfferService);
  private readonly notifications = inject(NotificationService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);
  private readonly backNavigation = inject(BackNavigationService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly translate = inject(TranslateService, { optional: true });
  private readonly fallbackLocale = inject(LOCALE_ID);
  private name = '';

  private get activeLocale(): string {
    return resolvedLocale(this.translate, this.fallbackLocale);
  }

  ngOnInit(): void {
    this.route.paramMap.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(params => {
      this.name = params.get('name') ?? '';
      this.load();
    });
  }

  load(): void {
    this.loading = true;
    this.missing = false;
    this.failed = false;
    this.changes.markForCheck();
    this.reading?.unsubscribe();
    this.reading = this.offerService.publisher(this.name).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: publisher => {
        this.publisher = publisher;
        this.loading = false;
        this.changes.markForCheck();
      },
      error: (error: HttpErrorResponse) => {
        this.publisher = undefined;
        this.missing = error.status === 404;
        this.failed = !this.missing;
        this.loading = false;
        this.changes.markForCheck();
      }
    });
  }

  goBack(): void {
    this.backNavigation.back('/offers');
  }

  rate(offer: { rateMin?: number; rateMax?: number; pricingKind?: string; budgetMin?: number; budgetMax?: number; budgetCurrency?: string }): string {
    if (offer.pricingKind === 'FORFAIT') {
      return offerBudget(offer, this.activeLocale);
    }
    return offerRate(offer, this.activeLocale);
  }

  euros(value: number): string {
    return new Intl.NumberFormat(this.activeLocale, { style: 'currency', currency: 'EUR', maximumFractionDigits: 0 }).format(value);
  }

  /** Keeps its offers out of the feed, or brings them back. */
  toggleBlock(): void {
    const publisher = this.publisher;
    if (!publisher || this.busy) {
      return;
    }
    const run = (): void => {
      this.busy = true;
      this.changes.markForCheck();
      const done = (blockId: number | undefined, message: string): void => {
        this.publisher = { ...publisher, blockId };
        this.busy = false;
        this.notifications.success(message, 6000, { publisher: publisher.name });
        this.changes.markForCheck();
      };
      const failed = (): void => {
        this.busy = false;
        this.notifications.error('offers.errors.block');
        this.changes.markForCheck();
      };
      if (publisher.blockId) {
        this.offerService.unblockPublisher(publisher.blockId).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
          next: () => done(undefined, 'profile.blockedPublishers.unblocked'), error: failed
        });
      } else {
        this.offerService.blockPublisher(publisher.name).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
          next: block => done(block.id, 'offers.notifications.publisherBlocked'), error: failed
        });
      }
    };
    if (publisher.blockId) {
      run();
      return;
    }
    this.confirm.confirm({
      messageKey: 'offers.confirmBlockPublisher',
      messageParams: { publisher: publisher.name },
      confirmKey: 'common.confirm',
      danger: true
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (confirmed && !this.busy) {
        run();
      }
    });
  }
}
