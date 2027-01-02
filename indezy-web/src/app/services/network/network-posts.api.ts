import { HttpContext, HttpParams } from '@angular/common/http';
import { Observable, map } from 'rxjs';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { OfferMatch } from '../../models/offer.models';
import {
  AuthorActivity,
  FileRef,
  HeldForReview,
  MemberAbout,
  MemberCard,
  MissionFilters,
  MutualFollows,
  NetworkComment,
  NetworkDraft,
  NetworkPost,
  NetworkPostVersion,
  NetworkPosts,
  NewPoll,
  PostDetails,
  PostKind,
  PostLiker,
  PostStats,
  ProjectDto,
  Reaction,
  SavedDocuments,
  SavedPosts,
  TagPage,
  TrendingTag
} from '../../models';
import { ShownTestimonial } from '../../models/testimonial.models';
import type { NetworkApiContext } from './network-member-graph.api';

export function publishNetworkPost(
  ctx: NetworkApiContext,
  text: string,
  kind: PostKind,
  details: PostDetails | null,
  poll: NewPoll | null,
  files: FileRef[]
): Observable<NetworkPost | HeldForReview> {
  return ctx.http.post<NetworkPost | HeldForReview>(
    `${ctx.apiUrl}/posts`,
    files.length ? { text, kind, details, poll, files } : { text, kind, details, poll }
  );
}

export function takeNetworkMission(ctx: NetworkApiContext, postId: number, named: boolean): Observable<ProjectDto> {
  return ctx.http.post<ProjectDto>(`${ctx.apiUrl}/posts/${postId}/pipeline`, null, {
    params: new HttpParams().set('named', named)
  });
}

export function fetchMissionTakers(ctx: NetworkApiContext, postId: number): Observable<MemberCard[]> {
  return ctx.http.get<MemberCard[]>(`${ctx.apiUrl}/posts/${postId}/takers`);
}

export function voteNetworkPoll(ctx: NetworkApiContext, postId: number, choice: number): Observable<NetworkPost> {
  return ctx.http.put<NetworkPost>(`${ctx.apiUrl}/posts/${postId}/vote`, null, {
    params: new HttpParams().set('choice', choice)
  });
}

export function retractNetworkVote(ctx: NetworkApiContext, postId: number): Observable<NetworkPost> {
  return ctx.http.delete<NetworkPost>(`${ctx.apiUrl}/posts/${postId}/vote`);
}

export function closeNetworkPoll(ctx: NetworkApiContext, postId: number, version?: number): Observable<NetworkPost> {
  const params = version !== undefined ? new HttpParams().set('version', version) : undefined;
  return ctx.http.post<NetworkPost>(`${ctx.apiUrl}/posts/${postId}/poll/close`, null, params ? { params } : {});
}

export function dismissPostPreview(ctx: NetworkApiContext, postId: number, version?: number): Observable<NetworkPost> {
  const params = version !== undefined ? new HttpParams().set('version', version) : undefined;
  return ctx.http.delete<NetworkPost>(`${ctx.apiUrl}/posts/${postId}/preview`, params ? { params } : {});
}

export function refreshPostPreview(ctx: NetworkApiContext, postId: number, version?: number): Observable<NetworkPost> {
  const params = version !== undefined ? new HttpParams().set('version', version) : undefined;
  return ctx.http.post<NetworkPost>(`${ctx.apiUrl}/posts/${postId}/preview/refresh`, null, params ? { params } : {});
}

export function setPostNotInterested(ctx: NetworkApiContext, id: number, dismissed: boolean): Observable<void> {
  const url = `${ctx.apiUrl}/posts/${id}/not-interested`;
  return dismissed ? ctx.http.put<void>(url, null) : ctx.http.delete<void>(url);
}

export function resetNetworkForYouDismissals(ctx: NetworkApiContext): Observable<void> {
  return ctx.http.delete<void>(`${ctx.apiUrl}/feed/for-you/dismissals`);
}

export function fetchOnePost(ctx: NetworkApiContext, id: number, silent: boolean): Observable<NetworkPost> {
  return ctx.http.get<NetworkPost>(`${ctx.apiUrl}/posts/${id}`, {
    context: new HttpContext().set(SILENT_HTTP_ERRORS, silent)
  });
}

export function pickPostAnswer(
  ctx: NetworkApiContext,
  postId: number,
  commentId: number | null,
  version?: number
): Observable<void> {
  let params = commentId === null ? new HttpParams() : new HttpParams().set('commentId', commentId);
  if (version !== undefined) {
    params = params.set('version', version);
  }
  return ctx.http.put<void>(`${ctx.apiUrl}/posts/${postId}/answer`, null, { params });
}

export function updateNetworkPost(
  ctx: NetworkApiContext,
  id: number,
  text: string,
  details?: PostDetails | null,
  version?: number
): Observable<NetworkPost> {
  const body: Record<string, unknown> = details !== undefined ? { text, details } : { text };
  if (version !== undefined) {
    body['version'] = version;
  }
  return ctx.http.put<NetworkPost>(`${ctx.apiUrl}/posts/${id}`, body);
}

export function fetchNetworkDrafts(ctx: NetworkApiContext): Observable<NetworkDraft[]> {
  return ctx.http.get<NetworkDraft[]>(`${ctx.apiUrl}/drafts`);
}

export function createNetworkDraft(
  ctx: NetworkApiContext,
  text: string,
  scheduledAt: string | null,
  kind?: PostKind,
  details?: PostDetails | null,
  poll?: NewPoll | null,
  files?: FileRef[]
): Observable<NetworkDraft> {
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
  return ctx.http.post<NetworkDraft>(`${ctx.apiUrl}/drafts`, body);
}

export function updateNetworkDraft(
  ctx: NetworkApiContext,
  id: number,
  text: string,
  scheduledAt: string | null,
  kind?: PostKind,
  details?: PostDetails | null,
  poll?: NewPoll | null,
  files?: FileRef[],
  version?: number
): Observable<NetworkDraft> {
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
  return ctx.http.put<NetworkDraft>(`${ctx.apiUrl}/drafts/${id}`, body);
}

export function deleteNetworkDraft(ctx: NetworkApiContext, id: number, version?: number): Observable<void> {
  const options = version !== undefined ? { params: { version } } : {};
  return ctx.http.delete<void>(`${ctx.apiUrl}/drafts/${id}`, options);
}

export function publishNetworkDraft(ctx: NetworkApiContext, id: number, version?: number): Observable<NetworkPost | HeldForReview> {
  const options = version !== undefined ? { params: { version } } : {};
  return ctx.http.post<NetworkPost | HeldForReview>(`${ctx.apiUrl}/drafts/${id}/publish`, null, options);
}

export function repostNetworkPost(ctx: NetworkApiContext, id: number, text: string): Observable<NetworkPost> {
  return ctx.http.post<NetworkPost>(`${ctx.apiUrl}/posts/${id}/reposts`, { text });
}

export function setPostRepostsOff(
  ctx: NetworkApiContext,
  id: number,
  off: boolean,
  version?: number
): Observable<NetworkPost> {
  const params: Record<string, string | number | boolean> = version !== undefined ? { off, version } : { off };
  return ctx.http.put<NetworkPost>(`${ctx.apiUrl}/posts/${id}/reposts-off`, null, { params });
}

export function togglePostBookmark(ctx: NetworkApiContext, id: number, saved: boolean): Observable<NetworkPost> {
  const url = `${ctx.apiUrl}/posts/${id}/bookmark`;
  return saved ? ctx.http.put<NetworkPost>(url, null) : ctx.http.delete<NetworkPost>(url);
}

export function fetchSavedPosts(ctx: NetworkApiContext, tag: string | null, page: number): Observable<SavedPosts> {
  const params: Record<string, string | number> = tag ? { tag, page } : { page };
  return ctx.http.get<SavedPosts>(`${ctx.apiUrl}/bookmarks`, { params });
}

export function fetchSavedDocuments(ctx: NetworkApiContext, page: number): Observable<SavedDocuments> {
  return ctx.http.get<SavedDocuments>(`${ctx.apiUrl}/bookmarks/documents`, { params: { page } });
}

export function fetchPostVersions(ctx: NetworkApiContext, id: number): Observable<NetworkPostVersion[]> {
  return ctx.http.get<NetworkPostVersion[]>(`${ctx.apiUrl}/posts/${id}/versions`);
}

export function removeNetworkPost(ctx: NetworkApiContext, id: number, version?: number): Observable<void> {
  const options = version !== undefined ? { params: { version } } : {};
  return ctx.http.delete<void>(`${ctx.apiUrl}/posts/${id}`, options);
}

export function reactToNetworkPost(ctx: NetworkApiContext, id: number, reaction: Reaction | null): Observable<NetworkPost> {
  const url = `${ctx.apiUrl}/posts/${id}/like`;
  return reaction ? ctx.http.put<NetworkPost>(url, null, { params: { reaction } }) : ctx.http.delete<NetworkPost>(url);
}

export function fetchPostComments(ctx: NetworkApiContext, postId: number): Observable<NetworkComment[]> {
  return ctx.http.get<NetworkComment[]>(`${ctx.apiUrl}/posts/${postId}/comments`);
}

export function publishPostComment(
  ctx: NetworkApiContext,
  postId: number,
  text: string,
  parentId: number | null
): Observable<NetworkComment | HeldForReview> {
  return ctx.http.post<NetworkComment | HeldForReview>(`${ctx.apiUrl}/posts/${postId}/comments`, { text, parentId });
}

export function toggleCommentLike(ctx: NetworkApiContext, id: number, liked: boolean): Observable<NetworkComment> {
  const url = `${ctx.apiUrl}/comments/${id}/like`;
  return liked ? ctx.http.put<NetworkComment>(url, null) : ctx.http.delete<NetworkComment>(url);
}

export function removePostComment(ctx: NetworkApiContext, id: number): Observable<void> {
  return ctx.http.delete<void>(`${ctx.apiUrl}/comments/${id}`);
}

export function setCommentHidden(
  ctx: NetworkApiContext,
  id: number,
  hidden: boolean,
  version?: number
): Observable<void> {
  const params: Record<string, string | number | boolean> = version !== undefined ? { hidden, version } : { hidden };
  return ctx.http.put<void>(`${ctx.apiUrl}/comments/${id}/hidden`, null, { params });
}

export function setPostCommentsClosed(
  ctx: NetworkApiContext,
  postId: number,
  closed: boolean,
  version?: number
): Observable<void> {
  const params: Record<string, string | number | boolean> = version !== undefined ? { closed, version } : { closed };
  return ctx.http.put<void>(`${ctx.apiUrl}/posts/${postId}/comments-closed`, null, { params });
}

export function setPostPinnedComment(
  ctx: NetworkApiContext,
  postId: number,
  commentId: number | null,
  version?: number
): Observable<void> {
  const params: Record<string, number> = {};
  if (commentId !== null) {
    params['commentId'] = commentId;
  }
  if (version !== undefined) {
    params['version'] = version;
  }
  return ctx.http.put<void>(`${ctx.apiUrl}/posts/${postId}/pinned-comment`, null, { params });
}

export function fetchPostLikers(ctx: NetworkApiContext, id: number): Observable<PostLiker[]> {
  return ctx.http.get<PostLiker[]>(`${ctx.apiUrl}/posts/${id}/likes`);
}

export function fetchNetworkFeed(ctx: NetworkApiContext, page: number): Observable<NetworkPosts> {
  return ctx.http.get<NetworkPosts>(`${ctx.apiUrl}/feed`, { params: { page } });
}

export function fetchNewerFeedCount(ctx: NetworkApiContext, since: string): Observable<number> {
  return ctx.http.get<{ count: number }>(`${ctx.apiUrl}/feed/newer`, {
    params: { since },
    context: new HttpContext().set(SILENT_HTTP_ERRORS, true)
  }).pipe(map(found => found.count));
}

export function fetchTrendingTags(ctx: NetworkApiContext, silent: boolean): Observable<TrendingTag[]> {
  return ctx.http.get<TrendingTag[]>(`${ctx.apiUrl}/tags/trending`, {
    context: new HttpContext().set(SILENT_HTTP_ERRORS, silent)
  });
}

export function fetchMentionSuggestions(ctx: NetworkApiContext, typed: string): Observable<MemberCard[]> {
  return ctx.http.get<MemberCard[]>(`${ctx.apiUrl}/mentions`, { params: { q: typed } });
}

export function fetchTagSuggestions(ctx: NetworkApiContext, typed: string): Observable<string[]> {
  return ctx.http.get<string[]>(`${ctx.apiUrl}/tags/suggest`, {
    params: { q: typed },
    context: new HttpContext().set(SILENT_HTTP_ERRORS, true)
  });
}

export function fetchNetworkMissions(
  ctx: NetworkApiContext,
  page: number,
  filters: MissionFilters,
  silent: boolean
): Observable<NetworkPosts> {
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
  return ctx.http.get<NetworkPosts>(`${ctx.apiUrl}/feed/missions`, {
    params,
    context: new HttpContext().set(SILENT_HTTP_ERRORS, silent)
  });
}

export function fetchMissionMatches(ctx: NetworkApiContext, ids: number[]): Observable<Record<number, OfferMatch>> {
  return ctx.http.get<Record<number, OfferMatch>>(`${ctx.apiUrl}/feed/missions/matches`, {
    context: new HttpContext().set(SILENT_HTTP_ERRORS, true),
    params: { ids: ids.join(',') }
  });
}

export function fetchForYouFeed(ctx: NetworkApiContext, page: number): Observable<NetworkPosts> {
  return ctx.http.get<NetworkPosts>(`${ctx.apiUrl}/feed/for-you`, { params: { page } });
}

export function fetchMemberPosts(ctx: NetworkApiContext, handle: string, page: number): Observable<NetworkPosts> {
  return ctx.http.get<NetworkPosts>(`${ctx.apiUrl}/members/${encodeURIComponent(handle)}/posts`, { params: { page } });
}

export function fetchTagPage(ctx: NetworkApiContext, tag: string, page: number, sort: 'recent' | 'liked'): Observable<TagPage> {
  return ctx.http.get<TagPage>(`${ctx.apiUrl}/tags/${encodeURIComponent(tag)}`, { params: { page, sort } });
}

export function fetchFollowedTags(ctx: NetworkApiContext): Observable<string[]> {
  return ctx.http.get<string[]>(`${ctx.apiUrl}/tags`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
}

export function setTagFollowed(ctx: NetworkApiContext, tag: string, followed: boolean): Observable<string[]> {
  const url = `${ctx.apiUrl}/tags/${encodeURIComponent(tag)}/follow`;
  return followed ? ctx.http.put<string[]>(url, null) : ctx.http.delete<string[]>(url);
}

export function fetchMemberAbout(ctx: NetworkApiContext, handle: string): Observable<MemberAbout> {
  return ctx.http.get<MemberAbout>(`${ctx.apiUrl}/members/${encodeURIComponent(handle)}/about`, {
    context: new HttpContext().set(SILENT_HTTP_ERRORS, true)
  });
}

export function fetchMutualFollows(ctx: NetworkApiContext, handle: string): Observable<MutualFollows> {
  return ctx.http.get<MutualFollows>(`${ctx.apiUrl}/members/${encodeURIComponent(handle)}/mutual`, {
    context: new HttpContext().set(SILENT_HTTP_ERRORS, true)
  });
}

export function fetchPostStats(ctx: NetworkApiContext, id: number): Observable<PostStats> {
  return ctx.http.get<PostStats>(`${ctx.apiUrl}/posts/${id}/stats`);
}

export function fetchNetworkActivity(ctx: NetworkApiContext, silent: boolean): Observable<AuthorActivity> {
  return ctx.http.get<AuthorActivity>(`${ctx.apiUrl}/activity`, {
    context: new HttpContext().set(SILENT_HTTP_ERRORS, silent)
  });
}

export function recordMemberView(ctx: NetworkApiContext, handle: string): Observable<void> {
  return ctx.http.post<void>(`${ctx.apiUrl}/members/${encodeURIComponent(handle)}/views`, null, {
    context: new HttpContext().set(SILENT_HTTP_ERRORS, true)
  });
}

export function fetchMemberRecommendations(ctx: NetworkApiContext, handle: string): Observable<ShownTestimonial[]> {
  return ctx.http.get<ShownTestimonial[]>(`${ctx.apiUrl}/members/${encodeURIComponent(handle)}/recommendations`, {
    context: new HttpContext().set(SILENT_HTTP_ERRORS, true)
  });
}
