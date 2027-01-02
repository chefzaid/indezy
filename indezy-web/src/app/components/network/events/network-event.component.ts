import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, OnInit, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DatePipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { FormControl, ReactiveFormsModule, Validators } from '@angular/forms';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule } from '@ngx-translate/core';
import { EMPTY, Subscription, catchError, map, switchMap } from 'rxjs';

import { MeetupAttendees, MeetupComment, NetworkMeetup, NewMeetup } from '../../../models';
import { NetworkMeetupsService } from '../../../services/network/network-meetups.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { LoadFailedComponent } from '../../../shared/components/load-failed/load-failed.component';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { saveBlob } from '../../../shared/utils/download-file';
import { externalUrl } from '../../../shared/utils/external-url';
import { MemberAvatarComponent } from '../avatar/member-avatar.component';
import { NetworkMeCardComponent } from '../me-card/network-me-card.component';
import { NetworkNavComponent } from '../nav/network-nav.component';
import { NetworkSideComponent } from '../side/network-side.component';
import { EventCardComponent } from './event-card.component';
import { EventFormComponent } from './event-form.component';
import { TranslatedTitleStrategy } from '../../../shared/services/translated-title.strategy';

/**
 * An event's page (`/network/events/:id`): its card, description and link, who goes and who is interested, **Add to my
 * calendar** (an .ics file), discussion comments, and for its organizer (or an administrator) **Edit** and **Cancel the event**.
 */
@Component({
  selector: 'app-network-event',
  imports: [DatePipe, ReactiveFormsModule, RouterLink, MatButtonModule, MatFormFieldModule, MatIconModule, MatInputModule, MatProgressSpinnerModule, TranslateModule, LoadFailedComponent, MemberAvatarComponent, NetworkMeCardComponent, NetworkNavComponent,
    NetworkSideComponent, EventCardComponent, EventFormComponent],
  templateUrl: './network-event.component.html',
  styleUrls: ['./network-event.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class NetworkEventComponent implements OnInit {
  /** Names the browser tab after what the page shows. */
  private readonly pageTitle = inject(TranslatedTitleStrategy);
  private readonly meetups = inject(NetworkMeetupsService);
  private readonly notifications = inject(NotificationService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly route = inject(ActivatedRoute);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);

  readonly externalUrl = externalUrl;
  meetup: NetworkMeetup | null = null;
  attendees: MeetupAttendees | null = null;
  comments: MeetupComment[] = [];
  readonly commentText = new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(1500)] });
  postingComment = false;
  missing = false;
  loadFailed = false;
  editing = false;
  saving = false;
  private currentId: number | null = null;
  private attendeesSub?: Subscription;
  private commentsSub?: Subscription;

  ngOnInit(): void {
    this.route.paramMap.pipe(
      map(params => Number(params.get('id'))),
      switchMap(id => {
        this.currentId = id;
        this.attendeesSub?.unsubscribe();
        this.commentsSub?.unsubscribe();
        this.attendees = null;
        this.comments = [];
        this.meetup = null;
        this.missing = false;
        this.loadFailed = false;
        return this.meetups.get(id).pipe(
          catchError((error: HttpErrorResponse) => {
            this.missing = error.status === 404;
            this.loadFailed = !this.missing;
            if (!this.missing) {
              this.notifications.error('network.events.loadError');
            }
            this.changes.markForCheck();
            return EMPTY;
          })
        );
      }),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe(meetup => {
      this.meetup = meetup;
      this.pageTitle.nameCurrentPage(meetup.title);
      this.missing = false;
      this.loadFailed = false;
      this.loadAttendees();
      this.loadComments();
      this.changes.markForCheck();
    });
  }

  reload(): void {
    if (this.currentId === null) {
      return;
    }
    this.reloadSub?.unsubscribe();
    this.meetup = null;
    this.missing = false;
    this.loadFailed = false;
    this.changes.markForCheck();
    this.reloadSub = this.meetups.get(this.currentId).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: meetup => {
        this.meetup = meetup;
        this.pageTitle.nameCurrentPage(meetup.title);
        this.loadAttendees();
        this.loadComments();
        this.changes.markForCheck();
      },
      error: (error: HttpErrorResponse) => {
        this.missing = error.status === 404;
        this.loadFailed = !this.missing;
        if (!this.missing) {
          this.notifications.error('network.events.loadError');
        }
        this.changes.markForCheck();
      }
    });
  }

  private reloadSub?: import('rxjs').Subscription;

  private loadAttendees(): void {
    const id = this.meetup?.id;
    if (!id) {
      return;
    }
    this.attendeesSub?.unsubscribe();
    this.attendeesSub = this.meetups.attendees(id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: attendees => {
        this.attendees = attendees;
        this.changes.markForCheck();
      },
      error: () => undefined
    });
  }

  private loadComments(): void {
    const id = this.meetup?.id;
    if (!id || typeof this.meetups.comments !== 'function') {
      return;
    }
    this.commentsSub?.unsubscribe();
    this.commentsSub = this.meetups.comments(id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: comments => {
        this.comments = comments;
        this.changes.markForCheck();
      },
      error: () => undefined
    });
  }

  addComment(): void {
    const id = this.meetup?.id;
    const text = this.commentText.value.trim();
    if (!id || !text || this.commentText.invalid || this.postingComment) {
      return;
    }
    this.postingComment = true;
    this.meetups.addComment(id, text).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: comment => {
        this.postingComment = false;
        this.commentText.reset();
        this.comments = [...this.comments, comment];
        this.changes.markForCheck();
      },
      error: () => {
        this.postingComment = false;
        this.notifications.error('network.events.saveError');
        this.changes.markForCheck();
      }
    });
  }

  readonly deletingCommentIds = new Set<number>();
  cancelling = false;

  deleteComment(comment: MeetupComment): void {
    const id = this.meetup?.id;
    if (!id || this.deletingCommentIds.has(comment.id)) {
      return;
    }
    this.confirm.confirm({
      messageKey: 'network.events.deleteCommentConfirm',
      confirmKey: 'common.delete',
      danger: true
    }).pipe(switchMap(confirmed => {
      if (!confirmed || this.deletingCommentIds.has(comment.id)) {
        return EMPTY;
      }
      this.deletingCommentIds.add(comment.id);
      return this.meetups.deleteComment(id, comment.id);
    }), takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.deletingCommentIds.delete(comment.id);
        this.comments = this.comments.filter(item => item.id !== comment.id);
        this.changes.markForCheck();
      },
      error: () => {
        this.deletingCommentIds.delete(comment.id);
        this.notifications.error('common.deleteError');
      }
    });
  }

  /** An answer given: the counts and who goes follow it. */
  changed(meetup: NetworkMeetup): void {
    this.meetup = meetup;
    this.loadAttendees();
  }

  /** Downloads the event as an .ics file, for any calendar. */
  addToCalendar(): void {
    const meetup = this.meetup!;
    this.meetups.ics(meetup.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: blob => saveBlob(blob, `indezy-event-${meetup.id}.ics`),
      error: () => this.notifications.error('network.events.icsError')
    });
  }

  save(details: NewMeetup): void {
    if (this.saving) {
      return;
    }
    this.saving = true;
    const payload = this.meetup?.version !== undefined ? { ...details, version: this.meetup.version } : details;
    this.meetups.update(this.meetup!.id, payload).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: meetup => {
        this.saving = false;
        this.editing = false;
        this.meetup = meetup;
        this.notifications.success('network.events.saved');
        this.changes.markForCheck();
      },
      error: (error: HttpErrorResponse) => {
        this.saving = false;
        if (error.status === 409) {
          this.editing = false;
          this.notifications.error('errors.recordChangedMeanwhile');
          this.reload();
        } else {
          this.notifications.error(error.status === 400 ? 'network.events.invalid' : 'network.events.saveError');
        }
        this.changes.markForCheck();
      }
    });
  }

  /** Cancels the event once confirmed; those who answered are told. */
  cancel(): void {
    if (this.cancelling) {
      return;
    }
    this.confirm.confirm({ messageKey: 'network.events.cancelConfirm', confirmKey: 'network.events.cancelEvent', danger: true })
      .pipe(switchMap(confirmed => {
        if (!confirmed || this.cancelling) {
          return EMPTY;
        }
        this.cancelling = true;
        this.changes.markForCheck();
        return this.meetup!.version !== undefined
          ? this.meetups.cancel(this.meetup!.id, this.meetup!.version)
          : this.meetups.cancel(this.meetup!.id);
      }), takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: meetup => {
          this.cancelling = false;
          this.meetup = meetup;
          this.notifications.success('network.events.cancelledDone');
          this.changes.markForCheck();
        },
        error: (err: HttpErrorResponse) => {
          this.cancelling = false;
          if (err.status === 409) {
            this.notifications.error('errors.recordChangedMeanwhile');
            this.reload();
          } else {
            this.notifications.error('network.events.saveError');
            this.changes.markForCheck();
          }
        }
      });
  }
}
