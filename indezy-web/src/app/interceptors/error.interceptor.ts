import { HttpContextToken, HttpInterceptorFn, HttpErrorResponse } from '@angular/common/http';
import { Injector, inject } from '@angular/core';
import { ActivatedRouteSnapshot, Router } from '@angular/router';
import { catchError, throwError } from 'rxjs';
import { authGuard } from '../guards/auth.guard';
import { AuthService } from '../services/auth/auth.service';
import { NotificationService } from '../services/notification/notification.service';

/**
 * Set on requests made in the background (a badge counting every few minutes), whose failures the user did not ask to
 * hear about, and on requests whose caller tells the failure itself: they are not reported here. An expired session
 * still signs out.
 */
export const SILENT_HTTP_ERRORS = new HttpContextToken<boolean>(() => false);

/** Whether the page shown needs an account: a public one (a booking link, a shared CV) is no reason to sign in. */
function onSignedInPage(router: Router): boolean {
  let route: ActivatedRouteSnapshot | null = router.routerState?.snapshot?.root ?? null;
  while (route) {
    if (route.routeConfig?.canActivate?.includes(authGuard)) {
      return true;
    }
    route = route.firstChild;
  }
  return false;
}

/** Authentication endpoints report bad credentials themselves; a 401 there is not an expired session. */
const AUTH_ENDPOINT = /\/auth\/(login|register|sso)(\?|$)/;

export const errorInterceptor: HttpInterceptorFn = (req, next) => {
  const router = inject(Router);
  const authService = inject(AuthService);
  // Resolved lazily: TranslateService (a NotificationService dependency) loads its
  // translation files through HttpClient, so injecting it eagerly here is circular.
  const injector = inject(Injector);
  const silent = req.context.get(SILENT_HTTP_ERRORS);
  const notify = (messageKey: string): void => {
    if (!silent) {
      injector.get(NotificationService).error(messageKey, 5000);
    }
  };
  // A background request's failure is expected now and then (offline, a deploy): kept out of the console's errors, a warning.
  const report = (what: string, error: HttpErrorResponse): void => (silent ? console.warn : console.error)(what, error);

  return next(req).pipe(
    catchError((error: HttpErrorResponse) => {
      if (error.status === 401) {
        // Expired or invalid session: sign out and go to the login page, back to the page left once signed in again.
        // Several requests failing together, the first one does it: it signs out, so the others find no session left.
        const left = router.url ?? '';
        if (!AUTH_ENDPOINT.test(req.url) && authService.getToken() && !/^\/(login|register)([/?#;]|$)/.test(left)) {
          if (!onSignedInPage(router)) {
            // A public page (or the app still starting): the ended session is forgotten, the visitor stays.
            authService.forgetSession();
            return throwError(() => error);
          }
          authService.logout();
          injector.get(NotificationService).sessionEnded();
          if (left && left !== '/') {
            router.navigate(['/login'], { queryParams: { returnUrl: left } });
          } else {
            router.navigate(['/login']);
          }
        }
      } else if (error.status === 403) {
        notify('errors.forbidden');
      } else if (error.status === 404) {
        // Resource-level misses belong to the requesting component. Redirecting
        // globally would replace an otherwise healthy authenticated page.
        report('Resource not found:', error);
      } else if (error.status === 0) {
        // Keep the user on the current screen; the requesting component decides how to recover.
        report('Network error occurred:', error);
        // Offline, reads come from what the app kept; anything else waits for the connection.
        notify(globalThis.navigator?.onLine === false ? 'errors.offline' : 'errors.networkError');
      } else if (error.status >= 500) {
        report('Server error occurred:', error);
        notify('errors.serverError');
      } else {
        // Other HTTP errors
        report('HTTP error occurred:', error);
      }

      return throwError(() => error);
    })
  );
};
