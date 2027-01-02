import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, EventEmitter, OnInit, Output, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { NgTemplateOutlet } from '@angular/common';
import { RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatSlideToggleChange, MatSlideToggleModule } from '@angular/material/slide-toggle';
import { TranslateModule } from '@ngx-translate/core';
import { Observable, Subscription, tap } from 'rxjs';

import { MessagingSettings, NetworkMembership } from '../../../models';
import { UserNotificationSettings, UserPreferences } from '../../../models/user-management.models';
import { CapabilitiesService } from '../../../services/admin/capabilities.service';
import { NetworkMessagesService } from '../../../services/network/network-messages.service';
import { NetworkService } from '../../../services/network/network.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { UserManagementService } from '../../../services/user-management/user-management.service';
import { LoadFailedComponent } from '../../../shared/components/load-failed/load-failed.component';

/** A tab of the profile where a setting that is not a plain switch is changed. */
export type ProfileTab = 'preferences' | 'notifications' | 'offers' | 'publicPage' | 'network' | 'account';

/** A switch of the privacy tab: which setting, and how it is saved. */
type Switch = 'contactSuggestions' | 'esnSuggestions' | 'privateCard' | 'privateViewing' | 'requests' | 'readReceipts' | 'typing' | 'presence' |
  'weeklyReports' | 'messageEmails' | 'bookingEmails' | 'shareRates' | 'shareEsnRecords';

/**
 * Profile → **Privacy**: every opt-in and opt-out in one place. The plain switches change here (the network's suggestions,
 * private card and browsing, messaging signals, the emails); the others lead to the tab where they are set.
 */
@Component({
  selector: 'app-profile-privacy',
  imports: [NgTemplateOutlet, RouterLink, MatButtonModule, MatIconModule, MatProgressSpinnerModule, MatSlideToggleModule, TranslateModule, LoadFailedComponent],
  templateUrl: './profile-privacy.component.html',
  styleUrls: ['./profile-privacy.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class ProfilePrivacyComponent implements OnInit {
  private readonly network = inject(NetworkService);
  private readonly messages = inject(NetworkMessagesService);
  private readonly users = inject(UserManagementService);
  private readonly capabilities = inject(CapabilitiesService);
  private readonly notifications = inject(NotificationService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);
  private loadSubs: Subscription[] = [];

  /** Opens another tab of the profile, where a setting is changed. */
  @Output() readonly open = new EventEmitter<ProfileTab>();
  /** Emitted when a user-backed preference/notification toggle mutates the backing User row (@Version). */
  @Output() readonly userMutated = new EventEmitter<void>();

  readonly networkOn = this.capabilities.snapshot().features.SOCIAL_NETWORK === true;
  readonly publicProfiles = this.capabilities.snapshot().features.PUBLIC_PROFILES === true;
  readonly offerFeed = this.capabilities.snapshot().features.OFFER_FEED === true;
  membership: NetworkMembership | null = null;
  messaging: MessagingSettings | null = null;
  privateViewing: boolean | null = null;
  private privateViewingVersion?: number;
  emails: UserNotificationSettings | null = null;
  preferences: UserPreferences | null = null;
  loadFailed = false;
  readonly saving = new Set<Switch>();
  savingMemberSwitch = false;
  savingUserSwitch = false;
  private readonly memberSwitches = new Set<Switch>([
    'contactSuggestions', 'esnSuggestions', 'privateCard', 'privateViewing',
    'requests', 'readReceipts', 'typing', 'presence'
  ]);

  isSavingSwitch(key: Switch): boolean {
    return this.saving.has(key) || (this.memberSwitches.has(key) ? this.savingMemberSwitch : this.savingUserSwitch);
  }

  ngOnInit(): void {
    this.load();
  }

  load(): void {
    this.loadSubs.forEach(sub => sub.unsubscribe());
    this.loadSubs = [];
    this.loadFailed = false;
    this.loadSubs.push(this.users.getNotificationSettings().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: settings => this.show(() => this.emails = settings),
      error: () => this.show(() => this.loadFailed = true)
    }));
    this.loadSubs.push(this.users.getUserPreferences().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: preferences => this.show(() => this.preferences = preferences),
      error: () => this.show(() => this.loadFailed = true)
    }));
    if (!this.networkOn) {
      return;
    }
    this.loadSubs.push(this.network.membership().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: membership => {
        this.show(() => this.membership = membership);
        if (membership.joined) {
          this.loadSubs.push(this.messages.messaging().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({ next: settings => this.show(() => this.messaging = settings), error: () => this.show(() => this.loadFailed = true) }));
          this.loadSubs.push(this.network.pageViews(true).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({ next: views => this.show(() => { this.privateViewing = views.privateViewing; this.privateViewingVersion = views.version; }), error: () => this.show(() => this.loadFailed = true) }));
        }
      },
      error: () => this.show(() => this.loadFailed = true)
    }));
  }

  /** Whether a switch is on, as last saved. */
  on(key: Switch): boolean {
    switch (key) {
      case 'contactSuggestions':
        return this.membership?.contactSuggestions !== false;
      case 'esnSuggestions':
      case 'privateCard':
        return this.membership?.[key] === true;
      case 'privateViewing':
        return this.privateViewing === true;
      case 'requests':
        return this.messaging?.requests !== false;
      case 'readReceipts':
      case 'typing':
      case 'presence':
        return this.messaging?.[key] === true;
      case 'shareRates':
        return this.preferences?.shareRates === true;
      case 'shareEsnRecords':
        return this.preferences?.shareEsnRecords !== false;
      default:
        return this.emails?.[key] === true;
    }
  }

  /** Saves a switch; failing, it goes back as it was. */
  set(key: Switch, event: MatSlideToggleChange): void {
    if (this.isSavingSwitch(key)) {
      event.source.checked = !event.checked;
      return;
    }
    const on = event.checked;
    const isMember = this.memberSwitches.has(key);
    this.saving.add(key);
    if (isMember) {
      this.savingMemberSwitch = true;
    } else {
      this.savingUserSwitch = true;
    }
    this.save(key, on).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.saving.delete(key);
        if (isMember) {
          this.savingMemberSwitch = false;
        } else {
          this.savingUserSwitch = false;
        }
        if (!isMember) {
          this.userMutated.emit();
        }
        this.notifications.success('profile.privacy.saved');
        this.changes.markForCheck();
      },
      error: (error: unknown) => {
        this.saving.delete(key);
        if (isMember) {
          this.savingMemberSwitch = false;
        } else {
          this.savingUserSwitch = false;
        }
        event.source.checked = !on;
        if (error instanceof HttpErrorResponse && error.status === 409) {
          this.notifications.error('errors.recordChangedMeanwhile');
          this.load();
        } else {
          this.notifications.error('profile.privacy.saveError');
        }
        this.changes.markForCheck();
      }
    });
  }

  private save(key: Switch, on: boolean): Observable<unknown> {
    const localVersion = this.preferences?.version ?? this.emails?.version;
    const version = this.users.resolveUserVersion
      ? this.users.resolveUserVersion(localVersion)
      : (this.users.currentUserVersion?.() ?? localVersion);
    const withVersion = <T extends object>(payload: T): T & { version?: number } =>
      version !== undefined ? { ...payload, version } : payload;
    const localMemberVersion = this.membership?.version ?? this.messaging?.version ?? this.privateViewingVersion;
    const memberVersion = this.network.resolveMemberVersion
      ? this.network.resolveMemberVersion(localMemberVersion)
      : localMemberVersion;
    switch (key) {
      case 'contactSuggestions':
        return (memberVersion !== undefined
          ? this.network.setContactSuggestions(on, memberVersion)
          : this.network.setContactSuggestions(on)).pipe(tap(membership => this.membership = membership));
      case 'esnSuggestions':
        return (memberVersion !== undefined
          ? this.network.setEsnSuggestions(on, memberVersion)
          : this.network.setEsnSuggestions(on)).pipe(tap(membership => this.membership = membership));
      case 'privateCard':
        return (memberVersion !== undefined
          ? this.network.setPrivate(on, memberVersion)
          : this.network.setPrivate(on)).pipe(tap(membership => this.membership = membership));
      case 'privateViewing':
        return (memberVersion !== undefined
          ? this.network.setPrivateViewing(on, memberVersion)
          : this.network.setPrivateViewing(on)).pipe(tap(views => {
            this.privateViewing = views.privateViewing;
            this.privateViewingVersion = views.version;
          }));
      case 'requests':
      case 'readReceipts':
      case 'typing':
      case 'presence':
        return this.messages.saveMessaging(memberVersion !== undefined ? { [key]: on, version: memberVersion } : { [key]: on })
          .pipe(tap(settings => this.messaging = settings));
      case 'shareRates':
        return this.users.updateUserPreferences(withVersion({ shareRates: on })).pipe(tap(preferences => this.preferences = preferences));
      case 'shareEsnRecords':
        return this.users.updateUserPreferences(withVersion({ shareEsnRecords: on })).pipe(tap(preferences => this.preferences = preferences));
      default:
        return this.users.updateNotificationSettings(withVersion({ [key]: on })).pipe(tap(settings => this.emails = settings));
    }
  }

  private show(apply: () => void): void {
    apply();
    this.changes.markForCheck();
  }
}
