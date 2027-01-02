import { ChangeDetectionStrategy, Component, ElementRef, EventEmitter, Input, Output, ViewChild } from '@angular/core';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatMenuModule } from '@angular/material/menu';
import { MatTooltipModule } from '@angular/material/tooltip';
import { TranslateModule } from '@ngx-translate/core';

import { Conversation, MemberCard } from '../../../models';
import { MemberAvatarComponent } from '../avatar/member-avatar.component';
import { memberNames } from './message-thread.utils';

/** Header bar of a message thread: member/group identity, inline group rename form, and conversation/group actions menu. */
@Component({
  selector: 'app-message-group-header',
  imports: [ReactiveFormsModule, RouterLink, MatButtonModule, MatIconModule, MatMenuModule, MatTooltipModule, TranslateModule, MemberAvatarComponent],
  changeDetection: ChangeDetectionStrategy.Eager,
  template: `
    <header class="thread-head" [hidden]="compact">
      <ng-content select="[back]"></ng-content>
      @if (conversation.with; as other) {
        <a [routerLink]="['/m', other.handle]" class="who">
          <app-member-avatar [subject]="other" [size]="40"></app-member-avatar>
          <span class="names">
            <span class="name">{{ other.firstName }} {{ other.lastName }}</span>
            <span class="handle">&#64;{{ other.handle }}
              @if (conversation.online) {
                <span class="online-text" data-thread-online> · {{ 'network.messages.online' | translate }}</span>
              }
            </span>
          </span>
        </a>
      } @else if (conversation.group && renaming) {
        <form class="who rename" (submit)="$event.preventDefault(); saveTitle.emit()" data-group-rename-form>
          <input #titleField [formControl]="renaming" maxlength="80" (keydown.escape)="cancelRename.emit()"
            [attr.aria-label]="'network.groups.name' | translate" data-group-title-field>
          <button mat-icon-button type="submit" [disabled]="renaming.invalid || savingTitle" [attr.aria-label]="'common.save' | translate" data-group-title-save>
            <mat-icon>check</mat-icon>
          </button>
          <button mat-icon-button type="button" (click)="cancelRename.emit()" [attr.aria-label]="'network.post.cancel' | translate">
            <mat-icon>close</mat-icon>
          </button>
        </form>
      } @else if (conversation.group; as group) {
        <span class="who" data-thread-group>
          <span class="group-avatar" aria-hidden="true"><mat-icon>groups</mat-icon></span>
          <span class="names">
            <span class="name">{{ group.title }}</span>
            <span class="handle" [matTooltip]="memberNames(group.members)">{{ 'network.groups.size' | translate: { count: group.size } }}</span>
          </span>
        </span>
      } @else {
        <span class="who" data-thread-former-member>
          <span class="group-avatar" aria-hidden="true"><mat-icon>person_off</mat-icon></span>
          <span class="names"><span class="name">{{ 'network.messages.formerMember' | translate }}</span></span>
        </span>
      }
      @if (conversation.muted) {
        <mat-icon class="muted" role="img" aria-hidden="false" [attr.aria-label]="'network.messages.muted' | translate" data-thread-muted>notifications_off</mat-icon>
      }
      <button mat-icon-button type="button" [matMenuTriggerFor]="options" [attr.aria-label]="'network.messages.options' | translate"
        data-thread-options>
        <mat-icon>more_vert</mat-icon>
      </button>
      <mat-menu #options="matMenu">
        <button mat-menu-item type="button" role="menuitemcheckbox" [attr.aria-checked]="conversation.muted" [disabled]="savingSettings" (click)="toggleSettings.emit({ muted: !conversation.muted })" data-thread-mute>
          <mat-icon>{{ conversation.muted ? 'notifications' : 'notifications_off' }}</mat-icon>
          {{ (conversation.muted ? 'network.messages.unmute' : 'network.messages.mute') | translate }}
        </button>
        <button mat-menu-item type="button" (click)="downloadPdf.emit()" data-thread-pdf>
          <mat-icon>picture_as_pdf</mat-icon>{{ 'network.messages.pdf' | translate }}
        </button>
        <button mat-menu-item type="button" role="menuitemcheckbox" [attr.aria-checked]="conversation.archived" [disabled]="savingSettings" (click)="toggleSettings.emit({ archived: !conversation.archived })" data-thread-archive>
          <mat-icon>{{ conversation.archived ? 'unarchive' : 'archive' }}</mat-icon>
          {{ (conversation.archived ? 'network.messages.unarchive' : 'network.messages.archive') | translate }}
        </button>
        @if (conversation.group; as group) {
          @if (group.admin) {
            <button mat-menu-item type="button" (click)="addMembers.emit()" [disabled]="group.size >= 20" data-group-add>
              <mat-icon>person_add</mat-icon>{{ 'network.groups.addMembers' | translate }}
            </button>
            <button mat-menu-item type="button" (click)="startRename.emit()" data-group-rename>
              <mat-icon>edit</mat-icon>{{ 'network.groups.rename' | translate }}
            </button>
            @if (group.members.length) {
              <button mat-menu-item type="button" [matMenuTriggerFor]="removeMembersMenu" data-group-remove-members>
                <mat-icon>person_remove</mat-icon>{{ 'network.groups.removeMember' | translate }}
              </button>
            }
          }
          <button mat-menu-item type="button" (click)="leaveGroup.emit()" data-group-leave>
            <mat-icon>logout</mat-icon>{{ 'network.groups.leave' | translate }}
          </button>
        }
      </mat-menu>
      <mat-menu #removeMembersMenu="matMenu">
        @for (member of conversation.group?.members ?? []; track member.handle) {
          <button mat-menu-item type="button" (click)="removeMember.emit(member)" [attr.data-group-remove-member]="member.handle">
            <mat-icon>person_remove</mat-icon>{{ member.firstName }} {{ member.lastName }}
          </button>
        }
      </mat-menu>
    </header>
  `,
  styles: [`
    .thread-head {
      display: flex;
      flex: none;
      align-items: center;
      gap: 8px;
      padding: 10px 12px;
      border-bottom: 1px solid var(--app-border);
    }
    .thread-head[hidden] { display: none; }
    .who {
      display: flex;
      flex: 1;
      align-items: center;
      gap: 10px;
      min-width: 0;
      color: inherit;
      text-decoration: none;
    }
    .who:hover .name { text-decoration: underline; }
    .who:focus-visible { outline: 2px solid var(--app-link); outline-offset: 2px; border-radius: 8px; }
    .names { display: flex; flex-direction: column; min-width: 0; }
    .name { overflow: hidden; font-weight: 700; text-overflow: ellipsis; white-space: nowrap; }
    .handle, .muted { color: var(--app-text-muted); }
    .handle { font-size: 0.8125rem; }
    .rename input {
      flex: 1;
      min-width: 0;
      height: 36px;
      padding: 0 12px;
      border: 1px solid var(--app-link);
      border-radius: 10px;
      outline: none;
      background: var(--app-surface);
      color: var(--app-text);
      font: inherit;
      font-weight: 700;
    }
    .rename input:focus-visible { box-shadow: 0 0 0 3px var(--app-selected-bg); }
    .group-avatar {
      display: inline-flex;
      flex: none;
      align-items: center;
      justify-content: center;
      width: 40px;
      height: 40px;
      border-radius: 50%;
      background: linear-gradient(135deg, var(--mat-sys-primary), var(--app-accent));
      color: var(--mat-sys-on-primary);
    }
  `]
})
export class MessageGroupHeaderComponent {
  @Input({ required: true }) conversation!: Conversation;
  @Input() compact = false;
  @Input() renaming: FormControl<string> | null = null;
  @Input() savingTitle = false;
  @Input() savingSettings = false;

  @Output() readonly saveTitle = new EventEmitter<void>();
  @Output() readonly cancelRename = new EventEmitter<void>();
  @Output() readonly toggleSettings = new EventEmitter<{ muted?: boolean; archived?: boolean }>();
  @Output() readonly downloadPdf = new EventEmitter<void>();
  @Output() readonly addMembers = new EventEmitter<void>();
  @Output() readonly startRename = new EventEmitter<void>();
  @Output() readonly removeMember = new EventEmitter<MemberCard>();
  @Output() readonly leaveGroup = new EventEmitter<void>();

  @ViewChild('titleField') titleField?: ElementRef<HTMLInputElement>;
  readonly memberNames = memberNames;

  focusTitle(): void {
    this.titleField?.nativeElement.focus();
  }
}
