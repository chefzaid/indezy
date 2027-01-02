import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, LOCALE_ID, OnInit, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Subscription } from 'rxjs';
import { DatePipe, DecimalPipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { ActivatedRoute, RouterModule } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatDialog } from '@angular/material/dialog';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { Offer, OfferChange, OfferClusterDetail, OfferClusterSibling, OfferView } from '../../../models/offer.models';
import { describeOfferChange } from '../../../services/offer/offer-history';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { OfferService } from '../../../services/offer/offer.service';
import { OfferShareService } from '../../../services/offer/offer-share.service';
import { OfferCardComponent } from '../offer-card/offer-card.component';
import { NetworkShare, ShareToNetworkComponent } from '../../network/share/share-to-network.component';
import { offerShare } from '../../network/share/network-shares';
import { OfferActions, OfferActionsHost } from '../offer-feed/offer-actions';
import { OfferPackComponent } from '../offer-pack/offer-pack.component';
import { OfferVerdictComponent } from '../offer-verdict/offer-verdict.component';
import { CompanyReputationBadgeComponent } from '../../../shared/components/company-reputation-badge/company-reputation-badge.component';
import { TranslatedTitleStrategy } from '../../../shared/services/translated-title.strategy';
import { BackNavigationService } from '../../../shared/services/back-navigation.service';
import { resolvedLocale } from '../../../shared/locale/app-locale';

/**
 * One offer's own page (`/offers/{id}`, see docs/features.md#offer-page): its full description, facts, copies and match,
 * the same actions as in the feed, and a link to share; it says when the offer expired or left the feed.
 */
@Component({
  selector: 'app-offer-page',
  imports: [OfferVerdictComponent, OfferPackComponent, CompanyReputationBadgeComponent, DatePipe, DecimalPipe, RouterModule, MatButtonModule, MatCardModule, MatIconModule, MatProgressSpinnerModule, TranslateModule,
    OfferCardComponent, ShareToNetworkComponent],
  templateUrl: './offer-page.component.html',
  styleUrls: ['./offer-page.component.scss'],
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class OfferPageComponent implements OnInit, OfferActionsHost {
  /** Names the browser tab after the record shown. */
  private readonly pageTitle = inject(TranslatedTitleStrategy);
  offer?: Offer;
  clusterDetail?: OfferClusterDetail;
  loading = true;
  /** The offer is no longer collected (or never was). */
  missing = false;
  failed = false;
  /** Hiding the offer takes it out of the feed; its page keeps showing it. */
  readonly view: OfferView = 'FEED';
  readonly importing = new Set<number>();

  private readonly route = inject(ActivatedRoute);
  private readonly offerService = inject(OfferService);
  private readonly share = inject(OfferShareService);
  private readonly notifications = inject(NotificationService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);
  private readonly translate = inject(TranslateService);
  private readonly fallbackLocale = inject(LOCALE_ID);
  private readonly backNavigation = inject(BackNavigationService);
  readonly actions = new OfferActions(this, this.offerService, this.notifications, inject(MatDialog), this.translate, inject(ConfirmDialogService), this.destroyRef);
  private id?: number;
  /** The record being read, dropped when another one is asked: its answer coming later never shows it in the other's place. */
  private reading?: Subscription;
  private clusterSub?: Subscription;

  ngOnInit(): void {
    this.route.paramMap.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(params => {
      const id = Number(params.get('id'));
      this.id = Number.isInteger(id) && id > 0 ? id : undefined;
      this.load();
    });
    this.tellOpenedFromEmail();
  }

  /** Opened from a saved search's email: the search's emails are read, so they go on. */
  private tellOpenedFromEmail(): void {
    const query = this.route.snapshot.queryParamMap;
    const search = Number(query.get('search'));
    if (query.get('from') === 'email' && Number.isInteger(search) && search > 0) {
      this.offerService.searchEmailOpened(search).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({ error: () => undefined });
    }
  }

  load(): void {
    this.offer = undefined;
    this.clusterDetail = undefined;
    this.missing = !this.id;
    this.failed = false;
    this.loading = !!this.id;
    this.changes.markForCheck();
    if (!this.id) {
      return;
    }
    this.reading?.unsubscribe();
    this.clusterSub?.unsubscribe();
    this.reading = this.offerService.get(this.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: offer => {
        this.offer = offer;
        this.pageTitle.nameCurrentPage(offer.title, offer.company);
        this.loading = false;
        this.actions.markSeen(offer);
        if (offer.clusterSummary) {
          this.clusterSub = this.offerService.cluster(offer.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
            next: detail => {
              this.clusterDetail = detail;
              this.changes.markForCheck();
            },
            error: () => undefined
          });
        }
        this.changes.markForCheck();
      },
      error: (error: HttpErrorResponse) => {
        this.missing = error.status === 404;
        this.failed = !this.missing;
        this.loading = false;
        this.changes.markForCheck();
      }
    });
  }

  describe(change: OfferChange): string {
    return describeOfferChange(change, this.translate, resolvedLocale(this.translate, this.fallbackLocale));
  }

  siblingRateLabel(s: OfferClusterSibling): string {
    const unit = this.translate.instant('common.eurPerDay');
    if (s.rateMin && s.rateMax && s.rateMin !== s.rateMax) {
      return `${s.rateMin}–${s.rateMax} ${unit}`;
    }
    if (s.rateMax || s.rateMin) {
      return `${s.rateMax ?? s.rateMin} ${unit}`;
    }
    if (s.budgetMax || s.budgetMin) {
      return `${s.budgetMax ?? s.budgetMin} €`;
    }
    return '—';
  }

  /** The offer as a mission to pass on in the network, its publisher left out. */
  readonly networkShare = (): NetworkShare => offerShare(this.offer!, this.translate.instant('network.share.offerIntro'));

  goBack(): void {
    this.backNavigation.back('/offers');
  }

  copyLink(): void {
    if (this.offer) {
      this.share.copyLink(this.offer.id);
    }
  }

  patch(id: number, changes: Partial<Offer>): void {
    if (this.offer?.id === id) {
      this.offer = { ...this.offer, ...changes };
    }
    this.changes.markForCheck();
  }

  /** The page keeps its offer: the feed is where it leaves a view. */
  drop(): void {
    this.changes.markForCheck();
  }

  checkpoint(): () => void {
    const before = this.offer;
    return () => {
      this.offer = before;
      this.changes.markForCheck();
    };
  }
}
