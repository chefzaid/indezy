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
import { EMPTY, Subject, Subscription, catchError, debounceTime, distinctUntilChanged, filter, switchMap, takeUntil } from 'rxjs';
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
import {
  ProfileNetworkSectionsHost,
  loadJoinedNetworkSections,
  runCancelNetworkInvitation,
  runLiftNetworkRestriction,
  runReloadNetworkAbout,
  runResendNetworkInvitation,
  runSaveNetworkAbout,
  runSetNetworkMessaging,
  runSetNetworkNotificationChannel
} from './profile-network-sections.helper';

/** Why the registry did not verify the member, in the interface language. */
export function verificationErrorKey(error: HttpErrorResponse): string {
  const message: unknown = error.error?.message;
  if (error.status === 409 && typeof message === 'string') {
    if (message.includes('changed meanwhile')) {
      return 'errors.recordChangedMeanwhile';
    }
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
  private messagingSub?: Subscription;
  private noticesSub?: Subscription;
  private restrictionsSub?: Subscription;
  private invitationsSub?: Subscription;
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

  private sectionsHost(): ProfileNetworkSectionsHost {
    const component = this;
    return {
      network: this.network,
      invitationsApi: this.invitationsApi,
      messagesApi: this.messagesApi,
      notifications: this.notifications,
      confirm: this.confirm,
      changes: this.changes,
      destroy$: this.destroy$,
      aboutForm: this.aboutForm,
      savingChannels: this.savingChannels,
      savingMessaging: this.savingMessaging,
      liftingRestrictions: this.liftingRestrictions,
      busyInvitations: this.busyInvitations,
      get savingMemberSetting(): boolean { return component.savingMemberSetting; },
      set savingMemberSetting(value: boolean) { component.savingMemberSetting = value; },
      get aboutLoaded(): boolean { return component.aboutLoaded; },
      set aboutLoaded(value: boolean) { component.aboutLoaded = value; },
      get aboutVersion(): number | undefined { return component.aboutVersion; },
      set aboutVersion(value: number | undefined) { component.aboutVersion = value; },
      get isSavingAbout(): boolean { return component.isSavingAbout; },
      set isSavingAbout(value: boolean) { component.isSavingAbout = value; },
      get aboutSub(): Subscription | undefined { return component.aboutSub; },
      set aboutSub(value: Subscription | undefined) { component.aboutSub = value; },
      get messagingSub(): Subscription | undefined { return component.messagingSub; },
      set messagingSub(value: Subscription | undefined) { component.messagingSub = value; },
      get noticesSub(): Subscription | undefined { return component.noticesSub; },
      set noticesSub(value: Subscription | undefined) { component.noticesSub = value; },
      get restrictionsSub(): Subscription | undefined { return component.restrictionsSub; },
      set restrictionsSub(value: Subscription | undefined) { component.restrictionsSub = value; },
      get invitationsSub(): Subscription | undefined { return component.invitationsSub; },
      set invitationsSub(value: Subscription | undefined) { component.invitationsSub = value; },
      get noticesOff(): NetworkNotificationType[] | null { return component.noticesOff; },
      set noticesOff(value: NetworkNotificationType[] | null) { component.noticesOff = value; },
      get noticesEmailed(): NetworkNotificationType[] { return component.noticesEmailed; },
      set noticesEmailed(value: NetworkNotificationType[]) { component.noticesEmailed = value; },
      get noticesVersion(): number | undefined { return component.noticesVersion; },
      set noticesVersion(value: number | undefined) { component.noticesVersion = value; },
      get messaging(): MessagingSettings | null { return component.messaging; },
      set messaging(value: MessagingSettings | null) { component.messaging = value; },
      get restrictions(): NetworkRestrictions | null { return component.restrictions; },
      set restrictions(value: NetworkRestrictions | null) { component.restrictions = value; },
      get sentInvitations(): SentInvitation[] | null { return component.sentInvitations; },
      set sentInvitations(value: SentInvitation[] | null) { component.sentInvitations = value; },
      resolveMemberVersion: fallback => this.resolveMemberVersion(fallback),
      reloadMembership: () => this.load()
    };
  }

  saveAbout(): void {
    runSaveNetworkAbout(this.sectionsHost());
  }

  /** Refreshes the cached NetworkMember @Version for About (or reloads About fields after a 409). */
  private reloadAbout(resetForm = false): void {
    runReloadNetworkAbout(this.sectionsHost(), resetForm);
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
  savingMemberSetting = false;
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
    runSetNetworkNotificationChannel(this.sectionsHost(), type, channel);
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

  isLeaving = false;

  /** Asks the public registry whether the billing SIRET is the member's own business; says why not when it is not. */
  verify(): void {
    if (this.isVerifying) {
      return;
    }
    this.isVerifying = true;
    this.network.verify(this.membership?.version).pipe(takeUntil(this.destroy$)).subscribe({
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
        const key = verificationErrorKey(error);
        this.notifications.error(key);
        if (key === 'errors.recordChangedMeanwhile') {
          this.load();
        }
      }
    });
  }

  leave(): void {
    if (this.isLeaving) {
      return;
    }
    this.confirm.confirm({ messageKey: 'profile.network.leaveConfirm', confirmKey: 'profile.network.leave', danger: true })
      .pipe(takeUntil(this.destroy$))
      .subscribe(confirmed => {
        if (!confirmed || this.isLeaving) {
          return;
        }
        this.isLeaving = true;
        this.network.leave(this.membership?.version).pipe(takeUntil(this.destroy$)).subscribe({
          next: () => {
            this.isLeaving = false;
            this.membership = { ...this.membership!, joined: false, card: null };
            this.notifications.success('profile.network.left');
          },
          error: (error: HttpErrorResponse) => {
            this.isLeaving = false;
            if (error.status === 409) {
              this.notifications.error('errors.recordChangedMeanwhile');
              this.load();
              return;
            }
            this.notifications.error('profile.network.saveError');
          }
        });
      });
  }

  readonly liftingRestrictions = new Set<string>();

  /** Stops muting or blocking a member listed here. */
  lift(kind: 'muted' | 'blocked', member: MemberCard): void {
    runLiftNetworkRestriction(this.sectionsHost(), kind, member);
  }

  /** Whether the member shows and sees read receipts and who is typing; read once joined. */
  messaging: MessagingSettings | null = null;
  /** The messaging settings being saved: each switch waits for its answer, which changes it alone. */
  readonly savingMessaging = new Set<keyof MessagingSettings>();

  /** Shows or hides read receipts, or who is typing, both ways. */
  setMessaging(key: keyof MessagingSettings, on: boolean): void {
    runSetNetworkMessaging(this.sectionsHost(), key, on);
  }

  private show(membership: NetworkMembership): void {
    loadJoinedNetworkSections(this.sectionsHost(), membership);
    this.membership = membership;
    this.form.setValue({ handle: membership.handle, fields: membership.fields,
      availability: { mode: membership.availability?.mode ?? 'AUTO', date: membership.availability?.date ?? '' } }, { emitEvent: false });
    this.changes.markForCheck();
  }

  resendInvitation(inv: SentInvitation): void {
    runResendNetworkInvitation(this.sectionsHost(), inv);
  }

  cancelInvitation(inv: SentInvitation): void {
    runCancelNetworkInvitation(this.sectionsHost(), inv);
  }
}
