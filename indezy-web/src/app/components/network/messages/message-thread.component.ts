import { AfterViewChecked, ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, ElementRef, EventEmitter, Input, OnChanges, Output,
  ViewChild, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DatePipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { FormControl, ReactiveFormsModule, Validators } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatMenuModule } from '@angular/material/menu';
import { MatDialog } from '@angular/material/dialog';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatTooltipModule } from '@angular/material/tooltip';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { documentLanguage } from '../../../shared/locale/app-locale';
import { Subscription, catchError, filter, interval, of, throttleTime } from 'rxjs';

import { Conversation, MESSAGE_MAX, MemberCard, Message, Offer, ProjectDto, REACTIONS, Reaction } from '../../../models';
import { GroupDialogComponent } from './group-dialog.component';
import { OfferService } from '../../../services/offer/offer.service';
import { defaultOfferQuery } from '../../../services/offer/offer-query';
import { ProjectService } from '../../../services/project/project.service';
import { AuthService } from '../../../services/auth/auth.service';
import { ConfidentialityGuardService } from '../confidentiality/confidentiality-guard.service';
import { NetworkMessagesService } from '../../../services/network/network-messages.service';
import { NetworkNoticesService } from '../../../services/network/network-notices.service';
import { NetworkStreamService } from '../../../services/network/network-stream.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { SharedPostComponent } from '../shared-post/shared-post.component';
import { ReportDialogComponent } from '../report-dialog/report-dialog.component';
import { saveBlob } from '../../../shared/utils/download-file';
import { SwipeReplyDirective } from '../../../shared/directives/swipe-reply.directive';
import { ThreadDay, byDay, memberNames, reactionEmoji, seenMessageId, sharedPostId } from './message-thread.utils';
import { FilePickerComponent } from '../files/file-picker.component';
import { NetworkFilesComponent } from '../files/network-files.component';
import { MessageGroupHeaderComponent } from './message-group-header.component';
import { MessageDraftsService } from '../../../services/network/message-drafts.service';

/** How often an open conversation asks for new messages, while the stream is closed. */
export const THREAD_REFRESH_MS = 10_000;
/** How often the others are told the reader is typing, and how long "is typing" shows after the last time told. */
export const TYPING_EVERY_MS = 4_000;
export const TYPING_SHOWN_MS = 6_000;
/** How many of the reader's opportunities the share list offers. */
const OPPORTUNITIES_SHOWN = 20;
/** How many members a group has at most. */
const GROUP_MAX = 20;


/**
 * A conversation: its messages as bubbles by day, the reader's on the right, then the field to write; a message is
 * replied to, reacted to, and, by its sender within 15 minutes, edited or deleted. New messages come every 10 seconds.
 */
@Component({
  selector: 'app-message-thread',
  imports: [SharedPostComponent, MessageGroupHeaderComponent, DatePipe, ReactiveFormsModule, RouterLink, MatButtonModule, MatIconModule, MatMenuModule,
    MatProgressSpinnerModule, MatTooltipModule, TranslateModule, SwipeReplyDirective, FilePickerComponent, NetworkFilesComponent],
  templateUrl: './message-thread.component.html',
  styleUrls: ['./message-thread.component.scss', './message-cards.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class MessageThreadComponent implements OnChanges, AfterViewChecked {
  /** The network post a message links to, shown as its card. */
  readonly sharedPost = sharedPostId;

  private readonly api = inject(NetworkMessagesService);
  private readonly notices = inject(NetworkNoticesService);
  private readonly notifications = inject(NotificationService);
  private readonly confirm = inject(ConfirmDialogService);
  readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);
  private readonly dialog = inject(MatDialog);
  private readonly translate = inject(TranslateService);
  private readonly projects = inject(ProjectService);
  private readonly offerService = inject(OfferService, { optional: true });
  private readonly auth = inject(AuthService);
  private readonly confidentiality = inject(ConfidentialityGuardService);
  private readonly stream = inject(NetworkStreamService);
  private polling: Subscription | null = null;
  private loadSub: Subscription | null = null;
  private typingTimer: ReturnType<typeof setTimeout> | null = null;
  /** Who is typing in the conversation, by their first name; none while nobody is. */
  typing: string | null = null;
  private scrollDown = false;

  @Input({ required: true }) conversationId!: number;
  /** In a small chat window (the messenger corner): without its own head, the window showing who it is with. */
  @Input() compact = false;
  /** The conversation as it now reads, for the list beside it. */
  @Output() readonly changed = new EventEmitter<Conversation>();
  /** The group's name being changed; none while not renaming. */
  renaming: FormControl<string> | null = null;
  @ViewChild(MessageGroupHeaderComponent) header?: MessageGroupHeaderComponent;
  /** The reader left this group. */
  @Output() readonly left = new EventEmitter<number>();
  @ViewChild('scroller') scroller?: ElementRef<HTMLElement>;
  @ViewChild('field') field?: ElementRef<HTMLTextAreaElement>;
  @ViewChild(FilePickerComponent) picker?: FilePickerComponent;

  readonly max = MESSAGE_MAX;
  readonly reactions = REACTIONS;
  /** The reader's opportunities to share; none loaded yet while null. */
  opportunities: ProjectDto[] | null = null;
  /** Recent saved/feed offers the reader can also share as a card. */
  feedOffers: Offer[] | null = null;
  readonly draft = new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(MESSAGE_MAX)] });
  private readonly drafts = inject(MessageDraftsService);
  /** The conversation the draft was written in. */
  private shownId?: number;
  private markReadTimer: ReturnType<typeof setTimeout> | null = null;
  private renameFocusTimer: ReturnType<typeof setTimeout> | null = null;
  conversation: Conversation | null = null;
  messages: Message[] = [];
  more = false;
  loading = true;
  missing = false;
  sending = false;
  replyTo: Message | null = null;
  editing: Message | null = null;

  constructor() {
    this.stream.events.pipe(filter(event => event.conversationId === this.conversationId), takeUntilDestroyed(this.destroyRef))
      .subscribe(event => {
        if (event.type === 'typing') {
          this.showTyping(event.name ?? '');
        } else {
          this.showTyping(null);
          this.load(false);
        }
      });
    this.draft.valueChanges.pipe(filter(text => text.trim() !== '' && this.editing === null), throttleTime(TYPING_EVERY_MS),
      takeUntilDestroyed(this.destroyRef)).subscribe(() => this.api.typing(this.conversationId).pipe(catchError(() => of(null))).subscribe());
    this.destroyRef.onDestroy(() => {
      this.showTyping(null);
      if (this.markReadTimer !== null) {
        clearTimeout(this.markReadTimer);
        this.markReadTimer = null;
      }
      if (this.renameFocusTimer !== null) {
        clearTimeout(this.renameFocusTimer);
        this.renameFocusTimer = null;
      }
      this.keepDraft();
    });
  }

  /** Shows who is typing for a few seconds, or stops showing it. */
  private showTyping(name: string | null): void {
    if (this.typingTimer !== null) {
      clearTimeout(this.typingTimer);
      this.typingTimer = null;
    }
    this.typing = name;
    if (name !== null) {
      this.typingTimer = setTimeout(() => this.showTyping(null), TYPING_SHOWN_MS);
    }
    this.changes.markForCheck();
  }

  /** The latest of the reader's messages the other member read, while both show read receipts. */
  get seenId(): number | null {
    return seenMessageId(this.messages, this.conversation?.seenAt);
  }

  ngOnChanges(changes: import('@angular/core').SimpleChanges): void {
    if (!changes['conversationId']) {
      return;
    }
    // What was being written stays with its conversation: never sent to the next one, found again on coming back.
    if (this.shownId !== undefined && this.shownId !== this.conversationId) {
      this.keepDraft();
      this.draft.reset(this.drafts.of(this.conversationId), { emitEvent: false });
    } else if (this.shownId === undefined) {
      this.draft.reset(this.drafts.of(this.conversationId), { emitEvent: false });
    }
    this.shownId = this.conversationId;
    this.showTyping(null);
    if (this.markReadTimer !== null) {
      clearTimeout(this.markReadTimer);
      this.markReadTimer = null;
    }
    if (this.renameFocusTimer !== null) {
      clearTimeout(this.renameFocusTimer);
      this.renameFocusTimer = null;
    }
    this.conversation = null;
    this.messages = [];
    this.replyTo = null;
    this.editing = null;
    this.renaming = null;
    this.loading = true;
    this.missing = false;
    this.sending = false;
    this.loadingOlder = false;
    this.takingIds.clear();
    this.load(true);
    this.polling?.unsubscribe();
    this.polling = interval(THREAD_REFRESH_MS).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(() => {
      if (!document.hidden && !this.stream.connected) {
        this.load(false);
      }
    });
  }

  /** Keeps the message being written with its conversation; a message being edited is not one. */
  private keepDraft(): void {
    if (this.shownId !== undefined && this.editing === null) {
      this.drafts.keep(this.shownId, this.draft.value);
    }
  }

  ngAfterViewChecked(): void {
    if (this.scrollDown && this.scroller) {
      this.scrollDown = false;
      this.scroller.nativeElement.scrollTop = this.scroller.nativeElement.scrollHeight;
    }
  }

  /** The latest messages: on opening, scrolled to the end; later, merged with those shown, read when new ones came. */
  load(opening: boolean): void {
    const id = this.conversationId;
    this.loadSub?.unsubscribe();
    // Read again in the background (the poll, an event, a closed conversation), a failure is not told.
    this.loadSub = this.api.thread(id, null, !opening).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: thread => {
        if (id !== this.conversationId) {
          return;
        }
        const known = new Set(this.messages.map(message => message.id));
        const arrived = thread.messages.some(message => !known.has(message.id));
        const latest = new Map(thread.messages.map(message => [message.id, message]));
        const older = this.messages.filter(message => message.id < (thread.messages[0]?.id ?? Infinity));
        this.messages = [...older.map(message => latest.get(message.id) ?? message), ...thread.messages];
        this.conversation = thread.conversation;
        if (opening) {
          this.more = thread.more;
        }
        this.loading = false;
        if (opening || (arrived && this.nearEnd())) {
          this.scrollDown = true;
        }
        if ((opening || (arrived && thread.conversation.unread > 0)) && thread.conversation.closed !== 'REQUEST_RECEIVED') {
          // After this check, so the list beside follows without changing what was just shown.
          if (this.markReadTimer !== null) {
            clearTimeout(this.markReadTimer);
          }
          this.markReadTimer = setTimeout(() => {
            this.markReadTimer = null;
            if (id === this.conversationId) {
              this.markRead(id);
            }
          });
        }
        this.changes.markForCheck();
      },
      error: (error: HttpErrorResponse) => {
        if (id !== this.conversationId) {
          return;
        }
        this.loading = false;
        if (error.status === 404) {
          this.missing = true;
          this.polling?.unsubscribe();
        } else if (opening) {
          this.notifications.error('network.messages.loadError');
        }
        this.changes.markForCheck();
      }
    });
  }

  loadingOlder = false;
  private savingTitle = false;
  private loadingOpportunities = false;
  private loadingFeedOffers = false;
  readonly takingIds = new Set<number>();

  /** The messages before those shown. */
  loadOlder(): void {
    if (this.loadingOlder || !this.messages.length) {
      return;
    }
    const id = this.conversationId;
    this.loadingOlder = true;
    this.api.thread(id, this.messages[0].id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: thread => {
        this.loadingOlder = false;
        if (id !== this.conversationId) {
          return;
        }
        const seen = new Set(this.messages.map(m => m.id));
        const older = thread.messages.filter(m => !seen.has(m.id));
        this.messages = [...older, ...this.messages];
        this.more = thread.more;
        this.changes.markForCheck();
      },
      error: () => {
        this.loadingOlder = false;
        if (id === this.conversationId) {
          this.notifications.error('network.messages.loadError');
        }
        this.changes.markForCheck();
      }
    });
  }

  /** The messages grouped by the day they were sent. */
  get days(): ThreadDay[] {
    return byDay(this.messages);
  }

  readonly emoji = reactionEmoji;

  /** Enter sends, Shift+Enter goes to the next line. */
  onKeydown(event: KeyboardEvent): void {
    if (event.key === 'Enter' && !event.shiftKey && !event.isComposing) {
      event.preventDefault();
      this.submit();
    } else if (event.key === 'Escape' && (this.replyTo || this.editing)) {
      this.cancel();
    }
  }

  /** Sends the message, or saves the one being edited. */
  submit(): void {
    const text = this.draft.value.trim();
    const files = this.editing ? [] : this.picker?.refs() ?? [];
    if ((!text && !files.length) || this.draft.hasError('maxlength') || this.sending || !this.conversation ||
      (this.conversation.closed && !this.editing) || (!this.editing && this.picker && !this.picker.valid)) {
      return;
    }
    const targetId = this.conversationId;
    this.sending = true;
    if (!text) {
      this.deliver(targetId, '');
      return;
    }
    // The workspace's client, ESN and contact names are pointed out before the message goes, as before a post.
    this.confidentiality.review(text).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(choice => {
      if (targetId !== this.conversationId) {
        this.sending = false;
        return;
      }
      if (choice?.action === 'publish') {
        this.deliver(targetId, choice.text);
        return;
      }
      this.sending = false;
      if (choice) {
        this.draft.setValue(choice.text);
        this.notifications.success('network.confidentiality.anonymized');
      }
    });
  }

  /** Sends the text checked, or saves the message being edited. */
  private deliver(id: number, text: string): void {
    const editing = this.editing;
    const req$ = editing
      ? (editing.version !== undefined ? this.api.edit(editing.id, text, editing.version) : this.api.edit(editing.id, text))
      : this.api.send(id, text, this.replyTo?.id ?? null, null, this.picker?.refs() ?? []);
    req$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: message => {
        this.sending = false;
        if (id !== this.conversationId) {
          return;
        }
        this.draft.reset('');
        if (!editing) {
          this.picker?.clear();
        }
        this.replyTo = null;
        this.editing = null;
        this.messages = withMessage(this.messages, message);
        if (!editing) {
          this.scrollDown = true;
          const updated: Conversation = {
            ...this.conversation!,
            last: { mine: true, text: message.text, deleted: false, sentAt: message.sentAt },
            lastMessageAt: message.sentAt,
            unread: 0,
            ...(this.conversation?.version !== undefined ? { version: this.conversation.version + 1 } : {})
          };
          this.conversation = updated;
          this.changed.emit(updated);
        }
        this.changes.markForCheck();
      },
      error: (error: HttpErrorResponse) => {
        this.sending = false;
        const late = editing && pastEditWindow(error);
        const stale = Boolean(editing && error.status === 409 && !late);
        if (late || stale) {
          // Its 15 minutes over or another tab edited it: leave the message untouched and reload.
          this.editing = null;
        }
        this.notifications.error(late ? 'network.messages.editWindow' : stale ? 'errors.recordChangedMeanwhile' :
          error.status === 409 ? 'network.messages.closedError' :
          error.status === 429 ? 'network.messages.tooMany' : 'network.messages.sendError');
        if (error.status === 409) {
          this.load(false);
        }
      }
    });
  }

  reply(message: Message): void {
    this.editing = null;
    this.replyTo = message;
    this.field?.nativeElement.focus();
  }

  startEditing(message: Message): void {
    this.replyTo = null;
    this.editing = message;
    this.draft.setValue(message.text);
    this.field?.nativeElement.focus();
  }

  cancel(): void {
    if (this.editing) {
      this.draft.reset('');
    }
    this.replyTo = null;
    this.editing = null;
  }

  remove(message: Message): void {
    const id = this.conversationId;
    this.confirm.confirm({ messageKey: 'network.messages.deleteConfirm', confirmKey: 'common.delete', danger: true })
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(confirmed => {
        if (confirmed) {
          this.api.remove(message.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
            next: deleted => {
              if (id === this.conversationId) {
                this.messages = this.messages.map(item => item.id === deleted.id ? deleted : item);
              }
            },
            error: (error: HttpErrorResponse) => {
              this.notifications.error(pastEditWindow(error) ? 'network.messages.editWindow' : 'network.messages.changeError');
              if (pastEditWindow(error) && id === this.conversationId) {
                this.load(false);
              }
            }
          });
        }
      });
  }

  /** Reacts to a message, or takes the reaction back when it is the same. */
  react(message: Message, reaction: Reaction): void {
    const id = this.conversationId;
    this.api.react(message.id, message.myReaction === reaction ? null : reaction)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: updated => {
          if (id === this.conversationId) {
            this.messages = this.messages.map(item => item.id === updated.id ? updated : item);
          }
        },
        error: () => this.notifications.error('network.messages.changeError')
      });
  }

  /** The reader's opportunities (and recent feed offers) to share, loaded when the list opens. */
  loadOpportunities(): void {
    if (this.opportunities === null && !this.loadingOpportunities) {
      this.loadingOpportunities = true;
      const user = this.auth.getUser();
      this.projects.getByFreelanceId(user?.id ?? 0).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: found => {
          this.loadingOpportunities = false;
          this.opportunities = [...found].filter(project => !project.archivedAt).reverse().slice(0, OPPORTUNITIES_SHOWN);
          this.changes.markForCheck();
        },
        error: () => {
          this.loadingOpportunities = false;
          this.opportunities = [];
          this.notifications.error('network.messages.loadError');
          this.changes.markForCheck();
        }
      });
    }
    if (this.feedOffers === null && this.offerService && !this.loadingFeedOffers) {
      this.loadingFeedOffers = true;
      this.offerService.search({ ...defaultOfferQuery(), page: 0, size: 10 }).pipe(catchError(() => of(null)), takeUntilDestroyed(this.destroyRef)).subscribe(found => {
        this.loadingFeedOffers = false;
        this.feedOffers = found?.content ?? [];
        this.changes.markForCheck();
      });
    }
  }

  /** Shares a feed offer as a rich opportunity card, with optional drafted text. */
  shareOffer(offer: Offer): void {
    if (this.sending || !this.conversation || this.conversation.closed) {
      return;
    }
    const targetId = this.conversationId;
    const text = this.draft.value.trim();
    if (!text) {
      this.sendSharedOffer(targetId, offer, '');
      return;
    }
    this.sending = true;
    this.confidentiality.review(text).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(choice => {
      if (targetId !== this.conversationId) {
        this.sending = false;
        return;
      }
      if (choice?.action === 'publish') {
        this.sendSharedOffer(targetId, offer, choice.text);
        return;
      }
      this.sending = false;
      if (choice) {
        this.draft.setValue(choice.text);
        this.notifications.success('network.confidentiality.anonymized');
      }
      this.changes.markForCheck();
    });
  }

  private sendSharedOffer(id: number, offer: Offer, text: string): void {
    this.sending = true;
    this.api.send(id, text, this.replyTo?.id ?? null, null, [], offer.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: message => {
        this.sending = false;
        if (id !== this.conversationId) {
          return;
        }
        this.draft.reset('');
        this.replyTo = null;
        this.messages = withMessage(this.messages, message);
        this.scrollDown = true;
        const updated: Conversation = {
          ...this.conversation!,
          last: { mine: true, text: message.text, deleted: false, sentAt: message.sentAt },
          lastMessageAt: message.sentAt,
          unread: 0,
          ...(this.conversation?.version !== undefined ? { version: this.conversation.version + 1 } : {})
        };
        this.conversation = updated;
        this.changed.emit(updated);
        this.changes.markForCheck();
      },
      error: () => {
        this.sending = false;
        this.notifications.error('network.messages.sendError');
      }
    });
  }

  /** Shares one of the reader's opportunities as a card, with what is written as its message (checked for confidentiality). */
  share(project: ProjectDto): void {
    if (this.sending || !this.conversation || this.conversation.closed) {
      return;
    }
    const targetId = this.conversationId;
    const text = this.draft.value.trim();
    if (!text) {
      this.sendSharedOpportunity(targetId, project, '');
      return;
    }
    this.sending = true;
    this.confidentiality.review(text).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(choice => {
      if (targetId !== this.conversationId) {
        this.sending = false;
        return;
      }
      if (choice?.action === 'publish') {
        this.sendSharedOpportunity(targetId, project, choice.text);
        return;
      }
      this.sending = false;
      if (choice) {
        this.draft.setValue(choice.text);
        this.notifications.success('network.confidentiality.anonymized');
      }
      this.changes.markForCheck();
    });
  }

  private sendSharedOpportunity(id: number, project: ProjectDto, text: string): void {
    this.sending = true;
    this.api.send(id, text, this.replyTo?.id ?? null, project.id ?? null).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: message => {
        this.sending = false;
        if (id !== this.conversationId) {
          return;
        }
        this.draft.reset('');
        this.replyTo = null;
        this.messages = withMessage(this.messages, message);
        this.scrollDown = true;
        const updated: Conversation = {
          ...this.conversation!,
          last: { mine: true, text: message.text, deleted: false, sentAt: message.sentAt },
          lastMessageAt: message.sentAt,
          unread: 0,
          ...(this.conversation?.version !== undefined ? { version: this.conversation.version + 1 } : {})
        };
        this.conversation = updated;
        this.changed.emit(updated);
        this.changes.markForCheck();
      },
      error: () => {
        this.sending = false;
        this.notifications.error('network.messages.sendError');
      }
    });
  }

  /** Adds the opportunity a message shares to the reader's pipeline, the card then linking to it. */
  take(message: Message): void {
    if (this.takingIds.has(message.id)) {
      return;
    }
    this.takingIds.add(message.id);
    this.api.take(message.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: project => {
        this.takingIds.delete(message.id);
        this.messages = this.messages.map(item => item.id === message.id && item.card ? { ...item, card: { ...item.card,
          takenProjectId: project.id ?? null } } : item);
        this.notifications.success('network.pipeline.added');
        this.changes.markForCheck();
      },
      error: (error: HttpErrorResponse) => {
        this.takingIds.delete(message.id);
        this.notifications.error(error.status === 409 ? 'network.messages.cardAlready' : 'network.messages.cardError');
        this.changes.markForCheck();
      }
    });
  }

  /** Reports another member's message to the moderators, its text going with the report. */
  report(message: Message): void {
    ReportDialogComponent.open(this.dialog, { target: 'messages', id: message.id }).subscribe();
  }

  /** Downloads the whole conversation as a PDF, in the page's language. */
  downloadPdf(): void {
    const language = documentLanguage(this.translate);
    const id = this.conversationId;
    const handle = this.conversation?.with?.handle ?? id;
    this.api.pdf(id, language).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: pdf => saveBlob(pdf, `conversation-${handle}.pdf`),
      error: () => this.notifications.error('network.messages.pdfError')
    });
  }

  /** Who the reader writes to: the other member's first name, or the group's name. */
  get label(): string {
    return this.conversation?.group?.title ?? this.conversation?.with?.firstName ?? this.translate.instant('network.messages.formerMember');
  }

  readonly memberNames = memberNames;

  /** Adds members to the reader's own group, among their followers. */
  addMembers(): void {
    const id = this.conversationId;
    const group = this.conversation!.group!;
    GroupDialogComponent.open(this.dialog, { title: group.title, present: group.members.map(member => member.handle),
      room: GROUP_MAX - group.size }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(choice => {
      if (choice) {
        this.api.addMembers(id, choice.handles).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
          next: conversation => {
            if (id === this.conversationId) {
              this.updatedGroup(conversation);
            }
          },
          error: (error: HttpErrorResponse) => this.notifications.error(error.status === 409 ? 'network.groups.refused' : 'network.groups.error')
        });
      }
    });
  }

  /** Starts renaming the reader's own group, in the header. */
  rename(): void {
    this.renaming = new FormControl(this.conversation!.group!.title, { nonNullable: true, validators: [Validators.required,
      Validators.maxLength(80)] });
    if (this.renameFocusTimer !== null) {
      clearTimeout(this.renameFocusTimer);
    }
    this.renameFocusTimer = setTimeout(() => {
      this.renameFocusTimer = null;
      this.header?.focusTitle();
    });
  }

  /** Saves the group's new name; Escape or the cross keeps the old one. */
  saveTitle(): void {
    const id = this.conversationId;
    const title = this.renaming?.value.trim();
    if (!title || this.renaming?.invalid || this.savingTitle) {
      return;
    }
    this.savingTitle = true;
    const version = this.conversation?.version;
    const req$ = version !== undefined ? this.api.renameGroup(id, title, version) : this.api.renameGroup(id, title);
    req$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: conversation => {
        this.savingTitle = false;
        if (id !== this.conversationId) {
          return;
        }
        this.renaming = null;
        this.updatedGroup(conversation);
      },
      error: (error: HttpErrorResponse) => {
        this.savingTitle = false;
        if (error.status === 409) {
          this.renaming = null;
          this.notifications.error('errors.recordChangedMeanwhile');
          if (id === this.conversationId) {
            this.load(false);
          }
          return;
        }
        this.notifications.error('network.groups.error');
      }
    });
  }

  /** Removes a member from a group owned by the reader, once confirmed. */
  removeGroupMember(member: MemberCard): void {
    const id = this.conversationId;
    this.confirm.confirm({
      messageKey: 'network.groups.removeMemberConfirm',
      messageParams: { name: `${member.firstName} ${member.lastName}` },
      confirmKey: 'common.delete',
      danger: true
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (confirmed) {
        this.api.removeMember(id, member.handle).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
          next: conversation => {
            if (id === this.conversationId) {
              this.updatedGroup(conversation);
            }
          },
          error: () => this.notifications.error('network.groups.error')
        });
      }
    });
  }

  /** Leaves the group once confirmed: the reader reads it no more. */
  leave(): void {
    const id = this.conversationId;
    this.confirm.confirm({ messageKey: 'network.groups.leaveConfirm', messageParams: { title: this.conversation!.group!.title },
      confirmKey: 'network.groups.leave', danger: true }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (confirmed) {
        this.api.leaveGroup(id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
          next: () => {
            this.left.emit(id);
            this.notices.refreshMessages();
          },
          error: () => this.notifications.error('network.groups.error')
        });
      }
    });
  }

  private updatedGroup(conversation: Conversation): void {
    this.conversation = conversation;
    this.changed.emit(conversation);
    this.changes.markForCheck();
  }

  /** Whether an answer to a message request is on its way. */
  answering = false;

  /**
   * Answers the message request this conversation is: accepted, it opens to both and the reader writes; declined, it
   * leaves the reader's list, its sender untold.
   */
  answerRequest(accepted: boolean): void {
    if (this.answering) {
      return;
    }
    const id = this.conversationId;
    this.answering = true;
    this.api.answerRequest(id, accepted).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: conversation => {
        this.answering = false;
        this.notices.refreshMessages();
        if (id !== this.conversationId) {
          return;
        }
        if (conversation) {
          this.conversation = conversation;
          this.changed.emit(conversation);
        } else {
          this.notifications.success('network.messages.request.declined');
          this.left.emit(id);
        }
        this.changes.markForCheck();
      },
      error: () => {
        this.answering = false;
        this.notifications.error('network.messages.changeError');
        this.changes.markForCheck();
      }
    });
  }

  /** Mutes or archives the conversation, for the reader alone. */
  set(settings: { muted?: boolean; archived?: boolean }): void {
    const id = this.conversationId;
    this.api.settings(id, settings).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: conversation => {
        if (id === this.conversationId) {
          this.conversation = conversation;
        }
        this.changed.emit(conversation);
        this.notices.refreshMessages();
      },
      error: () => this.notifications.error('network.messages.changeError')
    });
  }

  private markRead(id = this.conversationId): void {
    this.api.read(id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: conversation => {
        this.changed.emit(conversation);
        this.notices.refreshMessages();
      },
      error: () => undefined
    });
  }

  private nearEnd(): boolean {
    const element = this.scroller?.nativeElement;
    return !element || element.scrollHeight - element.scrollTop - element.clientHeight < 120;
  }
}

/**
 * The messages with one just sent or changed: in its place when shown already (the thread, read again by an event or the
 * poll, may bring it before the answer to sending it), at the end otherwise.
 */
export function withMessage<T extends { id: number }>(messages: T[], message: T): T[] {
  return messages.some(item => item.id === message.id) ? messages.map(item => item.id === message.id ? message : item)
    : [...messages, message];
}

/** Whether the server refused to edit or delete a message past the 15 minutes after it was sent. */
function pastEditWindow(error: HttpErrorResponse): boolean {
  return error.status === 409 && String(error.error?.message ?? '').startsWith('A message can only be');
}
