import { OfferMatch } from '../../models/offer.models';
import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpContext, HttpParams } from '@angular/common/http';
import { Observable, tap } from 'rxjs';
import { environment } from '../../../environments/environment';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { ShownTestimonial } from '../../models/testimonial.models';
import { SharedReads } from '../shared-reads/shared-reads.service';
import * as graphApi from './network-member-graph.api';
import * as postsApi from './network-posts.api';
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
    return postsApi.publishNetworkPost(this.ctx, text, kind, details, poll, files);
  }
  take(postId: number, named: boolean): Observable<ProjectDto> { return postsApi.takeNetworkMission(this.ctx, postId, named); }
  takers(postId: number): Observable<MemberCard[]> { return postsApi.fetchMissionTakers(this.ctx, postId); }
  vote(postId: number, choice: number): Observable<NetworkPost> { return postsApi.voteNetworkPoll(this.ctx, postId, choice); }
  retractVote(postId: number): Observable<NetworkPost> { return postsApi.retractNetworkVote(this.ctx, postId); }
  closePoll(postId: number, version?: number): Observable<NetworkPost> { return postsApi.closeNetworkPoll(this.ctx, postId, version); }
  dismissPreview(postId: number, version?: number): Observable<NetworkPost> { return postsApi.dismissPostPreview(this.ctx, postId, version); }
  refreshPreview(postId: number, version?: number): Observable<NetworkPost> { return postsApi.refreshPostPreview(this.ctx, postId, version); }
  notInterested(id: number, dismissed: boolean): Observable<void> { return postsApi.setPostNotInterested(this.ctx, id, dismissed); }
  resetForYouDismissals(): Observable<void> { return postsApi.resetNetworkForYouDismissals(this.ctx); }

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

  onePost(id: number, silent = false): Observable<NetworkPost> { return postsApi.fetchOnePost(this.ctx, id, silent); }
  answer(postId: number, commentId: number | null, version?: number): Observable<void> {
    return postsApi.pickPostAnswer(this.ctx, postId, commentId, version);
  }
  editPost(id: number, text: string, details?: PostDetails | null, version?: number): Observable<NetworkPost> {
    return postsApi.updateNetworkPost(this.ctx, id, text, details, version);
  }
  drafts(): Observable<NetworkDraft[]> { return postsApi.fetchNetworkDrafts(this.ctx); }
  createDraft(text: string, scheduledAt: string | null, kind?: PostKind, details?: PostDetails | null,
              poll?: NewPoll | null, files?: FileRef[]): Observable<NetworkDraft> {
    return postsApi.createNetworkDraft(this.ctx, text, scheduledAt, kind, details, poll, files);
  }
  updateDraft(id: number, text: string, scheduledAt: string | null, kind?: PostKind, details?: PostDetails | null,
              poll?: NewPoll | null, files?: FileRef[], version?: number): Observable<NetworkDraft> {
    return postsApi.updateNetworkDraft(this.ctx, id, text, scheduledAt, kind, details, poll, files, version);
  }
  deleteDraft(id: number, version?: number): Observable<void> { return postsApi.deleteNetworkDraft(this.ctx, id, version); }
  publishDraft(id: number, version?: number): Observable<NetworkPost | HeldForReview> {
    return postsApi.publishNetworkDraft(this.ctx, id, version);
  }
  repost(id: number, text: string): Observable<NetworkPost> { return postsApi.repostNetworkPost(this.ctx, id, text); }
  repostsOff(id: number, off: boolean, version?: number): Observable<NetworkPost> { return postsApi.setPostRepostsOff(this.ctx, id, off, version); }
  bookmark(id: number, saved: boolean): Observable<NetworkPost> { return postsApi.togglePostBookmark(this.ctx, id, saved); }
  saved(tag: string | null, page = 0): Observable<SavedPosts> { return postsApi.fetchSavedPosts(this.ctx, tag, page); }
  savedDocuments(page = 0): Observable<SavedDocuments> { return postsApi.fetchSavedDocuments(this.ctx, page); }
  postVersions(id: number): Observable<NetworkPostVersion[]> { return postsApi.fetchPostVersions(this.ctx, id); }
  deletePost(id: number, version?: number): Observable<void> {
    return postsApi.removeNetworkPost(this.ctx, id, version).pipe(tap(() => this.syncMemberVersion(null)));
  }
  react(id: number, reaction: Reaction | null): Observable<NetworkPost> { return postsApi.reactToNetworkPost(this.ctx, id, reaction); }
  comments(postId: number): Observable<NetworkComment[]> { return postsApi.fetchPostComments(this.ctx, postId); }
  comment(postId: number, text: string, parentId: number | null = null): Observable<NetworkComment | HeldForReview> {
    return postsApi.publishPostComment(this.ctx, postId, text, parentId);
  }
  likeComment(id: number, liked: boolean): Observable<NetworkComment> { return postsApi.toggleCommentLike(this.ctx, id, liked); }
  deleteComment(id: number): Observable<void> { return postsApi.removePostComment(this.ctx, id); }
  hideComment(id: number, hidden: boolean, version?: number): Observable<void> { return postsApi.setCommentHidden(this.ctx, id, hidden, version); }
  closeComments(postId: number, closed: boolean, version?: number): Observable<void> {
    return postsApi.setPostCommentsClosed(this.ctx, postId, closed, version);
  }
  pinComment(postId: number, commentId: number | null, version?: number): Observable<void> {
    return postsApi.setPostPinnedComment(this.ctx, postId, commentId, version);
  }
  likers(id: number): Observable<PostLiker[]> { return postsApi.fetchPostLikers(this.ctx, id); }
  feed(page = 0): Observable<NetworkPosts> { return postsApi.fetchNetworkFeed(this.ctx, page); }
  newerCount(since: string): Observable<number> { return postsApi.fetchNewerFeedCount(this.ctx, since); }
  trendingTags(silent = false): Observable<TrendingTag[]> { return postsApi.fetchTrendingTags(this.ctx, silent); }
  mentions(typed: string): Observable<MemberCard[]> { return postsApi.fetchMentionSuggestions(this.ctx, typed); }
  suggestTags(typed: string): Observable<string[]> { return postsApi.fetchTagSuggestions(this.ctx, typed); }
  missions(page = 0, filters: MissionFilters = {}, silent = false): Observable<NetworkPosts> {
    return postsApi.fetchNetworkMissions(this.ctx, page, filters, silent);
  }
  missionMatches(ids: number[]): Observable<Record<number, OfferMatch>> { return postsApi.fetchMissionMatches(this.ctx, ids); }
  forYou(page = 0): Observable<NetworkPosts> { return postsApi.fetchForYouFeed(this.ctx, page); }
  memberPosts(handle: string, page = 0): Observable<NetworkPosts> { return postsApi.fetchMemberPosts(this.ctx, handle, page); }
  tagPage(tag: string, page = 0, sort: 'recent' | 'liked' = 'recent'): Observable<TagPage> {
    return postsApi.fetchTagPage(this.ctx, tag, page, sort);
  }
  followedTags(): Observable<string[]> { return postsApi.fetchFollowedTags(this.ctx); }
  followTag(tag: string, followed: boolean): Observable<string[]> { return postsApi.setTagFollowed(this.ctx, tag, followed); }
  memberAbout(handle: string): Observable<MemberAbout> { return postsApi.fetchMemberAbout(this.ctx, handle); }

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

  mutual(handle: string): Observable<MutualFollows> { return postsApi.fetchMutualFollows(this.ctx, handle); }
  postStats(id: number): Observable<PostStats> { return postsApi.fetchPostStats(this.ctx, id); }
  activity(silent = false): Observable<AuthorActivity> { return postsApi.fetchNetworkActivity(this.ctx, silent); }

  /** **Open to work** in one click, or back to the availability the won missions tell. */
  setOpenToWork(on: boolean, version?: number): Observable<NetworkMembership> {
    const resolved = this.resolveMemberVersion(version);
    const params: Record<string, string | number | boolean> = resolved !== undefined ? { on, version: resolved } : { on };
    return this.http.put<NetworkMembership>(`${this.API_URL}/membership/open-to-work`, null, { params }).pipe(tap({
      next: saved => this.syncMemberVersion(saved?.version),
      error: (err: { status?: number }) => { if (err?.status === 409) { this.syncMemberVersion(null); } }
    }));
  }

  recordView(handle: string): Observable<void> { return postsApi.recordMemberView(this.ctx, handle); }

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

  recommendations(handle: string): Observable<ShownTestimonial[]> { return postsApi.fetchMemberRecommendations(this.ctx, handle); }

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
  answerFollowRequest(handle: string, approve: boolean, version?: number): Observable<MemberCard[]> {
    return graphApi.respondToFollowRequest(this.ctx, handle, approve, version);
  }
}
