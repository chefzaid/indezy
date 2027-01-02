import { Injectable, inject } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { BehaviorSubject, firstValueFrom, Observable, of } from 'rxjs';
import { catchError, map, tap } from 'rxjs/operators';
import { Router } from '@angular/router';
import { environment } from '../../../environments/environment';
import { AccountOnHold, LoginRequest, LoginResponse, RegisterRequest, User } from '../../models/auth.models';
import { clearOfflineData } from '../../shared/utils/offline-data';
import { BillingService } from '../billing/billing.service';
import { NetworkService } from '../network/network.service';
import { UserManagementService } from '../user-management/user-management.service';

/**
 * Pages opened without an Indezy account: an ESN validating an activity report, opening shared documents or booking a
 * call, an email's unsubscribe link, a public profile.
 */
export const PUBLIC_PAGE_PATHS = ['/activity-report', '/aide', '/book', '/calculateur-tjm', '/contact', '/documents-pack',
  '/emails/unsubscribe', '/en/facturx-checker', '/en/help', '/en/tjm-calculator', '/forgot-password', '/help', '/legal',
  '/market-report', '/mission-portal', '/network-invitation', '/p', '/reset-password', '/shared-cv', '/testimonial',
  '/verificateur-facturx', '/verify-email', '/404'];

/** The presentation page's addresses: the session is exchanged there to know who is signed in, never asked for. */
export const HOME_PAGE_PATHS = ['/', '/en'];

/** User-scoped localStorage keys cleared on sign-out so switching accounts never leaks state. */
const USER_STORAGE_KEYS = [
  'indezy.cashflow.startingBalance',
  'indezy-network-recent-searches',
  'indezy.dashboard.dismissedStatusSuggestions',
  'indezy.offers.declinedBlockSuggestions',
  'indezy.offers.declinedWordSuggestions',
  'indezy.offers.marketOpen',
  'indezy-offer-suggestions-closed',
  'indezy-dashboard-view',
  'indezy.help.answered',
  'indezy-season'
];

const USER_STORAGE_PREFIXES = [
  'indezy.cashflow.startingBalance.',
  'indezy.reviewNudge.dismissed.'
];

@Injectable({
  providedIn: 'root'
})
export class AuthService {
  private readonly API_URL = `${environment.apiUrl}/auth`;
  private readonly TOKEN_KEY = 'indezy_token';
  /** A session the server refused, forgotten while no page needing it was shown, not told yet. */
  private sessionEnded = false;
  private readonly USER_KEY = 'indezy_user';
  private readonly SSO_ATTEMPT_KEY = 'indezy.keycloak-sso-attempt';
  /** How the current session was opened: 'sso' through Keycloak, 'password' on Indezy's own screen. */
  private readonly SIGN_IN_KEY = 'indezy.sign-in';
  private readonly SSO_START_URL = 'https://keycloak.swirlit.dev/oauth2/start';

  private readonly currentUserSubject = new BehaviorSubject<User | null>(this.getUserFromStorage());
  public currentUser$ = this.currentUserSubject.asObservable();
  private readonly userManagement = inject(UserManagementService, { optional: true });
  private readonly network = inject(NetworkService, { optional: true });
  private readonly billing = inject(BillingService, { optional: true });

  constructor(
    private readonly http: HttpClient,
    private readonly router: Router
  ) {}

  login(credentials: LoginRequest): Observable<LoginResponse> {
    return this.http.post<LoginResponse>(`${this.API_URL}/login`, credentials).pipe(
      tap((response: LoginResponse) => this.openSession(response))
    );
  }

  register(userData: RegisterRequest): Observable<LoginResponse> {
    return this.http.post<LoginResponse>(`${this.API_URL}/register`, userData).pipe(
      tap((response: LoginResponse) => {
        // In production the email is confirmed first: no session until its link is followed.
        if (!response.emailVerificationRequired) {
          this.openSession(response);
        }
      })
    );
  }

  /** Confirms the email from its link, and signs in. */
  verifyEmail(token: string): Observable<LoginResponse> {
    return this.http.post<LoginResponse>(`${this.API_URL}/verify-email`, { token }).pipe(tap(response => this.openSession(response)));
  }

  /** Sends the confirmation link again (the answer is the same whether the address has an account or not). */
  resendVerification(email: string): Observable<void> {
    return this.http.post<void>(`${this.API_URL}/verify-email/resend`, { email })
      .pipe(tap(() => this.userManagement?.syncUserVersion(null)));
  }

  /** Sends a link to set a new password (the answer is the same whether the address has an account or not). */
  forgotPassword(email: string): Observable<void> {
    return this.http.post<void>(`${this.API_URL}/password/forgot`, { email })
      .pipe(tap(() => this.userManagement?.syncUserVersion(null)));
  }

  /** Sets the new password from the reset link, and signs in. */
  resetPassword(token: string, password: string): Observable<LoginResponse> {
    return this.http.post<LoginResponse>(`${this.API_URL}/password/reset`, { token, password }).pipe(tap(response => this.openSession(response)));
  }

  private openSession(response: LoginResponse, method: 'password' | 'sso' = 'password'): void {
    if (!response.token) {
      return;
    }
    this.userManagement?.syncUserVersion(null);
    this.network?.syncMemberVersion?.(null);
    this.setToken(response.token);
    this.setUser(response.user);
    this.currentUserSubject.next(response.user);
    localStorage.setItem(this.SIGN_IN_KEY, method);
  }

  /** Signs out; a session opened through Keycloak ends there too where Keycloak signs in (production). */
  logout(keycloak = environment.production): void {
    void this.endSession(this.getToken());
    const throughSso = localStorage.getItem(this.SIGN_IN_KEY) === 'sso';
    this.clearSessionStorage();
    this.userManagement?.syncUserVersion(null);
    this.network?.syncMemberVersion?.(null);
    this.currentUserSubject.next(null);
    // Signed in through Keycloak, the platform's session ends too; with a password, the login screen is enough.
    if (keycloak && throughSso) {
      sessionStorage.setItem(this.SSO_ATTEMPT_KEY, 'pending');
      this.leaveFor(`https://keycloak.swirlit.dev/oauth2/sign_out?rd=${encodeURIComponent(`${window.location.origin}/`)}`);
    } else {
      void this.router.navigate(['/login']);
    }
  }

  /**
   * Exchanges a Keycloak session, when the browser has one, for an Indezy one, quietly: a visitor without one stays on
   * Indezy's own screens and signs in with a password or **Continue with SSO**. A session opened with a password is left
   * as it is; public pages make no exchange; the presentation page exchanges in the background so it renders immediately.
   */
  async initializeSso(enabled = environment.production, path = window.location.pathname): Promise<void> {
    if (!enabled || PUBLIC_PAGE_PATHS.some(publicPath => path === publicPath || path.startsWith(`${publicPath}/`))) {
      return;
    }
    if (this.isAuthenticated() && localStorage.getItem(this.SIGN_IN_KEY) === 'password') {
      return;
    }

    if (HOME_PAGE_PATHS.includes(path)) {
      void this.exchangeSsoSession();
      return;
    }
    await this.exchangeSsoSession();
  }

  private async exchangeSsoSession(): Promise<void> {
    let held: string | null = null;
    let twoFactorRequired = false;
    const sessionExchanged = await firstValueFrom(
      this.http.get<LoginResponse>(`${this.API_URL}/sso`).pipe(
        tap((response: LoginResponse) => {
          this.openSession(response, 'sso');
          sessionStorage.removeItem(this.SSO_ATTEMPT_KEY);
        }),
        map(() => true),
        catchError((error: { status?: number; error?: Partial<AccountOnHold> & { twoFactorRequired?: boolean } }) => {
          held = error?.status === 409 && error.error?.accountOnHold ? error.error.purgeOn ?? '' : null;
          twoFactorRequired = error?.status === 401 && Boolean(error.error?.twoFactorRequired);
          return of(false);
        })
      )
    );

    // An account on hold signs in to nothing but the choice to restore it.
    if (held !== null) {
      sessionStorage.removeItem(this.SSO_ATTEMPT_KEY);
      await this.router.navigate(['/login'], { queryParams: { onHold: held, sso: 1 } });
      return;
    }

    if (twoFactorRequired) {
      sessionStorage.removeItem(this.SSO_ATTEMPT_KEY);
      await this.router.navigate(['/login'], { queryParams: { ssoTwoFactor: 1 } });
      return;
    }

    if (!sessionExchanged) {
      sessionStorage.removeItem(this.SSO_ATTEMPT_KEY);
    }
  }

  /** Takes the account signed in through Keycloak off hold, and opens its session. */
  restoreSso(): Observable<LoginResponse> {
    return this.http.post<LoginResponse>(`${this.API_URL}/sso/restore`, {}, {
      headers: { 'X-Requested-With': 'XMLHttpRequest' }
    }).pipe(
      tap((response: LoginResponse) => this.openSession(response, 'sso'))
    );
  }

  /**
   * Forgets a session the server refused while no page needing it was shown (a public page, or the app starting): the
   * guard of a page needing it then says it ended ({@link takeEndedSession}).
   */
  forgetEndedSession(): void {
    this.forgetSession();
    this.sessionEnded = true;
  }

  /** Whether a session was forgotten as ended since last asked: told once. */
  takeEndedSession(): boolean {
    const ended = this.sessionEnded;
    this.sessionEnded = false;
    return ended;
  }

  /** Forgets the session here, which the server already ended (the account went on hold). */
  forgetSession(): void {
    this.clearSessionStorage();
    this.userManagement?.syncUserVersion(null);
    this.network?.syncMemberVersion?.(null);
    this.billing?.syncBillingVersion?.(null);
    this.currentUserSubject.next(null);
  }

  private clearSessionStorage(): void {
    clearOfflineData().catch(() => undefined);
    localStorage.removeItem(this.TOKEN_KEY);
    localStorage.removeItem(this.USER_KEY);
    localStorage.removeItem(this.SIGN_IN_KEY);
    for (const key of USER_STORAGE_KEYS) {
      localStorage.removeItem(key);
    }
    for (let i = localStorage.length - 1; i >= 0; i--) {
      const k = localStorage.key(i);
      if (k && USER_STORAGE_PREFIXES.some(prefix => k.startsWith(prefix))) {
        localStorage.removeItem(k);
      }
    }
  }

  startSsoLogin(returnUrl = window.location.href): void {
    sessionStorage.setItem(this.SSO_ATTEMPT_KEY, 'pending');
    this.leaveFor(`${this.SSO_START_URL}?rd=${encodeURIComponent(returnUrl)}`);
  }

  /** Leaves the app for Keycloak's sign-in or sign-out page. */
  protected leaveFor(url: string): void {
    window.location.assign(url);
  }

  /** Ends the welcome steps, finished or skipped, so the dashboard no longer leads to them. */
  completeOnboarding(version?: number): Observable<void> {
    const resolved = this.userManagement?.resolveUserVersion ? this.userManagement.resolveUserVersion(version) : version;
    const options = resolved !== undefined ? { params: { version: String(resolved) } } : {};
    return this.http.post<void>(`${environment.apiUrl}/users/onboarding/complete`, null, options).pipe(
      tap({
        next: () => {
          this.userManagement?.syncUserVersion(null);
          const user = this.getUserFromStorage();
          if (user) {
            const welcomed = { ...user, onboardingPending: false };
            this.setUser(welcomed);
            this.currentUserSubject.next(welcomed);
          }
        },
        error: (err: { status?: number }) => {
          if (err?.status === 409) {
            this.userManagement?.syncUserVersion(null);
          }
        }
      })
    );
  }

  /** Whether the current session was opened through SSO (rather than local email & password). */
  isSsoSession(): boolean {
    return localStorage.getItem(this.SIGN_IN_KEY) === 'sso';
  }

  getToken(): string | null {
    return localStorage.getItem(this.TOKEN_KEY);
  }

  getUser(): User | null {
    return this.getUserFromStorage();
  }

  /** Merges updated profile fields (e.g. display name after onboarding or profile edit) into the cached session user. */
  updateCurrentUser(patch: Partial<User>): void {
    const current = this.getUserFromStorage();
    if (!current) {
      return;
    }
    const updated: User = { ...current, ...patch };
    this.setUser(updated);
    this.currentUserSubject.next(updated);
  }

  isAuthenticated(): boolean {
    const token = this.getToken();
    if (!token) {
      return false;
    }

    // Check if JWT token is expired (basic check)
    try {
      // A token is base64url (RFC 7519): its '-' and '_' are base64's '+' and '/', which atob alone refuses.
      const payload = JSON.parse(atob(token.split('.')[1].replace(/-/g, '+').replace(/_/g, '/')));
      const currentTime = Math.floor(Date.now() / 1000);
      return payload.exp > currentTime;
    } catch {
      return false;
    }
  }

  private setToken(token: string): void {
    localStorage.setItem(this.TOKEN_KEY, token);
  }

  private setUser(user: User): void {
    localStorage.setItem(this.USER_KEY, JSON.stringify(user));
  }

  private getUserFromStorage(): User | null {
    const userStr = localStorage.getItem(this.USER_KEY);
    if (!userStr) {
      return null;
    }
    try {
      return JSON.parse(userStr);
    } catch {
      localStorage.removeItem(this.USER_KEY);
      return null;
    }
  }

  /**
   * Ends the token's session on the server, so the token stops working even if copied. A keepalive request survives
   * the redirect to Keycloak's sign-out that follows; a failure leaves the session to expire with its token.
   */
  private async endSession(token: string | null): Promise<void> {
    if (!token || typeof fetch !== 'function') {
      return;
    }
    try {
      await fetch(`${environment.apiUrl}/users/sessions/current`, {
        method: 'DELETE', keepalive: true, headers: { Authorization: `Bearer ${token}` }
      });
    } catch {
      // No fetch (an old browser) or network error: the session expires with its token.
    }
  }
}
