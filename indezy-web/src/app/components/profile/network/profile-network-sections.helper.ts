import { ChangeDetectorRef } from '@angular/core';
import { FormControl, FormGroup } from '@angular/forms';
import { HttpErrorResponse } from '@angular/common/http';
import { Subject, Subscription, finalize, takeUntil } from 'rxjs';

import {
  MemberCard, MessagingSettings, NetworkMembership, NetworkNotificationType, NetworkRestrictions, SentInvitation
} from '../../../models';
import { NetworkInvitationsService } from '../../../services/network/network-invitations.service';
import { NetworkMessagesService } from '../../../services/network/network-messages.service';
import { NetworkService } from '../../../services/network/network.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import type { NoticeChannel } from './profile-network.component';

export interface ProfileNetworkSectionsHost {
  readonly network: NetworkService;
  readonly invitationsApi: NetworkInvitationsService;
  readonly messagesApi: NetworkMessagesService;
  readonly notifications: NotificationService;
  readonly confirm: ConfirmDialogService;
  readonly changes: ChangeDetectorRef;
  readonly destroy$: Subject<void>;
  readonly aboutForm: FormGroup<{ about: FormControl<string>; showMissions: FormControl<boolean> }>;
  readonly savingChannels: Set<NetworkNotificationType>;
  readonly savingMessaging: Set<keyof MessagingSettings>;
  readonly liftingRestrictions: Set<string>;
  readonly busyInvitations: Set<number>;
  savingMemberSetting: boolean;
  aboutLoaded: boolean;
  aboutVersion?: number;
  isSavingAbout: boolean;
  aboutSub?: Subscription;
  messagingSub?: Subscription;
  noticesSub?: Subscription;
  restrictionsSub?: Subscription;
  invitationsSub?: Subscription;
  noticesOff: NetworkNotificationType[] | null;
  noticesEmailed: NetworkNotificationType[];
  noticesVersion?: number;
  messaging: MessagingSettings | null;
  restrictions: NetworkRestrictions | null;
  sentInvitations: SentInvitation[] | null;
  resolveMemberVersion: (localFallback?: number) => number | undefined;
  reloadMembership: () => void;
}

/** Saves the About section and whether won missions are shown, handling 409 optimistic-lock conflicts. */
export function runSaveNetworkAbout(host: ProfileNetworkSectionsHost): void {
  if (host.aboutForm.invalid || host.isSavingAbout) {
    return;
  }
  host.isSavingAbout = true;
  const raw = host.aboutForm.getRawValue();
  const version = host.resolveMemberVersion(host.aboutVersion);
  const payload = version !== undefined ? { ...raw, version } : raw;
  host.network.saveAbout(payload).pipe(takeUntil(host.destroy$)).subscribe({
    next: about => {
      host.isSavingAbout = false;
      host.aboutVersion = about.version;
      host.aboutForm.setValue({ about: about.about ?? '', showMissions: about.showMissions });
      host.aboutForm.markAsPristine();
      host.notifications.success('profile.network.aboutSaved');
      host.changes.markForCheck();
    },
    error: (error: unknown) => {
      host.isSavingAbout = false;
      if (error instanceof HttpErrorResponse && error.status === 409) {
        host.notifications.errorWithAction('errors.recordChangedMeanwhile', 'common.reload', 8000)
          .pipe(takeUntil(host.destroy$))
          .subscribe(() => runReloadNetworkAbout(host, true));
      } else {
        host.notifications.error('profile.network.saveError');
      }
      host.changes.markForCheck();
    }
  });
}

/** Refreshes the cached NetworkMember @Version for About (or resets About fields after a 409). */
export function runReloadNetworkAbout(host: ProfileNetworkSectionsHost, resetForm = false): void {
  host.aboutSub?.unsubscribe();
  host.aboutSub = host.network.myAbout(true).pipe(takeUntil(host.destroy$)).subscribe({
    next: about => {
      host.aboutVersion = about.version;
      if (resetForm) {
        host.aboutForm.setValue({ about: about.about ?? '', showMissions: about.showMissions });
        host.aboutForm.markAsPristine();
      }
      host.changes.markForCheck();
    },
    error: () => undefined
  });
}

/** Updates one notification channel preference with optimistic-lock version propagation. */
export function runSetNetworkNotificationChannel(
  host: ProfileNetworkSectionsHost,
  type: NetworkNotificationType,
  channel: NoticeChannel
): void {
  if (host.savingMemberSetting || host.savingChannels.has(type)) {
    return;
  }
  const off = host.noticesOff!.filter(item => item !== type);
  const emailed = host.noticesEmailed.filter(item => item !== type);
  const nextOff = channel === 'OFF' ? [...off, type] : off;
  const nextEmailed = channel === 'EMAIL' ? [...emailed, type] : emailed;
  const version = host.resolveMemberVersion(host.noticesVersion);
  host.savingMemberSetting = true;
  host.savingChannels.add(type);
  const req$ = version !== undefined
    ? host.network.saveNotificationSettings(nextOff, nextEmailed, version)
    : host.network.saveNotificationSettings(nextOff, nextEmailed);
  req$
    .pipe(
      finalize(() => {
        host.savingMemberSetting = false;
        host.savingChannels.delete(type);
        host.changes.markForCheck();
      }),
      takeUntil(host.destroy$)
    )
    .subscribe({
      next: settings => {
        host.noticesOff = settings.off;
        host.noticesEmailed = settings.emailed ?? [];
        host.noticesVersion = settings.version;
        if (host.aboutLoaded) {
          runReloadNetworkAbout(host, false);
        }
      },
      error: (error: HttpErrorResponse) => {
        if (error?.status === 409) {
          host.notifications.error('errors.recordChangedMeanwhile');
          host.reloadMembership();
          return;
        }
        host.notifications.error('profile.network.saveError');
      }
    });
}

/** Lifts a mute or block restriction on a member. */
export function runLiftNetworkRestriction(host: ProfileNetworkSectionsHost, kind: 'muted' | 'blocked', member: MemberCard): void {
  const key = `${kind}:${member.handle}`;
  if (host.liftingRestrictions.has(key)) {
    return;
  }
  host.liftingRestrictions.add(key);
  const request = kind === 'muted' ? host.network.mute(member.handle, false) : host.network.block(member.handle, false);
  request.pipe(finalize(() => host.liftingRestrictions.delete(key)), takeUntil(host.destroy$)).subscribe({
    next: () => {
      host.restrictions = { ...host.restrictions!, [kind]: host.restrictions![kind].filter(item => item.handle !== member.handle) };
      host.notifications.success(kind === 'muted' ? 'network.page.unmutedDone' : 'network.page.unblockedDone');
    },
    error: () => host.notifications.error('profile.network.saveError')
  });
}

/** Updates one messaging privacy setting (read receipts or typing indicators). */
export function runSetNetworkMessaging(host: ProfileNetworkSectionsHost, key: keyof MessagingSettings, on: boolean): void {
  if (host.savingMemberSetting || host.savingMessaging.has(key)) {
    return;
  }
  host.savingMemberSetting = true;
  host.savingMessaging.add(key);
  const version = host.resolveMemberVersion(host.messaging?.version);
  const payload: Partial<MessagingSettings> = version !== undefined ? { [key]: on, version } : { [key]: on };
  host.messagesApi.saveMessaging(payload).pipe(
    finalize(() => {
      host.savingMemberSetting = false;
      host.savingMessaging.delete(key);
      host.changes.markForCheck();
    }),
    takeUntil(host.destroy$)
  ).subscribe({
    next: settings => {
      host.messaging = host.messaging
        ? { ...host.messaging, [key]: settings[key], ...(settings.version !== undefined ? { version: settings.version } : {}) }
        : settings;
      host.changes.markForCheck();
    },
    error: (error: HttpErrorResponse) => {
      host.messaging = host.messaging ? { ...host.messaging } : null;
      if (error?.status === 409) {
        host.notifications.error('errors.recordChangedMeanwhile');
        host.reloadMembership();
        return;
      }
      host.notifications.error('profile.network.saveError');
      host.changes.markForCheck();
    }
  });
}

/** Hydrates secondary Profile -> Network sections once the user has joined the member network. */
export function loadJoinedNetworkSections(host: ProfileNetworkSectionsHost, membership: NetworkMembership): void {
  if (!membership.joined) {
    return;
  }
  if (!host.aboutLoaded) {
    host.aboutLoaded = true;
    host.aboutSub?.unsubscribe();
    host.aboutSub = host.network.myAbout().pipe(takeUntil(host.destroy$)).subscribe({
      next: about => {
        host.aboutVersion = about.version;
        host.aboutForm.setValue({ about: about.about ?? '', showMissions: about.showMissions });
        host.aboutForm.markAsPristine();
        host.changes.markForCheck();
      },
      error: () => { host.aboutLoaded = false; }
    });
  }
  if (!host.messaging) {
    host.messagingSub?.unsubscribe();
    host.messagingSub = host.messagesApi.messaging().pipe(takeUntil(host.destroy$)).subscribe({
      next: settings => {
        host.messaging = settings;
        host.changes.markForCheck();
      },
      error: () => { host.messaging = null; }
    });
  }
  if (!host.noticesOff) {
    host.noticesSub?.unsubscribe();
    host.noticesSub = host.network.notificationSettings().pipe(takeUntil(host.destroy$)).subscribe({
      next: settings => {
        host.noticesOff = settings.off;
        host.noticesEmailed = settings.emailed ?? [];
        host.noticesVersion = settings.version;
      },
      error: () => { host.noticesOff = null; }
    });
  }
  if (!host.restrictions) {
    host.restrictionsSub?.unsubscribe();
    host.restrictionsSub = host.network.restrictions().pipe(takeUntil(host.destroy$)).subscribe({
      next: restrictions => { host.restrictions = restrictions; },
      error: () => { host.restrictions = null; }
    });
  }
  if (host.sentInvitations === null && typeof host.invitationsApi.list === 'function') {
    host.invitationsSub?.unsubscribe();
    host.invitationsSub = host.invitationsApi.list()?.pipe(takeUntil(host.destroy$)).subscribe({
      next: list => {
        host.sentInvitations = list;
        host.changes.markForCheck();
      },
      error: () => { host.sentInvitations = []; }
    });
  }
}

/** Resends a pending network invitation with optimistic-lock version propagation. */
export function runResendNetworkInvitation(host: ProfileNetworkSectionsHost, inv: SentInvitation): void {
  if (host.busyInvitations.has(inv.id)) {
    return;
  }
  host.busyInvitations.add(inv.id);
  const req$ = inv.version !== undefined
    ? host.invitationsApi.resend(inv.id, inv.version)
    : host.invitationsApi.resend(inv.id);
  req$.pipe(finalize(() => {
    host.busyInvitations.delete(inv.id);
    host.changes.markForCheck();
  }), takeUntil(host.destroy$)).subscribe({
    next: updated => {
      host.sentInvitations = (host.sentInvitations ?? []).map(item => item.id === inv.id ? updated : item);
      host.notifications.success('network.invite.resent');
    },
    error: (error: HttpErrorResponse) => {
      if (error.status === 409) {
        host.notifications.error('errors.recordChangedMeanwhile');
        host.invitationsSub?.unsubscribe();
        host.invitationsSub = host.invitationsApi.list()?.pipe(takeUntil(host.destroy$)).subscribe({
          next: list => {
            host.sentInvitations = list;
            host.changes.markForCheck();
          },
          error: () => undefined
        });
        return;
      }
      host.notifications.error(error.status === 429 ? 'network.invite.tooMany' : 'network.invite.error');
    }
  });
}

/** Confirms and cancels a pending network invitation. */
export function runCancelNetworkInvitation(host: ProfileNetworkSectionsHost, inv: SentInvitation): void {
  if (host.busyInvitations.has(inv.id)) {
    return;
  }
  host.confirm.confirm({
    messageKey: 'network.invite.cancelConfirm',
    confirmKey: 'common.cancel',
    danger: true
  }).pipe(takeUntil(host.destroy$)).subscribe(confirmed => {
    if (!confirmed || host.busyInvitations.has(inv.id)) {
      return;
    }
    host.busyInvitations.add(inv.id);
    host.changes.markForCheck();
    host.invitationsApi.cancel(inv.id).pipe(finalize(() => {
      host.busyInvitations.delete(inv.id);
      host.changes.markForCheck();
    }), takeUntil(host.destroy$)).subscribe({
      next: () => {
        host.sentInvitations = (host.sentInvitations ?? []).filter(item => item.id !== inv.id);
        host.notifications.success('network.invite.cancelled');
      },
      error: () => host.notifications.error('network.invite.error')
    });
  });
}
