import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpContext, HttpParams } from '@angular/common/http';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { Observable } from 'rxjs';

import { environment } from '../../../environments/environment';
import { MeetupAttendance, MeetupAttendees, MeetupComment, NetworkMeetup, NetworkMeetups, NewMeetup } from '../../models';

/** Which events are listed: upcoming, past, those the reader answered, or those they organize. */
export type MeetupScope = 'UPCOMING' | 'PAST' | 'ATTENDING' | 'ORGANIZED';

/** The member network's events: meetups and webinars, organized, answered, and added to a calendar. */
@Injectable({ providedIn: 'root' })
export class NetworkMeetupsService {
  private readonly http = inject(HttpClient);
  private readonly url = `${environment.apiUrl}/network/events`;

  list(scope: MeetupScope = 'UPCOMING', tag: string | null = null, typed = '', page = 0): Observable<NetworkMeetups> {
    let params = new HttpParams().set('scope', scope).set('q', typed).set('page', page);
    if (tag) {
      params = params.set('tag', tag);
    }
    return this.http.get<NetworkMeetups>(this.url, { params });
  }

  get(id: number): Observable<NetworkMeetup> {
    return this.http.get<NetworkMeetup>(`${this.url}/${id}`);
  }

  create(meetup: NewMeetup): Observable<NetworkMeetup> {
    return this.http.post<NetworkMeetup>(this.url, meetup);
  }

  update(id: number, meetup: NewMeetup): Observable<NetworkMeetup> {
    return this.http.put<NetworkMeetup>(`${this.url}/${id}`, meetup);
  }

  /** Cancels an event, those who answered it told. */
  cancel(id: number, version?: number): Observable<NetworkMeetup> {
    const params = version !== undefined ? new HttpParams().set('version', version) : undefined;
    return this.http.delete<NetworkMeetup>(`${this.url}/${id}`, { params });
  }

  /** Answers an event Going or Interested, or takes the answer back (null). */
  attend(id: number, status: MeetupAttendance | null): Observable<NetworkMeetup> {
    return status ? this.http.put<NetworkMeetup>(`${this.url}/${id}/attendance`, null, { params: { status } }) :
      this.http.delete<NetworkMeetup>(`${this.url}/${id}/attendance`);
  }

  /** Who goes and who is interested, under the event; none shown when they cannot be read. */
  attendees(id: number): Observable<MeetupAttendees> {
    return this.http.get<MeetupAttendees>(`${this.url}/${id}/attendees`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  /** The event as an iCalendar file. */
  ics(id: number): Observable<Blob> {
    return this.http.get(`${this.url}/${id}/ics`, { responseType: 'blob' });
  }

  /** Discussion comments under an event, oldest first. */
  comments(id: number): Observable<MeetupComment[]> {
    return this.http.get<MeetupComment[]>(`${this.url}/${id}/comments`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  addComment(id: number, text: string): Observable<MeetupComment> {
    return this.http.post<MeetupComment>(`${this.url}/${id}/comments`, { text });
  }

  deleteComment(id: number, commentId: number): Observable<void> {
    return this.http.delete<void>(`${this.url}/${id}/comments/${commentId}`);
  }
}
