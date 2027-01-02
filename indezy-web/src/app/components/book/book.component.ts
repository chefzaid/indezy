import { ChangeDetectionStrategy, Component, DestroyRef, OnDestroy, OnInit, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DatePipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { ActivatedRoute } from '@angular/router';
import { of, Subscription } from 'rxjs';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { currentLanguage, getAppLocale } from '../../shared/locale/app-locale';

import { BookingConfirmation, PublicBookingPage } from '../../models';
import { BookingService } from '../../services/booking/booking.service';
import { PublicPageHeaderComponent } from '../../shared/components/public-page-header/public-page-header.component';
import { LoadFailedComponent } from '../../shared/components/load-failed/load-failed.component';
import { ConfirmDialogService } from '../../shared/services/confirm-dialog.service';
import { trimmedEmail } from '../../shared/utils/trimmed-email';

/**
 * The page a recruiter opens from a freelancer's booking link, without an account: the free times day by day, in the
 * visitor's time zone, then a short form to book one.
 */
@Component({
  selector: 'app-book',
  imports: [DatePipe, ReactiveFormsModule, MatButtonModule, MatCardModule, MatFormFieldModule, MatIconModule, MatInputModule,
    MatProgressSpinnerModule, TranslateModule, PublicPageHeaderComponent, LoadFailedComponent],
  templateUrl: './book.component.html',
  styleUrls: ['./book.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class BookComponent implements OnInit, OnDestroy {
  private readonly route = inject(ActivatedRoute);
  private readonly bookings = inject(BookingService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly translate = inject(TranslateService);
  private readonly destroyRef = inject(DestroyRef);

  get activeLocale(): string {
    return getAppLocale(currentLanguage(this.translate));
  }

  page: PublicBookingPage | null = null;
  loading = true;
  /** The page could not be read (offline, a server error), not that the link leads nowhere: worth trying again. */
  failed = false;
  chosen: string | null = null;
  sending = false;
  confirmation: BookingConfirmation | null = null;
  /** Cancel link mode (/book/cancel/:token): allows a recruiter to cancel their booked call without an account. */
  cancelToken: string | null = null;
  cancelling = false;
  cancelledConfirmation: BookingConfirmation | null = null;
  cancelError = false;
  /** Why the last booking failed, if it did. */
  error: 'taken' | 'tooMany' | 'failed' | null = null;
  readonly timeZone = Intl.DateTimeFormat().resolvedOptions().timeZone;
  private slug = '';
  private routeSub?: Subscription;
  private loadSub?: Subscription;

  readonly form = inject(FormBuilder).nonNullable.group({
    name: ['', [Validators.required, Validators.maxLength(100)]],
    email: ['', [Validators.required, trimmedEmail, Validators.maxLength(200)]],
    company: ['', Validators.maxLength(100)],
    phone: ['', Validators.maxLength(40)],
    message: ['', Validators.maxLength(500)]
  });

  ngOnInit(): void {
    this.routeSub = (this.route.paramMap ?? of(this.route.snapshot.paramMap)).subscribe(params => {
      this.cancelToken = params.get('token');
      this.cancelledConfirmation = null;
      this.cancelError = false;
      this.chosen = null;
      this.confirmation = null;
      this.error = null;
      if (this.cancelToken) {
        this.loading = false;
        this.page = null;
        return;
      }
      this.slug = params.get('slug') ?? '';
      this.loading = true;
      this.load();
    });
  }

  /** Public download URL for the booked call's .ics calendar invite. */
  icsUrl(token: string): string {
    return this.bookings.publicBookingIcsUrl(token);
  }

  /** Asks confirmation before cancelling a freshly booked call from the confirmation screen. */
  confirmCancelCall(token: string): void {
    if (this.cancelling) {
      return;
    }
    this.confirm.confirm({
      messageKey: 'booking.public.cancelPromptMessage',
      confirmKey: 'booking.public.cancelAction',
      danger: true
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (confirmed) {
        this.cancelCall(token);
      }
    });
  }

  /** Cancels a booked call using its private token (from the confirmation screen or the cancel link). */
  cancelCall(token: string): void {
    if (this.cancelling) {
      return;
    }
    this.cancelling = true;
    this.cancelError = false;
    this.bookings.cancelByToken(token).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: confirmed => {
        this.cancelling = false;
        this.cancelledConfirmation = confirmed;
      },
      error: () => {
        this.cancelling = false;
        this.cancelError = true;
      }
    });
  }

  ngOnDestroy(): void {
    this.routeSub?.unsubscribe();
    this.loadSub?.unsubscribe();
  }

  choose(start: string): void {
    this.chosen = start;
    this.error = null;
    setTimeout(() => {
      const form = document.querySelector<HTMLElement>('[data-book-form]');
      const reduced = globalThis.matchMedia?.('(prefers-reduced-motion: reduce)').matches;
      form?.scrollIntoView?.({ behavior: reduced ? 'auto' : 'smooth', block: 'nearest' });
      form?.querySelector<HTMLInputElement>('input')?.focus({ preventScroll: true });
    });
  }

  book(): void {
    if (!this.chosen || this.form.invalid || this.sending) {
      this.form.markAllAsTouched();
      return;
    }
    const value = this.form.getRawValue();
    this.sending = true;
    const phone = value.phone.trim() || null;
    this.bookings.book(this.slug, {
      start: this.chosen,
      name: value.name.trim(),
      email: value.email.trim(),
      company: value.company.trim() || null,
      ...(phone ? { phone } : {}),
      message: value.message.trim() || null
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: confirmation => {
        this.sending = false;
        this.confirmation = confirmation;
      },
      error: (error: HttpErrorResponse) => {
        this.sending = false;
        this.error = error.status === 409 ? 'taken' : error.status === 429 ? 'tooMany' : 'failed';
        if (error.status === 409) {
          this.chosen = null;
          this.load();
        }
      }
    });
  }

  /** Whether a meeting location string is an HTTP(S) URL. */
  isLink(value: string | null | undefined): boolean {
    return !!value && /^https?:\/\//i.test(value.trim());
  }

  /** Reads the page again after it could not be read. */
  retry(): void {
    this.loading = true;
    this.load();
  }

  /** Reads the page; again after a time was taken, its free starts refreshed under the form. */
  private load(): void {
    this.failed = false;
    this.loadSub?.unsubscribe();
    this.loadSub = this.bookings.publicPage(this.slug).subscribe({
      next: page => {
        this.page = page;
        this.loading = false;
      },
      error: (error: HttpErrorResponse) => {
        this.page = null;
        this.failed = error.status !== 404;
        this.loading = false;
      }
    });
  }
}
