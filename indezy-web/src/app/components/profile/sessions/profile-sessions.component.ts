import { ChangeDetectionStrategy, Component, OnDestroy, OnInit, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { Subject, Subscription, finalize, takeUntil } from 'rxjs';

import { AccountEvent, AccountEventType, AccountSession } from '../../../models';
import { AccountSecurityService } from '../../../services/account-security/account-security.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { LoadFailedComponent } from '../../../shared/components/load-failed/load-failed.component';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';

/** The Material icon of a key and asterisks. */
const KEY_ICON = 'password'; // NOSONAR typescript:S2068: a Material icon's name, not a credential

export const EVENT_ICONS: Record<AccountEventType, string> = {
  SIGNED_IN: 'login', SIGN_IN_REFUSED: 'gpp_bad', SIGNED_OUT: 'logout', SESSION_REVOKED: 'phonelink_erase',
  OTHER_SESSIONS_REVOKED: 'phonelink_erase', PASSWORD_CHANGED: KEY_ICON, PASSWORD_RESET: 'lock_reset', EMAIL_VERIFIED: 'mark_email_read',
  TWO_FACTOR_ENABLED: 'verified_user',
  TWO_FACTOR_DISABLED: 'gpp_maybe', DATA_EXPORTED: 'download', DATA_IMPORTED: 'upload', ACCOUNT_DISABLED: 'block',
  ACCOUNT_ENABLED: 'check_circle', ACCOUNT_DELETION_REQUESTED: 'delete_forever', ACCOUNT_RESTORED: 'restore', API_TOKEN_CREATED: 'key', API_TOKEN_REVOKED: 'key_off', CONTACT_DATA_EXPORTED: 'download',
  CONTACT_ERASED: 'person_remove', CONTACTS_ANONYMIZED: 'visibility_off', NETWORK_SANCTIONED: 'gavel'
};

/** Where the account is signed in, each session ended on request, and what happened to the account. */
@Component({
  selector: 'app-profile-sessions',
  imports: [CommonModule, MatButtonModule, MatCardModule, MatIconModule, MatProgressSpinnerModule, LoadFailedComponent, TranslateModule],
  templateUrl: './profile-sessions.component.html',
  styleUrls: ['./profile-sessions.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class ProfileSessionsComponent implements OnInit, OnDestroy {
  private readonly security = inject(AccountSecurityService);
  private readonly translate = inject(TranslateService);
  private readonly notifications = inject(NotificationService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly destroy$ = new Subject<void>();

  sessions: AccountSession[] = [];
  events: AccountEvent[] = [];
  total = 0;
  private page = 0;
  loadingMore = false;
  sessionsLoading = true;
  sessionsFailed = false;
  activityLoading = true;
  activityFailed = false;
  readonly ending = new Set<number>();
  endingOthers = false;
  private activitySub?: Subscription;
  private sessionsSub?: Subscription;
  private moreSub?: Subscription;

  get others(): number {
    return this.sessions.filter(session => !session.current).length;
  }

  ngOnInit(): void {
    this.loadSessions();
    this.loadActivity();
  }

  loadActivity(): void {
    this.activityLoading = true;
    this.activityFailed = false;
    this.moreSub?.unsubscribe();
    this.loadingMore = false;
    this.activitySub?.unsubscribe();
    this.activitySub = this.security.activity(0).pipe(takeUntil(this.destroy$)).subscribe({
      next: page => {
        this.events = page.events ?? [];
        this.total = page.total ?? 0;
        this.activityLoading = false;
        this.activityFailed = false;
      },
      error: () => {
        this.activityLoading = false;
        this.activityFailed = true;
        this.notifications.error('profile.sessions.loadError');
      }
    });
  }

  ngOnDestroy(): void {
    this.destroy$.next();
    this.destroy$.complete();
  }

  /** A phone or tablet, or a computer otherwise. */
  icon(session: AccountSession): string {
    return /Android|iPhone|iPad/.test(session.device ?? '') ? 'smartphone' : 'computer';
  }

  end(session: AccountSession): void {
    if (this.ending.has(session.id)) {
      return;
    }
    this.confirm.confirm({
      titleKey: 'profile.sessions.endTitle',
      messageKey: 'profile.sessions.endMessage',
      messageParams: { device: session.device || this.translate.instant('profile.sessions.unknownDevice') },
      confirmKey: 'profile.sessions.end',
      danger: true
    }).pipe(takeUntil(this.destroy$)).subscribe(confirmed => {
      if (!confirmed || this.ending.has(session.id)) {
        return;
      }
      this.ending.add(session.id);
      const req$ = session.version !== undefined
        ? this.security.end(session.id, session.version)
        : this.security.end(session.id);
      req$.pipe(
        finalize(() => this.ending.delete(session.id)),
        takeUntil(this.destroy$)
      ).subscribe({
        next: () => {
          this.sessions = this.sessions.filter(item => item.id !== session.id);
          this.notifications.success('profile.sessions.ended');
        },
        error: (error: unknown) => {
          if ((error as { status?: number } | null)?.status === 409) {
            this.notifications.error('errors.recordChangedMeanwhile');
            this.loadSessions();
          } else {
            this.notifications.error('profile.sessions.endError');
          }
        }
      });
    });
  }

  /** Signs out every other browser once confirmed. */
  endOthers(): void {
    if (this.endingOthers) {
      return;
    }
    this.confirm.confirm({
      titleKey: 'profile.sessions.endOthersTitle',
      messageKey: 'profile.sessions.endOthersMessage',
      confirmKey: 'profile.sessions.endOthers',
      danger: true
    }).pipe(takeUntil(this.destroy$)).subscribe(confirmed => {
      if (!confirmed) {
        return;
      }
      this.endingOthers = true;
      this.security.endOthers().pipe(
        finalize(() => this.endingOthers = false),
        takeUntil(this.destroy$)
      ).subscribe({
        next: ended => {
          this.sessions = this.sessions.filter(session => session.current);
          this.notifications.success('profile.sessions.endedOthers', undefined, { count: ended.count });
        },
        error: () => this.notifications.error('profile.sessions.endError')
      });
    });
  }

  more(): void {
    if (this.loadingMore) {
      return;
    }
    this.loadingMore = true;
    this.moreSub?.unsubscribe();
    this.moreSub = this.security.activity(this.page + 1).pipe(takeUntil(this.destroy$)).subscribe({
      next: page => {
        this.page = page.page;
        this.events = [...this.events, ...page.events];
        this.total = page.total;
        this.loadingMore = false;
      },
      error: () => {
        this.loadingMore = false;
        this.notifications.error('profile.sessions.loadError');
      }
    });
  }

  eventIcon(event: AccountEvent): string {
    return EVENT_ICONS[event.type] ?? 'history';
  }

  /** What happened, in the interface language. */
  describe(event: AccountEvent): string {
    const detail = event.detail ?? '';
    const params: Record<string, string> = {
      device: detail || this.translate.instant('profile.sessions.unknownDevice'), count: detail, name: detail
    };
    if (event.type === 'SIGNED_IN') {
      params['method'] = this.translate.instant(`profile.sessions.methods.${detail}`);
    }
    if (event.type === 'NETWORK_SANCTIONED') {
      params['outcome'] = this.translate.instant(`profile.activity.outcomes.${detail}`);
    }
    if (event.type === 'SIGN_IN_REFUSED') {
      params['reason'] = this.translate.instant(`profile.activity.refused.${detail === 'TWO_FACTOR' ? 'TWO_FACTOR' : 'PASSWORD'}`);
    }
    return this.translate.instant(`profile.activity.types.${event.type}`, params);
  }

  loadSessions(): void {
    this.sessionsLoading = true;
    this.sessionsFailed = false;
    this.sessionsSub?.unsubscribe();
    this.sessionsSub = this.security.sessions().pipe(takeUntil(this.destroy$)).subscribe({
      next: sessions => {
        this.sessions = sessions;
        this.sessionsLoading = false;
        this.sessionsFailed = false;
      },
      error: () => {
        this.sessionsLoading = false;
        this.sessionsFailed = true;
        this.notifications.error('profile.sessions.loadError');
      }
    });
  }
}
