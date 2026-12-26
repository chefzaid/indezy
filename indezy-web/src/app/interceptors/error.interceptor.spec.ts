import { TestBed } from '@angular/core/testing';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { HttpClient, HttpContext, provideHttpClient, withInterceptors, HttpErrorResponse } from '@angular/common/http';
import { Router } from '@angular/router';
import { SILENT_HTTP_ERRORS, errorInterceptor } from './error.interceptor';
import { AuthService } from '../services/auth/auth.service';
import { authGuard } from '../guards/auth.guard';
import { NotificationService } from '../services/notification/notification.service';

const signedInPage = { snapshot: { root: { routeConfig: null, firstChild: { routeConfig: { canActivate: [authGuard] }, firstChild: null } } } };

describe('errorInterceptor', () => {
  let httpClient: HttpClient;
  let httpMock: HttpTestingController;
  let authService: jasmine.SpyObj<AuthService>;
  let router: jasmine.SpyObj<Router>;
  let notificationService: jasmine.SpyObj<NotificationService>;

  beforeEach(() => {
    const authServiceSpy = jasmine.createSpyObj('AuthService', ['logout', 'forgetSession', 'getToken', 'forgetEndedSession']);
    authServiceSpy.getToken.and.returnValue('header.payload.signature');
    const routerSpy = jasmine.createSpyObj('Router', ['navigate', 'getCurrentNavigation']);
    // Navigating to the login page, the router is on its way there until the next request fails.
    routerSpy.navigate.and.callFake((commands: string[]) => {
      routerSpy.getCurrentNavigation.and.returnValue({ extractedUrl: { toString: () => commands.join('/') } });
      return Promise.resolve(true);
    });
    routerSpy.getCurrentNavigation.and.returnValue(null);
    // On a page that needs an account, unless a test opens a public one.
    routerSpy.routerState = signedInPage;
    const notificationServiceSpy = jasmine.createSpyObj('NotificationService', ['error', 'sessionEnded']);

    TestBed.configureTestingModule({
      providers: [
        { provide: AuthService, useValue: authServiceSpy },
        { provide: Router, useValue: routerSpy },
        { provide: NotificationService, useValue: notificationServiceSpy },
        provideHttpClient(withInterceptors([errorInterceptor])),
        provideHttpClientTesting()
      ]
    });

    httpClient = TestBed.inject(HttpClient);
    httpMock = TestBed.inject(HttpTestingController);
    authService = TestBed.inject(AuthService) as jasmine.SpyObj<AuthService>;
    router = TestBed.inject(Router) as jasmine.SpyObj<Router>;
    notificationService = TestBed.inject(NotificationService) as jasmine.SpyObj<NotificationService>;
  });

  afterEach(() => {
    httpMock.verify();
  });

  it('should be created', () => {
    expect(errorInterceptor).toBeTruthy();
  });

  describe('401 Unauthorized errors', () => {
    it('should call authService.forgetSession() on 401 error', () => {
      const testUrl = '/api/protected';

      httpClient.get(testUrl).subscribe({
        next: () => fail('Expected error'),
        error: (error: HttpErrorResponse) => {
          expect(error.status).toBe(401);
          expect(authService.forgetSession).toHaveBeenCalled();
        }
      });

      const req = httpMock.expectOne(testUrl);
      req.flush('Unauthorized', { status: 401, statusText: 'Unauthorized' });
    });

    it('should navigate to login page on 401 error', () => {
      const testUrl = '/api/secure';

      httpClient.get(testUrl).subscribe({
        next: () => fail('Expected error'),
        error: (error: HttpErrorResponse) => {
          expect(error.status).toBe(401);
          expect(router.navigate).toHaveBeenCalledWith(['/login']);
        }
      });

      const req = httpMock.expectOne(testUrl);
      req.flush('Unauthorized', { status: 401, statusText: 'Unauthorized' });
    });

    it('should pass through the 401 error after handling', () => {
      const testUrl = '/api/test';

      httpClient.get(testUrl).subscribe({
        next: () => fail('Expected error'),
        error: (error: HttpErrorResponse) => {
          expect(error.status).toBe(401);
          expect(error.statusText).toBe('Unauthorized');
          expect(error.error).toBe('Token expired');
        }
      });

      const req = httpMock.expectOne(testUrl);
      req.flush('Token expired', { status: 401, statusText: 'Unauthorized' });
    });
  });

  describe('an expired session', () => {
    const expire = (url: string): void => {
      httpClient.get(url).subscribe({ error: () => undefined });
      httpMock.expectOne(url).flush('Token expired', { status: 401, statusText: 'Unauthorized' });
    };

    it('goes back to the page left once signed in again, saying why', () => {
      (router as unknown as { url: string }).url = '/projects/7?tab=steps';
      expire('/api/projects/7');

      expect(authService.forgetSession).toHaveBeenCalled();
      expect(router.navigate).toHaveBeenCalledWith(['/login'], { queryParams: { returnUrl: '/projects/7?tab=steps' } });
      expect(notificationService.sessionEnded).toHaveBeenCalled();
    });

    it('signs out once when several requests fail together, the first one ending the session', () => {
      (router as unknown as { url: string }).url = '/projects/7';
      authService.forgetSession.and.callFake(() => authService.getToken.and.returnValue(null));
      expire('/api/projects/7');
      expire('/api/projects/7/notes');

      expect(authService.forgetSession).toHaveBeenCalledTimes(1);
      expect(notificationService.sessionEnded).toHaveBeenCalledTimes(1);
    });

    it('forgets the session quietly on a public page, the visitor staying on it', () => {
      (router as unknown as { url: string; routerState: unknown }).url = '/book/alice';
      (router as unknown as { routerState: unknown }).routerState = { snapshot: { root: { routeConfig: null,
        firstChild: { routeConfig: { path: 'book/:slug' }, firstChild: null } } } };
      expire('/api/network/notifications/unread');

      expect(authService.forgetEndedSession).toHaveBeenCalled();
      expect(authService.logout).not.toHaveBeenCalled();
      expect(router.navigate).not.toHaveBeenCalled();
      expect(notificationService.sessionEnded).not.toHaveBeenCalled();
    });

    it('still goes to the login page when the session was already forgotten while the app started', () => {
      (router as unknown as { url: string }).url = '/dashboard';
      authService.getToken.and.returnValue(null);
      expire('/api/projects/stats/dashboard/1');

      expect(authService.forgetSession).not.toHaveBeenCalled();
      expect(notificationService.sessionEnded).toHaveBeenCalled();
      expect(router.navigate).toHaveBeenCalledWith(['/login'], { queryParams: { returnUrl: '/dashboard' } });
    });

    it('does nothing more once on the login page, several requests failing together', () => {
      (router as unknown as { url: string }).url = '/login?returnUrl=%2Fprojects%2F7';
      expire('/api/network/notifications/unread');

      expect(authService.forgetSession).not.toHaveBeenCalled();
      expect(router.navigate).not.toHaveBeenCalled();
    });
  });

  describe('403 Forbidden errors', () => {
    it('keeps the user on the page and reports the denied access', () => {
      const testUrl = '/api/admin';

      httpClient.get(testUrl).subscribe({
        next: () => fail('Expected error'),
        error: (error: HttpErrorResponse) => {
          expect(error.status).toBe(403);
          expect(router.navigate).not.toHaveBeenCalled();
          expect(notificationService.error).toHaveBeenCalledWith('errors.forbidden', 5000);
        }
      });

      const req = httpMock.expectOne(testUrl);
      req.flush('Access denied', { status: 403, statusText: 'Forbidden' });
    });

    it('should not call authService.logout() on 403 error', () => {
      const testUrl = '/api/forbidden';

      httpClient.get(testUrl).subscribe({
        next: () => fail('Expected error'),
        error: () => {
          expect(authService.logout).not.toHaveBeenCalled();
        }
      });

      const req = httpMock.expectOne(testUrl);
      req.flush('Forbidden', { status: 403, statusText: 'Forbidden' });
    });
  });

  describe('413 & 429 quota and rate-limit errors', () => {
    it('notifies storage quota exceeded on 413', () => {
      spyOn(console, 'error');
      httpClient.post('/api/projects/1/attachments', {}).subscribe({
        next: () => fail('Expected error'),
        error: (error: HttpErrorResponse) => {
          expect(error.status).toBe(413);
          expect(notificationService.error).toHaveBeenCalledWith('errors.storageQuotaExceeded', 5000);
        }
      });
      httpMock.expectOne('/api/projects/1/attachments').flush('Storage Quota Exceeded', { status: 413, statusText: 'Payload Too Large' });
    });

    it('notifies rate limit exceeded on 429', () => {
      spyOn(console, 'error');
      httpClient.get('/api/projects').subscribe({
        next: () => fail('Expected error'),
        error: (error: HttpErrorResponse) => {
          expect(error.status).toBe(429);
          expect(notificationService.error).toHaveBeenCalledWith('errors.tooManyRequests', 5000);
        }
      });
      httpMock.expectOne('/api/projects').flush('Too Many Requests', { status: 429, statusText: 'Too Many Requests' });
    });
  });

  describe('404 Not Found errors', () => {
    it('should leave resource-level 404 handling to the requesting component', () => {
      const testUrl = '/api/nonexistent';
      spyOn(console, 'error');

      httpClient.get(testUrl).subscribe({
        next: () => fail('Expected error'),
        error: (error: HttpErrorResponse) => {
          expect(error.status).toBe(404);
          expect(router.navigate).not.toHaveBeenCalled();
          expect(console.error).toHaveBeenCalledWith('Resource not found:', error);
        }
      });

      const req = httpMock.expectOne(testUrl);
      req.flush('Resource not found', { status: 404, statusText: 'Not Found' });
    });
  });

  describe('500 Server errors', () => {
    it('reports 500 errors without leaving the current page', () => {
      const testUrl = '/api/server-error';

      httpClient.get(testUrl).subscribe({
        next: () => fail('Expected error'),
        error: (error: HttpErrorResponse) => {
          expect(error.status).toBe(500);
          expect(router.navigate).not.toHaveBeenCalled();
          expect(notificationService.error).toHaveBeenCalledWith('errors.serverError', 5000);
        }
      });

      const req = httpMock.expectOne(testUrl);
      req.flush('Internal server error', { status: 500, statusText: 'Internal Server Error' });
    });

    it('should handle 502 Bad Gateway errors', () => {
      const testUrl = '/api/gateway-error';

      httpClient.get(testUrl).subscribe({
        next: () => fail('Expected error'),
        error: (error: HttpErrorResponse) => {
          expect(error.status).toBe(502);
          expect(router.navigate).not.toHaveBeenCalled();
          expect(notificationService.error).toHaveBeenCalledWith('errors.serverError', 5000);
        }
      });

      const req = httpMock.expectOne(testUrl);
      req.flush('Bad Gateway', { status: 502, statusText: 'Bad Gateway' });
    });

    it('should handle 503 Service Unavailable errors', () => {
      const testUrl = '/api/unavailable';

      httpClient.get(testUrl).subscribe({
        next: () => fail('Expected error'),
        error: (error: HttpErrorResponse) => {
          expect(error.status).toBe(503);
          expect(router.navigate).not.toHaveBeenCalled();
          expect(notificationService.error).toHaveBeenCalledWith('errors.serverError', 5000);
        }
      });

      const req = httpMock.expectOne(testUrl);
      req.flush('Service Unavailable', { status: 503, statusText: 'Service Unavailable' });
    });
  });

  describe('other HTTP errors', () => {
    it('should pass through 400 Bad Request without special handling', () => {
      const testUrl = '/api/bad-request';

      httpClient.get(testUrl).subscribe({
        next: () => fail('Expected error'),
        error: (error: HttpErrorResponse) => {
          expect(error.status).toBe(400);
          expect(router.navigate).not.toHaveBeenCalled();
          expect(authService.logout).not.toHaveBeenCalled();
        }
      });

      const req = httpMock.expectOne(testUrl);
      req.flush('Bad Request', { status: 400, statusText: 'Bad Request' });
    });

    it('should pass through 422 Unprocessable Entity without special handling', () => {
      const testUrl = '/api/validation-error';

      httpClient.get(testUrl).subscribe({
        next: () => fail('Expected error'),
        error: (error: HttpErrorResponse) => {
          expect(error.status).toBe(422);
          expect(router.navigate).not.toHaveBeenCalled();
          expect(authService.logout).not.toHaveBeenCalled();
        }
      });

      const req = httpMock.expectOne(testUrl);
      req.flush('Validation Error', { status: 422, statusText: 'Unprocessable Entity' });
    });

    it('should not report rejected methods or media types (405, 406, 415) as server errors', () => {
      const rejections = [
        { status: 405, statusText: 'Method Not Allowed' },
        { status: 406, statusText: 'Not Acceptable' },
        { status: 415, statusText: 'Unsupported Media Type' }
      ];

      for (const rejection of rejections) {
        const testUrl = `/api/rejected-${rejection.status}`;
        httpClient.get(testUrl).subscribe({
          next: () => fail('Expected error'),
          error: (error: HttpErrorResponse) => expect(error.status).toBe(rejection.status)
        });
        httpMock.expectOne(testUrl).flush('Rejected', rejection);
      }

      expect(notificationService.error).not.toHaveBeenCalled();
      expect(router.navigate).not.toHaveBeenCalled();
      expect(authService.logout).not.toHaveBeenCalled();
    });
  });

  describe('successful requests', () => {
    it('should pass through successful requests unchanged', () => {
      const testUrl = '/api/success';
      const responseData = { message: 'Success' };

      httpClient.get(testUrl).subscribe(response => {
        expect(response).toEqual(responseData);
        expect(router.navigate).not.toHaveBeenCalled();
        expect(authService.logout).not.toHaveBeenCalled();
      });

      const req = httpMock.expectOne(testUrl);
      req.flush(responseData);
    });

    it('should handle 201 Created responses', () => {
      const testUrl = '/api/create';
      const responseData = { id: 1, name: 'Created' };

      httpClient.post(testUrl, {}).subscribe(response => {
        expect(response).toEqual(responseData);
        expect(router.navigate).not.toHaveBeenCalled();
        expect(authService.logout).not.toHaveBeenCalled();
      });

      const req = httpMock.expectOne(testUrl);
      req.flush(responseData, { status: 201, statusText: 'Created' });
    });
  });

  describe('multiple errors', () => {
    it('should handle multiple 401 errors correctly', () => {
      const urls = ['/api/test1', '/api/test2'];

      urls.forEach(url => {
        httpClient.get(url).subscribe({
          next: () => fail('Expected error'),
          error: (error: HttpErrorResponse) => {
            expect(error.status).toBe(401);
          }
        });
      });

      urls.forEach(url => {
        const req = httpMock.expectOne(url);
        req.flush('Unauthorized', { status: 401, statusText: 'Unauthorized' });
      });

      // The first drops the session and heads for the login page; the second finds it on its way there.
      expect(authService.forgetSession).toHaveBeenCalledTimes(1);
      expect(router.navigate).toHaveBeenCalledTimes(1);
    });
  });

  describe('error handling edge cases', () => {
    it('says a request failed because the browser is offline', () => {
      spyOnProperty(navigator, 'onLine').and.returnValue(false);
      httpClient.post('/api/offline', {}).subscribe({ error: () => undefined });
      httpMock.expectOne('/api/offline').error(new ProgressEvent('error'));
      expect(notificationService.error).toHaveBeenCalledWith('errors.offline', 5000);
    });

    it('should handle network errors', () => {
      const testUrl = '/api/network-error';

      httpClient.get(testUrl).subscribe({
        next: () => fail('Expected error'),
        error: (error: HttpErrorResponse) => {
          expect(error.status).toBe(0);
          expect(error.error instanceof ProgressEvent).toBeTruthy();
          expect(router.navigate).not.toHaveBeenCalled();
          expect(notificationService.error).toHaveBeenCalledWith('errors.networkError', 5000);
        }
      });

      const req = httpMock.expectOne(testUrl);
      req.error(new ProgressEvent('error'));
    });

    it('should handle timeout errors', () => {
      const testUrl = '/api/timeout';

      httpClient.get(testUrl).subscribe({
        next: () => fail('Expected error'),
        error: (error: HttpErrorResponse) => {
          expect(error.status).toBe(0);
        }
      });

      const req = httpMock.expectOne(testUrl);
      req.error(new ProgressEvent('timeout'));
    });
  });

  it('reports nothing for a background request, and still signs out when the session expired', () => {
    spyOn(console, 'error');
    spyOn(console, 'warn');
    const silent = { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) };
    httpClient.get('/api/offers/searches/alerts', silent).subscribe({ error: () => undefined });
    httpMock.expectOne('/api/offers/searches/alerts').flush('Down', { status: 503, statusText: 'Unavailable' });
    httpClient.get('/api/offers/searches/alerts', silent).subscribe({ error: () => undefined });
    httpMock.expectOne('/api/offers/searches/alerts').error(new ProgressEvent('offline'));

    expect(notificationService.error).not.toHaveBeenCalled();
    // Kept out of the console's errors too, as a warning.
    expect(console.error).not.toHaveBeenCalled();
    expect(console.warn).toHaveBeenCalledWith('Server error occurred:', jasmine.any(HttpErrorResponse));

    httpClient.get('/api/offers/searches/alerts', silent).subscribe({ error: () => undefined });
    httpMock.expectOne('/api/offers/searches/alerts').flush('Expired', { status: 401, statusText: 'Unauthorized' });
    expect(authService.forgetSession).toHaveBeenCalled();
  });

  it('handles 401 safely when routerState is absent', () => {
    const savedState = router.routerState;
    Object.defineProperty(router, 'routerState', { value: undefined, configurable: true });
    try {
      httpClient.get('/api/public/ping').subscribe({ error: () => undefined });
      httpMock.expectOne('/api/public/ping').flush('Expired', { status: 401, statusText: 'Unauthorized' });
      expect(authService.forgetSession).not.toHaveBeenCalled();
    } finally {
      Object.defineProperty(router, 'routerState', { value: savedState, configurable: true });
    }
  });
});
