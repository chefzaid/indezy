import { AfterViewChecked, ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, ElementRef, EventEmitter, Input, OnChanges, Output,
  ViewChild, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DatePipe } from '@angular/common';
import { FormControl, ReactiveFormsModule, Validators } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatMenuModule } from '@angular/material/menu';
import { MatDialog } from '@angular/material/dialog';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatTooltipModule } from '@angular/material/tooltip';
import { TranslateModule, TranslateService } from '@ngx-translate/core';

import { Conversation, MESSAGE_MAX, MemberCard, Message, Offer, ProjectDto, REACTIONS, Reaction } from '../../../models';
import { OfferService } from '../../../services/offer/offer.service';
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
import { SwipeReplyDirective } from '../../../shared/directives/swipe-reply.directive';
import { ThreadDay, byDay, memberNames, reactionEmoji, seenMessageId, sharedPostId } from './message-thread.utils';
import { FilePickerComponent } from '../files/file-picker.component';
import { NetworkFilesComponent } from '../files/network-files.component';
import { MessageGroupHeaderComponent } from './message-group-header.component';
import { MessageDraftsService } from '../../../services/network/message-drafts.service';
import { MessageShareHelper } from './message-share.helper';
import { MessageGroupActionsHelper } from './message-group-actions.helper';
import { MessageComposerHelper } from './message-composer.helper';
import { MessageThreadLoaderHelper } from './message-thread-loader.helper';

/** How often an open conversation asks for new messages, while the stream is closed. */
export const THREAD_REFRESH_MS = 10_000;
/** How often the others are told the reader is typing, and how long "is typing" shows after the last time told. */
export const TYPING_EVERY_MS = 4_000;
export const TYPING_SHOWN_MS = 6_000;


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

  readonly api = inject(NetworkMessagesService);
  readonly notices = inject(NetworkNoticesService);
  readonly notifications = inject(NotificationService);
  readonly confirm = inject(ConfirmDialogService);
  readonly changes = inject(ChangeDetectorRef);
  readonly destroyRef = inject(DestroyRef);
  readonly dialog = inject(MatDialog);
  readonly translate = inject(TranslateService);
  readonly projects = inject(ProjectService);
  readonly offerService = inject(OfferService, { optional: true });
  readonly auth = inject(AuthService);
  readonly confidentiality = inject(ConfidentialityGuardService);
  readonly stream = inject(NetworkStreamService);
  private readonly shareHelper = new MessageShareHelper(this);
  private readonly groupHelper = new MessageGroupActionsHelper(this);
  private readonly composerHelper = new MessageComposerHelper(this);
  private readonly loaderHelper = new MessageThreadLoaderHelper(this);
  /** Who is typing in the conversation, by their first name; none while nobody is. */
  typing: string | null = null;
  scrollDown = false;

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
  conversation: Conversation | null = null;
  messages: Message[] = [];
  more = false;
  loading = true;
  missing = false;
  sending = false;
  replyTo: Message | null = null;
  editing: Message | null = null;

  constructor() {
    this.loaderHelper.initRealtime();
    this.destroyRef.onDestroy(() => {
      this.loaderHelper.clearTimers();
      this.groupHelper.clearTimers();
      this.keepDraft();
    });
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
    this.loaderHelper.clearTimers();
    this.groupHelper.clearTimers();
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
    this.loaderHelper.startPolling();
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
    this.loaderHelper.load(opening);
  }

  loadingOlder = false;
  readonly takingIds = new Set<number>();

  /** The messages before those shown. */
  loadOlder(): void {
    this.loaderHelper.loadOlder();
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
    this.composerHelper.submit();
  }

  /** Merges an edited message into the displayed list. */
  mergeMessage(message: Message): void {
    this.messages = withMessage(this.messages, message);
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
    this.composerHelper.remove(message);
  }

  /** Reacts to a message, or takes the reaction back when it is the same. */
  react(message: Message, reaction: Reaction): void {
    this.composerHelper.react(message, reaction);
  }

  /** Updates local thread state and emits conversation metadata after a new message is sent. */
  recordSentMessage(message: Message): void {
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
  }

  /** The reader's opportunities (and recent feed offers) to share, loaded when the list opens. */
  loadOpportunities(): void {
    this.shareHelper.loadOpportunities();
  }

  /** Shares a feed offer as a rich opportunity card, with optional drafted text. */
  shareOffer(offer: Offer): void {
    this.shareHelper.shareOffer(offer);
  }

  /** Shares one of the reader's opportunities as a card, with what is written as its message (checked for confidentiality). */
  share(project: ProjectDto): void {
    this.shareHelper.share(project);
  }

  /** Adds the opportunity a message shares to the reader's pipeline, the card then linking to it. */
  take(message: Message): void {
    this.shareHelper.take(message);
  }

  /** Reports another member's message to the moderators, its text going with the report. */
  report(message: Message): void {
    ReportDialogComponent.open(this.dialog, { target: 'messages', id: message.id }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe();
  }

  /** Downloads the whole conversation as a PDF, in the page's language. */
  downloadPdf(): void {
    this.composerHelper.downloadPdf();
  }

  /** Who the reader writes to: the other member's first name, or the group's name. */
  get label(): string {
    return this.conversation?.group?.title ?? this.conversation?.with?.firstName ?? this.translate.instant('network.messages.formerMember');
  }

  readonly memberNames = memberNames;

  /** Adds members to the reader's own group, among their followers. */
  addMembers(): void {
    this.groupHelper.addMembers();
  }

  /** Starts renaming the reader's own group, in the header. */
  rename(): void {
    this.groupHelper.rename();
  }

  /** Saves the group's new name; Escape or the cross keeps the old one. */
  saveTitle(): void {
    this.groupHelper.saveTitle();
  }

  /** Removes a member from a group owned by the reader, once confirmed. */
  removeGroupMember(member: MemberCard): void {
    this.groupHelper.removeGroupMember(member);
  }

  /** Leaves the group once confirmed: the reader reads it no more. */
  leave(): void {
    this.groupHelper.leave();
  }

  /** Whether an answer to a message request is on its way. */
  answering = false;

  /**
   * Answers the message request this conversation is: accepted, it opens to both and the reader writes; declined, it
   * leaves the reader's list, its sender untold.
   */
  answerRequest(accepted: boolean): void {
    this.groupHelper.answerRequest(accepted);
  }

  /** In-flight reaction, delete, settings, and title-rename busy states exposed to the template. */
  get reactingMessageIds(): Set<number> {
    return this.composerHelper.reactingMessageIds;
  }

  get deletingMessageIds(): Set<number> {
    return this.composerHelper.deletingMessageIds;
  }

  get savingSettings(): boolean {
    return this.composerHelper.savingSettings;
  }

  get savingTitle(): boolean {
    return this.groupHelper.savingTitle;
  }

  /** Mutes or archives the conversation, for the reader alone. */
  set(settings: { muted?: boolean; archived?: boolean }): void {
    this.composerHelper.setSettings(settings);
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
