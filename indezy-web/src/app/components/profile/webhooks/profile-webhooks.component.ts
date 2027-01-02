import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, ViewChild, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DatePipe } from '@angular/common';
import { FormBuilder, FormGroupDirective, FormsModule, ReactiveFormsModule, Validators } from '@angular/forms';
import { HttpErrorResponse } from '@angular/common/http';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { TranslateModule } from '@ngx-translate/core';

import { CreatedWebhook, WEBHOOK_EVENTS, Webhook, WebhookDelivery, WebhookEvent } from '../../../models';
import { NotificationService } from '../../../services/notification/notification.service';
import { WebhookService } from '../../../services/webhook/webhook.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { Subscription, finalize } from 'rxjs';
import { CopyService } from '../../../shared/services/copy.service';
import { countKey } from '../../../shared/utils/count-key';

/**
 * Webhooks: HTTPS addresses of the freelancer's own tools, told of the chosen events with a signature made with a secret
 * shown once; each can be tested, turned off and on, and shows its latest deliveries.
 */
@Component({
  selector: 'app-profile-webhooks',
  imports: [DatePipe, FormsModule, ReactiveFormsModule, MatButtonModule, MatCardModule, MatCheckboxModule, MatFormFieldModule, MatIconModule,
    MatInputModule, TranslateModule],
  templateUrl: './profile-webhooks.component.html',
  styleUrls: ['./profile-webhooks.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class ProfileWebhooksComponent implements OnInit {
  /** The translation key for a count: its singular for one ({@link countKey}). */
  readonly countKey = countKey;

  static readonly MAX_WEBHOOKS = 5;
  readonly events = WEBHOOK_EVENTS;

  private readonly webhooks = inject(WebhookService);
  private readonly copier = inject(CopyService);
  private readonly notifications = inject(NotificationService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly destroyRef = inject(DestroyRef);
  private loadSub?: Subscription;

  readonly form = inject(FormBuilder).nonNullable.group({
    url: ['', [Validators.required, Validators.maxLength(500), Validators.pattern(/^\s*https:\/\/\S+\s*$/i)]]
  });
  /** Reset through its directive, which also forgets the submission: an emptied address shows no error. */
  @ViewChild(FormGroupDirective) private readonly formDirective?: FormGroupDirective;
  readonly chosen = new Set<WebhookEvent>(['OPPORTUNITY_STATUS_CHANGED', 'INVOICE_PAID']);
  list: Webhook[] = [];
  created?: CreatedWebhook;
  deliveries = new Map<number, WebhookDelivery[]>();
  noEvent = false;
  /** Whether a webhook is being added. */
  creating = false;
  /** The webhooks being tested or turned off or on: a second click sends nothing more until the first is answered. */
  readonly busy = new Set<number>();
  editingId: number | null = null;
  editUrl = '';
  readonly editEvents = new Set<WebhookEvent>();
  editNoEvent = false;
  savingEdit = false;

  get full(): boolean {
    return this.list.length >= ProfileWebhooksComponent.MAX_WEBHOOKS;
  }

  ngOnInit(): void {
    this.loadList();
  }

  private loadList(): void {
    this.loadSub?.unsubscribe();
    this.loadSub = this.webhooks.list().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: list => this.list = list,
      error: () => this.notifications.error('profile.webhooks.loadError')
    });
  }

  toggle(event: WebhookEvent, checked: boolean): void {
    if (checked) {
      this.chosen.add(event);
    } else {
      this.chosen.delete(event);
    }
    this.noEvent = this.chosen.size === 0;
  }

  /** Adds the webhook, once: a second click or Enter while it is being added adds nothing more. */
  create(): void {
    if (this.creating) {
      return;
    }
    this.noEvent = this.chosen.size === 0;
    if (this.form.invalid || this.noEvent) {
      this.form.markAllAsTouched();
      return;
    }
    this.creating = true;
    this.webhooks.create({ url: this.form.controls.url.value.trim(), events: [...this.chosen] }).pipe(
      finalize(() => this.creating = false),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe({
      next: created => {
        this.created = created;
        this.list = [...this.list, created.webhook];
        this.formDirective?.resetForm({ url: '' });
      },
      error: (error: HttpErrorResponse) => this.notifications.error(error.status === 400 ? 'profile.webhooks.refused' :
        'profile.webhooks.saveError')
    });
  }

  copy(): void {
    if (this.created) {
      this.copier.copy(this.created.secret, 'profile.webhooks.copied');
    }
  }

  /** Forgets the secret shown once: it cannot be shown again. */
  done(): void {
    this.created = undefined;
  }

  setActive(webhook: Webhook, active: boolean): void {
    if (this.busy.has(webhook.id)) {
      return;
    }
    this.busy.add(webhook.id);
    this.webhooks.update(webhook.id, {
      url: webhook.url, events: webhook.events, active,
      ...(webhook.version !== undefined ? { version: webhook.version } : {})
    }).pipe(
      finalize(() => this.busy.delete(webhook.id)),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe({
      next: saved => this.list = this.list.map(item => item.id === saved.id ? saved : item),
      error: (error: HttpErrorResponse) => {
        if (error.status === 409) {
          this.notifications.errorWithAction('errors.recordChangedMeanwhile', 'common.reload', 8000)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe(() => this.loadList());
          return;
        }
        this.notifications.error('profile.webhooks.saveError');
      }
    });
  }

  /** Sends one test: a second click while it is being sent sends no second test. */
  ping(webhook: Webhook): void {
    if (this.busy.has(webhook.id)) {
      return;
    }
    this.busy.add(webhook.id);
    this.webhooks.ping(webhook.id).pipe(
      finalize(() => this.busy.delete(webhook.id)),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe({
      next: () => this.notifications.success('profile.webhooks.pinged'),
      error: (error: HttpErrorResponse) => this.notifications.error(error.status === 429 ? 'profile.webhooks.tooManyTests' :
        'profile.webhooks.pingError')
    });
  }

  private readonly loadingDeliveries = new Set<number>();

  /** Shows the latest deliveries, or hides them. */
  showDeliveries(webhook: Webhook): void {
    if (this.deliveries.has(webhook.id)) {
      this.deliveries.delete(webhook.id);
      return;
    }
    if (this.loadingDeliveries.has(webhook.id)) {
      return;
    }
    this.loadingDeliveries.add(webhook.id);
    this.webhooks.deliveries(webhook.id).pipe(
      finalize(() => this.loadingDeliveries.delete(webhook.id)),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe({
      next: deliveries => this.deliveries.set(webhook.id, deliveries),
      error: () => this.notifications.error('profile.webhooks.loadError')
    });
  }

  startEdit(webhook: Webhook): void {
    this.editingId = webhook.id;
    this.editUrl = webhook.url;
    this.editEvents.clear();
    webhook.events.forEach(event => this.editEvents.add(event));
    this.editNoEvent = false;
  }

  cancelEdit(): void {
    this.editingId = null;
    this.editUrl = '';
    this.editEvents.clear();
    this.editNoEvent = false;
  }

  toggleEditEvent(event: WebhookEvent, checked: boolean): void {
    if (checked) {
      this.editEvents.add(event);
    } else {
      this.editEvents.delete(event);
    }
    this.editNoEvent = this.editEvents.size === 0;
  }

  saveEdit(webhook: Webhook): void {
    const url = this.editUrl.trim();
    this.editNoEvent = this.editEvents.size === 0;
    if (this.savingEdit || this.busy.has(webhook.id) || this.editNoEvent || !/^https:\/\/\S+$/i.test(url)) {
      return;
    }
    this.savingEdit = true;
    this.busy.add(webhook.id);
    this.webhooks.update(webhook.id, {
      url, events: [...this.editEvents], active: webhook.active,
      ...(webhook.version !== undefined ? { version: webhook.version } : {})
    }).pipe(
      finalize(() => {
        this.savingEdit = false;
        this.busy.delete(webhook.id);
      }),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe({
      next: saved => {
        this.list = this.list.map(item => item.id === saved.id ? saved : item);
        this.cancelEdit();
        this.notifications.success('profile.webhooks.updated');
      },
      error: (error: HttpErrorResponse) => {
        if (error.status === 409) {
          this.notifications.errorWithAction('errors.recordChangedMeanwhile', 'common.reload', 8000)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe(() => this.loadList());
          return;
        }
        this.notifications.error(error.status === 400 ? 'profile.webhooks.refused' : 'profile.webhooks.saveError');
      }
    });
  }

  retryDelivery(webhook: Webhook, delivery: WebhookDelivery): void {
    if (this.busy.has(webhook.id)) {
      return;
    }
    this.busy.add(webhook.id);
    const req$ = delivery.version !== undefined
      ? this.webhooks.retryDelivery(webhook.id, delivery.id, delivery.version)
      : this.webhooks.retryDelivery(webhook.id, delivery.id);
    req$.pipe(
      finalize(() => this.busy.delete(webhook.id)),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe({
      next: updated => {
        const list = this.deliveries.get(webhook.id);
        if (list) {
          this.deliveries.set(webhook.id, list.map(item => item.id === updated.id ? updated : item));
        }
        this.notifications.success('profile.webhooks.retried');
      },
      error: (err: unknown) => {
        if ((err as { status?: number })?.status === 409) {
          this.notifications.error('errors.recordChangedMeanwhile');
          this.deliveries.delete(webhook.id);
          this.showDeliveries(webhook);
        } else {
          this.notifications.error('profile.webhooks.retryError');
        }
      }
    });
  }

  rotateSecret(webhook: Webhook): void {
    if (this.busy.has(webhook.id)) {
      return;
    }
    this.confirm.confirm({
      titleKey: 'profile.webhooks.rotateTitle',
      messageKey: 'profile.webhooks.rotateMessage',
      messageParams: { url: webhook.url },
      confirmKey: 'profile.webhooks.rotateSecret',
      danger: true
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (!confirmed || this.busy.has(webhook.id)) {
        return;
      }
      this.busy.add(webhook.id);
      const req$ = webhook.version !== undefined
        ? this.webhooks.rotateSecret(webhook.id, webhook.version)
        : this.webhooks.rotateSecret(webhook.id);
      req$.pipe(
        finalize(() => this.busy.delete(webhook.id)),
        takeUntilDestroyed(this.destroyRef)
      ).subscribe({
        next: rotated => {
          this.created = rotated;
          this.list = this.list.map(item => item.id === rotated.webhook.id ? rotated.webhook : item);
          this.notifications.success('profile.webhooks.rotated');
        },
        error: (error: unknown) => {
          if (error instanceof HttpErrorResponse && error.status === 409) {
            this.notifications.error('errors.recordChangedMeanwhile');
            this.loadList();
            return;
          }
          this.notifications.error('profile.webhooks.rotateError');
        }
      });
    });
  }

  remove(webhook: Webhook): void {
    if (this.busy.has(webhook.id)) {
      return;
    }
    this.confirm.confirm({ titleKey: 'profile.webhooks.deleteTitle', messageKey: 'profile.webhooks.deleteMessage',
      messageParams: { url: webhook.url }, confirmKey: 'common.delete', danger: true })
      .pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
        if (!confirmed || this.busy.has(webhook.id)) {
          return;
        }
        this.busy.add(webhook.id);
        this.webhooks.delete(webhook.id).pipe(
          finalize(() => this.busy.delete(webhook.id)),
          takeUntilDestroyed(this.destroyRef)
        ).subscribe({
          next: () => {
            this.list = this.list.filter(item => item.id !== webhook.id);
            this.deliveries.delete(webhook.id);
            this.notifications.success('profile.webhooks.deleted');
          },
          error: () => this.notifications.error('profile.webhooks.deleteError')
        });
      });
  }
}
