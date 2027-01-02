import { ChangeDetectorRef, DestroyRef, ElementRef, EventEmitter } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { HttpErrorResponse } from '@angular/common/http';
import { FormControl } from '@angular/forms';
import { Subscription, catchError, filter, interval, of, throttleTime } from 'rxjs';
import { Conversation, Message } from '../../../models';
import { NetworkMessagesService } from '../../../services/network/network-messages.service';
import { NetworkNoticesService } from '../../../services/network/network-notices.service';
import { NetworkStreamService } from '../../../services/network/network-stream.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { THREAD_REFRESH_MS, TYPING_EVERY_MS, TYPING_SHOWN_MS } from './message-thread.component';

export interface MessageThreadLoaderHost {
  readonly api: NetworkMessagesService;
  readonly notices: NetworkNoticesService;
  readonly notifications: NotificationService;
  readonly changes: ChangeDetectorRef;
  readonly destroyRef: DestroyRef;
  readonly stream: NetworkStreamService;
  readonly draft: FormControl<string>;
  readonly changed: EventEmitter<Conversation>;
  scroller?: ElementRef<HTMLElement>;
  conversationId: number;
  conversation: Conversation | null;
  messages: Message[];
  more: boolean;
  loading: boolean;
  loadingOlder: boolean;
  missing: boolean;
  typing: string | null;
  editing: Message | null;
  scrollDown: boolean;
}

/** Live stream, typing indicator, polling, thread fetching, and read-receipt scheduling extracted from MessageThreadComponent. */
export class MessageThreadLoaderHelper {
  private polling: Subscription | null = null;
  private loadSub: Subscription | null = null;
  private loadOlderSub: Subscription | null = null;
  private typingTimer: ReturnType<typeof setTimeout> | null = null;
  private markReadTimer: ReturnType<typeof setTimeout> | null = null;

  constructor(private readonly host: MessageThreadLoaderHost) {}

  initRealtime(): void {
    this.host.stream.events.pipe(
      filter(event => event.conversationId === this.host.conversationId),
      takeUntilDestroyed(this.host.destroyRef)
    ).subscribe(event => {
      if (event.type === 'typing') {
        this.showTyping(event.name ?? '');
      } else {
        this.showTyping(null);
        this.load(false);
      }
    });
    this.host.draft.valueChanges.pipe(
      filter(text => text.trim() !== '' && this.host.editing === null),
      throttleTime(TYPING_EVERY_MS),
      takeUntilDestroyed(this.host.destroyRef)
    ).subscribe(() => this.host.api.typing(this.host.conversationId).pipe(catchError(() => of(null))).subscribe());
  }

  clearTimers(): void {
    this.showTyping(null);
    this.loadOlderSub?.unsubscribe();
    this.loadOlderSub = null;
    this.host.loadingOlder = false;
    if (this.markReadTimer !== null) {
      clearTimeout(this.markReadTimer);
      this.markReadTimer = null;
    }
  }

  showTyping(name: string | null): void {
    if (this.typingTimer !== null) {
      clearTimeout(this.typingTimer);
      this.typingTimer = null;
    }
    this.host.typing = name;
    if (name !== null) {
      this.typingTimer = setTimeout(() => this.showTyping(null), TYPING_SHOWN_MS);
    }
    this.host.changes.markForCheck();
  }

  startPolling(): void {
    this.polling?.unsubscribe();
    this.polling = interval(THREAD_REFRESH_MS).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe(() => {
      if (!document.hidden && !this.host.stream.connected) {
        this.load(false);
      }
    });
  }

  load(opening: boolean): void {
    const id = this.host.conversationId;
    this.loadSub?.unsubscribe();
    if (opening) {
      this.loadOlderSub?.unsubscribe();
      this.loadOlderSub = null;
      this.host.loadingOlder = false;
    }
    this.loadSub = this.host.api.thread(id, null, !opening).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
      next: thread => {
        if (id !== this.host.conversationId) {
          return;
        }
        const known = new Set(this.host.messages.map(message => message.id));
        const arrived = thread.messages.some(message => !known.has(message.id));
        const latest = new Map(thread.messages.map(message => [message.id, message]));
        const older = this.host.messages.filter(message => message.id < (thread.messages[0]?.id ?? Infinity));
        this.host.messages = [...older.map(message => latest.get(message.id) ?? message), ...thread.messages];
        this.host.conversation = thread.conversation;
        if (opening) {
          this.host.more = thread.more;
        }
        this.host.loading = false;
        if (opening || (arrived && this.nearEnd())) {
          this.host.scrollDown = true;
        }
        if ((opening || (arrived && thread.conversation.unread > 0)) && thread.conversation.closed !== 'REQUEST_RECEIVED') {
          if (this.markReadTimer !== null) {
            clearTimeout(this.markReadTimer);
          }
          this.markReadTimer = setTimeout(() => {
            this.markReadTimer = null;
            if (id === this.host.conversationId) {
              this.markRead(id);
            }
          });
        }
        this.host.changes.markForCheck();
      },
      error: (error: HttpErrorResponse) => {
        if (id !== this.host.conversationId) {
          return;
        }
        this.host.loading = false;
        if (error.status === 404) {
          this.host.missing = true;
          this.polling?.unsubscribe();
        } else if (opening) {
          this.host.notifications.error('network.messages.loadError');
        }
        this.host.changes.markForCheck();
      }
    });
  }

  loadOlder(): void {
    if (this.host.loadingOlder || !this.host.messages.length) {
      return;
    }
    const id = this.host.conversationId;
    this.host.loadingOlder = true;
    this.loadOlderSub?.unsubscribe();
    this.loadOlderSub = this.host.api.thread(id, this.host.messages[0].id).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
      next: thread => {
        if (id !== this.host.conversationId) {
          return;
        }
        this.host.loadingOlder = false;
        const seen = new Set(this.host.messages.map(m => m.id));
        const older = thread.messages.filter(m => !seen.has(m.id));
        this.host.messages = [...older, ...this.host.messages];
        this.host.more = thread.more;
        this.host.changes.markForCheck();
      },
      error: () => {
        if (id !== this.host.conversationId) {
          return;
        }
        this.host.loadingOlder = false;
        this.host.notifications.error('network.messages.loadError');
        this.host.changes.markForCheck();
      }
    });
  }

  private markRead(id = this.host.conversationId): void {
    this.host.api.read(id).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
      next: conversation => {
        this.host.changed.emit(conversation);
        this.host.notices.refreshMessages();
      },
      error: () => undefined
    });
  }

  private nearEnd(): boolean {
    const element = this.host.scroller?.nativeElement;
    return !element || element.scrollHeight - element.scrollTop - element.clientHeight < 120;
  }
}
