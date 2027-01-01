import { Injectable, inject } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable, tap } from 'rxjs';

import { environment } from '../../../environments/environment';
import { UserManagementService } from '../user-management/user-management.service';

/** Deleting one's own account: on hold at once, deleted for good after 30 days unless restored by signing in. */
@Injectable({
  providedIn: 'root'
})
export class AccountDeletionService {
  private readonly http = inject(HttpClient);
  private readonly users = inject(UserManagementService, { optional: true });

  /** Puts the account on hold, confirmed with its email (plus password/TOTP when applicable); answers the purge day. */
  request(confirmation: string, currentPassword?: string, totpCode?: string): Observable<{ purgeOn: string }> {
    const body: { confirmation: string; currentPassword?: string; totpCode?: string } = { confirmation };
    if (currentPassword) {
      body.currentPassword = currentPassword;
    }
    if (totpCode) {
      body.totpCode = totpCode;
    }
    return this.http.post<{ purgeOn: string }>(`${environment.apiUrl}/users/me/deletion`, body)
      .pipe(tap(() => this.users?.syncUserVersion?.(null)));
  }
}
