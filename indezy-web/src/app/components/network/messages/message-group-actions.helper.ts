import { ChangeDetectorRef, DestroyRef, EventEmitter } from '@angular/core';
import { HttpErrorResponse } from '@angular/common/http';
import { FormControl, Validators } from '@angular/forms';
import { MatDialog } from '@angular/material/dialog';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Conversation, MemberCard } from '../../../models';
import { NetworkMessagesService } from '../../../services/network/network-messages.service';
import { NetworkNoticesService } from '../../../services/network/network-notices.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { GroupDialogComponent } from './group-dialog.component';
import { MessageGroupHeaderComponent } from './message-group-header.component';

const GROUP_MAX = 20;

export interface MessageGroupActionsHost {
  readonly api: NetworkMessagesService;
  readonly notices: NetworkNoticesService;
  readonly notifications: NotificationService;
  readonly confirm: ConfirmDialogService;
  readonly changes: ChangeDetectorRef;
  readonly destroyRef: DestroyRef;
  readonly dialog: MatDialog;
  readonly changed: EventEmitter<Conversation>;
  readonly left: EventEmitter<number>;
  readonly header?: MessageGroupHeaderComponent;
  conversationId: number;
  conversation: Conversation | null;
  renaming: FormControl<string> | null;
  answering: boolean;
  load(opening: boolean): void;
}

/**
 * Coordinates group membership, title renaming (with optimistic-locking 409 recovery), leave,
 * and message-request answers extracted from {@link MessageThreadComponent}.
 */
export class MessageGroupActionsHelper {
  private savingTitle = false;
  private removingMember = false;
  private renameFocusTimer: ReturnType<typeof setTimeout> | null = null;

  constructor(private readonly host: MessageGroupActionsHost) {}

  clearTimers(): void {
    if (this.renameFocusTimer !== null) {
      clearTimeout(this.renameFocusTimer);
      this.renameFocusTimer = null;
    }
  }

  addMembers(): void {
    const id = this.host.conversationId;
    const group = this.host.conversation!.group!;
    GroupDialogComponent.open(this.host.dialog, {
      title: group.title,
      present: group.members.map(member => member.handle),
      room: GROUP_MAX - group.size
    }).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe(choice => {
      if (choice) {
        const version = this.host.conversation?.version;
        const req$ = version !== undefined
          ? this.host.api.addMembers(id, choice.handles, version)
          : this.host.api.addMembers(id, choice.handles);
        req$.pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
          next: conversation => {
            if (id === this.host.conversationId) {
              this.updatedGroup(conversation);
            }
          },
          error: (error: HttpErrorResponse) => {
            const msg = typeof error.error?.message === 'string' ? error.error.message : '';
            if (error.status === 409 && msg.includes('changed meanwhile')) {
              this.host.notifications.error('errors.recordChangedMeanwhile');
              if (id === this.host.conversationId) {
                this.host.load(false);
              }
              return;
            }
            this.host.notifications.error(error.status === 409 ? 'network.groups.refused' : 'network.groups.error');
          }
        });
      }
    });
  }

  rename(): void {
    this.host.renaming = new FormControl(this.host.conversation!.group!.title, {
      nonNullable: true,
      validators: [Validators.required, Validators.maxLength(80)]
    });
    this.clearTimers();
    this.renameFocusTimer = setTimeout(() => {
      this.renameFocusTimer = null;
      this.host.header?.focusTitle();
    });
  }

  saveTitle(): void {
    const id = this.host.conversationId;
    const title = this.host.renaming?.value.trim();
    if (!title || this.host.renaming?.invalid || this.savingTitle) {
      return;
    }
    this.savingTitle = true;
    const version = this.host.conversation?.version;
    const req$ = version !== undefined
      ? this.host.api.renameGroup(id, title, version)
      : this.host.api.renameGroup(id, title);
    req$.pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
      next: conversation => {
        this.savingTitle = false;
        if (id !== this.host.conversationId) {
          return;
        }
        this.host.renaming = null;
        this.updatedGroup(conversation);
      },
      error: (error: HttpErrorResponse) => {
        this.savingTitle = false;
        if (error.status === 409) {
          this.host.renaming = null;
          this.host.notifications.error('errors.recordChangedMeanwhile');
          if (id === this.host.conversationId) {
            this.host.load(false);
          }
          return;
        }
        this.host.notifications.error('network.groups.error');
      }
    });
  }

  removeGroupMember(member: MemberCard): void {
    if (this.removingMember) {
      return;
    }
    const id = this.host.conversationId;
    this.host.confirm.confirm({
      messageKey: 'network.groups.removeMemberConfirm',
      messageParams: { name: `${member.firstName} ${member.lastName}` },
      confirmKey: 'common.delete',
      danger: true
    }).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe(confirmed => {
      if (confirmed && !this.removingMember) {
        this.removingMember = true;
        const version = this.host.conversation?.version;
        const req$ = version !== undefined
          ? this.host.api.removeMember(id, member.handle, version)
          : this.host.api.removeMember(id, member.handle);
        req$.pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
          next: conversation => {
            this.removingMember = false;
            if (id === this.host.conversationId) {
              this.updatedGroup(conversation);
            }
          },
          error: (error: HttpErrorResponse) => {
            this.removingMember = false;
            if (error.status === 409) {
              this.host.notifications.error('errors.recordChangedMeanwhile');
              if (id === this.host.conversationId) {
                this.host.load(false);
              }
              return;
            }
            this.host.notifications.error('network.groups.error');
          }
        });
      }
    });
  }

  leave(): void {
    const id = this.host.conversationId;
    this.host.confirm.confirm({
      messageKey: 'network.groups.leaveConfirm',
      messageParams: { title: this.host.conversation!.group!.title },
      confirmKey: 'network.groups.leave',
      danger: true
    }).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe(confirmed => {
      if (confirmed) {
        this.host.api.leaveGroup(id).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
          next: () => {
            this.host.left.emit(id);
            this.host.notices.refreshMessages();
          },
          error: () => this.host.notifications.error('network.groups.error')
        });
      }
    });
  }

  answerRequest(accepted: boolean): void {
    if (this.host.answering) {
      return;
    }
    if (!accepted) {
      this.host.confirm.confirm({
        messageKey: 'network.messages.request.declineConfirm',
        confirmKey: 'network.messages.request.decline',
        danger: true
      }).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe(confirmed => {
        if (confirmed && !this.host.answering) {
          this.submitAnswerRequest(false);
        }
      });
      return;
    }
    this.submitAnswerRequest(true);
  }

  private submitAnswerRequest(accepted: boolean): void {
    const id = this.host.conversationId;
    const version = this.host.conversation?.version;
    this.host.answering = true;
    const req$ = version !== undefined
      ? this.host.api.answerRequest(id, accepted, version)
      : this.host.api.answerRequest(id, accepted);
    req$.pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
      next: conversation => {
        this.host.answering = false;
        this.host.notices.refreshMessages();
        if (id !== this.host.conversationId) {
          return;
        }
        if (conversation) {
          this.host.conversation = conversation;
          this.host.changed.emit(conversation);
        } else {
          this.host.notifications.success('network.messages.request.declined');
          this.host.left.emit(id);
        }
        this.host.changes.markForCheck();
      },
      error: (error: unknown) => {
        this.host.answering = false;
        if (error instanceof HttpErrorResponse && error.status === 409) {
          this.host.notifications.error('errors.recordChangedMeanwhile');
          if (id === this.host.conversationId) {
            this.host.load(false);
          }
        } else {
          this.host.notifications.error('network.messages.changeError');
        }
        this.host.changes.markForCheck();
      }
    });
  }

  private updatedGroup(conversation: Conversation): void {
    this.host.conversation = conversation;
    this.host.changed.emit(conversation);
    this.host.changes.markForCheck();
  }
}
