import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, DestroyRef, EventEmitter, OnInit, Output, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Subscription } from 'rxjs';
import { DatePipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MAT_DIALOG_DATA, MatDialog, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatMenuModule } from '@angular/material/menu';
import { MatTooltipModule } from '@angular/material/tooltip';
import { TranslateModule } from '@ngx-translate/core';

import { Booking, BookingPage, BookingSettings } from '../../../models';
import { BookingService } from '../../../services/booking/booking.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { BookingSettingsDialogComponent } from './booking-settings-dialog.component';
import { CopyService } from '../../../shared/services/copy.service';
import { countKey } from '../../../shared/utils/count-key';
import { askBeforeClosing } from '../../../shared/guards/ask-before-closing';
import { saveBlob } from '../../../shared/utils/download-file';

/** Small prompt dialog asking for an optional opportunity role when converting a booked call to a CRM opportunity. */
@Component({
  selector: 'app-booking-convert-role-dialog',
  imports: [FormsModule, MatButtonModule, MatDialogModule, MatFormFieldModule, MatInputModule, TranslateModule],
  template: `
    <h2 mat-dialog-title>{{ 'booking.convertRoleTitle' | translate }}</h2>
    <mat-dialog-content>
      <p class="hint">{{ 'booking.convertRoleHint' | translate:{ name: data.name } }}</p>
      <mat-form-field appearance="outline" style="width:100%">
        <mat-label>{{ 'booking.convertRoleLabel' | translate }}</mat-label>
        <input matInput [(ngModel)]="role" maxlength="255" [placeholder]="data.placeholder" data-booking-role-input>
      </mat-form-field>
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <button mat-button type="button" (click)="dialogRef.close(undefined)">{{ 'common.cancel' | translate }}</button>
      <button mat-flat-button color="primary" type="button" (click)="dialogRef.close(role.trim())" data-booking-role-confirm>
        {{ 'booking.createContactAndProject' | translate }}
      </button>
    </mat-dialog-actions>
  `,
  changeDetection: ChangeDetectionStrategy.Eager
})
export class BookingConvertRoleDialogComponent {
  readonly data = inject<{ name: string; placeholder: string }>(MAT_DIALOG_DATA);
  readonly dialogRef = inject(MatDialogRef<BookingConvertRoleDialogComponent, string | undefined>);
  role = '';

  constructor() {
    askBeforeClosing(this.dialogRef, () => this.role.trim().length > 0);
  }
}

/** The booking link under the calendar: its address to share, its settings, and the calls booked (upcoming & recent), each convertible or cancellable. */
@Component({
  selector: 'app-booking-link',
  imports: [DatePipe, RouterLink, MatButtonModule, MatCardModule, MatIconModule, MatMenuModule, MatTooltipModule, TranslateModule],
  templateUrl: './booking-link.component.html',
  styleUrls: ['./booking-link.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class BookingLinkComponent implements OnInit {
  /** The translation key for a count: its singular for one ({@link countKey}). */
  readonly countKey = countKey;

  /** A call was cancelled or converted, or the link changed: the calendar reads its calls again. */
  @Output() readonly changed = new EventEmitter<void>();

  private readonly bookingService = inject(BookingService);
  private readonly dialog = inject(MatDialog);
  private readonly copier = inject(CopyService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly notifications = inject(NotificationService);
  private readonly destroyRef = inject(DestroyRef);

  page: BookingPage | null = null;
  calls: Booking[] = [];
  converting = new Set<number>();
  renewing = false;
  readonly cancellingIds = new Set<number>();
  private loadPageSub?: Subscription;
  private loadCallsSub?: Subscription;

  get url(): string | null {
    return this.page?.slug ? `${globalThis.location.origin}/book/${this.page.slug}` : null;
  }

  /** Number of distinct open weekdays configured on the booking link. */
  get openDaysCount(): number {
    return new Set(this.page?.settings.windows.map(w => w.dayOfWeek) ?? []).size;
  }

  ngOnInit(): void {
    this.loadPage();
    this.loadCalls();
  }

  /** Reloads booked calls (used when the parent calendar updates a call). */
  reload(): void {
    this.loadCalls();
  }

  private loadPage(): void {
    this.loadPageSub?.unsubscribe();
    this.loadPageSub = this.bookingService.page().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: page => this.page = page,
      error: () => this.notifications.error('booking.loadError')
    });
  }

  edit(): void {
    const version = this.page?.settings.version;
    this.dialog.open<BookingSettingsDialogComponent, BookingSettings, BookingSettings>(BookingSettingsDialogComponent, {
      data: this.page!.settings, width: '620px', maxWidth: '95vw'
    }).afterClosed().pipe(takeUntilDestroyed(this.destroyRef)).subscribe(settings => {
      if (!settings) {
        return;
      }
      const payload: BookingSettings = version !== undefined ? { ...settings, version } : settings;
      this.bookingService.save(payload).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: page => {
          this.page = page;
          this.notifications.success('booking.saved');
        },
        error: (error: HttpErrorResponse) => {
          if (error.status === 409) {
            this.notifications.errorWithAction('errors.recordChangedMeanwhile', 'common.reload', 8000)
              .pipe(takeUntilDestroyed(this.destroyRef))
              .subscribe(() => this.loadPage());
            return;
          }
          this.notifications.error('booking.saveError');
        }
      });
    });
  }

  copy(): void {
    if (this.url) {
      this.copier.copy(this.url, 'booking.copied');
    }
  }

  renew(): void {
    if (this.renewing) {
      return;
    }
    this.confirm.confirm({ titleKey: 'booking.renewTitle', messageKey: 'booking.renewMessage', confirmKey: 'booking.renew', danger: true })
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(confirmed => {
        if (!confirmed || this.renewing) {
          return;
        }
        this.renewing = true;
        const pageVersion = this.page?.settings.version;
        const req$ = pageVersion !== undefined
          ? this.bookingService.renewLink(pageVersion)
          : this.bookingService.renewLink();
        req$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
          next: page => {
            this.renewing = false;
            this.page = page;
            this.notifications.success('booking.renewed');
          },
          error: (error: unknown) => {
            this.renewing = false;
            if ((error as { status?: number })?.status === 409) {
              this.notifications.error('errors.recordChangedMeanwhile');
              this.loadPage();
            } else {
              this.notifications.error('booking.saveError');
            }
          }
        });
      });
  }

  cancel(call: Booking): void {
    if (this.cancellingIds.has(call.id)) {
      return;
    }
    this.confirm.confirm({ titleKey: 'booking.cancelTitle', messageKey: 'booking.cancelMessage', messageParams: { name: call.name },
      confirmKey: 'booking.cancelCall', danger: true }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (!confirmed || this.cancellingIds.has(call.id)) {
        return;
      }
      this.cancellingIds.add(call.id);
      const req$ = call.version !== undefined
        ? this.bookingService.cancel(call.id, call.version)
        : this.bookingService.cancel(call.id);
      req$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: cancelled => {
          this.cancellingIds.delete(call.id);
          this.calls = this.calls.map(item => item.id === cancelled.id ? cancelled : item);
          this.notifications.success('booking.cancelled');
          this.changed.emit();
        },
        error: (error: unknown) => {
          this.cancellingIds.delete(call.id);
          if ((error as { status?: number })?.status === 409) {
            this.notifications.error('errors.recordChangedMeanwhile');
            this.reload();
          } else {
            this.notifications.error('booking.saveError');
          }
        }
      });
    });
  }

  downloadIcs(call: Booking): void {
    this.bookingService.downloadBookingIcs(call.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: blob => saveBlob(blob, `booking-${call.id}.ics`),
      error: () => this.notifications.error('calendar.exportError')
    });
  }

  /** Creates a CRM contact (and optionally a pipeline opportunity, prompting for an optional role) directly from a booked call. */
  convert(call: Booking, createProject: boolean): void {
    if (this.converting.has(call.id)) {
      return;
    }
    if (createProject) {
      const placeholder = call.company?.trim() || call.name;
      this.dialog.open<BookingConvertRoleDialogComponent, { name: string; placeholder: string }, string | undefined>(
        BookingConvertRoleDialogComponent,
        { width: '440px', maxWidth: '95vw', data: { name: call.name, placeholder } }
      ).afterClosed().pipe(takeUntilDestroyed(this.destroyRef)).subscribe(role => {
        if (role === undefined) {
          return;
        }
        this.runConvert(call, true, role || null);
      });
      return;
    }
    this.runConvert(call, false, null);
  }

  private runConvert(call: Booking, createProject: boolean, projectRole: string | null): void {
    this.converting.add(call.id);
    const req$ = call.version !== undefined
      ? this.bookingService.convert(call.id, createProject, projectRole, call.version)
      : this.bookingService.convert(call.id, createProject, projectRole);
    req$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: result => {
        this.converting.delete(call.id);
        this.calls = this.calls.map(item => item.id === call.id ?
          { ...item, contactId: result.contactId, projectId: result.projectId ?? item.projectId } : item);
        this.notifications.success(result.projectId ? 'booking.convertedWithProject' : 'booking.convertedContact');
        this.loadCalls();
        this.changed.emit();
      },
      error: (error: unknown) => {
        this.converting.delete(call.id);
        if ((error as { status?: number })?.status === 409) {
          this.notifications.error('errors.recordChangedMeanwhile');
          this.loadCalls();
        } else {
          this.notifications.error('booking.convertError');
        }
      }
    });
  }

  /** The calls still to come, the soonest first. */
  get upcoming(): Booking[] {
    const now = Date.now();
    return this.calls.filter(call => !call.cancelledAt && Date.parse(call.endsAt) > now);
  }

  /** Recent past calls (last 30 days), most recent first, kept visible so users can convert them after the call ends. */
  get recent(): Booking[] {
    const now = Date.now();
    return this.calls
      .filter(call => !call.cancelledAt && Date.parse(call.endsAt) <= now)
      .sort((a, b) => Date.parse(b.startsAt) - Date.parse(a.startsAt));
  }

  private loadCalls(): void {
    this.loadCallsSub?.unsubscribe();
    this.loadCallsSub = this.bookingService.list().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: calls => this.calls = calls,
      error: () => this.notifications.error('booking.loadError')
    });
  }
}
