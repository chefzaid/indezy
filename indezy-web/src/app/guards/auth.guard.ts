import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { AuthService } from '../services/auth/auth.service';
import { NotificationService } from '../services/notification/notification.service';

export const authGuard: CanActivateFn = (route, state) => {
  const authService = inject(AuthService);
  const router = inject(Router);

  if (authService.isAuthenticated()) {
    return true;
  } else {
    if (authService.takeEndedSession()) {
      // The server refused the session as the app started: said so, as when it ends on an open page.
      inject(NotificationService).sessionEnded();
    }
    void router.navigate(['/login'], { queryParams: { returnUrl: state.url } });
    return false;
  }
};
