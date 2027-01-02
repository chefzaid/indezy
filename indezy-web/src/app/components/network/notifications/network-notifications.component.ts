import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, OnInit, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DatePipe, NgTemplateOutlet } from '@angular/common';
import { RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatMenuModule } from '@angular/material/menu';
import { Subscription, switchMap } from 'rxjs';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule } from '@ngx-translate/core';

import { COMMUNITY_NOTICES, MODERATION_NOTICES, NetworkNotificationType, NotificationGroup } from '../../../models';
import { NetworkNoticesService } from '../../../services/network/network-notices.service';
import { NetworkStreamService } from '../../../services/network/network-stream.service';
import { NetworkService } from '../../../services/network/network.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { PageHeaderComponent } from '../../../shared/components/page-header/page-header.component';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { MemberAvatarComponent } from '../avatar/member-avatar.component';
import { TimeAgoPipe } from '../time-ago/time-ago.pipe';
import { NetworkNavComponent } from '../nav/network-nav.component';
import { NetworkMeCardComponent } from '../me-card/network-me-card.component';
import { NetworkSideComponent } from '../side/network-side.component';

/** The icon of each kind of notification. */
export const NOTICE_ICONS: Record<NetworkNotificationType, string> = {
  FOLLOW: 'person_add', FOLLOW_REQUEST: 'person_search', FOLLOW_ACCEPTED: 'how_to_reg', LIKE: 'favorite', COMMENT_LIKE: 'favorite', COMMENT: 'chat_bubble', REPLY: 'reply', MENTION: 'alternate_email', REPOST: 'repeat',
  WARNED: 'report', CONTENT_REMOVED: 'delete', SUSPENDED: 'timer_off', REPORT_ACTED: 'gavel', REPORT_DISMISSED: 'flag',
  COMMUNITY_POST: 'diversity_3', COMMUNITY_REQUEST: 'group_add', COMMUNITY_ACCEPTED: 'how_to_reg', COMMUNITY_MODERATOR: 'shield_person', MISSION_MATCH: 'work',
  IDEA_STATUS: 'lightbulb', MEETUP_REMINDER: 'event', MEETUP_CANCELLED: 'event_busy',
  INVITE_JOINED: 'waving_hand', REVIEW_HELD: 'hourglass_top', REVIEW_PUBLISHED: 'rate_review', REVIEW_REJECTED: 'delete',
  REVIEW_PENDING: 'pending_actions', WATCHED_COMPANY_REVIEW: 'notifications_active'
};

/** The filters of the notifications, as on LinkedIn: all, the unread, and by what happened. */
export type NoticeFilter = 'all' | 'unread' | 'mentions' | 'comments' | 'reactions' | 'follows' | 'communities' | 'moderation';
export const NOTICE_FILTERS: NoticeFilter[] = ['all', 'unread', 'mentions', 'comments', 'reactions', 'follows', 'communities', 'moderation'];
const FILTER_TYPES: Partial<Record<NoticeFilter, readonly NetworkNotificationType[]>> = {
  mentions: ['MENTION'], comments: ['COMMENT', 'REPLY'], reactions: ['LIKE', 'COMMENT_LIKE', 'REPOST'],
  follows: ['FOLLOW', 'FOLLOW_REQUEST', 'FOLLOW_ACCEPTED'], communities: COMMUNITY_NOTICES, moderation: MODERATION_NOTICES
};
export const NOTICE_FILTER_ICONS: Record<NoticeFilter, string> = {
  all: 'notifications', unread: 'mark_email_unread', mentions: 'alternate_email', comments: 'chat_bubble', reactions: 'favorite',
  follows: 'person_add', communities: 'diversity_3', moderation: 'shield'
};

/**
 * The member's notifications (`/network/notifications`), grouped as they read ("Léo and 2 others liked your post"),
 * the unread ones marked; opening the page marks them read.
 */
@Component({
  selector: 'app-network-notifications',
  imports: [NetworkNavComponent, NetworkMeCardComponent, NetworkSideComponent, MatButtonModule, MatMenuModule, MatProgressSpinnerModule, DatePipe, NgTemplateOutlet, MemberAvatarComponent, TimeAgoPipe, RouterLink, MatIconModule, TranslateModule, PageHeaderComponent],
  templateUrl: './network-notifications.component.html',
  styleUrls: ['./network-notifications.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class NetworkNotificationsComponent implements OnInit {
  private readonly network = inject(NetworkService);
  private readonly notices = inject(NetworkNoticesService);
  private readonly stream = inject(NetworkStreamService);
  private readonly destroyRef = inject(DestroyRef);
  private readonly notifications = inject(NotificationService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly changes = inject(ChangeDetectorRef);

  readonly icons = NOTICE_ICONS;
  groups: NotificationGroup[] = [];
  /** The groups by period: today, the last 7 days, earlier; empty periods left out. */
  sections: { key: 'today' | 'week' | 'earlier'; groups: NotificationGroup[] }[] = [];
  loaded = false;
  readonly filters = NOTICE_FILTERS;
  readonly filterIcons = NOTICE_FILTER_ICONS;
  /** The filter chosen, the menu on the left (chips above the list on a narrower screen). */
  filter: NoticeFilter = 'all';

  ngOnInit(): void {
    this.load(true);
    this.stream.events.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(event => {
      if (event.type === 'notice') {
        this.load(false);
      }
    });
  }

  private loadSub?: Subscription;
  markingAllRead = false;
  readonly busyGroupKeys = new Set<string>();

  private load(opening: boolean): void {
    this.loadSub?.unsubscribe();
    this.loadSub = this.network.notifications().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: groups => {
        this.groups = groups;
        this.sections = NetworkNotificationsComponent.byPeriod(this.shown(), new Date());
        this.loaded = true;
        this.changes.markForCheck();
        if (groups.some(group => !group.read)) {
          this.network.readNotifications().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({ next: () => this.notices.refresh(), error: () => undefined });
        }
      },
      error: () => {
        if (opening) {
          this.notifications.error('network.notices.loadError');
        }
      }
    });
  }

  /** Shows the notifications of a kind only, or all of them. */
  choose(filter: NoticeFilter): void {
    this.filter = filter;
    this.sections = NetworkNotificationsComponent.byPeriod(this.shown(), new Date());
  }

  /** How many notifications the filter holds, unread ones for **Unread**. */
  count(filter: NoticeFilter): number {
    return this.groups.filter(group => NetworkNotificationsComponent.matches(group, filter)).length;
  }

  private shown(): NotificationGroup[] {
    return this.groups.filter(group => NetworkNotificationsComponent.matches(group, this.filter));
  }

  static matches(group: NotificationGroup, filter: NoticeFilter): boolean {
    if (filter === 'all') {
      return true;
    }
    return filter === 'unread' ? !group.read : (FILTER_TYPES[filter] ?? []).includes(group.type);
  }

  /** Whether any notification shows unread. */
  get anyUnread(): boolean {
    return this.groups.some(group => !group.read);
  }

  /** Marks every notification read: the tints and dots go, and the counts. */
  markAllRead(): void {
    if (this.markingAllRead) {
      return;
    }
    this.markingAllRead = true;
    this.network.readNotifications().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.markingAllRead = false;
        this.groups = this.groups.map(group => ({ ...group, read: true }));
        this.sections = NetworkNotificationsComponent.byPeriod(this.shown(), new Date());
        this.notices.refresh();
        this.changes.markForCheck();
      },
      error: () => {
        this.markingAllRead = false;
        this.notifications.error('network.notices.actionError');
      }
    });
  }

  /** Deletes a notification (its group). */
  dismiss(group: NotificationGroup): void {
    const key = `${group.type}:${group.postId ?? ''}`;
    if (this.busyGroupKeys.has(key)) {
      return;
    }
    this.confirm.confirm({
      messageKey: 'network.notices.dismissConfirm',
      confirmKey: 'common.delete',
      danger: true
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (!confirmed || this.busyGroupKeys.has(key)) {
        return;
      }
      this.busyGroupKeys.add(key);
      this.changes.markForCheck();
      this.network.dismissNotification(group.type, group.postId).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: () => {
          this.busyGroupKeys.delete(key);
          this.groups = this.groups.filter(item => item.type !== group.type || item.postId !== group.postId);
          this.sections = NetworkNotificationsComponent.byPeriod(this.shown(), new Date());
          this.changes.markForCheck();
        },
        error: () => {
          this.busyGroupKeys.delete(key);
          this.notifications.error('network.notices.actionError');
          this.changes.markForCheck();
        }
      });
    });
  }

  /** Turns its kind off, as Profile → Network does: no more of these, in the app nor by email. */
  turnOff(group: NotificationGroup): void {
    const key = `off:${group.type}`;
    if (this.busyGroupKeys.has(key)) {
      return;
    }
    this.busyGroupKeys.add(key);
    this.network.notificationSettings().pipe(
      switchMap(settings => {
        const nextOff = [...settings.off.filter(type => type !== group.type), group.type];
        const nextEmailed = (settings.emailed ?? []).filter(type => type !== group.type);
        const version = this.network.resolveMemberVersion
          ? this.network.resolveMemberVersion(settings.version)
          : settings.version;
        return version !== undefined
          ? this.network.saveNotificationSettings(nextOff, nextEmailed, version)
          : this.network.saveNotificationSettings(nextOff, nextEmailed);
      }),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe({
      next: () => {
        this.busyGroupKeys.delete(key);
        this.notifications.success('network.notices.turnedOff');
      },
      error: (error: unknown) => {
        this.busyGroupKeys.delete(key);
        if (error instanceof HttpErrorResponse && error.status === 409) {
          this.notifications.error('errors.recordChangedMeanwhile');
          return;
        }
        this.notifications.error('network.notices.actionError');
      }
    });
  }

  /** Whether the moderators, not a member, tell it. */
  moderation(group: NotificationGroup): boolean {
    return MODERATION_NOTICES.includes(group.type);
  }

  /** "Léo", "Léo and Inès", or "Léo and 3 others": who did it. */
  who(group: NotificationGroup): { key: string; params: Record<string, unknown> } {
    const [first, second] = group.actors;
    const name = first?.firstName ?? '';
    if (group.count === 1) {
      return { key: 'network.notices.one', params: { name } };
    }
    return group.count === 2 && second ? { key: 'network.notices.two', params: { name, other: second.firstName } } :
      { key: 'network.notices.many', params: { name, others: group.count - 1 } };
  }

  /** Told by Indezy, not a member: the moderators' word, an idea that moved on, a watched company review. */
  system(group: NotificationGroup): boolean {
    return this.moderation(group) || group.type === 'IDEA_STATUS' || group.type === 'WATCHED_COMPANY_REVIEW' || !!group.meetup;
  }

  /** The icon standing for Indezy in a notification no member wrote. */
  systemIcon(group: NotificationGroup): string {
    if (this.moderation(group)) {
      return 'shield';
    }
    if (group.type === 'WATCHED_COMPANY_REVIEW') {
      return 'notifications_active';
    }
    return group.meetup ? 'event' : 'lightbulb';
  }

  /** Where the notification leads: the idea, company hub, or post it is about, else the member who did it; nowhere for the moderators' word. */
  link(group: NotificationGroup): (string | number)[] | null {
    if (this.moderation(group)) {
      return null;
    }
    if (group.type === 'WATCHED_COMPANY_REVIEW') {
      return ['/network/companies'];
    }
    if (group.idea) {
      return ['/network/ideas', group.idea.id];
    }
    if (group.meetup) {
      return ['/network/events', group.meetup.id];
    }
    if (group.postId !== null) {
      return ['/network/posts', group.postId];
    }
    if (group.community) {
      return ['/network/communities', group.community.slug];
    }
    return group.actors.length ? ['/m', group.actors[0].handle] : null;
  }

  /** The groups by period, as they came: today's, the last 7 days', then the earlier ones. */
  static byPeriod(groups: NotificationGroup[], now: Date): { key: 'today' | 'week' | 'earlier'; groups: NotificationGroup[] }[] {
    const today = new Date(now.getFullYear(), now.getMonth(), now.getDate()).getTime();
    const week = today - 6 * 24 * 60 * 60 * 1000;
    const sections: { key: 'today' | 'week' | 'earlier'; groups: NotificationGroup[] }[] = [
      { key: 'today', groups: [] }, { key: 'week', groups: [] }, { key: 'earlier', groups: [] }];
    for (const group of groups) {
      const at = new Date(group.latestAt).getTime();
      sections[at >= today ? 0 : at >= week ? 1 : 2].groups.push(group);
    }
    return sections.filter(section => section.groups.length > 0);
  }
}
