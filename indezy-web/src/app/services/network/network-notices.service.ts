import { DestroyRef, Injectable, NgZone, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { BehaviorSubject, Observable, Subscription, catchError, combineLatest, map, of } from 'rxjs';
import { NetworkService } from './network.service';
import { NetworkMessagesService } from './network-messages.service';
import { NetworkStreamService } from './network-stream.service';

/** How often the badge on Network counts the unread notifications again. */
export const NETWORK_NOTICES_REFRESH_MS = 60 * 1000;

/**
 * The member's unread network notifications and conversations with unread messages, behind the badge on Network in the
 * navigation; none for a non-member.
 */
@Injectable({
  providedIn: 'root'
})
export class NetworkNoticesService {
  private readonly network = inject(NetworkService);
  private readonly destroyRef = inject(DestroyRef);
  private readonly zone = inject(NgZone);
  private readonly messagesApi = inject(NetworkMessagesService);
  private readonly stream = inject(NetworkStreamService);
  private readonly count$ = new BehaviorSubject(0);
  private readonly messageCount$ = new BehaviorSubject(0);
  private timer: ReturnType<typeof setInterval> | null = null;
  private noticesSub?: Subscription;
  private messagesSub?: Subscription;
  /** A count skipped while the tab was hidden, made once it shows again. */
  private missed = false;
  private readonly onShown = (): void => {
    if (!document.hidden && this.missed) {
      this.missed = false;
      this.zone.run(() => this.refresh());
    }
  };
  readonly unread$: Observable<number> = this.count$.asObservable();
  /** The conversations with unread messages. */
  readonly messages$: Observable<number> = this.messageCount$.asObservable();
  /** Both, for the menu's badge. */
  readonly total$: Observable<number> = combineLatest([this.count$, this.messageCount$]).pipe(map(([notices, messages]) => notices + messages));

  constructor() {
    this.destroyRef.onDestroy(() => this.stop());
    this.stream.events.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(event => {
      if (event.type === 'notice') {
        this.refreshNotices();
      } else if (event.type === 'message' || event.type === 'read') {
        this.refreshMessages();
      }
    });
  }

  /**
   * Counts now, then as the stream tells, or every minute while it is closed, until {@link stop}; not while the tab is
   * hidden, but once it shows again.
   */
  start(): void {
    this.refresh();
    this.stream.start();
    if (this.timer === null) {
      this.zone.runOutsideAngular(() => {
        this.timer = setInterval(() => {
          if (this.stream.connected) {
            return;
          }
          if (document.hidden) {
            this.missed = true;
          } else {
            this.zone.run(() => this.refresh());
          }
        }, NETWORK_NOTICES_REFRESH_MS);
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
    this.noticesSub?.unsubscribe();
    this.noticesSub = undefined;
    this.messagesSub?.unsubscribe();
    this.messagesSub = undefined;
    this.missed = false;
    this.stream.stop();
    this.count$.next(0);
    this.messageCount$.next(0);
  }

  /** Counts again; a non-member, or a failure, counts none. */
  refresh(): void {
    this.refreshNotices();
    this.refreshMessages();
  }

  /** Counts the unread notifications again. */
  refreshNotices(): void {
    this.noticesSub?.unsubscribe();
    this.noticesSub = this.network.unreadNotifications().pipe(catchError(() => of({ unread: 0 })), takeUntilDestroyed(this.destroyRef))
      .subscribe(answer => this.count$.next(answer?.unread ?? 0));
  }

  /** Counts the conversations with unread messages again. */
  refreshMessages(): void {
    this.messagesSub?.unsubscribe();
    this.messagesSub = this.messagesApi.unread().pipe(catchError(() => of(0)), takeUntilDestroyed(this.destroyRef))
      .subscribe(count => this.messageCount$.next(count ?? 0));
  }
}
