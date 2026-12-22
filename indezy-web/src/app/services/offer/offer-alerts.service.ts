import { DestroyRef, Injectable, NgZone, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { BehaviorSubject, Observable, Subscription, catchError, of } from 'rxjs';
import { OfferService } from './offer.service';

/** How often the badge on Offers counts again. */
export const OFFER_ALERTS_REFRESH_MS = 5 * 60 * 1000;

/** The offers new for the workspace's saved searches, behind the badge on Offers in the navigation. */
@Injectable({
  providedIn: 'root'
})
export class OfferAlertsService {
  private readonly offerService = inject(OfferService);
  private readonly destroyRef = inject(DestroyRef);
  private readonly zone = inject(NgZone);
  private readonly count$ = new BehaviorSubject(0);
  private timer: ReturnType<typeof setInterval> | null = null;
  private inFlight?: Subscription;
  /** A count skipped while the tab was hidden, made once it shows again. */
  private missed = false;
  private readonly onShown = (): void => {
    if (!document.hidden && this.missed) {
      this.missed = false;
      this.zone.run(() => this.refresh());
    }
  };
  readonly newOffers$: Observable<number> = this.count$.asObservable();

  constructor() {
    this.destroyRef.onDestroy(() => this.stop());
  }

  /** Counts now, then every few minutes, until {@link stop}; not while the tab is hidden, but once it shows again. */
  start(): void {
    this.refresh();
    if (this.timer === null) {
      this.zone.runOutsideAngular(() => {
        this.timer = setInterval(() => {
          if (document.hidden) {
            this.missed = true;
          } else {
            this.zone.run(() => this.refresh());
          }
        }, OFFER_ALERTS_REFRESH_MS);
        document.addEventListener('visibilitychange', this.onShown);
      });
    }
  }

  stop(): void {
    if (this.timer !== null) {
      clearInterval(this.timer);
      this.timer = null;
      document.removeEventListener('visibilitychange', this.onShown);
    }
    this.inFlight?.unsubscribe();
    this.inFlight = undefined;
    this.missed = false;
    this.count$.next(0);
  }

  /** Counts again, after a saved search was saved, opened or deleted; a failure leaves the badge as it was. */
  refresh(): void {
    this.inFlight?.unsubscribe();
    this.inFlight = this.offerService.alerts()
      .pipe(catchError(() => of(null)), takeUntilDestroyed(this.destroyRef))
      .subscribe(alerts => {
        if (alerts) {
          this.count$.next(alerts.newOffers);
        }
      });
  }
}
