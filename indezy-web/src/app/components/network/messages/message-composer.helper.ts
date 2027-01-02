import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectorRef, DestroyRef } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { TranslateService } from '@ngx-translate/core';
import { Conversation, Message, Reaction } from '../../../models';
import { NetworkMessagesService } from '../../../services/network/network-messages.service';
import { NetworkNoticesService } from '../../../services/network/network-notices.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { documentLanguage } from '../../../shared/locale/app-locale';
import { saveBlob } from '../../../shared/utils/download-file';
import { ConfidentialityGuardService } from '../confidentiality/confidentiality-guard.service';
import { FilePickerComponent } from '../files/file-picker.component';

/** Minimal host contract needed by {@link MessageComposerHelper}. */
export interface MessageComposerHost {
  readonly api: NetworkMessagesService;
  readonly notices: NetworkNoticesService;
  readonly notifications: NotificationService;
  readonly confirm: ConfirmDialogService;
  readonly changes: ChangeDetectorRef;
  readonly destroyRef: DestroyRef;
  readonly translate: TranslateService;
  readonly confidentiality: ConfidentialityGuardService;
  readonly draft: FormControl<string>;
  readonly changed: { emit(value: Conversation): void };
  conversationId: number;
  conversation: Conversation | null;
  messages: Message[];
  sending: boolean;
  replyTo: Message | null;
  editing: Message | null;
  picker?: FilePickerComponent;
  load(opening: boolean): void;
  recordSentMessage(message: Message): void;
  mergeMessage(message: Message): void;
}

/** Whether the server refused to edit or delete a message past the 15 minutes after it was sent. */
export function pastMessageEditWindow(error: HttpErrorResponse): boolean {
  return error.status === 409 && String(error.error?.message ?? '').startsWith('A message can only be');
}

/**
 * Coordinates sending, editing, confidentiality checks, reactions, deletions, PDF export, and mute/archive settings
 * for {@link MessageThreadComponent}.
 */
export class MessageComposerHelper {
  readonly reactingMessageIds = new Set<number>();
  readonly deletingMessageIds = new Set<number>();
  savingSettings = false;

  constructor(private readonly host: MessageComposerHost) {}

  submit(): void {
    const text = this.host.draft.value.trim();
    const files = this.host.editing ? [] : this.host.picker?.refs() ?? [];
    if ((!text && !files.length) || this.host.draft.hasError('maxlength') || this.host.sending || !this.host.conversation ||
      (this.host.conversation.closed && !this.host.editing) || (!this.host.editing && this.host.picker && !this.host.picker.valid)) {
      return;
    }
    const targetId = this.host.conversationId;
    this.host.sending = true;
    if (!text) {
      this.deliver(targetId, '');
      return;
    }
    this.host.confidentiality.review(text).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe(choice => {
      if (targetId !== this.host.conversationId) {
        this.host.sending = false;
        return;
      }
      if (choice?.action === 'publish') {
        this.deliver(targetId, choice.text);
        return;
      }
      this.host.sending = false;
      if (choice) {
        this.host.draft.setValue(choice.text);
        this.host.notifications.success('network.confidentiality.anonymized');
      }
    });
  }

  private deliver(id: number, text: string): void {
    const editing = this.host.editing;
    const req$ = editing
      ? (editing.version !== undefined ? this.host.api.edit(editing.id, text, editing.version) : this.host.api.edit(editing.id, text))
      : this.host.api.send(id, text, this.host.replyTo?.id ?? null, null, this.host.picker?.refs() ?? []);
    req$.pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
      next: message => {
        this.host.sending = false;
        if (id !== this.host.conversationId) {
          return;
        }
        if (editing) {
          this.host.draft.reset('');
          this.host.replyTo = null;
          this.host.editing = null;
          this.host.mergeMessage(message);
          this.host.changes.markForCheck();
        } else {
          this.host.picker?.clear();
          this.host.editing = null;
          this.host.recordSentMessage(message);
        }
      },
      error: (error: HttpErrorResponse) => {
        this.host.sending = false;
        const late = editing && pastMessageEditWindow(error);
        const stale = Boolean(editing && error.status === 409 && !late);
        if (late || stale) {
          this.host.editing = null;
        }
        this.host.notifications.error(late ? 'network.messages.editWindow' : stale ? 'errors.recordChangedMeanwhile' :
          error.status === 409 ? 'network.messages.closedError' :
          error.status === 429 ? 'network.messages.tooMany' : 'network.messages.sendError');
        if (error.status === 409) {
          this.host.load(false);
        }
      }
    });
  }

  remove(message: Message): void {
    if (this.deletingMessageIds.has(message.id)) {
      return;
    }
    const id = this.host.conversationId;
    this.host.confirm.confirm({ messageKey: 'network.messages.deleteConfirm', confirmKey: 'common.delete', danger: true })
      .pipe(takeUntilDestroyed(this.host.destroyRef))
      .subscribe(confirmed => {
        if (confirmed && !this.deletingMessageIds.has(message.id)) {
          this.deletingMessageIds.add(message.id);
          this.host.changes.markForCheck();
          const req$ = message.version !== undefined
            ? this.host.api.remove(message.id, message.version)
            : this.host.api.remove(message.id);
          req$.pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
            next: deleted => {
              this.deletingMessageIds.delete(message.id);
              if (id === this.host.conversationId) {
                this.host.messages = this.host.messages.map(item => item.id === deleted.id ? deleted : item);
              }
              this.host.changes.markForCheck();
            },
            error: (error: HttpErrorResponse) => {
              this.deletingMessageIds.delete(message.id);
              const late = pastMessageEditWindow(error);
              const stale = error.status === 409 && !late;
              this.host.notifications.error(late ? 'network.messages.editWindow' : stale ? 'errors.recordChangedMeanwhile' : 'network.messages.changeError');
              if ((late || stale) && id === this.host.conversationId) {
                this.host.load(false);
              }
              this.host.changes.markForCheck();
            }
          });
        }
      });
  }

  react(message: Message, reaction: Reaction): void {
    if (this.reactingMessageIds.has(message.id)) {
      return;
    }
    const id = this.host.conversationId;
    const nextReaction = message.myReaction === reaction ? null : reaction;
    this.reactingMessageIds.add(message.id);
    this.host.changes.markForCheck();
    const react$ = message.version !== undefined
      ? this.host.api.react(message.id, nextReaction, message.version)
      : this.host.api.react(message.id, nextReaction);
    react$
      .pipe(takeUntilDestroyed(this.host.destroyRef))
      .subscribe({
        next: updated => {
          this.reactingMessageIds.delete(message.id);
          if (id === this.host.conversationId) {
            this.host.messages = this.host.messages.map(item => item.id === updated.id ? updated : item);
          }
          this.host.changes.markForCheck();
        },
        error: (error: unknown) => {
          this.reactingMessageIds.delete(message.id);
          const stale = (error as { status?: number } | null)?.status === 409;
          this.host.notifications.error(stale ? 'errors.recordChangedMeanwhile' : 'network.messages.changeError');
          if (stale && id === this.host.conversationId) {
            this.host.load(false);
          }
          this.host.changes.markForCheck();
        }
      });
  }

  downloadPdf(): void {
    const language = documentLanguage(this.host.translate);
    const id = this.host.conversationId;
    const handle = this.host.conversation?.with?.handle ?? id;
    this.host.api.pdf(id, language).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
      next: pdf => saveBlob(pdf, `conversation-${handle}.pdf`),
      error: () => this.host.notifications.error('network.messages.pdfError')
    });
  }

  setSettings(settings: { muted?: boolean; archived?: boolean }): void {
    if (this.savingSettings) {
      return;
    }
    const id = this.host.conversationId;
    const memberVersion = this.host.conversation?.memberVersion;
    const payload = memberVersion !== undefined ? { ...settings, version: memberVersion } : settings;
    this.savingSettings = true;
    this.host.changes.markForCheck();
    this.host.api.settings(id, payload).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
      next: conversation => {
        this.savingSettings = false;
        if (id === this.host.conversationId) {
          this.host.conversation = conversation;
        }
        this.host.changed.emit(conversation);
        this.host.notices.refreshMessages();
        this.host.changes.markForCheck();
      },
      error: (error: unknown) => {
        this.savingSettings = false;
        if (error instanceof HttpErrorResponse && error.status === 409) {
          this.host.notifications.error('errors.recordChangedMeanwhile');
          if (id === this.host.conversationId) {
            this.host.load(false);
          }
          this.host.changes.markForCheck();
          return;
        }
        this.host.notifications.error('network.messages.changeError');
        this.host.changes.markForCheck();
      }
    });
  }
}
