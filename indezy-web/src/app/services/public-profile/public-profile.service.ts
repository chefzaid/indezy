import { Injectable } from '@angular/core';
import { HttpClient, HttpContext } from '@angular/common/http';
import { Observable } from 'rxjs';
import { environment } from '../../../environments/environment';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { PublicProfile, PublicProfileSettings } from '../../models';

/** The account's public profile: its settings, and the page anyone with the link reads. */
@Injectable({
  providedIn: 'root'
})
export class PublicProfileService {
  private readonly API_URL = environment.apiUrl;

  constructor(private readonly http: HttpClient) {}

  settings(): Observable<PublicProfileSettings> {
    return this.http.get<PublicProfileSettings>(`${this.API_URL}/users/public-profile`);
  }

  save(settings: PublicProfileSettings): Observable<PublicProfileSettings> {
    return this.http.put<PublicProfileSettings>(`${this.API_URL}/users/public-profile`, settings);
  }

  /** A shown profile; 404 when the address is unknown or the profile turned off. The page tells a failure itself. */
  view(slug: string): Observable<PublicProfile> {
    return this.http.get<PublicProfile>(`${this.API_URL}/public/profiles/${encodeURIComponent(slug)}`,
      { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }
}
