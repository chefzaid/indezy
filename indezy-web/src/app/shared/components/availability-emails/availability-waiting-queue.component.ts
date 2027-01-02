import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, EventEmitter, Output, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Subscription } from 'rxjs';
import { MatButtonModule } from '@angular/material/button';
import { TranslateModule } from '@ngx-translate/core';
import { ScheduledEmail } from '../../../models';
import { ContactService } from '../../../services/contact/contact.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../services/confirm-dialog.service';

/**
 * Displays and manages the scheduled/failed availability emails waiting queue (single cancel/dismiss,
 * retry failed delivery, and bulk cancel) extracted from {@link AvailabilityEmailsComponent}.
 */
@Component({
  selector: 'app-availability-waiting-queue',
  imports: [DatePipe, MatButtonModule, TranslateModule],
  templateUrl: './availability-waiting-queue.component.html',
  styleUrl: './availability-emails.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class AvailabilityWaitingQueueComponent {
  private readonly contacts = inject(ContactService);
  private readonly notifications = inject(NotificationService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);
  private loadSub?: Subscription;

  @Output() readonly campaignsChanged = new EventEmitter<void>();

  waiting: ScheduledEmail[] = [];
  readonly busyEmails = new Set<number>();

  load(): void {
    this.loadSub?.unsubscribe();
    this.loadSub = this.contacts.scheduledEmails().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: waiting => {
        this.waiting = Array.isArray(waiting) ? waiting : [];
        this.changes.markForCheck();
      },
      error: () => undefined
    });
  }

  /** Cancels a waiting email or dismisses a failed one. */
  cancel(email: ScheduledEmail): void {
    if (this.busyEmails.has(email.id)) {
      return;
    }
    this.confirm.confirm({
      messageKey: email.failedAt ? 'availabilityEmails.dismissOneConfirm' : 'availabilityEmails.cancelOneConfirm',
      messageParams: { name: email.name },
      confirmKey: email.failedAt ? 'common.dismiss' : 'common.cancel',
      danger: true
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (!confirmed || this.busyEmails.has(email.id)) {
        return;
      }
      this.busyEmails.add(email.id);
      this.changes.markForCheck();
      this.contacts.cancelScheduledEmail(email.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: () => {
          this.busyEmails.delete(email.id);
          this.waiting = this.waiting.filter(other => other !== email);
          this.changes.markForCheck();
        },
        error: () => {
          this.busyEmails.delete(email.id);
          this.notifications.error('availabilityEmails.cancelFailed');
          this.changes.markForCheck();
        }
      });
    });
  }

  /** Re-queues a failed scheduled email to be tried again shortly. */
  retryScheduled(email: ScheduledEmail): void {
    if (this.busyEmails.has(email.id)) {
      return;
    }
    this.busyEmails.add(email.id);
    this.changes.markForCheck();
    const req$ = email.version !== undefined
      ? this.contacts.retryScheduledEmail(email.id, email.version)
      : this.contacts.retryScheduledEmail(email.id);
    req$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: updated => {
        this.busyEmails.delete(email.id);
        this.waiting = this.waiting.map(other => other.id === email.id ? updated : other);
        this.notifications.success('availabilityEmails.retried');
        this.changes.markForCheck();
      },
      error: (err: unknown) => {
        this.busyEmails.delete(email.id);
        if ((err as { status?: number })?.status === 409) {
          this.notifications.error('errors.recordChangedMeanwhile');
          this.load();
        } else {
          this.notifications.error('availabilityEmails.retryFailed');
        }
        this.changes.markForCheck();
      }
    });
  }

  cancellingAll = false;

  /** Cancels every waiting email across all campaigns. */
  cancelAllWaiting(): void {
    if (this.cancellingAll) {
      return;
    }
    this.confirm.confirm({
      messageKey: 'availabilityEmails.cancelAllConfirm',
      confirmKey: 'availabilityEmails.cancelAllWaiting',
      danger: true
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (!confirmed || this.cancellingAll) {
        return;
      }
      this.cancellingAll = true;
      this.changes.markForCheck();
      this.contacts.cancelScheduledEmailsBulk().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: () => {
          this.cancellingAll = false;
          this.waiting = [];
          this.notifications.success('availabilityEmails.cancelledAll');
          this.campaignsChanged.emit();
          this.changes.markForCheck();
        },
        error: () => {
          this.cancellingAll = false;
          this.notifications.error('availabilityEmails.cancelFailed');
          this.changes.markForCheck();
        }
      });
    });
  }
}
