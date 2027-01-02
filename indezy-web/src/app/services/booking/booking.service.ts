import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpContext } from '@angular/common/http';
import { Observable, tap } from 'rxjs';
import { environment } from '../../../environments/environment';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { BillingService } from '../billing/billing.service';
import { SharedReads } from '../shared-reads/shared-reads.service';
import { Booking, BookingConfirmation, BookingConvertResult, BookingPage, BookingRequest, BookingSettings, PublicBookingPage } from '../../models';

/** The booking link: its settings and calls for the freelancer, its free times and booking for a recruiter. */
@Injectable({
  providedIn: 'root'
})
export class BookingService {
  private readonly API_URL = environment.apiUrl;
  private readonly billingService = inject(BillingService, { optional: true });

  constructor(private readonly http: HttpClient, private readonly sharedReads: SharedReads) {}

  page(): Observable<BookingPage> {
    return this.http.get<BookingPage>(`${this.API_URL}/users/booking-page`);
  }

  save(settings: BookingSettings): Observable<BookingPage> {
    return this.http.put<BookingPage>(`${this.API_URL}/users/booking-page`, settings);
  }

  renewLink(version?: number): Observable<BookingPage> {
    const options = version !== undefined ? { params: { version: String(version) } } : {};
    return this.http.post<BookingPage>(`${this.API_URL}/users/booking-page/new-link`, null, options);
  }

  list(): Observable<Booking[]> {
    // The calendar and its booking card ask at once: one request (a booking cancelled forgets it).
    return this.sharedReads.share('bookings', () => this.http.get<Booking[]>(`${this.API_URL}/bookings`));
  }

  cancel(id: number, version?: number): Observable<Booking> {
    const options = version !== undefined ? { params: { version: String(version) } } : {};
    return this.http.post<Booking>(`${this.API_URL}/bookings/${id}/cancel`, null, options);
  }

  /** Creates or links a CRM contact (and optionally a pipeline opportunity) from a booked call. */
  convert(id: number, createProject = false, projectRole?: string | null, version?: number): Observable<BookingConvertResult> {
    const body = version !== undefined
      ? { createProject, projectRole: projectRole ?? null, version }
      : { createProject, projectRole: projectRole ?? null };
    return this.http.post<BookingConvertResult>(`${this.API_URL}/bookings/${id}/convert`, body);
  }

  /** Downloads a single booked call as an authenticated .ics calendar invite. */
  downloadBookingIcs(id: number): Observable<Blob> {
    return this.http.get(`${this.API_URL}/bookings/${id}/ics`, { responseType: 'blob' });
  }

  /** Downloads the workspace's full .ics calendar (dated interview steps + booked calls). */
  exportCalendarIcs(): Observable<Blob> {
    return this.http.get(`${this.API_URL}/calendar/export.ics`, { responseType: 'blob' });
  }

  /** Gets (or initializes) the private token for subscribing to the workspace .ics feed. */
  calendarFeedToken(): Observable<{ token: string; version?: number }> {
    return this.http.get<{ token: string; version?: number }>(`${this.API_URL}/calendar/feed-token`).pipe(
      tap(res => this.billingService?.syncBillingVersion?.(res?.version))
    );
  }

  /** Rotates the private .ics feed token so the previous subscription URL stops working. */
  renewCalendarFeedToken(version?: number): Observable<{ token: string; version?: number }> {
    const resolved = this.billingService?.resolveBillingVersion ? this.billingService.resolveBillingVersion(version) : version;
    const options = resolved !== undefined ? { params: { version: String(resolved) } } : {};
    return this.http.post<{ token: string; version?: number }>(`${this.API_URL}/calendar/feed-token/renew`, null, options).pipe(
      tap({
        next: res => this.billingService?.syncBillingVersion?.(res?.version ?? null),
        error: (err: { status?: number }) => { if (err?.status === 409) { this.billingService?.syncBillingVersion?.(null); } }
      })
    );
  }

  /** Public URL for downloading a booked call's .ics calendar invite. */
  publicBookingIcsUrl(token: string): string {
    return `${this.API_URL}/public/booking/ics/${encodeURIComponent(token)}`;
  }

  /** Cancels a booked call using the private token emailed to the recruiter. */
  cancelByToken(token: string): Observable<BookingConfirmation> {
    return this.http.post<BookingConfirmation>(`${this.API_URL}/public/booking/cancel/${encodeURIComponent(token)}`, null,
      { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  /** A booking link's page, for a visitor; the page tells a failure itself. */
  publicPage(slug: string): Observable<PublicBookingPage> {
    return this.http.get<PublicBookingPage>(`${this.API_URL}/public/booking/${encodeURIComponent(slug)}`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  book(slug: string, request: BookingRequest): Observable<BookingConfirmation> {
    return this.http.post<BookingConfirmation>(`${this.API_URL}/public/booking/${encodeURIComponent(slug)}`, request);
  }
}
