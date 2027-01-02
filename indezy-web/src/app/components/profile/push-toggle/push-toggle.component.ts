import { finalize } from 'rxjs';
import { DatePipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, EventEmitter, OnInit, Output, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatSlideToggleChange, MatSlideToggleModule } from '@angular/material/slide-toggle';
import { TranslateModule } from '@ngx-translate/core';

import { NotificationService } from '../../../services/notification/notification.service';
import { PUSH_EVENTS, PushDevice, PushEvent, WebPushService } from '../../../services/push/web-push.service';
import { UserManagementService } from '../../../services/user-management/user-management.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { MatCheckboxChange, MatCheckboxModule } from '@angular/material/checkbox';

/** Why web push cannot be turned on here: the browser, the server, or the browser's permission. */
export type PushUnavailable = 'browser' | 'server' | 'denied';

/**
 * Profile → Notifications: the network's notifications and messages, interviews within the hour and the follow-ups due
 * pushed to this browser once it allows them, each event turned on or off for the account.
 */
@Component({
  selector: 'app-push-toggle',
  imports: [DatePipe, MatButtonModule, MatIconModule, MatSlideToggleModule, MatCheckboxModule, TranslateModule],
  templateUrl: './push-toggle.component.html',
  styleUrls: ['./push-toggle.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class PushToggleComponent implements OnInit {
  @Output() readonly userMutated = new EventEmitter<void>();
  private readonly push = inject(WebPushService);
  private readonly notifications = inject(NotificationService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly userManagement = inject(UserManagementService, { optional: true });
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);

  publicKey: string | null = null;
  unavailable: PushUnavailable | null = null;
  on = false;
  saving = false;
  testing = false;
  readonly pushEvents = PUSH_EVENTS;
  /** What is pushed to the account, in every browser it turned push on in; null until read. */
  events: Record<PushEvent, boolean> | null = null;
  /** The events whose change is being saved: each box waits for its answer. */
  readonly savingEvents = new Set<PushEvent>();
  /** Registered browser devices for this account (so users can revoke stale browsers even if capped at 10). */
  devices: PushDevice[] = [];
  readonly removingDevices = new Set<number>();

  ngOnInit(): void {
    this.loadDevices();
    if (!this.push.supported) {
      this.unavailable = 'browser';
      return;
    }
    if (typeof Notification !== 'undefined' && Notification.permission === 'denied') {
      this.unavailable = 'denied';
    }
    // The browser's subscription never completes: followed while the switch is shown only.
    this.push.subscribed$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(subscribed => {
      this.on = subscribed;
      this.changes.markForCheck();
    });
    this.push.events().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: events => {
        this.events = events;
        this.changes.markForCheck();
      },
      error: () => undefined
    });
    this.push.key().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: key => {
        this.publicKey = key;
        if (!key) {
          this.unavailable = 'server';
        }
        this.changes.markForCheck();
      },
      error: () => {
        this.unavailable = 'server';
        this.changes.markForCheck();
      }
    });
  }

  private devicesSub?: import('rxjs').Subscription;
  private eventsSub?: import('rxjs').Subscription;

  private loadDevices(): void {
    this.devicesSub?.unsubscribe();
    this.devicesSub = this.push.subscriptions?.().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: devices => {
        this.devices = devices;
        this.changes.markForCheck();
      },
      error: () => undefined
    });
  }

  private reloadEvents(): void {
    this.eventsSub?.unsubscribe();
    this.eventsSub = this.push.events().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: events => {
        this.events = events;
        this.changes.markForCheck();
      },
      error: () => undefined
    });
  }

  removeDevice(device: PushDevice): void {
    if (this.removingDevices.has(device.id)) {
      return;
    }
    this.confirm.confirm({
      messageKey: 'profile.push.revokeDeviceConfirm',
      messageParams: { host: device.host },
      confirmKey: 'profile.push.revokeDevice',
      danger: true
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (!confirmed || this.removingDevices.has(device.id)) {
        return;
      }
      this.removingDevices.add(device.id);
      this.changes.markForCheck();
      this.push.removeSubscription?.(device.id).pipe(
        finalize(() => {
          this.removingDevices.delete(device.id);
          this.changes.markForCheck();
        }),
        takeUntilDestroyed(this.destroyRef)
      ).subscribe({
        next: () => {
          this.devices = this.devices.filter(d => d.id !== device.id);
          this.notifications.success('profile.push.deviceRemoved');
        },
        error: () => this.notifications.error('profile.push.error')
      });
    });
  }

  sendTest(): void {
    if (this.testing) {
      return;
    }
    this.testing = true;
    this.push.sendTest?.().pipe(
      finalize(() => {
        this.testing = false;
        this.changes.markForCheck();
      }),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe({
      next: () => this.notifications.success('profile.push.testSent'),
      error: () => this.notifications.error('profile.push.testError')
    });
  }

  /** Turns one event on or off for the account, saved at once; put back when it cannot be. */
  setEvent(event: PushEvent, change: MatCheckboxChange): void {
    this.savingEvents.add(event);
    this.push.setEvents({ [event]: change.checked }).pipe(
      finalize(() => {
        this.savingEvents.delete(event);
        this.changes.markForCheck();
      }),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe({
      next: events => {
        // This event only: another one's answer may come after it.
        this.events = this.events ? { ...this.events, [event]: events[event] } : events;
        this.userManagement?.syncUserVersion(null);
        this.userMutated.emit();
        this.changes.markForCheck();
      },
      error: (err: { status?: number }) => {
        change.source.checked = !change.checked;
        if (err?.status === 409) {
          this.userManagement?.syncUserVersion(null);
          this.notifications.error('errors.recordChangedMeanwhile');
          this.userMutated.emit();
          this.reloadEvents();
          return;
        }
        this.notifications.error('profile.push.error');
      }
    });
  }

  async toggle(event: MatSlideToggleChange): Promise<void> {
    if (!this.publicKey) {
      event.source.checked = false;
      return;
    }
    this.saving = true;
    try {
      if (event.checked) {
        await this.push.enable(this.publicKey);
        this.notifications.success('profile.push.enabled');
      } else {
        await this.push.disable();
        this.notifications.success('profile.push.disabled');
      }
      this.on = event.checked;
      this.loadDevices();
    } catch (error) {
      event.source.checked = !event.checked;
      if (typeof Notification !== 'undefined' && Notification.permission === 'denied') {
        this.unavailable = 'denied';
      }
      // 409: push is on in as many browsers as an account keeps.
      this.notifications.error(error instanceof HttpErrorResponse && error.status === 409 ? 'profile.push.tooMany' : 'profile.push.error');
    } finally {
      this.saving = false;
      this.changes.markForCheck();
    }
  }
}
