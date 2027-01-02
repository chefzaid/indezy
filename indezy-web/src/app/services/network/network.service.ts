import { OfferMatch } from '../../models/offer.models';
import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpContext, HttpParams } from '@angular/common/http';
import { Observable, map, tap } from 'rxjs';
import { environment } from '../../../environments/environment';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { ShownTestimonial } from '../../models/testimonial.models';
import { SharedReads } from '../shared-reads/shared-reads.service';
import * as graphApi from './network-member-graph.api';
import {
  ConfidentialMatch, DirectorySearch, FileRef, HeldForReview, MemberCard, MemberDirectory, MemberPage, MemberSuggestion,
  NetworkAvailabilitySetting, NetworkComment, NetworkDraft, NetworkFields, NetworkMembership, NetworkNotificationType, NetworkPost,
  NetworkPostVersion, NetworkPosts, PageViews, PostLiker, PostStats, AuthorActivity, MutualFollows, MemberAbout, NetworkAbout, MemberSearchFilters, PostSearchFilters, MissionFilters, NetworkRestrictions, NewPoll, NotificationGroup, PostDetails, PostKind, ProjectDto, Reaction,
  ReportReason, ReportTarget, SavedDocuments, SavedPosts, TagPage, TrendingTag
} from '../../models';

/** The kinds of notification turned off, and those also emailed. */
export interface NoticeSettings {
  off: NetworkNotificationType[];
  emailed: NetworkNotificationType[];
  version?: number;
}

/** The member network: the account's membership, handles and the members' cards. */
@Injectable({
  providedIn: 'root'
})
export class NetworkService {
  private readonly http = inject(HttpClient);
  private readonly sharedReads = inject(SharedReads);
  private readonly API_URL = `${environment.apiUrl}/network`;
  /** Latest known optimistic-lock version of the current account's NetworkMember row, shared across all member-backed settings. */
  private latestMemberVersion?: number;
  private memberVersionInvalidated = false;

  /** Returns the latest observed NetworkMember @Version, if known. */
  currentMemberVersion(): number | undefined {
    return this.latestMemberVersion;
  }

  /** Resolves the safest NetworkMember @Version to send, avoiding stale local fallbacks after invalidating mutations. */
  resolveMemberVersion(localFallback?: number): number | undefined {
    return this.memberVersionInvalidated ? undefined : (this.latestMemberVersion ?? localFallback);
  }

  /** Records the latest NetworkMember @Version returned by any member-backed endpoint (null invalidates stale local versions). */
  syncMemberVersion(version?: number | null): void {
    if (version === null) {
      this.latestMemberVersion = undefined;
      this.memberVersionInvalidated = true;
    } else if (typeof version === 'number') {
      this.latestMemberVersion = version;
      this.memberVersionInvalidated = false;
    }
  }

  private get ctx(): graphApi.NetworkApiContext {
    return { http: this.http, sharedReads: this.sharedReads, apiUrl: this.API_URL };
  }

  /** The account's membership, read quietly: each caller says itself what failed, or falls back. */
  membership(): Observable<NetworkMembership> {
    // Read by the page, its columns and its guard at once: one request (any change made forgets it).
    return this.sharedReads.share('membership', () =>
      this.http.get<NetworkMembership>(`${this.API_URL}/membership`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) })
        .pipe(tap(m => this.syncMemberVersion(m?.version))));
  }

  /** Joins, or changes the handle and the card. */
  join(handle: string, fields: NetworkFields, availability: NetworkAvailabilitySetting, version?: number): Observable<NetworkMembership> {
    const resolved = this.resolveMemberVersion(version);
    const body = resolved !== undefined ? { handle, fields, availability, version: resolved } : { handle, fields, availability };
    return this.http.put<NetworkMembership>(`${this.API_URL}/membership`, body).pipe(tap({
      next: saved => this.syncMemberVersion(saved?.version),
      error: (err: { status?: number }) => { if (err?.status === 409) { this.syncMemberVersion(null); } }
    }));
  }

  /** Verifies the member against the public company registry, from the billing SIRET. */
  verify(version?: number): Observable<NetworkMembership> {
    const resolved = this.resolveMemberVersion(version);
    const options = resolved !== undefined ? { params: new HttpParams().set('version', resolved) } : {};
    return this.http.post<NetworkMembership>(`${this.API_URL}/membership/verification`, null, options).pipe(tap({
      next: saved => this.syncMemberVersion(saved?.version),
      error: (err: { status?: number }) => { if (err?.status === 409) { this.syncMemberVersion(null); } }
    }));
  }

  leave(version?: number): Observable<void> {
    const resolved = this.resolveMemberVersion(version);
    const options = resolved !== undefined ? { params: new HttpParams().set('version', resolved) } : {};
    return this.http.delete<void>(`${this.API_URL}/membership`, options).pipe(tap({
      next: () => this.syncMemberVersion(null),
      error: (err: { status?: number }) => { if (err?.status === 409) { this.syncMemberVersion(null); } }
    }));
  }

  handle(handle: string): Observable<{ handle: string; available: boolean }> {
    return this.http.get<{ handle: string; available: boolean }>(`${this.API_URL}/handles/${encodeURIComponent(handle)}`);
  }

  /** Posts the text, of a kind with its facts; the spam score may hold it for review. */
  post(text: string, kind: PostKind = 'POST', details: PostDetails | null = null, poll: NewPoll | null = null, files: FileRef[] = []):
    Observable<NetworkPost | HeldForReview> {
    return this.http.post<NetworkPost | HeldForReview>(`${this.API_URL}/posts`, files.length ? { text, kind, details, poll, files }
      : { text, kind, details, poll });
  }

  /** Adds a mission passed on to the reader's pipeline; named lets its author see who took it. */
  take(postId: number, named: boolean): Observable<ProjectDto> {
    return this.http.post<ProjectDto>(`${this.API_URL}/posts/${postId}/pipeline`, null, { params: new HttpParams().set('named', named) });
  }

  /** The members who took the reader's own mission and let them know. */
  takers(postId: number): Observable<MemberCard[]> {
    return this.http.get<MemberCard[]>(`${this.API_URL}/posts/${postId}/takers`);
  }

  /** Votes in a poll, or changes the vote, while it is open. */
  vote(postId: number, choice: number): Observable<NetworkPost> {
    return this.http.put<NetworkPost>(`${this.API_URL}/posts/${postId}/vote`, null, { params: new HttpParams().set('choice', choice) });
  }

  /** Retracts the reader's vote from an open poll. */
  retractVote(postId: number): Observable<NetworkPost> {
    return this.http.delete<NetworkPost>(`${this.API_URL}/posts/${postId}/vote`);
  }

  /** Closes the author's own poll early. */
  closePoll(postId: number, version?: number): Observable<NetworkPost> {
    const params = version !== undefined ? new HttpParams().set('version', version) : undefined;
    return this.http.post<NetworkPost>(`${this.API_URL}/posts/${postId}/poll/close`, null, params ? { params } : {});
  }

  /** Dismisses the link preview card on the author's own post. */
  dismissPreview(postId: number, version?: number): Observable<NetworkPost> {
    const params = version !== undefined ? new HttpParams().set('version', version) : undefined;
    return this.http.delete<NetworkPost>(`${this.API_URL}/posts/${postId}/preview`, params ? { params } : {});
  }

  /** Re-fetches the link preview card on the author's own post. */
  refreshPreview(postId: number, version?: number): Observable<NetworkPost> {
    const params = version !== undefined ? new HttpParams().set('version', version) : undefined;
    return this.http.post<NetworkPost>(`${this.API_URL}/posts/${postId}/preview/refresh`, null, params ? { params } : {});
  }

  /** **Not interested** in a post of For you: hidden there, counting against its author and tags; or interested again. */
  notInterested(id: number, dismissed: boolean): Observable<void> {
    const url = `${this.API_URL}/posts/${id}/not-interested`;
    return dismissed ? this.http.put<void>(url, null) : this.http.delete<void>(url);
  }

  /** Resets all For you dismissals for the current member. */
  resetForYouDismissals(): Observable<void> {
    return this.http.delete<void>(`${this.API_URL}/feed/for-you/dismissals`);
  }

  /** Pins one of the reader's posts at the top of their page (replacing the one pinned), or unpins it. */
  pinPost(id: number, pinned: boolean, version?: number): Observable<void> {
    const resolved = this.resolveMemberVersion(version);
    const options = resolved !== undefined ? { params: new HttpParams().set('version', resolved) } : {};
    const req$ = pinned ? this.http.put<void>(`${this.API_URL}/posts/${id}/pin`, null, options) : this.http.delete<void>(`${this.API_URL}/posts/${id}/pin`, options);
    return req$.pipe(tap({
      next: () => this.syncMemberVersion(null),
      error: (err: { status?: number }) => { if (err?.status === 409) { this.syncMemberVersion(null); } }
    }));
  }

  /** One post, as the reader may read it. */
  onePost(id: number, silent = false): Observable<NetworkPost> {
    return this.http.get<NetworkPost>(`${this.API_URL}/posts/${id}`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, silent) });
  }

  /** Picks a comment under the reader's own question as its answer, or none. */
  answer(postId: number, commentId: number | null, version?: number): Observable<void> {
    let params = commentId === null ? new HttpParams() : new HttpParams().set('commentId', commentId);
    if (version !== undefined) {
      params = params.set('version', version);
    }
    return this.http.put<void>(`${this.API_URL}/posts/${postId}/answer`, null, { params });
  }

  /** Changes the text (and optional structured details) of the reader's own post, in the 15 minutes after posting it. */
  editPost(id: number, text: string, details?: PostDetails | null, version?: number): Observable<NetworkPost> {
    const body: Record<string, unknown> = details !== undefined ? { text, details } : { text };
    if (version !== undefined) {
      body['version'] = version;
    }
    return this.http.put<NetworkPost>(`${this.API_URL}/posts/${id}`, body);
  }

  drafts(): Observable<NetworkDraft[]> {
    return this.http.get<NetworkDraft[]>(`${this.API_URL}/drafts`);
  }

  /** Keeps a draft (including optional kind, details, poll and files), scheduled when a time is given. */
  createDraft(text: string, scheduledAt: string | null, kind?: PostKind, details?: PostDetails | null,
              poll?: NewPoll | null, files?: FileRef[]): Observable<NetworkDraft> {
    const body: Record<string, unknown> = { text, scheduledAt };
    if (kind && kind !== 'POST') {
      body['kind'] = kind;
    }
    if (details) {
      body['details'] = details;
    }
    if (poll) {
      body['poll'] = poll;
    }
    if (files?.length) {
      body['files'] = files;
    }
    return this.http.post<NetworkDraft>(`${this.API_URL}/drafts`, body);
  }

  updateDraft(id: number, text: string, scheduledAt: string | null, kind?: PostKind, details?: PostDetails | null,
              poll?: NewPoll | null, files?: FileRef[], version?: number): Observable<NetworkDraft> {
    const body: Record<string, unknown> = { text, scheduledAt };
    if (kind) {
      body['kind'] = kind;
    }
    if (details !== undefined) {
      body['details'] = details;
    }
    if (poll !== undefined) {
      body['poll'] = poll;
    }
    if (files !== undefined) {
      body['files'] = files;
    }
    if (version !== undefined) {
      body['version'] = version;
    }
    return this.http.put<NetworkDraft>(`${this.API_URL}/drafts/${id}`, body);
  }

  deleteDraft(id: number): Observable<void> {
    return this.http.delete<void>(`${this.API_URL}/drafts/${id}`);
  }

  publishDraft(id: number): Observable<NetworkPost | HeldForReview> {
    return this.http.post<NetworkPost | HeldForReview>(`${this.API_URL}/drafts/${id}/publish`, null);
  }

  /** Reposts a post, with an optional comment. */
  repost(id: number, text: string): Observable<NetworkPost> {
    return this.http.post<NetworkPost>(`${this.API_URL}/posts/${id}/reposts`, { text });
  }

  /** Turns reposts of the reader's own post off, or on again. */
  repostsOff(id: number, off: boolean, version?: number): Observable<NetworkPost> {
    const params: Record<string, string | number | boolean> = version !== undefined ? { off, version } : { off };
    return this.http.put<NetworkPost>(`${this.API_URL}/posts/${id}/reposts-off`, null, { params });
  }

  /** Saves a post to the reader's private list, or takes it off. */
  bookmark(id: number, saved: boolean): Observable<NetworkPost> {
    const url = `${this.API_URL}/posts/${id}/bookmark`;
    return saved ? this.http.put<NetworkPost>(url, null) : this.http.delete<NetworkPost>(url);
  }

  /** The reader's saved posts, 20 a page, those naming the tag when one is given. */
  saved(tag: string | null, page = 0): Observable<SavedPosts> {
    const params: Record<string, string | number> = tag ? { tag, page } : { page };
    return this.http.get<SavedPosts>(`${this.API_URL}/bookmarks`, { params });
  }

  /** Documents attached across all of the reader's saved posts, 20 a page, each linked to its post. */
  savedDocuments(page = 0): Observable<SavedDocuments> {
    return this.http.get<SavedDocuments>(`${this.API_URL}/bookmarks/documents`, { params: { page } });
  }

  postVersions(id: number): Observable<NetworkPostVersion[]> {
    return this.http.get<NetworkPostVersion[]>(`${this.API_URL}/posts/${id}/versions`);
  }

  deletePost(id: number): Observable<void> {
    return this.http.delete<void>(`${this.API_URL}/posts/${id}`);
  }

  /** Reacts to a post (a like by default), or takes the reaction back (null). */
  react(id: number, reaction: Reaction | null): Observable<NetworkPost> {
    const url = `${this.API_URL}/posts/${id}/like`;
    return reaction ? this.http.put<NetworkPost>(url, null, { params: { reaction } }) : this.http.delete<NetworkPost>(url);
  }

  comments(postId: number): Observable<NetworkComment[]> {
    return this.http.get<NetworkComment[]>(`${this.API_URL}/posts/${postId}/comments`);
  }

  /** Comments a post, or replies to one of its comments; the spam score may hold it for review. */
  comment(postId: number, text: string, parentId: number | null = null): Observable<NetworkComment | HeldForReview> {
    return this.http.post<NetworkComment | HeldForReview>(`${this.API_URL}/posts/${postId}/comments`, { text, parentId });
  }

  likeComment(id: number, liked: boolean): Observable<NetworkComment> {
    const url = `${this.API_URL}/comments/${id}/like`;
    return liked ? this.http.put<NetworkComment>(url, null) : this.http.delete<NetworkComment>(url);
  }

  deleteComment(id: number): Observable<void> {
    return this.http.delete<void>(`${this.API_URL}/comments/${id}`);
  }

  hideComment(id: number, hidden: boolean, version?: number): Observable<void> {
    const params: Record<string, string | number | boolean> = version !== undefined ? { hidden, version } : { hidden };
    return this.http.put<void>(`${this.API_URL}/comments/${id}/hidden`, null, { params });
  }

  closeComments(postId: number, closed: boolean, version?: number): Observable<void> {
    const params: Record<string, string | number | boolean> = version !== undefined ? { closed, version } : { closed };
    return this.http.put<void>(`${this.API_URL}/posts/${postId}/comments-closed`, null, { params });
  }

  /** Pins a comment above the others, or none. */
  pinComment(postId: number, commentId: number | null, version?: number): Observable<void> {
    const params: Record<string, number> = {};
    if (commentId !== null) {
      params['commentId'] = commentId;
    }
    if (version !== undefined) {
      params['version'] = version;
    }
    return this.http.put<void>(`${this.API_URL}/posts/${postId}/pinned-comment`, null, { params });
  }

  likers(id: number): Observable<PostLiker[]> {
    return this.http.get<PostLiker[]>(`${this.API_URL}/posts/${id}/likes`);
  }

  /** The reader's posts and those of the members they follow, 20 a page. */
  feed(page = 0): Observable<NetworkPosts> {
    return this.http.get<NetworkPosts>(`${this.API_URL}/feed`, { params: { page } });
  }

  /**
   * How many posts by others reached the home feed after the given time (a post's `createdAt`); asked again and again
   * while the feed is seen, its failures untold.
   */
  newerCount(since: string): Observable<number> {
    return this.http.get<{ count: number }>(`${this.API_URL}/feed/newer`, { params: { since }, context: new HttpContext().set(SILENT_HTTP_ERRORS, true) })
      .pipe(map(found => found.count));
  }

  /** The tags most named in the last seven days by the posts the reader can read. */
  trendingTags(silent = false): Observable<TrendingTag[]> {
    return this.http.get<TrendingTag[]>(`${this.API_URL}/tags/trending`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, silent) });
  }

  /** Members to mention for what was typed after an @, those followed first. */
  mentions(typed: string): Observable<MemberCard[]> {
    return this.http.get<MemberCard[]>(`${this.API_URL}/mentions`, { params: { q: typed } });
  }

  /** The tags in use starting with what was typed, the most used first. */
  suggestTags(typed: string): Observable<string[]> {
    return this.http.get<string[]>(`${this.API_URL}/tags/suggest`, { params: { q: typed }, context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  /** The missions members pass on, from every member the reader can read but themselves, the newest first. */
  missions(page = 0, filters: MissionFilters = {}, silent = false): Observable<NetworkPosts> {
    let params = new HttpParams().set('page', page);
    for (const key of ['skill', 'city', 'remote', 'rate', 'before'] as const) {
      const value = filters[key];
      if (value !== null && value !== undefined && value !== '') {
        params = params.set(key, String(value).trim());
      }
    }
    if (filters.hideTaken) {
      params = params.set('hideTaken', true);
    }
    if (filters.bestMatch) {
      params = params.set('bestMatch', true);
    }
    return this.http.get<NetworkPosts>(`${this.API_URL}/feed/missions`, { params, context: new HttpContext().set(SILENT_HTTP_ERRORS, silent) });
  }

  /** How the missions of these ids fit the reader's profile, by post id; empty without profile skills. */
  missionMatches(ids: number[]): Observable<Record<number, OfferMatch>> {
    return this.http.get<Record<number, OfferMatch>>(`${this.API_URL}/feed/missions/matches`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, true), params: { ids: ids.join(',') } });
  }

  /** For you: the recent posts of every member the reader can read, ranked by what they share with the reader. */
  forYou(page = 0): Observable<NetworkPosts> {
    return this.http.get<NetworkPosts>(`${this.API_URL}/feed/for-you`, { params: { page } });
  }


  memberPosts(handle: string, page = 0): Observable<NetworkPosts> {
    return this.http.get<NetworkPosts>(`${this.member$(handle)}/posts`, { params: { page } });
  }

  /** A tag's page, its posts the newest first or the most liked first. */
  tagPage(tag: string, page = 0, sort: 'recent' | 'liked' = 'recent'): Observable<TagPage> {
    return this.http.get<TagPage>(`${this.API_URL}/tags/${encodeURIComponent(tag)}`, { params: { page, sort } });
  }

  followedTags(): Observable<string[]> {
    return this.http.get<string[]>(`${this.API_URL}/tags`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  /** Follows a tag, or no longer; answers the tags the reader follows. */
  followTag(tag: string, followed: boolean): Observable<string[]> {
    const url = `${this.API_URL}/tags/${encodeURIComponent(tag)}/follow`;
    return followed ? this.http.put<string[]>(url, null) : this.http.delete<string[]>(url);
  }

  /** A member's About section and the missions they list. */
  memberAbout(handle: string): Observable<MemberAbout> {
    return this.http.get<MemberAbout>(`${this.API_URL}/members/${encodeURIComponent(handle)}/about`,
      { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  /** The reader's own About section, and whether their won missions show. */
  myAbout(silent = false): Observable<NetworkAbout> {
    return this.http.get<NetworkAbout>(`${this.API_URL}/membership/about`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, silent) })
      .pipe(tap(about => this.syncMemberVersion(about?.version)));
  }

  saveAbout(about: NetworkAbout): Observable<NetworkAbout> {
    const resolved = this.resolveMemberVersion(about.version);
    const { version: _stale, ...rest } = about;
    const payload: NetworkAbout = resolved !== undefined ? { ...rest, version: resolved } : rest;
    return this.http.put<NetworkAbout>(`${this.API_URL}/membership/about`, payload).pipe(tap({
      next: saved => this.syncMemberVersion(saved?.version),
      error: (err: { status?: number }) => { if (err?.status === 409) { this.syncMemberVersion(null); } }
    }));
  }

  /** The members the reader follows who follow the member too. */
  mutual(handle: string): Observable<MutualFollows> {
    return this.http.get<MutualFollows>(`${this.API_URL}/members/${encodeURIComponent(handle)}/mutual`,
      { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  /** A post's analytics, for its author. */
  postStats(id: number): Observable<PostStats> {
    return this.http.get<PostStats>(`${this.API_URL}/posts/${id}/stats`);
  }

  /** The reader's activity on the network. */
  activity(silent = false): Observable<AuthorActivity> {
    return this.http.get<AuthorActivity>(`${this.API_URL}/activity`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, silent) });
  }

  /** **Open to work** in one click, or back to the availability the won missions tell. */
  setOpenToWork(on: boolean, version?: number): Observable<NetworkMembership> {
    const resolved = this.resolveMemberVersion(version);
    const params: Record<string, string | number | boolean> = resolved !== undefined ? { on, version: resolved } : { on };
    return this.http.put<NetworkMembership>(`${this.API_URL}/membership/open-to-work`, null, { params }).pipe(tap({
      next: saved => this.syncMemberVersion(saved?.version),
      error: (err: { status?: number }) => { if (err?.status === 409) { this.syncMemberVersion(null); } }
    }));
  }

  /** The reader opened a member's page (kept once a day; nothing for their own), in the background. */
  recordView(handle: string): Observable<void> {
    return this.http.post<void>(`${this.API_URL}/members/${encodeURIComponent(handle)}/views`, null,
      { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  /** Who viewed the reader's page in the last 90 days, paginated past 50 named viewers. */
  pageViews(silent = false, page = 0): Observable<PageViews> {
    const options: { params?: Record<string, number>; context: HttpContext } = {
      context: new HttpContext().set(SILENT_HTTP_ERRORS, silent)
    };
    if (page > 0) {
      options.params = { page };
    }
    return this.http.get<PageViews>(`${this.API_URL}/page-views`, options)
      .pipe(tap(views => this.syncMemberVersion(views?.version)));
  }

  /** Browses other members' pages privately, or no longer. */
  setPrivateViewing(on: boolean, version?: number): Observable<PageViews> {
    const resolved = this.resolveMemberVersion(version);
    const params: Record<string, string | number | boolean> = resolved !== undefined ? { on, version: resolved } : { on };
    return this.http.put<PageViews>(`${this.API_URL}/page-views/private`, null, { params }).pipe(tap({
      next: saved => this.syncMemberVersion(saved?.version),
      error: (err: { status?: number }) => { if (err?.status === 409) { this.syncMemberVersion(null); } }
    }));
  }

  /** A member's recommendations: the testimonials they approved, the latest first (none for a private card not followed). */
  recommendations(handle: string): Observable<ShownTestimonial[]> {
    return this.http.get<ShownTestimonial[]>(`${this.API_URL}/members/${encodeURIComponent(handle)}/recommendations`,
      { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  searchMembers(typed: string, page = 0, filters: MemberSearchFilters = {}, silent = false): Observable<MemberDirectory> {
    return graphApi.searchNetworkMembers(this.ctx, typed, page, filters, silent);
  }
  searchPosts(typed: string, page = 0, filters: PostSearchFilters = {}): Observable<NetworkPosts> {
    return graphApi.searchNetworkPosts(this.ctx, typed, page, filters);
  }
  directory(search: DirectorySearch): Observable<MemberDirectory> { return graphApi.queryNetworkDirectory(this.ctx, search); }
  notifications(): Observable<NotificationGroup[]> { return graphApi.fetchNetworkNotifications(this.ctx); }
  unreadNotifications(): Observable<{ unread: number }> { return graphApi.fetchUnreadNetworkNotifications(this.ctx); }
  dismissNotification(type: NetworkNotificationType, postId: number | null): Observable<void> {
    return graphApi.dismissNetworkNotification(this.ctx, type, postId);
  }
  readNotifications(): Observable<void> { return graphApi.markNetworkNotificationsRead(this.ctx); }
  notificationSettings(): Observable<NoticeSettings> {
    return graphApi.fetchNotificationSettings(this.ctx).pipe(tap(s => this.syncMemberVersion(s?.version)));
  }
  saveNotificationSettings(off: NetworkNotificationType[], emailed?: NetworkNotificationType[], version?: number): Observable<NoticeSettings> {
    const resolved = this.resolveMemberVersion(version);
    return graphApi.updateNotificationSettings(this.ctx, off, emailed, resolved).pipe(tap({
      next: saved => this.syncMemberVersion(saved?.version),
      error: (err: { status?: number }) => { if (err?.status === 409) { this.syncMemberVersion(null); } }
    }));
  }
  suggestions(silent = false): Observable<MemberSuggestion[]> { return graphApi.fetchMemberSuggestions(this.ctx, silent); }
  member(handle: string): Observable<MemberCard> { return graphApi.fetchMemberCard(this.ctx, handle); }
  page(handle: string): Observable<MemberPage> { return graphApi.fetchMemberPage(this.ctx, handle); }
  follow(handle: string): Observable<MemberPage> { return graphApi.followNetworkMember(this.ctx, handle); }
  unfollow(handle: string): Observable<MemberPage> { return graphApi.unfollowNetworkMember(this.ctx, handle); }
  followers(handle: string): Observable<MemberCard[]> { return graphApi.fetchFollowers(this.ctx, handle); }
  following(handle: string): Observable<MemberCard[]> { return graphApi.fetchFollowing(this.ctx, handle); }
  mute(handle: string, muted: boolean): Observable<MemberPage> { return graphApi.setMemberMuted(this.ctx, handle, muted); }
  block(handle: string, blocked: boolean): Observable<MemberPage> { return graphApi.setMemberBlocked(this.ctx, handle, blocked); }
  restrictions(): Observable<NetworkRestrictions> { return graphApi.fetchNetworkRestrictions(this.ctx); }
  removeFollower(handle: string): Observable<void> { return graphApi.removeNetworkFollower(this.ctx, handle); }
  report(target: ReportTarget, id: number | string, reason: ReportReason, details: string | null): Observable<void> {
    return graphApi.reportNetworkTarget(this.ctx, target, id, reason, details);
  }
  checkConfidentiality(text: string): Observable<ConfidentialMatch[]> { return graphApi.checkNetworkConfidentiality(this.ctx, text); }
  setEsnSuggestions(on: boolean, version?: number): Observable<NetworkMembership> {
    const resolved = this.resolveMemberVersion(version);
    return graphApi.updateEsnSuggestions(this.ctx, on, resolved).pipe(tap({
      next: saved => this.syncMemberVersion(saved?.version),
      error: (err: { status?: number }) => { if (err?.status === 409) { this.syncMemberVersion(null); } }
    }));
  }
  setContactSuggestions(on: boolean, version?: number): Observable<NetworkMembership> {
    const resolved = this.resolveMemberVersion(version);
    return graphApi.updateContactSuggestions(this.ctx, on, resolved).pipe(tap({
      next: saved => this.syncMemberVersion(saved?.version),
      error: (err: { status?: number }) => { if (err?.status === 409) { this.syncMemberVersion(null); } }
    }));
  }
  setPrivate(privateCard: boolean, version?: number): Observable<NetworkMembership> {
    const resolved = this.resolveMemberVersion(version);
    return graphApi.updatePrivateCard(this.ctx, privateCard, resolved).pipe(tap({
      next: saved => this.syncMemberVersion(saved?.version),
      error: (err: { status?: number }) => { if (err?.status === 409) { this.syncMemberVersion(null); } }
    }));
  }
  followRequests(silent = false): Observable<MemberCard[]> { return graphApi.fetchFollowRequests(this.ctx, silent); }
  sentFollowRequests(): Observable<MemberCard[]> { return graphApi.fetchSentFollowRequests(this.ctx); }
  answerFollowRequest(handle: string, approve: boolean): Observable<MemberCard[]> {
    return graphApi.respondToFollowRequest(this.ctx, handle, approve);
  }

  private member$(handle: string): string {
    return `${this.API_URL}/members/${encodeURIComponent(handle)}`;
  }
}
