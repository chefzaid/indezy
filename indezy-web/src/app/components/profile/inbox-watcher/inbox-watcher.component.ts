import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, EventEmitter, OnInit, Output, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DatePipe } from '@angular/common';
import { RouterModule } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatIconModule } from '@angular/material/icon';
import { TranslateModule } from '@ngx-translate/core';

import { InboxWatcher } from '../../../models';
import { AiService } from '../../../services/ai/ai.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { filter } from 'rxjs';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { CopyService } from '../../../shared/services/copy.service';

/**
 * Profile → Preferences → **Inbox watcher** (docs/features.md#inbox-watcher): the member's own address to forward their
 * recruiters' emails to, how to forward them, and what the AI did with the latest ones. Hidden while Indezy cannot
 * receive emails.
 */
@Component({
  selector: 'app-inbox-watcher',
  imports: [DatePipe, RouterModule, MatButtonModule, MatCardModule, MatIconModule, TranslateModule],
  template: `
    @if (watcher?.available) {
      <mat-card class="form-section inbox-watcher" data-inbox-watcher>
        <mat-card-header>
          <mat-card-title><mat-icon aria-hidden="true">forward_to_inbox</mat-icon>{{ 'inboxWatcher.title' | translate }}</mat-card-title>
        </mat-card-header>
        <mat-card-content>
          <p class="hint">{{ 'inboxWatcher.intro' | translate }}</p>
          @if (watcher!.address; as address) {
            <div class="address">
              <code data-inbox-address>{{ address }}</code>
              <button mat-icon-button type="button" (click)="copy(address)" data-inbox-copy
                [attr.aria-label]="'inboxWatcher.copy' | translate"><mat-icon>content_copy</mat-icon></button>
            </div>
            <ol class="steps">
              <li>{{ 'inboxWatcher.steps.gmail' | translate }}</li>
              <li>{{ 'inboxWatcher.steps.filter' | translate }}</li>
              <li>{{ 'inboxWatcher.steps.byHand' | translate }}</li>
            </ol>
            <div class="watcher-actions">
              <button mat-button type="button" (click)="renewAddress()" [disabled]="busy" data-inbox-renew>{{ 'inboxWatcher.renew' | translate }}</button>
              <button mat-button color="warn" type="button" (click)="disableAddress()" [disabled]="busy" data-inbox-disable>{{ 'inboxWatcher.disable' | translate }}</button>
            </div>
          } @else {
            <button mat-flat-button color="primary" type="button" (click)="renew()" [disabled]="busy" data-inbox-create>
              {{ 'inboxWatcher.create' | translate }}
            </button>
          }
          @if (watcher!.recent.length) {
            <h2>{{ 'inboxWatcher.recent' | translate }}</h2>
            <ul class="recent">
              @for (email of watcher!.recent; track email.id) {
                <li [attr.data-inbox-email]="email.kind">
                  <span class="when">{{ email.receivedAt | date:'d MMM, HH:mm' }}</span>
                  <span class="what">{{ email.subject || email.sender }}</span>
                  <span class="done">{{ 'inboxWatcher.kinds.' + email.kind | translate }} · {{ 'inboxWatcher.actions.' + email.action | translate }}</span>
                  @if (email.projectId) {
                    <a [routerLink]="['/projects', email.projectId]" [attr.data-inbox-project]="email.projectId">{{ 'inboxWatcher.open' | translate }}</a>
                  } @else if (email.contactId) {
                    <a [routerLink]="['/contacts', email.contactId]" [attr.data-inbox-contact]="email.contactId">{{ 'inboxWatcher.openContact' | translate }}</a>
                  }
                  @if (email.action === 'DRAFTED' || email.action === 'INTERVIEW_STEP') {
                    <a [routerLink]="['/dashboard']" fragment="autopilot" data-inbox-draft>{{ 'inboxWatcher.openDraft' | translate }}</a>
                  }
                </li>
              }
            </ul>
          }
        </mat-card-content>
      </mat-card>
    }
  `,
  styles: [`
    .inbox-watcher { margin-top: 16px; }
    mat-card-title { display: flex; align-items: center; gap: 8px; }
    .hint { color: var(--app-text-muted); }
    .address { display: flex; align-items: center; gap: 4px; flex-wrap: wrap; }
    .address code { word-break: break-all; padding: 4px 8px; border-radius: 4px; background: var(--app-subtle); font-family: var(--app-font-mono); }
    .watcher-actions { display: flex; flex-wrap: wrap; gap: 8px; }
    .steps { padding-left: 20px; }
    .recent { list-style: none; padding: 0; margin: 0; }
    .recent li { display: flex; flex-wrap: wrap; gap: 4px 12px; padding: 6px 0; border-top: 1px solid var(--app-border); }
    .recent .when, .recent .done { color: var(--app-text-muted); }
    .recent .what { flex: 1 1 200px; overflow-wrap: anywhere; }
  `],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class InboxWatcherComponent implements OnInit {
  /** Emitted after renewing or disabling the forwarding address so the parent Profile tab refreshes its cached User @Version. */
  @Output() readonly userMutated = new EventEmitter<void>();

  private readonly ai = inject(AiService);
  private readonly copier = inject(CopyService);
  private readonly notifications = inject(NotificationService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly destroyRef = inject(DestroyRef);

  watcher: InboxWatcher | null = null;
  busy = false;

  ngOnInit(): void {
    this.load();
  }

  private loadSub?: import('rxjs').Subscription;

  private load(): void {
    this.loadSub?.unsubscribe();
    this.loadSub = this.ai.inboxWatcher().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({ next: watcher => this.show(watcher), error: () => undefined });
  }

  /**
   * A new address in place of the current one, once confirmed: the current one then receives nothing, so the
   * forwarding set up to it must be changed.
   */
  renewAddress(): void {
    if (this.busy) {
      return;
    }
    this.confirm.confirm({ titleKey: 'inboxWatcher.renewTitle', messageKey: 'inboxWatcher.renewMessage', confirmKey: 'inboxWatcher.renew',
      danger: true }).pipe(filter(Boolean), takeUntilDestroyed(this.destroyRef)).subscribe(() => this.renew());
  }

  /** Gives the member an address, or a new one in place of the previous. */
  renew(): void {
    if (this.busy) {
      return;
    }
    this.busy = true;
    this.ai.renewInboxAddress().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: watcher => {
        this.busy = false;
        this.show(watcher);
        this.userMutated.emit();
      },
      error: (err: { status?: number }) => {
        this.busy = false;
        if (err?.status === 409) {
          this.notifications.error('errors.recordChangedMeanwhile');
          this.userMutated.emit();
          this.load();
          return;
        }
        this.notifications.error('inboxWatcher.failed');
        this.changes.markForCheck();
      }
    });
  }

  /** Pauses/disables the inbox watcher once confirmed, stopping incoming forwards until re-enabled. */
  disableAddress(): void {
    if (this.busy) {
      return;
    }
    this.confirm.confirm({
      titleKey: 'inboxWatcher.disableTitle',
      messageKey: 'inboxWatcher.disableMessage',
      confirmKey: 'inboxWatcher.disable',
      danger: true
    }).pipe(filter(Boolean), takeUntilDestroyed(this.destroyRef)).subscribe(() => {
      if (this.busy) {
        return;
      }
      this.busy = true;
      this.ai.disableInboxAddress().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: watcher => {
          this.busy = false;
          this.notifications.success('inboxWatcher.disabled');
          this.show(watcher);
          this.userMutated.emit();
        },
        error: (err: { status?: number }) => {
          this.busy = false;
          if (err?.status === 409) {
            this.notifications.error('errors.recordChangedMeanwhile');
            this.userMutated.emit();
            this.load();
            return;
          }
          this.notifications.error('inboxWatcher.failed');
          this.changes.markForCheck();
        }
      });
    });
  }

  copy(address: string): void {
    this.copier.copy(address, 'inboxWatcher.copied');
  }

  private show(watcher: InboxWatcher): void {
    this.watcher = watcher;
    this.changes.markForCheck();
  }
}
