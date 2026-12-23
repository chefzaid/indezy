import { Injectable } from '@angular/core';
import { HttpClient, HttpContext } from '@angular/common/http';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { BehaviorSubject, Observable, Subject, catchError, finalize, map, of, shareReplay, take, takeUntil, tap } from 'rxjs';
import { environment } from '../../../environments/environment';
import { Capabilities, FeatureFlag } from '../../models';

/**
 * Every feature on but the member network, off until an administrator opens it, and no admin console: what an account
 * sees until its capabilities are read, or when they cannot be.
 */
export const DEFAULT_CAPABILITIES: Capabilities = {
  admin: false,
  features: { OFFER_FEED: true, PUBLIC_PROFILES: true, DATA_IMPORT: true, YEARLY_REVIEW: true, SOCIAL_NETWORK: true, AI: true, WEBHOOKS: true, BOOKINGS: true }
};

/** What the signed-in account may open: the admin console, and the features an administrator left on. */
@Injectable({
  providedIn: 'root'
})
export class CapabilitiesService {
  private readonly current = new BehaviorSubject<Capabilities | null>(null);
  private readonly cleared$ = new Subject<void>();

  constructor(private readonly http: HttpClient) {}

  /** Reads them again, for a new sign-in. */
  refresh(): Observable<Capabilities> {
    // Read at each sign-in and load, the defaults kept when it fails: nothing to tell.
    return this.http.get<Partial<Capabilities> | null>(`${environment.apiUrl}/users/capabilities`,
      { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) }).pipe(
      takeUntil(this.cleared$),
      map(read => ({ admin: read?.admin === true, features: { ...DEFAULT_CAPABILITIES.features, ...read?.features } })),
      catchError(() => of(DEFAULT_CAPABILITIES)),
      tap(capabilities => this.current.next(capabilities))
    );
  }

  /** Forgets them and cancels any in-flight read, at sign-out. */
  clear(): void {
    this.cleared$.next();
    this.reading = null;
    this.current.next(null);
  }

  /** The first read, shared by everyone asking before it answers: the menu, the guards and the page ask at once. */
  private reading: Observable<Capabilities> | null = null;

  /** The capabilities, read once when none are known yet. */
  get(): Observable<Capabilities> {
    if (this.current.value) {
      return of(this.current.value);
    }
    this.reading ??= this.refresh().pipe(take(1), finalize(() => this.reading = null), shareReplay({ bufferSize: 1, refCount: false }));
    return this.reading;
  }

  isEnabled(flag: FeatureFlag): Observable<boolean> {
    return this.get().pipe(map(capabilities => capabilities.features[flag] !== false));
  }

  /** The last capabilities read, synchronously; every feature on before the first read. */
  snapshot(): Capabilities {
    return this.current.value ?? DEFAULT_CAPABILITIES;
  }
}
