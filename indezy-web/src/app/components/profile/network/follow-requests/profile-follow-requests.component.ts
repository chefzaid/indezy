import { ChangeDetectionStrategy, Component, DestroyRef, EventEmitter, Input, OnChanges, OnInit, Output, SimpleChanges, inject } from '@angular/core';
import { HttpErrorResponse } from '@angular/common/http';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatSlideToggleModule } from '@angular/material/slide-toggle';
import { TranslateModule } from '@ngx-translate/core';
import { Subscription, finalize } from 'rxjs';

import { MemberCard, NetworkMembership } from '../../../../models';
import { NetworkService } from '../../../../services/network/network.service';
import { NotificationService } from '../../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../../shared/services/confirm-dialog.service';

/**
 * Profile → Network: whether the member's card is private (following then asks them, and only their followers read their
 * posts), and the requests to follow waiting for their answer.
 */
@Component({
  selector: 'app-profile-follow-requests',
  imports: [RouterLink, MatButtonModule, MatSlideToggleModule, TranslateModule],
  templateUrl: './profile-follow-requests.component.html',
  styleUrls: ['../profile-network.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class ProfileFollowRequestsComponent implements OnInit, OnChanges {
  private readonly network = inject(NetworkService);
  private readonly notifications = inject(NotificationService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly destroyRef = inject(DestroyRef);
  private loadSub?: Subscription;
  private refreshMembershipSub?: Subscription;

  @Input({ required: true }) membership!: NetworkMembership;
  /** The membership once the card turned private or public. */
  @Output() readonly changed = new EventEmitter<NetworkMembership>();

  requests: MemberCard[] = [];
  saving = false;
  readonly answering = new Set<string>();

  ngOnInit(): void {
    this.loadRequests();
  }

  ngOnChanges(changes: SimpleChanges): void {
    if (changes['membership'] && !changes['membership'].firstChange) {
      this.loadRequests();
    }
  }

  private loadRequests(): void {
    this.loadSub?.unsubscribe();
    this.loadSub = this.network.followRequests().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: requests => this.requests = requests,
      error: () => this.requests = []
    });
  }

  /** Suggests members found among the workspace's contacts (and one to them), or no longer. */
  setContactSuggestions(on: boolean): void {
    if (this.saving) {
      return;
    }
    this.saving = true;
    const version = this.resolveMemberVersion();
    const req$ = version !== undefined
      ? this.network.setContactSuggestions(on, version)
      : this.network.setContactSuggestions(on);
    req$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: membership => {
        this.saving = false;
        this.changed.emit(membership);
        this.notifications.success('profile.privacy.saved');
      },
      error: (error: unknown) => this.handleToggleError(error)
    });
  }

  /** Suggests members who went through the same ESNs, or no longer. */
  setEsnSuggestions(on: boolean): void {
    if (this.saving) {
      return;
    }
    this.saving = true;
    const version = this.resolveMemberVersion();
    const req$ = version !== undefined
      ? this.network.setEsnSuggestions(on, version)
      : this.network.setEsnSuggestions(on);
    req$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: membership => {
        this.saving = false;
        this.changed.emit(membership);
        this.notifications.success(on ? 'profile.network.esnOn' : 'profile.network.esnOff');
      },
      error: (error: unknown) => this.handleToggleError(error)
    });
  }

  /** Turns the card private, or public again: the requests waiting are then approved. */
  setPrivate(privateCard: boolean): void {
    if (this.saving) {
      return;
    }
    this.saving = true;
    const version = this.resolveMemberVersion();
    const req$ = version !== undefined
      ? this.network.setPrivate(privateCard, version)
      : this.network.setPrivate(privateCard);
    req$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: membership => {
        this.saving = false;
        if (!privateCard) {
          this.requests = [];
        }
        this.changed.emit(membership);
        this.notifications.success(privateCard ? 'profile.network.privateOn' : 'profile.network.privateOff');
      },
      error: (error: unknown) => this.handleToggleError(error)
    });
  }

  private resolveMemberVersion(): number | undefined {
    return this.network.resolveMemberVersion
      ? this.network.resolveMemberVersion(this.membership?.version)
      : this.membership?.version;
  }

  private handleToggleError(error: unknown): void {
    this.saving = false;
    if (error instanceof HttpErrorResponse && error.status === 409) {
      this.notifications.error('errors.recordChangedMeanwhile');
      this.refreshMembershipSub?.unsubscribe();
      this.refreshMembershipSub = this.network.membership().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: fresh => this.changed.emit(fresh),
        error: () => undefined
      });
    } else {
      this.notifications.error('profile.network.saveError');
    }
  }

  answer(member: MemberCard, approve: boolean): void {
    if (this.answering.has(member.handle)) {
      return;
    }
    const run = (): void => {
      if (this.answering.has(member.handle)) {
        return;
      }
      this.answering.add(member.handle);
      this.network.answerFollowRequest(member.handle, approve).pipe(
        finalize(() => this.answering.delete(member.handle)),
        takeUntilDestroyed(this.destroyRef)
      ).subscribe({
        next: requests => {
          this.requests = requests;
          this.notifications.success(approve ? 'profile.network.requestApproved' : 'profile.network.requestDeclined');
        },
        error: (error: unknown) => {
          if (error instanceof HttpErrorResponse && error.status === 409) {
            this.notifications.error('errors.recordChangedMeanwhile');
            this.loadRequests();
          } else {
            this.notifications.error('profile.network.saveError');
          }
        }
      });
    };
    if (!approve) {
      this.confirm.confirm({
        messageKey: 'profile.network.declineRequestConfirm',
        messageParams: { name: `${member.firstName} ${member.lastName}` },
        confirmKey: 'profile.network.decline',
        danger: true
      }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
        if (confirmed) {
          run();
        }
      });
      return;
    }
    run();
  }
}
