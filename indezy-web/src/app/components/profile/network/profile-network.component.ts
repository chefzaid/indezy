import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, ChangeDetectorRef, Component, OnDestroy, OnInit, inject, forwardRef } from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { HttpErrorResponse } from '@angular/common/http';
import { RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatSelectModule } from '@angular/material/select';
import { MatSlideToggleModule } from '@angular/material/slide-toggle';
import { MatButtonToggleModule } from '@angular/material/button-toggle';
import { TranslateModule } from '@ngx-translate/core';
import { EMPTY, Subject, Subscription, catchError, debounceTime, distinctUntilChanged, filter, finalize, switchMap, takeUntil } from 'rxjs';
import { UNSAVED_PART } from '../../../shared/guards/unsaved-changes.guard';


import { HANDLE_PATTERN, MemberCard, MessagingSettings, NetworkAvailability, NetworkFields, NetworkMembership, NetworkNotificationType,
  NetworkRestrictions, SentInvitation } from '../../../models';
import { NetworkService } from '../../../services/network/network.service';
import { NetworkInvitationsService } from '../../../services/network/network-invitations.service';
import { NetworkMessagesService } from '../../../services/network/network-messages.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { LoadFailedComponent } from '../../../shared/components/load-failed/load-failed.component';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { ProfileFollowRequestsComponent } from './follow-requests/profile-follow-requests.component';
import { MemberCardComponent } from '../../network/member-card/member-card.component';

/** Why the registry did not verify the member, in the interface language. */
export function verificationErrorKey(error: HttpErrorResponse): string {
  const message: unknown = error.error?.message;
  if (error.status === 409 && typeof message === 'string') {
    if (message.startsWith('Add your SIRET')) {
      return 'profile.network.verifyErrors.noSiret';
    }
    if (message.startsWith('The registry has no active establishment')) {
      return 'profile.network.verifyErrors.notActive';
    }
    if (message.startsWith('The registry names someone else')) {
      return 'profile.network.verifyErrors.someoneElse';
    }
  }
  return error.status === 503 ? 'profile.network.verifyErrors.unavailable' : 'profile.network.saveError';
}

/** The card's fields, in the order the tab lists them. */
export const CARD_FIELDS: (keyof NetworkFields)[] = ['photo', 'headline', 'stack', 'location', 'availability', 'languages', 'remote'];

/**
 * Profile → Network: joining the member network with a handle no other member holds, choosing what the member card
 * shows, and leaving, which hides the card at once.
 */
/** Where a kind of notification goes. */
export type NoticeChannel = 'OFF' | 'APP' | 'EMAIL';

@Component({
  selector: 'app-profile-network',
  providers: [{ provide: UNSAVED_PART, useExisting: forwardRef(() => ProfileNetworkComponent) }],
  imports: [DatePipe, ReactiveFormsModule, RouterLink, MatButtonModule, MatFormFieldModule, MatIconModule, MatInputModule, MatProgressSpinnerModule, MatSelectModule, MatSlideToggleModule, MatButtonToggleModule, TranslateModule,
    LoadFailedComponent, MemberCardComponent, ProfileFollowRequestsComponent],
  templateUrl: './profile-network.component.html',
  styleUrls: ['./profile-network.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class ProfileNetworkComponent implements OnInit, OnDestroy {
  private readonly network = inject(NetworkService);
  private readonly invitationsApi = inject(NetworkInvitationsService);
  private readonly messagesApi = inject(NetworkMessagesService);
  private readonly notifications = inject(NotificationService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroy$ = new Subject<void>();
  private loadSub?: Subscription;
  private aboutSub?: Subscription;
  private readonly fb = inject(FormBuilder).nonNullable;

  readonly fieldNames = CARD_FIELDS;
  readonly restrictionKinds = ['muted', 'blocked'] as const;
  readonly form = this.fb.group({
    handle: ['', [Validators.required, Validators.pattern(HANDLE_PATTERN)]],
    fields: this.fb.group({ photo: true, headline: true, stack: true, location: true, availability: true, languages: true, remote: false }),
    availability: this.fb.group({ mode: 'AUTO' as NetworkAvailability, date: '' })
  });
  readonly modes: NetworkAvailability[] = ['AUTO', 'AVAILABLE', 'ON_MISSION', 'LISTENING'];
  /** The About section shown on the member's page, and whether their won missions are listed there. */
  readonly aboutForm = this.fb.group({ about: ['', Validators.maxLength(1000)], showMissions: false });
  private aboutLoaded = false;
  private aboutVersion?: number;
  isSavingAbout = false;

  /** Saves the About section and whether the won missions show. */
  /** Whether leaving would lose a change to the About section, not saved. */
  hasUnsavedChanges(): boolean {
    return this.aboutForm.dirty;
  }

  saveAbout(): void {
    if (this.aboutForm.invalid || this.isSavingAbout) {
      return;
    }
    this.isSavingAbout = true;
    const raw = this.aboutForm.getRawValue();
    const version = this.resolveMemberVersion(this.aboutVersion);
    const payload = version !== undefined ? { ...raw, version } : raw;
    this.network.saveAbout(payload).pipe(takeUntil(this.destroy$)).subscribe({
      next: about => {
        this.isSavingAbout = false;
        this.aboutVersion = about.version;
        this.aboutForm.setValue({ about: about.about ?? '', showMissions: about.showMissions });
        this.aboutForm.markAsPristine();
        this.notifications.success('profile.network.aboutSaved');
        this.changes.markForCheck();
      },
      error: (error: unknown) => {
        this.isSavingAbout = false;
        if (error instanceof HttpErrorResponse && error.status === 409) {
          this.notifications.errorWithAction('errors.recordChangedMeanwhile', 'common.reload', 8000)
            .pipe(takeUntil(this.destroy$))
            .subscribe(() => this.reloadAbout(true));
        } else {
          this.notifications.error('profile.network.saveError');
        }
        this.changes.markForCheck();
      }
    });
  }

  /** Refreshes the cached NetworkMember @Version for About (or reloads About fields after a 409). */
  private reloadAbout(resetForm = false): void {
    this.aboutSub?.unsubscribe();
    this.aboutSub = this.network.myAbout(true).pipe(takeUntil(this.destroy$)).subscribe({
      next: about => {
        this.aboutVersion = about.version;
        if (resetForm) {
          this.aboutForm.setValue({ about: about.about ?? '', showMissions: about.showMissions });
          this.aboutForm.markAsPristine();
        }
        this.changes.markForCheck();
      },
      error: () => undefined
    });
  }

  private resolveMemberVersion(localFallback?: number): number | undefined {
    const fallback = localFallback ?? this.membership?.version ?? this.messaging?.version ?? this.noticesVersion ?? this.aboutVersion;
    return this.network.resolveMemberVersion ? this.network.resolveMemberVersion(fallback) : fallback;
  }

  /** Available from a day, or on a mission until one: the modes that name a day. */
  get dated(): boolean {
    const mode = this.form.controls.availability.controls.mode.value;
    return mode === 'AVAILABLE' || mode === 'ON_MISSION';
  }
  membership: NetworkMembership | null = null;
  loading = true;
  loadFailed = false;
  /** The members muted and blocked, to undo either; read once joined. */
  restrictions: NetworkRestrictions | null = null;
  /** Invitations the member emailed to contacts, newest first. */
  sentInvitations: SentInvitation[] | null = null;
  readonly busyInvitations = new Set<number>();
  isSaving = false;
  isVerifying = false;
  readonly savingChannels = new Set<NetworkNotificationType>();
  readonly noticeTypes: NetworkNotificationType[] = ['FOLLOW', 'FOLLOW_REQUEST', 'FOLLOW_ACCEPTED', 'LIKE', 'COMMENT_LIKE',
    'COMMENT', 'REPLY', 'MENTION', 'REPOST', 'COMMUNITY_POST', 'COMMUNITY_REQUEST', 'COMMUNITY_ACCEPTED', 'COMMUNITY_MODERATOR', 'MISSION_MATCH',
    'IDEA_STATUS', 'MEETUP_REMINDER', 'MEETUP_CANCELLED', 'INVITE_JOINED', 'WATCHED_COMPANY_REVIEW'];
  /** The kinds of notification turned off; read once joined. */
  noticesOff: NetworkNotificationType[] | null = null;
  /** The kinds also emailed. */
  noticesEmailed: NetworkNotificationType[] = [];
  private noticesVersion?: number;

  /** How a kind reaches the member: off, in the app, or by email too. */
  channel(type: NetworkNotificationType): NoticeChannel {
    return this.noticesOff!.includes(type) ? 'OFF' : this.noticesEmailed.includes(type) ? 'EMAIL' : 'APP';
  }

  /** Sends a kind of notification nowhere, to the app, or by email too. */
  setChannel(type: NetworkNotificationType, channel: NoticeChannel): void {
    if (this.savingChannels.has(type)) {
      return;
    }
    const off = this.noticesOff!.filter(item => item !== type);
    const emailed = this.noticesEmailed.filter(item => item !== type);
    const nextOff = channel === 'OFF' ? [...off, type] : off;
    const nextEmailed = channel === 'EMAIL' ? [...emailed, type] : emailed;
    const version = this.resolveMemberVersion(this.noticesVersion);
    this.savingChannels.add(type);
    const req$ = version !== undefined
      ? this.network.saveNotificationSettings(nextOff, nextEmailed, version)
      : this.network.saveNotificationSettings(nextOff, nextEmailed);
    req$
      .pipe(
        finalize(() => {
          this.savingChannels.delete(type);
          this.changes.markForCheck();
        }),
        takeUntil(this.destroy$)
      )
      .subscribe({
        next: settings => {
          this.noticesOff = settings.off;
          this.noticesEmailed = settings.emailed ?? [];
          this.noticesVersion = settings.version;
          if (this.aboutLoaded) {
            this.reloadAbout(false);
          }
        },
        error: (error: HttpErrorResponse) => {
          if (error?.status === 409) {
            this.notifications.error('errors.recordChangedMeanwhile');
            this.load();
            return;
          }
          this.notifications.error('profile.network.saveError');
        }
      });
  }

  ngOnInit(): void {
    this.load();
    // A handle another member holds is said so while typing.
    this.form.controls.handle.valueChanges.pipe(
      debounceTime(300), distinctUntilChanged(),
      filter(handle => HANDLE_PATTERN.test(handle) && handle !== this.membership?.handle),
      // Unread, the handle is checked when saved, and the next one typed is asked about again.
      switchMap(handle => this.network.handle(handle).pipe(catchError(() => EMPTY))),
      takeUntil(this.destroy$)
    ).subscribe(answer => {
      if (!answer.available && answer.handle === this.form.controls.handle.value) {
        this.form.controls.handle.setErrors({ taken: true });
        this.form.controls.handle.markAsTouched();
        this.changes.markForCheck();
      }
    });
  }

  load(): void {
    this.loadSub?.unsubscribe();
    this.loading = true;
    this.loadFailed = false;
    this.loadSub = this.network.membership().pipe(takeUntil(this.destroy$)).subscribe({
      next: membership => {
        this.loading = false;
        this.loadFailed = false;
        this.show(membership);
      },
      error: () => {
        this.loading = false;
        this.loadFailed = true;
        this.notifications.error('profile.network.loadError');
        this.changes.markForCheck();
      }
    });
  }

  ngOnDestroy(): void {
    this.destroy$.next();
    this.destroy$.complete();
  }

  /** Joins, or saves the handle and the fields once joined. */
  save(): void {
    if (this.form.invalid || this.isSaving) {
      this.form.markAllAsTouched();
      return;
    }
    const joined = this.membership?.joined === true;
    const { handle, fields, availability } = this.form.getRawValue();
    const availSetting = { mode: availability.mode, date: this.dated && availability.date ? availability.date : null };
    const version = joined ? this.resolveMemberVersion(this.membership?.version) : undefined;
    this.isSaving = true;
    const req$ = version !== undefined
      ? this.network.join(handle, fields, availSetting, version)
      : this.network.join(handle, fields, availSetting);
    req$.pipe(takeUntil(this.destroy$)).subscribe({
      next: membership => {
        this.isSaving = false;
        this.show(membership);
        if (joined && this.aboutLoaded) {
          this.reloadAbout(false);
        }
        this.notifications.success(joined ? 'profile.network.saved' : 'profile.network.joined');
      },
      error: (error: HttpErrorResponse) => {
        this.isSaving = false;
        const msg = String(error.error?.message ?? '');
        if (error.status === 409 && msg.startsWith('The moderators ended')) {
          this.notifications.error('profile.network.banned');
          return;
        }
        if (error.status === 409 && msg.includes('changed meanwhile')) {
          this.notifications.error('errors.recordChangedMeanwhile');
          this.load();
          return;
        }
        if (error.status === 409) {
          this.form.controls.handle.setErrors({ taken: true });
          return;
        }
        this.notifications.error('profile.network.saveError');
      }
    });
  }

  /** Asks the public registry whether the billing SIRET is the member's own business; says why not when it is not. */
  verify(): void {
    if (this.isVerifying) {
      return;
    }
    this.isVerifying = true;
    this.network.verify().pipe(takeUntil(this.destroy$)).subscribe({
      next: membership => {
        this.isVerifying = false;
        this.show(membership);
        if (this.aboutLoaded) {
          this.reloadAbout(false);
        }
        this.notifications.success('profile.network.verifiedDone');
      },
      error: (error: HttpErrorResponse) => {
        this.isVerifying = false;
        this.notifications.error(verificationErrorKey(error));
      }
    });
  }

  leave(): void {
    this.confirm.confirm({ messageKey: 'profile.network.leaveConfirm', confirmKey: 'profile.network.leave', danger: true })
      .pipe(takeUntil(this.destroy$))
      .subscribe(confirmed => {
        if (!confirmed) {
          return;
        }
        this.network.leave().pipe(takeUntil(this.destroy$)).subscribe({
          next: () => {
            this.membership = { ...this.membership!, joined: false, card: null };
            this.notifications.success('profile.network.left');
          },
          error: () => this.notifications.error('profile.network.saveError')
        });
      });
  }

  readonly liftingRestrictions = new Set<string>();

  /** Stops muting or blocking a member listed here. */
  lift(kind: 'muted' | 'blocked', member: MemberCard): void {
    const key = `${kind}:${member.handle}`;
    if (this.liftingRestrictions.has(key)) {
      return;
    }
    this.liftingRestrictions.add(key);
    const request = kind === 'muted' ? this.network.mute(member.handle, false) : this.network.block(member.handle, false);
    request.pipe(finalize(() => this.liftingRestrictions.delete(key)), takeUntil(this.destroy$)).subscribe({
      next: () => {
        this.restrictions = { ...this.restrictions!, [kind]: this.restrictions![kind].filter(item => item.handle !== member.handle) };
        this.notifications.success(kind === 'muted' ? 'network.page.unmutedDone' : 'network.page.unblockedDone');
      },
      error: () => this.notifications.error('profile.network.saveError')
    });
  }

  /** Whether the member shows and sees read receipts and who is typing; read once joined. */
  messaging: MessagingSettings | null = null;
  /** The messaging settings being saved: each switch waits for its answer, which changes it alone. */
  readonly savingMessaging = new Set<keyof MessagingSettings>();

  /** Shows or hides read receipts, or who is typing, both ways. */
  setMessaging(key: keyof MessagingSettings, on: boolean): void {
    if (this.savingMessaging.has(key)) {
      return;
    }
    this.savingMessaging.add(key);
    const version = this.resolveMemberVersion(this.messaging?.version);
    const payload: Partial<MessagingSettings> = version !== undefined ? { [key]: on, version } : { [key]: on };
    this.messagesApi.saveMessaging(payload).pipe(
      finalize(() => {
        this.savingMessaging.delete(key);
        this.changes.markForCheck();
      }),
      takeUntil(this.destroy$)
    ).subscribe({
      next: settings => {
        // This switch only: another one's answer may come after it.
        this.messaging = this.messaging
          ? { ...this.messaging, [key]: settings[key], ...(settings.version !== undefined ? { version: settings.version } : {}) }
          : settings;
        this.changes.markForCheck();
      },
      error: (error: HttpErrorResponse) => {
        this.messaging = this.messaging ? { ...this.messaging } : null;
        if (error?.status === 409) {
          this.notifications.error('errors.recordChangedMeanwhile');
          this.load();
          return;
        }
        this.notifications.error('profile.network.saveError');
        this.changes.markForCheck();
      }
    });
  }

  private show(membership: NetworkMembership): void {
    if (membership.joined && !this.aboutLoaded) {
      this.aboutLoaded = true;
      this.network.myAbout().pipe(takeUntil(this.destroy$)).subscribe({
        next: about => {
          this.aboutVersion = about.version;
          this.aboutForm.setValue({ about: about.about ?? '', showMissions: about.showMissions });
          this.aboutForm.markAsPristine();
          this.changes.markForCheck();
        },
        error: () => this.aboutLoaded = false
      });
    }
    if (membership.joined && !this.messaging) {
      this.messagesApi.messaging().pipe(takeUntil(this.destroy$)).subscribe({
        next: settings => {
          this.messaging = settings;
          this.changes.markForCheck();
        },
        error: () => this.messaging = null
      });
    }
    if (membership.joined && !this.noticesOff) {
      this.network.notificationSettings().pipe(takeUntil(this.destroy$)).subscribe({
        next: settings => {
          this.noticesOff = settings.off;
          this.noticesEmailed = settings.emailed ?? [];
          this.noticesVersion = settings.version;
        },
        error: () => this.noticesOff = null
      });
    }
    if (membership.joined && !this.restrictions) {
      this.network.restrictions().pipe(takeUntil(this.destroy$)).subscribe({
        next: restrictions => this.restrictions = restrictions,
        error: () => this.restrictions = null
      });
    }
    if (membership.joined && this.sentInvitations === null && typeof this.invitationsApi.list === 'function') {
      this.invitationsApi.list()?.pipe(takeUntil(this.destroy$)).subscribe({
        next: list => {
          this.sentInvitations = list;
          this.changes.markForCheck();
        },
        error: () => this.sentInvitations = []
      });
    }
    this.membership = membership;
    this.form.setValue({ handle: membership.handle, fields: membership.fields,
      availability: { mode: membership.availability?.mode ?? 'AUTO', date: membership.availability?.date ?? '' } }, { emitEvent: false });
    this.changes.markForCheck();
  }

  resendInvitation(inv: SentInvitation): void {
    if (this.busyInvitations.has(inv.id)) {
      return;
    }
    this.busyInvitations.add(inv.id);
    const req$ = inv.version !== undefined
      ? this.invitationsApi.resend(inv.id, inv.version)
      : this.invitationsApi.resend(inv.id);
    req$.pipe(finalize(() => {
      this.busyInvitations.delete(inv.id);
      this.changes.markForCheck();
    }), takeUntil(this.destroy$)).subscribe({
      next: updated => {
        this.sentInvitations = (this.sentInvitations ?? []).map(item => item.id === inv.id ? updated : item);
        this.notifications.success('network.invite.resent');
      },
      error: (error: HttpErrorResponse) => {
        if (error.status === 409) {
          this.notifications.error('errors.recordChangedMeanwhile');
          this.invitationsApi.list()?.pipe(takeUntil(this.destroy$)).subscribe({
            next: list => {
              this.sentInvitations = list;
              this.changes.markForCheck();
            },
            error: () => undefined
          });
          return;
        }
        this.notifications.error(error.status === 429 ? 'network.invite.tooMany' : 'network.invite.error');
      }
    });
  }

  cancelInvitation(inv: SentInvitation): void {
    if (this.busyInvitations.has(inv.id)) {
      return;
    }
    this.confirm.confirm({
      messageKey: 'network.invite.cancelConfirm',
      confirmKey: 'common.cancel',
      danger: true
    }).pipe(takeUntil(this.destroy$)).subscribe(confirmed => {
      if (!confirmed || this.busyInvitations.has(inv.id)) {
        return;
      }
      this.busyInvitations.add(inv.id);
      this.changes.markForCheck();
      this.invitationsApi.cancel(inv.id).pipe(finalize(() => {
        this.busyInvitations.delete(inv.id);
        this.changes.markForCheck();
      }), takeUntil(this.destroy$)).subscribe({
        next: () => {
          this.sentInvitations = (this.sentInvitations ?? []).filter(item => item.id !== inv.id);
          this.notifications.success('network.invite.cancelled');
        },
        error: () => this.notifications.error('network.invite.error')
      });
    });
  }
}
