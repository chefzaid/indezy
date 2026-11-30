import { Injectable } from '@angular/core';
import { HttpClient, HttpContext } from '@angular/common/http';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { Observable, shareReplay, tap } from 'rxjs';
import { environment } from '../../../environments/environment';
import {
  UserProfile,
  UserNotificationSettings,
  UserPreferences,
  PasswordChangeRequest,
  WorkspaceImportReport
} from '../../models/user-management.models';
import { AiProfileImport } from '../../models/ai.models';

export interface SecuritySettings {
  twoFactorEnabled: boolean;
  lastPasswordChange: Date;
}

export interface TwoFactorSetup {
  secret: string;
  otpauthUri: string;
}

/** The file a dossier de compétences is downloaded as. */
export type DossierFormat = 'PDF' | 'DOCX';

@Injectable({
  providedIn: 'root'
})
export class UserManagementService {
  private readonly API_URL = `${environment.apiUrl}/users`;

  constructor(private readonly http: HttpClient) {}

  // Profile Management
  getUserProfile(): Observable<UserProfile> {
    return this.http.get<UserProfile>(`${this.API_URL}/profile`);
  }

  updateUserProfile(profile: Partial<UserProfile>): Observable<UserProfile> {
    return this.http.put<UserProfile>(`${this.API_URL}/profile`, profile);
  }

  /** Uploads an avatar image; resolves with the stored avatar (a data URL) as plain text. */
  uploadAvatar(file: Blob, filename = 'avatar.jpg'): Observable<string> {
    const formData = new FormData();
    formData.append('file', file, filename);
    return this.http.post(`${this.API_URL}/avatar`, formData, { responseType: 'text' });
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
    return this.http.post<boolean>(`${this.API_URL}/change-password`, passwordData);
  }

  // Preferences Management
  /**
   * The account's preferences; {@code silent} when read in the background with a fallback, its failures untold. The
   * page's parts reading them at once (the profile's tabs, the shell) share one request.
   */
  getUserPreferences(silent = false): Observable<UserPreferences> {
    return this.shared(`preferences:${silent}`, () =>
      this.http.get<UserPreferences>(`${this.API_URL}/preferences`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, silent) }));
  }

  updateUserPreferences(preferences: Partial<UserPreferences>): Observable<UserPreferences> {
    return this.http.put<UserPreferences>(`${this.API_URL}/preferences`, preferences).pipe(tap(() => this.forget('preferences')));
  }

  // Notification Settings
  /** The account's notification settings; {@code silent} when read in the background, its failures untold. Shared as the preferences. */
  getNotificationSettings(silent = false): Observable<UserNotificationSettings> {
    return this.shared(`notifications:${silent}`, () =>
      this.http.get<UserNotificationSettings>(`${this.API_URL}/notifications`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, silent) }));
  }

  updateNotificationSettings(settings: Partial<UserNotificationSettings>): Observable<UserNotificationSettings> {
    return this.http.put<UserNotificationSettings>(`${this.API_URL}/notifications`, settings).pipe(tap(() => this.forget('notifications')));
  }

  /** Reads shared while they are this recent: the parts of one page asking at once make one request. */
  private static readonly SHARED_FOR_MS = 5000;
  private readonly reads = new Map<string, { at: number; read: Observable<unknown> }>();

  private shared<T>(kind: string, read: () => Observable<T>): Observable<T> {
    // Kept for the session that read it: signed in as someone else, nothing of the account before is shared.
    const key = `${kind}:${globalThis.localStorage?.getItem('indezy_token') ?? ''}`;
    const known = this.reads.get(key);
    if (known && Date.now() - known.at < UserManagementService.SHARED_FOR_MS) {
      return known.read as Observable<T>;
    }
    // A failure is not kept: the next reader asks again.
    const fresh = read().pipe(tap({ error: () => this.reads.delete(key) }), shareReplay({ bufferSize: 1, refCount: false }));
    this.reads.set(key, { at: Date.now(), read: fresh });
    return fresh;
  }

  /** Saved, the next read asks the server again. */
  private forget(kind: string): void {
    [...this.reads.keys()].filter(key => key.startsWith(`${kind}:`)).forEach(key => this.reads.delete(key));
  }

  // Security Management
  getSecuritySettings(): Observable<SecuritySettings> {
    return this.http.get<SecuritySettings>(`${this.API_URL}/security`);
  }

  enableTwoFactor(): Observable<TwoFactorSetup> {
    return this.http.post<TwoFactorSetup>(`${this.API_URL}/security/2fa/enable`, {});
  }

  verifyTwoFactor(code: string): Observable<boolean> {
    return this.http.post<boolean>(`${this.API_URL}/security/2fa/verify`, { code });
  }

  disableTwoFactor(code: string): Observable<boolean> {
    return this.http.post<boolean>(`${this.API_URL}/security/2fa/disable`, { code });
  }

  /** The dossier de compétences as a PDF, or as an editable Word document for {@code DOCX}. */
  downloadDossier(layout: 'NAMED' | 'ANONYMOUS', language: 'FR' | 'EN', format: DossierFormat = 'PDF'): Observable<Blob> {
    return this.http.get(`${this.API_URL}/dossier`, { params: { layout, language, ...(format === 'DOCX' ? { format } : {}) }, responseType: 'blob' });
  }

  exportUserData(): Observable<Blob> {
    return this.http.get(`${this.API_URL}/export`, { responseType: 'blob' });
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
