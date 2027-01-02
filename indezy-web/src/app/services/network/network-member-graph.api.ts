import { HttpClient, HttpContext, HttpParams } from '@angular/common/http';
import { Observable } from 'rxjs';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import {
  ConfidentialMatch,
  DirectorySearch,
  MemberCard,
  MemberDirectory,
  MemberPage,
  MemberSearchFilters,
  MemberSuggestion,
  NetworkMembership,
  NetworkNotificationType,
  NetworkPosts,
  NetworkRestrictions,
  NotificationGroup,
  PostSearchFilters,
  ReportReason,
  ReportTarget
} from '../../models';
import { SharedReads } from '../shared-reads/shared-reads.service';
import type { NoticeSettings } from './network.service';

export interface NetworkApiContext {
  readonly http: HttpClient;
  readonly sharedReads: SharedReads;
  readonly apiUrl: string;
}

function memberPath(apiUrl: string, handle: string): string {
  return `${apiUrl}/members/${encodeURIComponent(handle)}`;
}

export function searchNetworkMembers(
  ctx: NetworkApiContext,
  typed: string,
  page: number,
  filters: MemberSearchFilters,
  silent: boolean
): Observable<MemberDirectory> {
  let params = new HttpParams().set('q', typed).set('page', page);
  if (filters.city) {
    params = params.set('city', filters.city);
  }
  if (filters.availability) {
    params = params.set('availability', filters.availability);
  }
  if (filters.remote) {
    params = params.set('remote', true);
  }
  if (filters.now) {
    params = params.set('now', true);
  }
  return ctx.http.get<MemberDirectory>(`${ctx.apiUrl}/search/members`, {
    params,
    context: new HttpContext().set(SILENT_HTTP_ERRORS, silent)
  });
}

export function searchNetworkPosts(
  ctx: NetworkApiContext,
  typed: string,
  page: number,
  filters: PostSearchFilters
): Observable<NetworkPosts> {
  let params = new HttpParams().set('q', typed).set('page', page);
  (filters.kinds ?? []).forEach(kind => params = params.append('kind', kind));
  if (filters.days) {
    params = params.set('days', filters.days);
  }
  if (filters.followed) {
    params = params.set('followed', true);
  }
  return ctx.http.get<NetworkPosts>(`${ctx.apiUrl}/search/posts`, { params });
}

export function queryNetworkDirectory(ctx: NetworkApiContext, search: DirectorySearch): Observable<MemberDirectory> {
  let params = new HttpParams().set('page', search.page ?? 0);
  for (const key of ['skill', 'city', 'availability', 'remote'] as const) {
    const value = search[key];
    if (value !== null && value !== undefined && value !== '') {
      params = params.set(key, String(value).trim());
    }
  }
  if (search.now) {
    params = params.set('now', true);
  }
  return ctx.http.get<MemberDirectory>(`${ctx.apiUrl}/members`, { params });
}

export function fetchNetworkNotifications(ctx: NetworkApiContext): Observable<NotificationGroup[]> {
  return ctx.http.get<NotificationGroup[]>(`${ctx.apiUrl}/notifications`);
}

export function fetchUnreadNetworkNotifications(ctx: NetworkApiContext): Observable<{ unread: number }> {
  return ctx.http.get<{ unread: number }>(`${ctx.apiUrl}/notifications/unread`, {
    context: new HttpContext().set(SILENT_HTTP_ERRORS, true)
  });
}

export function dismissNetworkNotification(
  ctx: NetworkApiContext,
  type: NetworkNotificationType,
  postId: number | null
): Observable<void> {
  let params = new HttpParams().set('type', type);
  if (postId !== null) {
    params = params.set('postId', postId);
  }
  return ctx.http.delete<void>(`${ctx.apiUrl}/notifications`, { params });
}

export function markNetworkNotificationsRead(ctx: NetworkApiContext): Observable<void> {
  return ctx.http.post<void>(`${ctx.apiUrl}/notifications/read`, null);
}

export function fetchNotificationSettings(ctx: NetworkApiContext): Observable<NoticeSettings> {
  return ctx.http.get<NoticeSettings>(`${ctx.apiUrl}/notifications/settings`, {
    context: new HttpContext().set(SILENT_HTTP_ERRORS, true)
  });
}

export function updateNotificationSettings(
  ctx: NetworkApiContext,
  off: NetworkNotificationType[],
  emailed?: NetworkNotificationType[],
  version?: number
): Observable<NoticeSettings> {
  const body: Record<string, unknown> = emailed === undefined ? { off } : { off, emailed };
  if (version !== undefined) {
    body['version'] = version;
  }
  return ctx.http.put<NoticeSettings>(`${ctx.apiUrl}/notifications/settings`, body);
}

export function fetchMemberSuggestions(ctx: NetworkApiContext, silent: boolean): Observable<MemberSuggestion[]> {
  return ctx.http.get<MemberSuggestion[]>(`${ctx.apiUrl}/suggestions`, {
    context: new HttpContext().set(SILENT_HTTP_ERRORS, silent)
  });
}

export function fetchMemberCard(ctx: NetworkApiContext, handle: string): Observable<MemberCard> {
  return ctx.http.get<MemberCard>(memberPath(ctx.apiUrl, handle));
}

export function fetchMemberPage(ctx: NetworkApiContext, handle: string): Observable<MemberPage> {
  return ctx.sharedReads.share(`page:${handle}`, () => ctx.http.get<MemberPage>(`${memberPath(ctx.apiUrl, handle)}/page`));
}

export function followNetworkMember(ctx: NetworkApiContext, handle: string): Observable<MemberPage> {
  return ctx.http.put<MemberPage>(`${memberPath(ctx.apiUrl, handle)}/follow`, null);
}

export function unfollowNetworkMember(ctx: NetworkApiContext, handle: string): Observable<MemberPage> {
  return ctx.http.delete<MemberPage>(`${memberPath(ctx.apiUrl, handle)}/follow`);
}

export function fetchFollowers(ctx: NetworkApiContext, handle: string): Observable<MemberCard[]> {
  return ctx.http.get<MemberCard[]>(`${memberPath(ctx.apiUrl, handle)}/followers`);
}

export function fetchFollowing(ctx: NetworkApiContext, handle: string): Observable<MemberCard[]> {
  return ctx.http.get<MemberCard[]>(`${memberPath(ctx.apiUrl, handle)}/following`);
}

export function setMemberMuted(ctx: NetworkApiContext, handle: string, muted: boolean): Observable<MemberPage> {
  const url = `${memberPath(ctx.apiUrl, handle)}/mute`;
  return muted ? ctx.http.put<MemberPage>(url, null) : ctx.http.delete<MemberPage>(url);
}

export function setMemberBlocked(ctx: NetworkApiContext, handle: string, blocked: boolean): Observable<MemberPage> {
  const url = `${memberPath(ctx.apiUrl, handle)}/block`;
  return blocked ? ctx.http.put<MemberPage>(url, null) : ctx.http.delete<MemberPage>(url);
}

export function fetchNetworkRestrictions(ctx: NetworkApiContext): Observable<NetworkRestrictions> {
  return ctx.http.get<NetworkRestrictions>(`${ctx.apiUrl}/restrictions`, {
    context: new HttpContext().set(SILENT_HTTP_ERRORS, true)
  });
}

export function removeNetworkFollower(ctx: NetworkApiContext, handle: string): Observable<void> {
  return ctx.http.delete<void>(`${ctx.apiUrl}/followers/${encodeURIComponent(handle)}`);
}

export function reportNetworkTarget(
  ctx: NetworkApiContext,
  target: ReportTarget,
  id: number | string,
  reason: ReportReason,
  details: string | null
): Observable<void> {
  return ctx.http.post<void>(`${ctx.apiUrl}/${target}/${encodeURIComponent(String(id))}/report`, { reason, details });
}

export function checkNetworkConfidentiality(ctx: NetworkApiContext, text: string): Observable<ConfidentialMatch[]> {
  return ctx.http.post<ConfidentialMatch[]>(`${ctx.apiUrl}/confidentiality`, { text }, {
    context: new HttpContext().set(SILENT_HTTP_ERRORS, true)
  });
}

export function updateEsnSuggestions(ctx: NetworkApiContext, on: boolean, version?: number): Observable<NetworkMembership> {
  let params = new HttpParams().set('on', on);
  if (version !== undefined) {
    params = params.set('version', version);
  }
  return ctx.http.put<NetworkMembership>(`${ctx.apiUrl}/membership/esn-suggestions`, null, { params });
}

export function updateContactSuggestions(ctx: NetworkApiContext, on: boolean, version?: number): Observable<NetworkMembership> {
  let params = new HttpParams().set('on', on);
  if (version !== undefined) {
    params = params.set('version', version);
  }
  return ctx.http.put<NetworkMembership>(`${ctx.apiUrl}/membership/contact-suggestions`, null, { params });
}

export function updatePrivateCard(ctx: NetworkApiContext, privateCard: boolean, version?: number): Observable<NetworkMembership> {
  let params = new HttpParams().set('private', privateCard);
  if (version !== undefined) {
    params = params.set('version', version);
  }
  return ctx.http.put<NetworkMembership>(`${ctx.apiUrl}/membership/private`, null, { params });
}

export function fetchFollowRequests(ctx: NetworkApiContext, silent: boolean): Observable<MemberCard[]> {
  return ctx.http.get<MemberCard[]>(`${ctx.apiUrl}/follow-requests`, {
    context: new HttpContext().set(SILENT_HTTP_ERRORS, silent)
  });
}

export function fetchSentFollowRequests(ctx: NetworkApiContext): Observable<MemberCard[]> {
  return ctx.http.get<MemberCard[]>(`${ctx.apiUrl}/follow-requests/sent`);
}

export function respondToFollowRequest(ctx: NetworkApiContext, handle: string, approve: boolean, version?: number): Observable<MemberCard[]> {
  const url = `${ctx.apiUrl}/follow-requests/${encodeURIComponent(handle)}`;
  const options = version !== undefined ? { params: new HttpParams().set('version', version) } : {};
  return approve ? ctx.http.put<MemberCard[]>(url, null, options) : ctx.http.delete<MemberCard[]>(url, options);
}
