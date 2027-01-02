import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpContext } from '@angular/common/http';
import { Observable, tap } from 'rxjs';
import { environment } from '../../../environments/environment';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { PublicProfile, PublicProfileSettings } from '../../models';
import { UserManagementService } from '../user-management/user-management.service';

/** The account's public profile: its settings, and the page anyone with the link reads. */
@Injectable({
  providedIn: 'root'
})
export class PublicProfileService {
  private readonly API_URL = environment.apiUrl;
  private readonly users = inject(UserManagementService, { optional: true });

  constructor(private readonly http: HttpClient) {}

  settings(): Observable<PublicProfileSettings> {
    return this.http.get<PublicProfileSettings>(`${this.API_URL}/users/public-profile`)
      .pipe(tap(settings => this.users?.syncUserVersion?.(settings?.version)));
  }

  save(settings: PublicProfileSettings): Observable<PublicProfileSettings> {
    const version = this.users?.resolveUserVersion
      ? this.users.resolveUserVersion(settings.version)
      : (settings.version ?? this.users?.currentUserVersion?.());
    const { version: _stale, ...rest } = settings;
    const payload: PublicProfileSettings = version !== undefined ? { ...rest, version } : rest;
    return this.http.put<PublicProfileSettings>(`${this.API_URL}/users/public-profile`, payload)
      .pipe(tap({
        next: saved => this.users?.syncUserVersion?.(saved?.version),
        error: (err: { status?: number }) => { if (err?.status === 409) { this.users?.syncUserVersion?.(null); } }
      }));
  }

  /** A shown profile; 404 when the address is unknown or the profile turned off. The page tells a failure itself. */
  view(slug: string): Observable<PublicProfile> {
    return this.http.get<PublicProfile>(`${this.API_URL}/public/profiles/${encodeURIComponent(slug)}`,
      { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }
}
