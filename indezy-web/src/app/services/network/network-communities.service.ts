import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpParams } from '@angular/common/http';
import { Observable, tap } from 'rxjs';

import { environment } from '../../../environments/environment';
import { Community, CommunityMember, CommunityPage, FileRef, MemberCard, NetworkPost, NetworkPosts, NewPoll, PostDetails, PostKind } from '../../models';
import { NetworkService } from './network.service';

export interface CommunityPostDraft {
  text: string;
  kind?: PostKind;
  details?: PostDetails | null;
  poll?: NewPoll | null;
  files?: FileRef[];
}

/** The member network's communities: listed, created, joined, read and moderated. */
@Injectable({ providedIn: 'root' })
export class NetworkCommunitiesService {
  private readonly http = inject(HttpClient);
  private readonly network = inject(NetworkService, { optional: true });
  private readonly url = `${environment.apiUrl}/network/communities`;

  list(typed = ''): Observable<Community[]> {
    return this.http.get<Community[]>(this.url, { params: new HttpParams().set('q', typed) });
  }

  create(name: string, description: string | null, privateCommunity = false): Observable<Community> {
    return this.http.post<Community>(this.url, { name, description, privateCommunity });
  }

  page(slug: string): Observable<CommunityPage> {
    return this.http.get<CommunityPage>(`${this.url}/${encodeURIComponent(slug)}`);
  }

  update(slug: string, name: string, description: string | null, privateCommunity: boolean, version?: number): Observable<CommunityPage> {
    return this.http.put<CommunityPage>(`${this.url}/${encodeURIComponent(slug)}`,
      version !== undefined ? { name, description, privateCommunity, version } : { name, description, privateCommunity });
  }

  /** The members asking to join a private community, for its moderators. */
  requests(slug: string): Observable<MemberCard[]> {
    return this.http.get<MemberCard[]>(`${this.url}/${encodeURIComponent(slug)}/requests`);
  }

  /** Lets a member in, or declines. */
  answer(slug: string, handle: string, accepted: boolean, version?: number): Observable<MemberCard[]> {
    const path = `${this.url}/${encodeURIComponent(slug)}/requests/${encodeURIComponent(handle)}`;
    const options = version !== undefined ? { params: new HttpParams().set('version', version) } : {};
    return accepted ? this.http.put<MemberCard[]>(path, null, options) : this.http.delete<MemberCard[]>(path, options);
  }

  remove(slug: string): Observable<void> {
    return this.http.delete<void>(`${this.url}/${encodeURIComponent(slug)}`);
  }

  join(slug: string): Observable<CommunityPage> {
    return this.http.put<CommunityPage>(`${this.url}/${encodeURIComponent(slug)}/membership`, null);
  }

  leave(slug: string): Observable<CommunityPage> {
    return this.http.delete<CommunityPage>(`${this.url}/${encodeURIComponent(slug)}/membership`);
  }

  posts(slug: string, page = 0, q = ''): Observable<NetworkPosts> {
    const trimmed = q.trim();
    const params: Record<string, string | number> = trimmed ? { page, q: trimmed } : { page };
    return this.http.get<NetworkPosts>(`${this.url}/${encodeURIComponent(slug)}/posts`, { params });
  }

  /** Posts in the community; none when the spam score holds it for review. */
  post(slug: string, draft: string | CommunityPostDraft): Observable<NetworkPost | null> {
    const body = typeof draft === 'string'
      ? { text: draft }
      : (draft.files?.length
          ? { text: draft.text, kind: draft.kind ?? 'POST', details: draft.details ?? null, poll: draft.poll ?? null, files: draft.files }
          : (draft.kind && draft.kind !== 'POST') || draft.details || draft.poll
            ? { text: draft.text, kind: draft.kind ?? 'POST', details: draft.details ?? null, poll: draft.poll ?? null }
            : { text: draft.text });
    return this.http.post<NetworkPost | null>(`${this.url}/${encodeURIComponent(slug)}/posts`, body);
  }

  /** Pins a post at the top of the community feed, or unpins when postId is null. */
  pinPost(slug: string, postId: number | null, version?: number): Observable<CommunityPage> {
    const path = `${this.url}/${encodeURIComponent(slug)}/pin`;
    const options = version !== undefined ? { params: new HttpParams().set('version', version) } : {};
    return postId === null ? this.http.delete<CommunityPage>(path, options) : this.http.put<CommunityPage>(`${path}/${postId}`, null, options);
  }

  removePost(slug: string, postId: number): Observable<void> {
    return this.http.delete<void>(`${this.url}/${encodeURIComponent(slug)}/posts/${postId}`)
      .pipe(tap(() => this.network?.syncMemberVersion(null)));
  }

  members(slug: string): Observable<CommunityMember[]> {
    return this.http.get<CommunityMember[]>(`${this.url}/${encodeURIComponent(slug)}/members`);
  }

  removeMember(slug: string, handle: string, version?: number): Observable<void> {
    const options = version !== undefined ? { params: new HttpParams().set('version', version) } : {};
    return this.http.delete<void>(`${this.url}/${encodeURIComponent(slug)}/members/${encodeURIComponent(handle)}`, options);
  }

  /** Members removed/banned from this community, for moderators. */
  banned(slug: string): Observable<MemberCard[]> {
    return this.http.get<MemberCard[]>(`${this.url}/${encodeURIComponent(slug)}/banned`);
  }

  /** Unbans a previously removed member so they can rejoin the community. */
  unban(slug: string, handle: string): Observable<void> {
    return this.http.delete<void>(`${this.url}/${encodeURIComponent(slug)}/banned/${encodeURIComponent(handle)}`);
  }

  setModerator(slug: string, handle: string, moderator: boolean, version?: number): Observable<CommunityMember[]> {
    const path = `${this.url}/${encodeURIComponent(slug)}/moderators/${encodeURIComponent(handle)}`;
    const options = version !== undefined ? { params: new HttpParams().set('version', version) } : {};
    return moderator ? this.http.put<CommunityMember[]>(path, null, options) : this.http.delete<CommunityMember[]>(path, options);
  }
}
