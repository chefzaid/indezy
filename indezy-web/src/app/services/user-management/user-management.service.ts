import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpContext } from '@angular/common/http';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { Observable, tap } from 'rxjs';
import { BillingService } from '../billing/billing.service';
import { NetworkService } from '../network/network.service';
import { SharedReads } from '../shared-reads/shared-reads.service';
import { environment } from '../../../environments/environment';
import {
  UserProfile,
  UserNotificationSettings,
  UserPreferences,
  PasswordChangeRequest,
  WorkspaceImportReport,
  StorageUsage
} from '../../models/user-management.models';
import { AiProfileImport } from '../../models/ai.models';

export interface SecuritySettings {
  twoFactorEnabled: boolean;
  lastPasswordChange: Date;
}

export interface TwoFactorSetup {
  secret: string;
  otpauthUri: string;
  recoveryCodes?: string[];
}

/** The file a dossier de compétences is downloaded as. */
export type DossierFormat = 'PDF' | 'DOCX';

@Injectable({
  providedIn: 'root'
})
export class UserManagementService {
  private readonly API_URL = `${environment.apiUrl}/users`;
  private readonly network = inject(NetworkService, { optional: true });
  /** Latest known optimistic-lock version of the backing User row, shared across profile tabs, preferences, notifications, public profile & dashboard. */
  private latestUserVersion?: number;
  /** Set when a non-version-returning endpoint mutates User so callers do not fall back to a known-stale local version. */
  private userVersionInvalidated = false;
  private readonly billingService = inject(BillingService, { optional: true });

  constructor(private readonly http: HttpClient, private readonly sharedReads: SharedReads) {}

  /** Returns the latest observed User @Version across all User-backed endpoints, if known. */
  currentUserVersion(): number | undefined {
    return this.latestUserVersion;
  }

  /**
   * Resolves the safest User @Version to send: returns `undefined` after an invalidating mutation until a fresh
   * User version is observed, preventing components from falling back to a stale cached local version.
   */
  resolveUserVersion(localFallback?: number): number | undefined {
    return this.userVersionInvalidated ? undefined : (this.latestUserVersion ?? localFallback);
  }

  /** Records the latest User @Version returned by any User-backed endpoint (null invalidates stale local versions). */
  syncUserVersion(version?: number | null): void {
    if (version === null) {
      this.latestUserVersion = undefined;
      this.userVersionInvalidated = true;
    } else if (typeof version === 'number') {
      this.latestUserVersion = version;
      this.userVersionInvalidated = false;
    }
  }

  // Profile Management
  /** The profile; {@code silent} for a read beside a page that does without it (a match score left at 0). */
  getUserProfile(silent = false): Observable<UserProfile> {
    return this.http.get<UserProfile>(`${this.API_URL}/profile`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, silent) })
      .pipe(tap(profile => this.syncUserVersion(profile?.version)));
  }

  updateUserProfile(profile: Partial<UserProfile>): Observable<UserProfile> {
    const resolved = this.resolveUserVersion(profile.version);
    const { version: _stale, ...rest } = profile;
    const payload: Partial<UserProfile> = resolved !== undefined ? { ...rest, version: resolved } : rest;
    return this.http.put<UserProfile>(`${this.API_URL}/profile`, payload)
      .pipe(tap({
        next: saved => {
          this.syncUserVersion(saved?.version);
          this.billingService?.syncBillingVersion?.(null);
        },
        error: (err: { status?: number }) => { if (err?.status === 409) { this.syncUserVersion(null); } }
      }));
  }

  /** Uploads an avatar image; resolves with the stored avatar (a data URL) as plain text. */
  uploadAvatar(file: Blob, filename = 'avatar.jpg', version?: number): Observable<string> {
    const formData = new FormData();
    formData.append('file', file, filename);
    const resolved = this.resolveUserVersion(version);
    const options = resolved !== undefined
      ? { responseType: 'text' as const, params: { version: String(resolved) } }
      : { responseType: 'text' as const };
    return this.http.post(`${this.API_URL}/avatar`, formData, options)
      .pipe(tap({
        next: () => this.syncUserVersion(null),
        error: (err: { status?: number }) => { if (err?.status === 409) { this.syncUserVersion(null); } }
      }));
  }

  /** A CV read without AI, by its headings and patterns. */
  cvImport(file: File): Observable<AiProfileImport> {
    const form = new FormData();
    form.append('file', file);
    return this.http.post<AiProfileImport>(`${this.API_URL}/profile-import/cv`, form);
  }

  /** LinkedIn's data archive (the ZIP of Get a copy of your data) read into the profile's fields, nothing saved. */
  linkedInImport(file: File): Observable<AiProfileImport> {
    const form = new FormData();
    form.append('file', file);
    return this.http.post<AiProfileImport>(`${this.API_URL}/profile-import/linkedin`, form);
  }

  // Password Management
  changePassword(passwordData: PasswordChangeRequest): Observable<boolean> {
    const resolved = this.resolveUserVersion(passwordData.version);
    const { version: _stale, ...rest } = passwordData;
    const payload: PasswordChangeRequest = resolved !== undefined ? { ...rest, version: resolved } : rest;
    return this.http.post<boolean>(`${this.API_URL}/change-password`, payload)
      .pipe(tap({
        next: () => this.syncUserVersion(null),
        error: (err: { status?: number }) => { if (err?.status === 409) { this.syncUserVersion(null); } }
      }));
  }

  // Preferences Management
  /**
   * The account's preferences. The page's parts reading them at once (the shell, the dashboard, the profile's tabs) share
   * one request, read quietly: each caller says itself what failed, or falls back.
   */
  getUserPreferences(): Observable<UserPreferences> {
    return this.sharedReads.share('preferences', () =>
      this.http.get<UserPreferences>(`${this.API_URL}/preferences`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) })
        .pipe(tap(prefs => this.syncUserVersion(prefs?.version))));
  }

  updateUserPreferences(preferences: Partial<UserPreferences>): Observable<UserPreferences> {
    const resolved = this.resolveUserVersion(preferences.version);
    const { version: _stale, ...rest } = preferences;
    const payload: Partial<UserPreferences> = resolved !== undefined ? { ...rest, version: resolved } : rest;
    return this.http.put<UserPreferences>(`${this.API_URL}/preferences`, payload)
      .pipe(tap({
        next: saved => this.syncUserVersion(saved?.version),
        error: (err: { status?: number }) => { if (err?.status === 409) { this.syncUserVersion(null); } }
      }));
  }

  // Notification Settings
  /** The account's notification settings, shared and read quietly as the preferences. */
  getNotificationSettings(): Observable<UserNotificationSettings> {
    return this.sharedReads.share('notifications', () =>
      this.http.get<UserNotificationSettings>(`${this.API_URL}/notifications`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) })
        .pipe(tap(settings => this.syncUserVersion(settings?.version))));
  }

  updateNotificationSettings(settings: Partial<UserNotificationSettings>): Observable<UserNotificationSettings> {
    const resolved = this.resolveUserVersion(settings.version);
    const { version: _stale, ...rest } = settings;
    const payload: Partial<UserNotificationSettings> = resolved !== undefined ? { ...rest, version: resolved } : rest;
    return this.http.put<UserNotificationSettings>(`${this.API_URL}/notifications`, payload)
      .pipe(tap({
        next: saved => this.syncUserVersion(saved?.version),
        error: (err: { status?: number }) => { if (err?.status === 409) { this.syncUserVersion(null); } }
      }));
  }

  sendTestDigest(): Observable<void> {
    return this.http.post<void>(`${this.API_URL}/notifications/test-digest`, null)
      .pipe(tap(() => this.syncUserVersion(null)));
  }

  unsubscribeAllEmails(version?: number): Observable<UserNotificationSettings> {
    const resolved = this.resolveUserVersion(version);
    const options = resolved !== undefined ? { params: { version: String(resolved) } } : {};
    return this.http.post<UserNotificationSettings>(`${this.API_URL}/notifications/unsubscribe-all`, null, options)
      .pipe(tap({
        next: saved => {
          this.syncUserVersion(saved?.version);
          this.network?.syncMemberVersion?.(null);
        },
        error: (err: { status?: number }) => {
          if (err?.status === 409) {
            this.syncUserVersion(null);
          }
        }
      }));
  }

  // Security Management
  getSecuritySettings(): Observable<SecuritySettings> {
    // Read beside the page's own content by callers that handle a failure themselves.
    return this.http.get<SecuritySettings>(`${this.API_URL}/security`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  enableTwoFactor(version?: number): Observable<TwoFactorSetup> {
    const resolved = this.resolveUserVersion(version);
    const options = resolved !== undefined ? { params: { version: String(resolved) } } : {};
    return this.http.post<TwoFactorSetup>(`${this.API_URL}/security/2fa/enable`, {}, options)
      .pipe(tap({
        next: () => this.syncUserVersion(null),
        error: (err: { status?: number }) => { if (err?.status === 409) { this.syncUserVersion(null); } }
      }));
  }

  verifyTwoFactor(code: string, version?: number): Observable<boolean> {
    const resolved = this.resolveUserVersion(version);
    const payload = resolved !== undefined ? { code, version: resolved } : { code };
    return this.http.post<boolean>(`${this.API_URL}/security/2fa/verify`, payload)
      .pipe(tap({
        next: () => this.syncUserVersion(null),
        error: (err: { status?: number }) => { if (err?.status === 409) { this.syncUserVersion(null); } }
      }));
  }

  disableTwoFactor(code: string, version?: number): Observable<boolean> {
    const resolved = this.resolveUserVersion(version);
    const payload = resolved !== undefined ? { code, version: resolved } : { code };
    return this.http.post<boolean>(`${this.API_URL}/security/2fa/disable`, payload)
      .pipe(tap({
        next: () => this.syncUserVersion(null),
        error: (err: { status?: number }) => { if (err?.status === 409) { this.syncUserVersion(null); } }
      }));
  }

  /** The dossier de compétences as a PDF, or as an editable Word document for {@code DOCX}. */
  downloadDossier(layout: 'NAMED' | 'ANONYMOUS', language: 'FR' | 'EN', format: DossierFormat = 'PDF'): Observable<Blob> {
    return this.http.get(`${this.API_URL}/dossier`, { params: { layout, language, ...(format === 'DOCX' ? { format } : {}) }, responseType: 'blob' });
  }

  exportUserData(): Observable<Blob> {
    return this.http.get(`${this.API_URL}/export`, { responseType: 'blob' });
  }

  /** Live storage consumption across all uploaded files vs the per-user quota. */
  getStorageUsage(): Observable<StorageUsage> {
    return this.http.get<StorageUsage>(`${this.API_URL}/storage`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  /** What importing the export file would add to the workspace, without writing anything. */
  previewImport(file: Blob): Observable<WorkspaceImportReport> {
    return this.http.post<WorkspaceImportReport>(`${this.API_URL}/import/preview`, importForm(file));
  }

  /** Imports the export file's new records into the workspace. */
  importData(file: Blob): Observable<WorkspaceImportReport> {
    return this.http.post<WorkspaceImportReport>(`${this.API_URL}/import`, importForm(file));
  }
}

function importForm(file: Blob): FormData {
  const form = new FormData();
  form.append('file', file);
  return form;
}
