import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, DestroyRef, EventEmitter, OnInit, Output, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatButtonToggleModule } from '@angular/material/button-toggle';
import { MatCardModule } from '@angular/material/card';
import { MatCheckboxChange, MatCheckboxModule } from '@angular/material/checkbox';
import { MatDividerModule } from '@angular/material/divider';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatSlideToggleChange, MatSlideToggleModule } from '@angular/material/slide-toggle';
import { TranslateModule } from '@ngx-translate/core';
import { Subscription, finalize } from 'rxjs';

import { NetworkNotificationType } from '../../../models';
import { DIGEST_SECTIONS, NETWORK_DIGEST_SECTIONS, DigestSection, UserNotificationSettings } from '../../../models/user-management.models';
import { CapabilitiesService } from '../../../services/admin/capabilities.service';
import { NetworkService } from '../../../services/network/network.service';
import { UserManagementService } from '../../../services/user-management/user-management.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { OfferAlertsService } from '../../../services/offer/offer-alerts.service';
import { LoadFailedComponent } from '../../../shared/components/load-failed/load-failed.component';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { PushToggleComponent } from '../push-toggle/push-toggle.component';

type Switch = 'weeklyReports' | 'newOffersBadge' | 'bookingEmails' | 'messageEmails';
type NoticeChannel = 'OFF' | 'APP' | 'EMAIL';

/** Which notifications the account gets, each saved as soon as it is switched. */
@Component({
  selector: 'app-profile-notifications',
  imports: [PushToggleComponent, LoadFailedComponent, RouterLink, MatButtonModule, MatButtonToggleModule, MatCardModule, MatCheckboxModule, MatDividerModule, MatIconModule, MatProgressSpinnerModule, MatSlideToggleModule, TranslateModule],
  templateUrl: './profile-notifications.component.html',
  styleUrls: ['./profile-notifications.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class ProfileNotificationsComponent implements OnInit {
  @Output() readonly userMutated = new EventEmitter<void>();
  private readonly users = inject(UserManagementService);
  private readonly networkService = inject(NetworkService);
  private readonly notifications = inject(NotificationService);
  private readonly offerAlerts = inject(OfferAlertsService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly capabilities = inject(CapabilitiesService);
  private readonly destroyRef = inject(DestroyRef);
  private loadSub?: Subscription;
  private networkSub?: Subscription;

  settings?: UserNotificationSettings;
  loading = true;
  loadFailed = false;
  sendingTestDigest = false;
  unsubscribingAll = false;
  savingSettings = false;
  savingNetworkChannel = false;
  /**
   * The settings being saved: their switch, or every section of the digest, waits for the answer, so a second click is
   * not sent with what the first had not saved yet.
   */
  readonly saving = new Set<keyof UserNotificationSettings>();

  /** Unified network notification channel toggles (loaded when SOCIAL_NETWORK is on and user joined). */
  readonly noticeTypes: NetworkNotificationType[] = ['FOLLOW', 'FOLLOW_REQUEST', 'FOLLOW_ACCEPTED', 'LIKE', 'COMMENT_LIKE',
    'COMMENT', 'REPLY', 'MENTION', 'REPOST', 'COMMUNITY_POST', 'COMMUNITY_REQUEST', 'COMMUNITY_ACCEPTED', 'COMMUNITY_MODERATOR', 'MISSION_MATCH',
    'IDEA_STATUS', 'MEETUP_REMINDER', 'MEETUP_CANCELLED', 'INVITE_JOINED'];
  noticesOff: NetworkNotificationType[] | null = null;
  noticesEmailed: NetworkNotificationType[] = [];
  private networkNoticeVersion?: number;
  readonly savingChannels = new Set<NetworkNotificationType>();

  /** Whether the member network is on: its messages email is offered then. */
  get network(): boolean {
    return this.capabilities.snapshot().features.SOCIAL_NETWORK === true;
  }

  /** The sections offered: the network's while the member network is on. */
  get sections(): DigestSection[] {
    const network = this.capabilities.snapshot().features.SOCIAL_NETWORK === true;
    return DIGEST_SECTIONS.filter(section => network || !NETWORK_DIGEST_SECTIONS.includes(section));
  }

  ngOnInit(): void {
    this.load();
  }

  onChildUserMutated(): void {
    this.load();
    this.userMutated.emit();
  }

  load(): void {
    this.loading = true;
    this.loadFailed = false;
    this.loadSub?.unsubscribe();
    this.loadSub = this.users.getNotificationSettings().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: settings => {
        this.settings = settings;
        this.loading = false;
        this.loadFailed = false;
      },
      error: () => {
        this.loading = false;
        this.loadFailed = true;
        this.notifications.error('profile.errors.loadingNotifications');
      }
    });
    if (this.network && typeof this.networkService.notificationSettings === 'function') {
      this.networkSub?.unsubscribe();
      this.networkSub = this.networkService.notificationSettings()?.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: netSettings => {
          this.noticesOff = netSettings.off;
          this.noticesEmailed = netSettings.emailed ?? [];
          this.networkNoticeVersion = netSettings.version;
        },
        error: () => this.noticesOff = null
      });
    }
  }

  channel(type: NetworkNotificationType): NoticeChannel {
    return this.noticesOff!.includes(type) ? 'OFF' : this.noticesEmailed.includes(type) ? 'EMAIL' : 'APP';
  }

  setChannel(type: NetworkNotificationType, channel: NoticeChannel): void {
    if (this.savingNetworkChannel || this.unsubscribingAll || this.savingChannels.has(type) || !this.noticesOff) {
      return;
    }
    const off = this.noticesOff.filter(item => item !== type);
    const emailed = this.noticesEmailed.filter(item => item !== type);
    const nextOff = channel === 'OFF' ? [...off, type] : off;
    const nextEmailed = channel === 'EMAIL' ? [...emailed, type] : emailed;
    const version = this.networkService.resolveMemberVersion
      ? this.networkService.resolveMemberVersion(this.networkNoticeVersion)
      : this.networkNoticeVersion;
    this.savingNetworkChannel = true;
    this.savingChannels.add(type);
    const req$ = version !== undefined
      ? this.networkService.saveNotificationSettings(nextOff, nextEmailed, version)
      : this.networkService.saveNotificationSettings(nextOff, nextEmailed);
    req$.pipe(finalize(() => { this.savingNetworkChannel = false; this.savingChannels.delete(type); }), takeUntilDestroyed(this.destroyRef)).subscribe({
      next: saved => {
        this.noticesOff = saved.off;
        this.noticesEmailed = saved.emailed ?? [];
        this.networkNoticeVersion = saved.version;
        this.notifications.success('profile.notificationsUpdated');
        this.userMutated.emit();
      },
      error: (error: unknown) => {
        if (error instanceof HttpErrorResponse && error.status === 409) {
          this.notifications.error('errors.recordChangedMeanwhile');
          this.load();
          return;
        }
        this.notifications.error('profile.errors.updatingNotifications');
      }
    });
  }

  sendTestDigest(): void {
    if (this.sendingTestDigest) {
      return;
    }
    this.sendingTestDigest = true;
    this.users.sendTestDigest().pipe(finalize(() => this.sendingTestDigest = false), takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.notifications.success('profile.notifications.testDigestSent');
        this.onChildUserMutated();
      },
      error: () => this.notifications.error('profile.notifications.testDigestError')
    });
  }

  unsubscribeAll(): void {
    if (this.unsubscribingAll || this.savingSettings || this.savingNetworkChannel) {
      return;
    }
    this.confirm.confirm({
      messageKey: 'profile.notifications.unsubscribeAllConfirm',
      confirmKey: 'profile.notifications.unsubscribeAll',
      danger: true
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (!confirmed || this.unsubscribingAll || this.savingSettings || this.savingNetworkChannel) {
        return;
      }
      this.unsubscribingAll = true;
      const version = this.users.resolveUserVersion
        ? this.users.resolveUserVersion(this.settings?.version)
        : (this.users.currentUserVersion?.() ?? this.settings?.version);
      const req$ = version !== undefined ? this.users.unsubscribeAllEmails(version) : this.users.unsubscribeAllEmails();
      req$.pipe(finalize(() => this.unsubscribingAll = false), takeUntilDestroyed(this.destroyRef)).subscribe({
        next: saved => {
          this.settings = saved;
          this.noticesEmailed = [];
          this.networkService.syncMemberVersion?.(null);
          this.notifications.success('profile.notifications.unsubscribedAll');
          this.userMutated.emit();
        },
        error: (error: unknown) => {
          if (error instanceof HttpErrorResponse && error.status === 409) {
            this.notifications.error('errors.recordChangedMeanwhile');
            this.load();
            return;
          }
          this.notifications.error('profile.errors.updatingNotifications');
        }
      });
    });
  }

  /** Whether the digest gives this section. */
  kept(section: DigestSection): boolean {
    return this.settings!.weeklyDigestSections.includes(section);
  }

  /** Keeps or leaves out one section of the digest, the last one kept staying. Put back when it cannot be saved. */
  sectionChanged(section: DigestSection, change: MatCheckboxChange): void {
    const kept = DIGEST_SECTIONS.filter(item => item === section ? change.checked : this.kept(item));
    this.save({ weeklyDigestSections: kept }, () => change.source.checked = !change.checked);
  }

  /** Saves one switch; the menu's badge follows its own at once. Put back when it cannot be saved. */
  changed(which: Switch, change: MatSlideToggleChange): void {
    this.save({ [which]: change.checked }, () => change.source.checked = !change.checked, which);
  }

  private save(update: Partial<UserNotificationSettings>, undo: () => void, which?: Switch): void {
    if (this.savingSettings || this.unsubscribingAll) {
      undo();
      return;
    }
    const keys = Object.keys(update) as (keyof UserNotificationSettings)[];
    const before = this.settings;
    const version = this.users.resolveUserVersion
      ? this.users.resolveUserVersion(this.settings?.version)
      : (this.users.currentUserVersion?.() ?? this.settings?.version);
    const payload = version !== undefined ? { ...update, version } : update;
    this.savingSettings = true;
    keys.forEach(key => this.saving.add(key));
    this.users.updateNotificationSettings(payload).pipe(
      finalize(() => { this.savingSettings = false; keys.forEach(key => this.saving.delete(key)); }),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe({
      next: saved => {
        // Only what this change saved: another switch's answer may come after it.
        this.settings = {
          ...this.settings!,
          ...only(saved, keys),
          ...(saved.version !== undefined ? { version: saved.version } : {})
        };
        if (which === 'newOffersBadge') {
          if (saved.newOffersBadge) {
            this.offerAlerts.start();
          } else {
            this.offerAlerts.stop();
          }
        }
        this.notifications.success('profile.notificationsUpdated');
        this.userMutated.emit();
      },
      error: (error: unknown) => {
        undo();
        if (before) {
          this.settings = { ...this.settings!, ...only(before, keys) };
        }
        if (error instanceof HttpErrorResponse && error.status === 409) {
          this.notifications.error('errors.recordChangedMeanwhile');
          this.load();
          return;
        }
        this.notifications.error('profile.errors.updatingNotifications');
      }
    });
  }
}

/** The given settings of {@code settings}. */
function only(settings: UserNotificationSettings, keys: (keyof UserNotificationSettings)[]): Partial<UserNotificationSettings> {
  return Object.fromEntries(keys.map(key => [key, settings[key]]));
}
