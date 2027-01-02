import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpContext } from '@angular/common/http';
import { Observable, map, tap } from 'rxjs';

import { environment } from '../../../environments/environment';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { Conversation, FileRef, FoundMessage, Message, MessageThread, MessagingSettings, ProjectDto, Reaction } from '../../models';
import { NetworkService } from './network.service';

/** Conversations between members and their messages. */
@Injectable({
  providedIn: 'root'
})
export class NetworkMessagesService {
  private readonly http = inject(HttpClient);
  private readonly network = inject(NetworkService, { optional: true });
  private readonly API_URL = `${environment.apiUrl}/network`;

  /** The reader's conversations; silent, its failure told by the caller, when read in the background (the messenger corner). */
  conversations(archived = false, silent = false): Observable<Conversation[]> {
    return this.http.get<Conversation[]>(`${this.API_URL}/conversations`,
      { params: { archived }, context: new HttpContext().set(SILENT_HTTP_ERRORS, silent) });
  }

  /**
   * The conversation with a member: the one open, or a new one when either follows the other, else a message request
   * when they take them (409 with the reason otherwise).
   */
  open(handle: string): Observable<Conversation> {
    return this.http.post<Conversation>(`${this.API_URL}/conversations`, { handle });
  }

  /** Creates a group of members who all follow the reader. */
  createGroup(title: string, handles: string[]): Observable<Conversation> {
    return this.http.post<Conversation>(`${this.API_URL}/groups`, { title, handles });
  }

  addMembers(id: number, handles: string[], version?: number): Observable<Conversation> {
    const options = version !== undefined ? { params: { version: String(version) } } : {};
    return this.http.post<Conversation>(`${this.API_URL}/groups/${id}/members`, { handles }, options);
  }

  renameGroup(id: number, title: string, version?: number): Observable<Conversation> {
    return this.http.put<Conversation>(`${this.API_URL}/groups/${id}/title`, version !== undefined ? { title, version } : { title });
  }

  leaveGroup(id: number): Observable<void> {
    return this.http.delete<void>(`${this.API_URL}/groups/${id}/members/me`);
  }

  /** Removes another member from a group owned by the reader. */
  removeMember(id: number, handle: string, version?: number): Observable<Conversation> {
    const options = version !== undefined ? { params: { version: String(version) } } : {};
    return this.http.delete<Conversation>(`${this.API_URL}/groups/${id}/members/${encodeURIComponent(handle)}`, options);
  }

  /** The message requests waiting for the reader's answer, the latest first; silent when counted or read again in the background. */
  requests(silent = false): Observable<Conversation[]> {
    return this.http.get<Conversation[]>(`${this.API_URL}/conversations/requests`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, silent) });
  }

  /** Accepts a message request, answering the conversation opened to both, or declines it. */
  answerRequest(id: number, accepted: boolean, version?: number): Observable<Conversation | null> {
    const url = `${this.API_URL}/conversations/${id}/request`;
    const options = version !== undefined ? { params: { version: String(version) } } : {};
    return accepted ? this.http.put<Conversation>(url, null, options) : this.http.delete<void>(url, options).pipe(map(() => null));
  }

  /** The reader's messages holding what was typed, the latest first. */
  search(typed: string): Observable<FoundMessage[]> {
    return this.http.get<FoundMessage[]>(`${this.API_URL}/conversations/search`, { params: { q: typed } });
  }

  /** How many conversations have unread messages, the muted aside; counted in the background, its failures untold. */
  unread(): Observable<number> {
    return this.http.get<{ conversations: number }>(`${this.API_URL}/conversations/unread`,
      { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) }).pipe(map(found => found.conversations));
  }

  /** The conversation with its latest messages, or those before one already shown; silent when read again in the background. */
  thread(id: number, before: number | null = null, silent = false): Observable<MessageThread> {
    const context = new HttpContext().set(SILENT_HTTP_ERRORS, silent);
    return this.http.get<MessageThread>(`${this.API_URL}/conversations/${id}`, before === null ? { context } : { params: { before }, context });
  }

  /** The whole conversation as a PDF, in the language asked. */
  pdf(id: number, language: 'FR' | 'EN'): Observable<Blob> {
    return this.http.get(`${this.API_URL}/conversations/${id}/pdf`, { params: { language }, responseType: 'blob' });
  }

  read(id: number): Observable<Conversation> {
    // Noted in the background as the conversation shows.
    return this.http.put<Conversation>(`${this.API_URL}/conversations/${id}/read`, null, { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  /** Tells the conversation's other members the reader is typing. */
  typing(id: number): Observable<void> {
    return this.http.post<void>(`${this.API_URL}/conversations/${id}/typing`, null, { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  /** Whether the member shows and sees read receipts and who is typing. */
  messaging(): Observable<MessagingSettings> {
    // Read beside the page's own content by callers that handle a failure themselves.
    return this.http.get<MessagingSettings>(`${this.API_URL}/messages/settings`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) })
      .pipe(tap(settings => this.network?.syncMemberVersion?.(settings?.version)));
  }

  saveMessaging(settings: Partial<MessagingSettings>): Observable<MessagingSettings> {
    const resolved = this.network?.resolveMemberVersion ? this.network.resolveMemberVersion(settings.version) : settings.version;
    const { version: _stale, ...rest } = settings;
    const payload: Partial<MessagingSettings> = resolved !== undefined ? { ...rest, version: resolved } : rest;
    return this.http.put<MessagingSettings>(`${this.API_URL}/messages/settings`, payload).pipe(tap({
      next: saved => this.network?.syncMemberVersion?.(saved?.version),
      error: (err: { status?: number }) => { if (err?.status === 409) { this.network?.syncMemberVersion?.(null); } }
    }));
  }

  settings(id: number, settings: { muted?: boolean; archived?: boolean; version?: number }): Observable<Conversation> {
    return this.http.put<Conversation>(`${this.API_URL}/conversations/${id}/settings`, settings);
  }

  /** Sends a message: its text, reply target, shared opportunity or feed offer card, and optional files. */
  send(id: number, text: string, replyTo: number | null = null, opportunityId: number | null = null, files: FileRef[] = [],
       offerId: number | null = null): Observable<Message> {
    const body: Record<string, unknown> = { text, replyTo, opportunityId };
    if (files.length) {
      body['files'] = files;
    }
    if (offerId !== null) {
      body['offerId'] = offerId;
    }
    return this.http.post<Message>(`${this.API_URL}/conversations/${id}/messages`, body);
  }

  /** Adds the opportunity a message shares to the reader's pipeline. */
  take(messageId: number): Observable<ProjectDto> {
    return this.http.post<ProjectDto>(`${this.API_URL}/messages/${messageId}/pipeline`, null);
  }

  edit(id: number, text: string, version?: number): Observable<Message> {
    return this.http.put<Message>(`${this.API_URL}/messages/${id}`, version !== undefined ? { text, version } : { text });
  }

  remove(id: number, version?: number): Observable<Message> {
    const options = version !== undefined ? { params: { version: String(version) } } : {};
    return this.http.delete<Message>(`${this.API_URL}/messages/${id}`, options);
  }

  /** Reacts to a message, or takes the reaction back (null). */
  react(id: number, reaction: Reaction | null, version?: number): Observable<Message> {
    const url = `${this.API_URL}/messages/${id}/reaction`;
    if (reaction) {
      const params: Record<string, string> = version !== undefined ? { reaction, version: String(version) } : { reaction };
      return this.http.put<Message>(url, null, { params });
    }
    const options = version !== undefined ? { params: { version: String(version) } } : {};
    return this.http.delete<Message>(url, options);
  }
}
