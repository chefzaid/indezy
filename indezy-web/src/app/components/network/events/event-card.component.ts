import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, EventEmitter, Input, Output, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DatePipe } from '@angular/common';
import { RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { TranslateModule } from '@ngx-translate/core';

import { MeetupAttendance, NetworkMeetup } from '../../../models';
import { NetworkMeetupsService } from '../../../services/network/network-meetups.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { MemberAvatarComponent } from '../avatar/member-avatar.component';
import { countKey } from '../../../shared/utils/count-key';

/**
 * An event as the lists show it: its date, title, time and place (or Online), its tags, who organizes it, how many go,
 * and **Going** / **Interested**, answered at once.
 */
@Component({
  selector: 'app-event-card',
  imports: [DatePipe, RouterLink, MatButtonModule, MatIconModule, TranslateModule, MemberAvatarComponent],
  templateUrl: './event-card.component.html',
  styleUrls: ['./event-card.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class EventCardComponent {
  /** The translation key for a count: its singular for one ({@link countKey}). */
  readonly countKey = countKey;

  private readonly meetups = inject(NetworkMeetupsService);
  private readonly notifications = inject(NotificationService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);

  @Input({ required: true }) meetup!: NetworkMeetup;
  /** A smaller card, for a side column: no tags nor answers. */
  @Input() compact = false;
  /** On the event's own page: the title is the page's h1. */
  @Input() pageTitle = false;
  @Output() readonly changed = new EventEmitter<NetworkMeetup>();
  answering = false;

  /** Answers Going or Interested, or takes the answer back when it is the one given. */
  answer(status: MeetupAttendance): void {
    if (this.answering) {
      return;
    }
    this.answering = true;
    this.meetups.attend(this.meetup.id, this.meetup.mine === status ? null : status).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: meetup => {
        this.answering = false;
        this.meetup = meetup;
        this.changed.emit(meetup);
        this.changes.markForCheck();
      },
      error: () => {
        this.answering = false;
        this.notifications.error('network.events.saveError');
        this.changes.markForCheck();
      }
    });
  }
}
