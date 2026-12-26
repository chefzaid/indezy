import { TestBed } from '@angular/core/testing';
import { HttpClientTestingModule, HttpTestingController } from '@angular/common/http/testing';
import { Router } from '@angular/router';
import { AuthService } from './auth.service';
import { LoginRequest, LoginResponse, RegisterRequest, User } from '../../models';
import { environment } from '../../../environments/environment';

describe('AuthService', () => {
  let service: AuthService;
  let httpMock: HttpTestingController;
  let routerSpy: jasmine.SpyObj<Router>;
  let localStorageSpy: jasmine.Spy;

  const mockLoginRequest: LoginRequest = {
    email: 'test@example.com',
    password: 'password123'
  };

  const mockLoginResponse: LoginResponse = {
    token: ['eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9',
      'eyJzdWIiOiJ0ZXN0QGV4YW1wbGUuY29tIiwidXNlcklkIjoxLCJpYXQiOjE2MzQ1Njc4OTAsImV4cCI6MTYzNDY1NDI5MH0',
      'test-signature'].join('.'),
    user: {
      id: 1,
      email: 'test@example.com',
      firstName: 'John',
      lastName: 'Doe'
    }
  };

  const mockRegisterRequest: RegisterRequest = {
    firstName: 'John',
    lastName: 'Doe',
    email: 'test@example.com',
    password: 'password123'
  };

  beforeEach(() => {
    const routerSpyObj = jasmine.createSpyObj('Router', ['navigate']);
    
    TestBed.configureTestingModule({
      imports: [HttpClientTestingModule],
      providers: [
        AuthService,
        { provide: Router, useValue: routerSpyObj }
      ]
    });

    service = TestBed.inject(AuthService);
    httpMock = TestBed.inject(HttpTestingController);
    routerSpy = TestBed.inject(Router) as jasmine.SpyObj<Router>;

    // Mock localStorage
    localStorageSpy = spyOn(localStorage, 'getItem').and.returnValue(null);
    spyOn(localStorage, 'setItem');
    spyOn(localStorage, 'removeItem');
    sessionStorage.clear();
  });

  afterEach(() => {
    httpMock.verify();
    localStorage.clear();
  });

  it('should be created', () => {
    expect(service).toBeTruthy();
  });

  describe('login', () => {
    it('should login successfully with valid credentials', () => {
      service.login(mockLoginRequest).subscribe({
        next: (response) => {
          expect(response.token).toBe(mockLoginResponse.token);
          expect(response.user).toEqual(mockLoginResponse.user);
          expect(localStorage.setItem).toHaveBeenCalledWith('indezy_token', response.token);
          expect(localStorage.setItem).toHaveBeenCalledWith('indezy_user', JSON.stringify(response.user));
        }
      });

      const req = httpMock.expectOne('http://localhost:8080/api/auth/login');
      expect(req.request.method).toBe('POST');
      expect(req.request.body).toEqual(mockLoginRequest);
      req.flush(mockLoginResponse);
    });

    it('should handle login error with invalid credentials', () => {
      const invalidCredentials = { email: '', password: '' };

      service.login(invalidCredentials).subscribe({
        error: (error) => {
          expect(error.status).toBe(401);
        }
      });

      const req = httpMock.expectOne('http://localhost:8080/api/auth/login');
      expect(req.request.method).toBe('POST');
      req.flush({}, { status: 401, statusText: 'Unauthorized' });
    });

    it('should update currentUser$ observable on successful login', () => {
      service.login(mockLoginRequest).subscribe();

      const req = httpMock.expectOne('http://localhost:8080/api/auth/login');
      req.flush(mockLoginResponse);

      service.currentUser$.subscribe(user => {
        if (user) {
          expect(user).toEqual(mockLoginResponse.user);
        }
      });
    });
  });

  describe('register', () => {
    it('should register successfully with valid data', () => {
      service.register(mockRegisterRequest).subscribe({
        next: (response) => {
          expect(response.user.email).toBe(mockRegisterRequest.email);
          expect(response.user.firstName).toBe(mockRegisterRequest.firstName);
          expect(response.user.lastName).toBe(mockRegisterRequest.lastName);
          expect(localStorage.setItem).toHaveBeenCalledWith('indezy_token', jasmine.any(String));
          expect(localStorage.setItem).toHaveBeenCalledWith('indezy_user', jasmine.any(String));
        }
      });

      const req = httpMock.expectOne('http://localhost:8080/api/auth/register');
      expect(req.request.method).toBe('POST');
      expect(req.request.body).toEqual(mockRegisterRequest);
      req.flush(mockLoginResponse);
    });

    it('should handle registration error with invalid data', () => {
      const invalidData = { firstName: '', lastName: '', email: '', password: '' };

      service.register(invalidData).subscribe({
        error: (error) => {
          expect(error.status).toBe(400);
        }
      });

      const req = httpMock.expectOne('http://localhost:8080/api/auth/register');
      expect(req.request.method).toBe('POST');
      req.flush({}, { status: 400, statusText: 'Bad Request' });
    });
  });

  describe('email links', () => {
    const API = 'http://localhost:8080/api/auth';

    it('signs in from the confirmation link and from a new password, and opens nothing without a session', () => {
      let user: User | null = null;
      service.currentUser$.subscribe(current => user = current);
      service.verifyEmail('confirm-secret').subscribe();
      const confirmed = httpMock.expectOne(`${API}/verify-email`);
      expect(confirmed.request.body).toEqual({ token: 'confirm-secret' });
      confirmed.flush(mockLoginResponse);
      expect(localStorage.setItem).toHaveBeenCalledWith('indezy_token', mockLoginResponse.token);
      expect(user!.email).toBe('test@example.com');

      (localStorage.setItem as jasmine.Spy).calls.reset();
      service.resetPassword('reset-secret', 'N3w-password!').subscribe();
      const reset = httpMock.expectOne(`${API}/password/reset`);
      expect(reset.request.body).toEqual({ token: 'reset-secret', password: 'N3w-password!' });
      reset.flush(mockLoginResponse);
      expect(localStorage.setItem).toHaveBeenCalledWith('indezy_token', mockLoginResponse.token);

      (localStorage.setItem as jasmine.Spy).calls.reset();
      service.verifyEmail('again').subscribe();
      httpMock.expectOne(`${API}/verify-email`).flush({ ...mockLoginResponse, token: '' });
      expect(localStorage.setItem).not.toHaveBeenCalled();
    });

    it('asks for the confirmation link again and for a link to set a new password', () => {
      service.resendVerification('lea@example.org').subscribe();
      const resend = httpMock.expectOne(`${API}/verify-email/resend`);
      expect(resend.request.method).toBe('POST');
      expect(resend.request.body).toEqual({ email: 'lea@example.org' });
      resend.flush(null);
      service.forgotPassword('lea@example.org').subscribe();
      const forgot = httpMock.expectOne(`${API}/password/forgot`);
      expect(forgot.request.body).toEqual({ email: 'lea@example.org' });
      forgot.flush(null);
      expect(localStorage.setItem).not.toHaveBeenCalled();
    });
  });

  describe('logout', () => {
    it('should clear localStorage and navigate to login', () => {
      service.logout();

      expect(localStorage.removeItem).toHaveBeenCalledWith('indezy_token');
      expect(localStorage.removeItem).toHaveBeenCalledWith('indezy_user');
      expect(routerSpy.navigate).toHaveBeenCalledWith(['/login']);
    });

    it('ends the token\'s session on the server with a request that outlives the page', () => {
      const fetchSpy = spyOn(window, 'fetch').and.returnValue(Promise.reject(new Error('offline')));
      localStorageSpy.and.callFake((key: string) => key === 'indezy_token' ? 'the-token' : null);

      service.logout();

      expect(fetchSpy).toHaveBeenCalledOnceWith(`${environment.apiUrl}/users/sessions/current`, {
        method: 'DELETE', keepalive: true, headers: { Authorization: 'Bearer the-token' }
      });
      expect(localStorage.removeItem).toHaveBeenCalledWith('indezy_token');
    });

    it('forgets the workspace answers kept for offline reading', async () => {
      const keys = spyOn(caches, 'keys').and.resolveTo(['ngsw:/:1:data:workspace-reads:cache', 'other']);
      const remove = spyOn(caches, 'delete').and.resolveTo(true);
      service.logout();
      await keys.calls.mostRecent().returnValue;
      await Promise.resolve();
      expect(remove).toHaveBeenCalledOnceWith('ngsw:/:1:data:workspace-reads:cache');
    });

    it('signs out without a request when there is no token, or no fetch', () => {
      const fetchSpy = spyOn(window, 'fetch');
      service.logout();
      expect(fetchSpy).not.toHaveBeenCalled();

      localStorageSpy.and.callFake((key: string) => key === 'indezy_token' ? 'the-token' : null);
      fetchSpy.and.throwError('fetch is not defined');
      expect(() => service.logout()).not.toThrow();
    });

    it('signed in through Keycloak, ends its session too and comes back to the app', () => {
      const leave = spyOn(service as unknown as { leaveFor(url: string): void }, 'leaveFor');
      localStorageSpy.and.callFake((key: string) => key === 'indezy.sign-in' ? 'sso' : null);
      sessionStorage.removeItem('indezy.keycloak-sso-attempt');

      service.logout(true);

      expect(leave).toHaveBeenCalledOnceWith(
        `https://keycloak.swirlit.dev/oauth2/sign_out?rd=${encodeURIComponent(`${window.location.origin}/`)}`);
      expect(sessionStorage.getItem('indezy.keycloak-sso-attempt')).toBe('pending');
      expect(routerSpy.navigate).not.toHaveBeenCalled();
      sessionStorage.removeItem('indezy.keycloak-sso-attempt');
    });

    it('signed in with a password, only shows the login screen even where Keycloak is', () => {
      const leave = spyOn(service as unknown as { leaveFor(url: string): void }, 'leaveFor');
      localStorageSpy.and.callFake((key: string) => key === 'indezy.sign-in' ? 'password' : null);

      service.logout(true);

      expect(leave).not.toHaveBeenCalled();
      expect(routerSpy.navigate).toHaveBeenCalledWith(['/login']);
    });

    it('should update currentUser$ to null on logout', () => {
      // Set a user first
      service['currentUserSubject'].next({
        id: 1,
        email: 'test@example.com',
        firstName: 'John',
        lastName: 'Doe'
      });

      service.logout();

      service.currentUser$.subscribe(user => {
        expect(user).toBeNull();
      });
    });
  });

  describe('startSsoLogin', () => {
    it('leaves for Keycloak\'s sign-in, to come back to the page asked for', () => {
      const leave = spyOn(service as unknown as { leaveFor(url: string): void }, 'leaveFor');
      sessionStorage.removeItem('indezy.keycloak-sso-attempt');

      service.startSsoLogin('https://indezy.swirlit.dev/projects?tab=2');

      expect(leave).toHaveBeenCalledOnceWith(
        `https://keycloak.swirlit.dev/oauth2/start?rd=${encodeURIComponent('https://indezy.swirlit.dev/projects?tab=2')}`);
      expect(sessionStorage.getItem('indezy.keycloak-sso-attempt')).toBe('pending');
      leave.calls.reset();
      service.startSsoLogin();
      expect(leave).toHaveBeenCalledOnceWith(
        `https://keycloak.swirlit.dev/oauth2/start?rd=${encodeURIComponent(window.location.href)}`);
      sessionStorage.removeItem('indezy.keycloak-sso-attempt');
    });
  });

  describe('initializeSso', () => {
    it('stores the session returned by the production Keycloak exchange', async () => {
      sessionStorage.setItem('indezy.keycloak-sso-attempt', 'pending');
      const initialization = service.initializeSso(true);
      const request = httpMock.expectOne('http://localhost:8080/api/auth/sso');
      expect(request.request.method).toBe('GET');
      request.flush(mockLoginResponse);

      await initialization;

      expect(localStorage.setItem).toHaveBeenCalledWith('indezy_token', mockLoginResponse.token);
      expect(localStorage.setItem).toHaveBeenCalledWith(
        'indezy_user',
        JSON.stringify(mockLoginResponse.user)
      );
    });

    it('does not exchange when SSO is disabled', async () => {
      await service.initializeSso(false);
      httpMock.expectNone('http://localhost:8080/api/auth/sso');
    });

    it('leaves public pages such as activity report validation to visitors without an account', async () => {
      const startSsoLogin = spyOn(service, 'startSsoLogin');
      await service.initializeSso(true, '/activity-report');
      await service.initializeSso(true, '/activity-report/');
      httpMock.expectNone('http://localhost:8080/api/auth/sso');
      expect(startSsoLogin).not.toHaveBeenCalled();
    });

    it('exchanges the session on the presentation page in the background without blocking startup or redirecting', async () => {
      const startSsoLogin = spyOn(service, 'startSsoLogin');
      for (const path of ['/', '/en']) {
        let resolved = false;
        const initialization = service.initializeSso(true, path).then(() => { resolved = true; });
        const req = httpMock.expectOne('http://localhost:8080/api/auth/sso');
        await initialization;
        expect(resolved).toBeTrue();
        req.flush({}, { status: 401, statusText: 'Unauthorized' });
      }
      expect(startSsoLogin).not.toHaveBeenCalled();
    });

    it('never sends a visitor to Keycloak on its own: without a Keycloak session, the login screen stays', async () => {
      const startSsoLogin = spyOn(service, 'startSsoLogin');
      const initialization = service.initializeSso(true, '/activity-reports-admin');
      httpMock.expectOne('http://localhost:8080/api/auth/sso').flush({}, { status: 401, statusText: 'Unauthorized' });

      await initialization;
      expect(startSsoLogin).not.toHaveBeenCalled();
    });

    it('leaves a session opened with a password as it is', async () => {
      spyOn(service, 'isAuthenticated').and.returnValue(true);
      localStorageSpy.and.callFake((key: string) => key === 'indezy.sign-in' ? 'password' : null);
      await service.initializeSso(true, '/dashboard');
      httpMock.expectNone('http://localhost:8080/api/auth/sso');
    });

    it('remembers a Keycloak session, so signing out ends it on the platform too', async () => {
      const initialization = service.initializeSso(true, '/dashboard');
      httpMock.expectOne('http://localhost:8080/api/auth/sso').flush(mockLoginResponse);
      await initialization;
      expect(localStorage.setItem).toHaveBeenCalledWith('indezy.sign-in', 'sso');
    });

    it('refreshes the Keycloak identity even when an app session already exists', async () => {
      spyOn(service, 'isAuthenticated').and.returnValue(true);
      const initialization = service.initializeSso(true);
      const request = httpMock.expectOne('http://localhost:8080/api/auth/sso');
      request.flush(mockLoginResponse);

      await initialization;
      expect(localStorage.setItem).toHaveBeenCalledWith('indezy_token', mockLoginResponse.token);
    });

    it('finishes cleanly when the Keycloak exchange is rejected', async () => {
      sessionStorage.setItem('indezy.keycloak-sso-attempt', 'pending');
      const initialization = service.initializeSso(true);
      const request = httpMock.expectOne('http://localhost:8080/api/auth/sso');
      request.flush({}, { status: 401, statusText: 'Unauthorized' });

      await expectAsync(initialization).toBeResolved();
      expect(localStorage.setItem).not.toHaveBeenCalled();
    });
  });

  describe('getToken', () => {
    it('should return token from localStorage', () => {
      localStorageSpy.and.returnValue('test-token');
      
      const token = service.getToken();
      
      expect(token).toBe('test-token');
      expect(localStorage.getItem).toHaveBeenCalledWith('indezy_token');
    });

    it('should return null when no token exists', () => {
      localStorageSpy.and.returnValue(null);
      
      const token = service.getToken();
      
      expect(token).toBeNull();
    });
  });

  describe('accounts on hold', () => {
    it('sends an account on hold to the choice of restoring it rather than to Keycloak again', async () => {
      routerSpy.navigate.and.returnValue(Promise.resolve(true));
      const initialization = service.initializeSso(true, '/dashboard');
      httpMock.expectOne('http://localhost:8080/api/auth/sso').flush({ accountOnHold: true, purgeOn: '2026-12-17' },
        { status: 409, statusText: 'Conflict' });
      await initialization;
      expect(routerSpy.navigate).toHaveBeenCalledWith(['/login'], { queryParams: { onHold: '2026-12-17', sso: 1 } });

      // Missing purgeOn falls back to empty string; default initializeSso in dev mode is a no-op
      const initNoPurge = service.initializeSso(true, '/dashboard');
      httpMock.expectOne('http://localhost:8080/api/auth/sso').flush({ accountOnHold: true },
        { status: 409, statusText: 'Conflict' });
      await initNoPurge;
      expect(routerSpy.navigate).toHaveBeenCalledWith(['/login'], { queryParams: { onHold: '', sso: 1 } });

      await service.initializeSso();
      httpMock.expectNone('http://localhost:8080/api/auth/sso');
    });

    it('restores an account on hold through Keycloak and forgets a session the server ended', () => {
      service.restoreSso().subscribe();
      const request = httpMock.expectOne('http://localhost:8080/api/auth/sso/restore');
      expect(request.request.method).toBe('POST');
      request.flush(mockLoginResponse);
      expect(localStorage.setItem).toHaveBeenCalledWith('indezy_token', mockLoginResponse.token);
      service.forgetSession();
      expect(localStorage.removeItem).toHaveBeenCalledWith('indezy_token');
      // On hold, not ended: nothing to tell.
      expect(service.takeEndedSession()).toBeFalse();
    });

    it('remembers a session forgotten as ended, told once', () => {
      service.forgetEndedSession();
      expect(localStorage.removeItem).toHaveBeenCalledWith('indezy_token');
      expect(service.takeEndedSession()).toBeTrue();
      expect(service.takeEndedSession()).toBeFalse();
    });
  });

  describe('completeOnboarding', () => {
    it('ends the welcome steps and keeps the stored user in step', () => {
      localStorageSpy.and.returnValue(JSON.stringify({ ...mockLoginResponse.user, onboardingPending: true }));
      const users: (User | null)[] = [];
      service.currentUser$.subscribe(user => users.push(user));

      service.completeOnboarding().subscribe();
      const request = httpMock.expectOne(`${environment.apiUrl}/users/onboarding/complete`);
      expect(request.request.method).toBe('POST');
      request.flush(null);

      expect(localStorage.setItem).toHaveBeenCalledWith('indezy_user',
        JSON.stringify({ ...mockLoginResponse.user, onboardingPending: false }));
      expect(users[users.length - 1]?.onboardingPending).toBeFalse();
    });

    it('stores nothing when no user is signed in', () => {
      service.completeOnboarding().subscribe();
      httpMock.expectOne(`${environment.apiUrl}/users/onboarding/complete`).flush(null);

      expect(localStorage.setItem).not.toHaveBeenCalled();
    });
  });

  describe('getUser', () => {
    it('should return user from localStorage', () => {
      const mockUser = {
        id: 1,
        email: 'test@example.com',
        firstName: 'Test',
        lastName: 'User'
      };
      localStorageSpy.and.returnValue(JSON.stringify(mockUser));
      
      const user = service.getUser();
      
      expect(user).toEqual(mockUser);
    });

    it('should return null when no user exists', () => {
      localStorageSpy.and.returnValue(null);
      
      const user = service.getUser();
      
      expect(user).toBeNull();
    });
  });

  describe('isAuthenticated', () => {
    it('should return false when no token exists', () => {
      spyOn(service, 'getToken').and.returnValue(null);
      
      const isAuth = service.isAuthenticated();
      
      expect(isAuth).toBeFalse();
    });

    it('should return true for valid JWT token', () => {
      const futureTime = Math.floor(Date.now() / 1000) + 3600; // 1 hour from now
      const validPayload = { exp: futureTime };
      const validToken = 'header.' + btoa(JSON.stringify(validPayload)) + '.signature';

      spyOn(service, 'getToken').and.returnValue(validToken);

      const isAuth = service.isAuthenticated();

      expect(isAuth).toBeTrue();
    });

    it('should return false for expired JWT token', () => {
      const pastTime = Math.floor(Date.now() / 1000) - 3600; // 1 hour ago
      const expiredPayload = { exp: pastTime };
      const expiredToken = 'header.' + btoa(JSON.stringify(expiredPayload)) + '.signature';

      spyOn(service, 'getToken').and.returnValue(expiredToken);

      const isAuth = service.isAuthenticated();

      expect(isAuth).toBeFalse();
    });

    it('reads a token whose payload is encoded base64url, as the server writes it', () => {
      // An address with '?' and an accented name give the '_' and '-' that plain base64 writes '/' and '+'.
      const payload = { sub: 'léa???~@example.com', name: 'Zoë', exp: Math.floor(Date.now() / 1000) + 3600 };
      const bytes = new TextEncoder().encode(JSON.stringify(payload));
      const encoded = btoa(String.fromCharCode(...bytes)).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
      expect(encoded).toMatch(/[-_]/);
      spyOn(service, 'getToken').and.returnValue('header.' + encoded + '.signature');

      expect(service.isAuthenticated()).toBeTrue();
    });

    it('should return false for invalid JWT token format', () => {
      spyOn(service, 'getToken').and.returnValue('invalid-token-format');

      const isAuth = service.isAuthenticated();

      expect(isAuth).toBeFalse();
    });

    it('should return false for expired JWT token', () => {
      const pastTime = Math.floor(Date.now() / 1000) - 3600; // 1 hour ago
      const expiredPayload = { exp: pastTime };
      const expiredToken = 'header.' + btoa(JSON.stringify(expiredPayload)) + '.signature';
      
      spyOn(service, 'getToken').and.returnValue(expiredToken);
      
      const isAuth = service.isAuthenticated();
      
      expect(isAuth).toBeFalse();
    });

    it('should return false for malformed JWT token', () => {
      spyOn(service, 'getToken').and.returnValue('invalid-token');
      
      const isAuth = service.isAuthenticated();
      
      expect(isAuth).toBeFalse();
    });
  });

  describe('public tools, SSO 2FA, session state, and corrupt storage', () => {
    it('skips SSO exchange on public calculator, facturx checker, and mission portal routes', async () => {
      for (const path of ['/calculateur-tjm', '/en/tjm-calculator', '/verificateur-facturx', '/en/facturx-checker', '/mission-portal/tok123']) {
        await service.initializeSso(true, path);
      }
      httpMock.expectNone('http://localhost:8080/api/auth/sso');
    });

    it('redirects to login with ssoTwoFactor=1 when SSO requires 2FA', async () => {
      routerSpy.navigate.and.returnValue(Promise.resolve(true));
      const init = service.initializeSso(true, '/dashboard');
      httpMock.expectOne('http://localhost:8080/api/auth/sso')
        .flush({ twoFactorRequired: true }, { status: 401, statusText: 'Unauthorized' });
      await init;
      expect(routerSpy.navigate).toHaveBeenCalledWith(['/login'], { queryParams: { ssoTwoFactor: 1 } });
    });

    it('does not open a session on register when email verification is required', () => {
      service.register(mockRegisterRequest).subscribe();
      httpMock.expectOne('http://localhost:8080/api/auth/register')
        .flush({ ...mockLoginResponse, emailVerificationRequired: true });
      expect(localStorage.setItem).not.toHaveBeenCalled();
    });

    it('tracks isSsoSession, updates current user safely, clears corrupt user JSON, and clears cashflow balance on logout', () => {
      localStorageSpy.and.callFake((key: string) => key === 'indezy.sign-in' ? 'sso' : null);
      expect(service.isSsoSession()).toBeTrue();

      // updateCurrentUser no-op when logged out, merges when logged in
      service.updateCurrentUser({ firstName: 'Ignored' });
      expect(localStorage.setItem).not.toHaveBeenCalled();

      localStorageSpy.and.callFake((key: string) => key === 'indezy_user' ? JSON.stringify(mockLoginResponse.user) : null);
      service.updateCurrentUser({ firstName: 'Updated' });
      expect(localStorage.setItem).toHaveBeenCalledWith('indezy_user',
        JSON.stringify({ ...mockLoginResponse.user, firstName: 'Updated' }));

      // Corrupt stored user JSON is removed and returns null
      localStorageSpy.and.callFake((key: string) => key === 'indezy_user' ? '{corrupt' : null);
      expect(service.getUser()).toBeNull();
      expect(localStorage.removeItem).toHaveBeenCalledWith('indezy_user');

      service.logout();
      expect(localStorage.removeItem).toHaveBeenCalledWith('indezy.cashflow.startingBalance');
    });
  });
});
