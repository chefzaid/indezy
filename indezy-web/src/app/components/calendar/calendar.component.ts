import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, OnInit, ViewChild, inject } from '@angular/core';
import { DatePipe } from '@angular/common';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router, RouterModule } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatButtonToggleModule } from '@angular/material/button-toggle';
import { MatDialog } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatMenuModule } from '@angular/material/menu';
import { MatProgressBarModule } from '@angular/material/progress-bar';
import { MatSelectModule } from '@angular/material/select';
import { MatTooltipModule } from '@angular/material/tooltip';
import { TranslateModule } from '@ngx-translate/core';
import { Subscription } from 'rxjs';
import { environment } from '../../../environments/environment';
import { CopyService } from '../../shared/services/copy.service';
import { ConfirmDialogService } from '../../shared/services/confirm-dialog.service';
import { saveBlob } from '../../shared/utils/download-file';

import { Booking, InterviewStepDto, STEP_STATUS_COLORS, StepStatus } from '../../models';
import { BookingService } from '../../services/booking/booking.service';
import { BookingConvertRoleDialogComponent, BookingLinkComponent } from './booking-link/booking-link.component';
import { UnavailabilityPanelComponent } from './unavailability-panel/unavailability-panel.component';
import { AuthService } from '../../services/auth/auth.service';
import { InterviewStepService } from '../../services/interview-step/interview-step.service';
import { NotificationService } from '../../services/notification/notification.service';
import { toIsoDate } from '../../shared/locale/app-locale';
import { CalendarDay, UpcomingItem, monthGrid, monthKey, monthOf, upcoming } from './calendar-month';
import { PageHeaderComponent } from '../../shared/components/page-header/page-header.component';
import { LoadFailedComponent } from '../../shared/components/load-failed/load-failed.component';
import { countKey } from '../../shared/utils/count-key';

/** The calendar's two views: the month grid, or the list of what is still to come. */
export type CalendarView = 'month' | 'upcoming';
export type CalendarStatusFilter = 'ALL' | 'BOOKINGS' | StepStatus;

/**
 * A month of every dated interview step across the opportunities, Monday first: each day lists its steps by time,
 * coloured by status, and a picked day lists them in full below the grid. The month is in the address (?month=yyyy-MM).
 * The upcoming view (?view=upcoming) lists the planned steps and booked calls to come, soonest first.
 */
@Component({
  selector: 'app-calendar',
  imports: [PageHeaderComponent, LoadFailedComponent, DatePipe, RouterModule, MatButtonModule, MatButtonToggleModule, MatFormFieldModule, MatIconModule, MatMenuModule, MatProgressBarModule, MatSelectModule, MatTooltipModule, TranslateModule,
    BookingLinkComponent, UnavailabilityPanelComponent],
  templateUrl: './calendar.component.html',
  styleUrls: ['./calendar.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class CalendarComponent implements OnInit {
  /** The translation key for a count: its singular for one ({@link countKey}). */
  readonly countKey = countKey;

  readonly statusColors = STEP_STATUS_COLORS;
  readonly stepStatuses: StepStatus[] = [StepStatus.PLANNED, StepStatus.VALIDATED, StepStatus.WAITING_FEEDBACK, StepStatus.FAILED, StepStatus.CANCELED];
  /** Steps a day shows before "+n" on wide screens. */
  readonly perDay = 3;
  month = monthOf(null);
  view: CalendarView = 'month';
  statusFilter: CalendarStatusFilter = 'ALL';
  weeks: CalendarDay[][] = [];
  upcomingItems: UpcomingItem[] = [];
  selected: CalendarDay | null = null;
  loadFailed = false;
  loading = false;
  converting = new Set<number>();
  readonly todayKey = toIsoDate(new Date())!;
  private steps: InterviewStepDto[] = [];
  private bookings: Booking[] = [];

  @ViewChild(BookingLinkComponent) private bookingLink?: BookingLinkComponent;

  private readonly stepService = inject(InterviewStepService);
  private readonly bookingService = inject(BookingService);
  private readonly authService = inject(AuthService);
  private readonly notificationService = inject(NotificationService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly dialog = inject(MatDialog);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);
  private readonly copier = inject(CopyService);

  ngOnInit(): void {
    this.route.queryParamMap.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(params => {
      this.month = monthOf(params.get('month'));
      this.view = params.get('view') === 'upcoming' ? 'upcoming' : 'month';
      this.layout();
    });
    this.load();
  }

  private stepsFailed = false;
  private bookingsFailed = false;
  private stepsSub?: Subscription;
  private bookingsSub?: Subscription;
  readonly cancellingBookings = new Set<number>();
  private copyingFeed = false;

  load(): void {
    const freelanceId = this.authService.getUser()?.id;
    if (!freelanceId) {
      return;
    }
    this.stepsSub?.unsubscribe();
    this.stepsFailed = false;
    this.bookingsFailed = false;
    this.loadFailed = false;
    this.loading = true;
    this.stepsSub = this.stepService.getByFreelanceIdAndStatus(freelanceId).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: steps => {
        this.steps = steps;
        this.stepsFailed = false;
        this.loadFailed = this.bookingsFailed;
        this.loading = false;
        this.layout();
      },
      error: () => {
        this.stepsFailed = true;
        this.loadFailed = true;
        this.loading = false;
        this.notificationService.error('calendar.loadError');
        this.changes.markForCheck();
      }
    });
    this.loadBookings();
  }

  /** The calls booked through the link, shown with the steps; read again when one is cancelled or converted. */
  loadBookings(): void {
    this.bookingsSub?.unsubscribe();
    this.bookingsSub = this.bookingService.list().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: bookings => {
        this.bookings = bookings;
        this.bookingsFailed = false;
        this.loadFailed = this.stepsFailed;
        this.layout();
      },
      error: () => {
        this.bookingsFailed = true;
        this.loadFailed = true;
        this.notificationService.error('calendar.loadError');
        this.changes.markForCheck();
      }
    });
  }

  /** Shows the month {@code offset} months away from the shown one, or the current month without offset. */
  go(offset?: number): void {
    const month = offset === undefined ? monthOf(null) : new Date(this.month.getFullYear(), this.month.getMonth() + offset, 1);
    void this.router.navigate([], { relativeTo: this.route, queryParams: { month: monthKey(month) }, queryParamsHandling: 'merge' });
  }

  /** Switches between the month grid and the upcoming list, kept in the address with the month. */
  show(view: CalendarView): void {
    void this.router.navigate([], { relativeTo: this.route, queryParams: { view: view === 'upcoming' ? view : null },
      queryParamsHandling: 'merge' });
  }

  setStatusFilter(filter: CalendarStatusFilter): void {
    this.statusFilter = filter;
    this.layout();
  }

  /** The calls that fit in a day's cell after its steps, which come first. */
  callsShown(day: CalendarDay): Booking[] {
    return day.bookings.slice(0, Math.max(0, this.perDay - day.steps.length));
  }

  select(day: CalendarDay): void {
    this.selected = day;
  }

  exportingIcs = false;

  /** Downloads the workspace's dated interview steps and booked calls as an .ics file. */
  exportIcs(): void {
    if (this.exportingIcs) {
      return;
    }
    this.exportingIcs = true;
    this.changes.markForCheck();
    this.bookingService.exportCalendarIcs().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: blob => {
        this.exportingIcs = false;
        saveBlob(blob, 'indezy-calendar.ics');
        this.changes.markForCheck();
      },
      error: () => {
        this.exportingIcs = false;
        this.notificationService.error('calendar.exportError');
        this.changes.markForCheck();
      }
    });
  }

  readonly downloadingStepIds = new Set<number>();
  readonly downloadingBookingIds = new Set<number>();

  /** Downloads a single interview step as an .ics calendar file. */
  downloadStepIcs(step: InterviewStepDto): void {
    if (!step.id || this.downloadingStepIds.has(step.id)) {
      return;
    }
    const stepId = step.id;
    this.downloadingStepIds.add(stepId);
    this.changes.markForCheck();
    this.stepService.downloadIcs(stepId).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: blob => {
        this.downloadingStepIds.delete(stepId);
        saveBlob(blob, `interview-step-${stepId}.ics`);
        this.changes.markForCheck();
      },
      error: () => {
        this.downloadingStepIds.delete(stepId);
        this.notificationService.error('calendar.exportError');
        this.changes.markForCheck();
      }
    });
  }

  /** Downloads a single booked call as an authenticated .ics calendar file. */
  downloadBookingIcs(booking: Booking): void {
    if (this.downloadingBookingIds.has(booking.id)) {
      return;
    }
    this.downloadingBookingIds.add(booking.id);
    this.changes.markForCheck();
    this.bookingService.downloadBookingIcs(booking.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: blob => {
        this.downloadingBookingIds.delete(booking.id);
        saveBlob(blob, `booking-${booking.id}.ics`);
        this.changes.markForCheck();
      },
      error: () => {
        this.downloadingBookingIds.delete(booking.id);
        this.notificationService.error('calendar.exportError');
        this.changes.markForCheck();
      }
    });
  }

  /** Converts a booked call directly from the calendar into a CRM contact (and optionally an opportunity). */
  convertBooking(booking: Booking, createProject: boolean): void {
    if (this.converting.has(booking.id)) {
      return;
    }
    if (createProject) {
      const placeholder = booking.company?.trim() || booking.name;
      this.dialog.open<BookingConvertRoleDialogComponent, { name: string; placeholder: string }, string | undefined>(
        BookingConvertRoleDialogComponent,
        { width: '440px', maxWidth: '95vw', data: { name: booking.name, placeholder } }
      ).afterClosed().pipe(takeUntilDestroyed(this.destroyRef)).subscribe(role => {
        if (role === undefined) {
          return;
        }
        this.runConvertBooking(booking, true, role || null);
      });
      return;
    }
    this.runConvertBooking(booking, false, null);
  }

  private runConvertBooking(booking: Booking, createProject: boolean, projectRole: string | null): void {
    this.converting.add(booking.id);
    const req$ = booking.version !== undefined
      ? this.bookingService.convert(booking.id, createProject, projectRole, booking.version)
      : this.bookingService.convert(booking.id, createProject, projectRole);
    req$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: result => {
        this.converting.delete(booking.id);
        this.bookings = this.bookings.map(item => item.id === booking.id
          ? { ...item, contactId: result.contactId, projectId: result.projectId ?? item.projectId } : item);
        this.notificationService.success(result.projectId ? 'booking.convertedWithProject' : 'booking.convertedContact');
        this.layout();
        this.bookingLink?.reload();
        this.load();
      },
      error: (error: unknown) => {
        this.converting.delete(booking.id);
        if ((error as { status?: number })?.status === 409) {
          this.notificationService.error('errors.recordChangedMeanwhile');
          this.load();
          this.bookingLink?.reload();
        } else {
          this.notificationService.error('booking.convertError');
        }
      }
    });
  }

  /** Cancels a booked call directly from the calendar. */
  cancelBooking(booking: Booking): void {
    if (this.cancellingBookings.has(booking.id)) {
      return;
    }
    this.confirm.confirm({
      titleKey: 'booking.cancelTitle',
      messageKey: 'booking.cancelMessage',
      messageParams: { name: booking.name },
      confirmKey: 'booking.cancelCall',
      danger: true
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (!confirmed || this.cancellingBookings.has(booking.id)) {
        return;
      }
      this.cancellingBookings.add(booking.id);
      const req$ = booking.version !== undefined
        ? this.bookingService.cancel(booking.id, booking.version)
        : this.bookingService.cancel(booking.id);
      req$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: cancelled => {
          this.cancellingBookings.delete(booking.id);
          this.bookings = this.bookings.map(item => item.id === cancelled.id ? cancelled : item);
          this.notificationService.success('booking.cancelled');
          this.layout();
          this.bookingLink?.reload();
        },
        error: (error: unknown) => {
          this.cancellingBookings.delete(booking.id);
          if ((error as { status?: number })?.status === 409) {
            this.notificationService.error('errors.recordChangedMeanwhile');
            this.load();
            this.bookingLink?.reload();
          } else {
            this.notificationService.error('booking.saveError');
          }
        }
      });
    });
  }

  private feedVersion?: number;

  /** Copies the private subscribable .ics feed URL for external calendar apps (confirming before token rotation). */
  copyFeedUrl(renew = false): void {
    if (this.copyingFeed) {
      return;
    }
    const run = (): void => {
      if (this.copyingFeed) {
        return;
      }
      this.copyingFeed = true;
      const request = renew
        ? (this.feedVersion !== undefined ? this.bookingService.renewCalendarFeedToken(this.feedVersion) : this.bookingService.renewCalendarFeedToken())
        : this.bookingService.calendarFeedToken();
      request.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: ({ token, version }) => {
          this.copyingFeed = false;
          if (version !== undefined) {
            this.feedVersion = version;
          }
          const base = environment.apiUrl.startsWith('http') ? environment.apiUrl : `${globalThis.location.origin}${environment.apiUrl}`;
          this.copier.copy(`${base}/public/calendar/${encodeURIComponent(token)}.ics`,
            renew ? 'calendar.feedRenewed' : 'calendar.feedCopied');
        },
        error: (err: { status?: number }) => {
          this.copyingFeed = false;
          if (renew && err?.status === 409) {
            this.feedVersion = undefined;
            this.notificationService.error('errors.recordChangedMeanwhile');
            return;
          }
          this.notificationService.error('calendar.exportError');
        }
      });
    };
    if (renew) {
      this.confirm.confirm({
        titleKey: 'calendar.renewFeed',
        messageKey: 'calendar.feedRenewConfirm',
        confirmKey: 'calendar.renewFeed',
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

  private layout(): void {
    const filteredSteps = this.statusFilter === 'ALL'
      ? this.steps
      : this.statusFilter === 'BOOKINGS'
        ? []
        : this.steps.filter(step => step.status === this.statusFilter);
    const filteredBookings = this.statusFilter === 'ALL' || this.statusFilter === 'BOOKINGS'
      ? this.bookings
      : [];
    this.weeks = monthGrid(this.month, filteredSteps, filteredBookings);
    this.upcomingItems = upcoming(this.steps, this.bookings);
    const days = this.weeks.flat();
    const kept = this.selected && days.find(day => day.key === this.selected!.key && day.inMonth);
    this.selected = kept ?? days.find(day => day.key === this.todayKey && day.inMonth) ?? days.find(day => day.inMonth)!;
    this.changes.markForCheck();
  }
}
