import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { NetworkService } from './network.service';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';

describe('NetworkService', () => {
  it('asks how many posts are newer, the trending tags and the tags starting with what was typed', () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const service = TestBed.inject(NetworkService);
    const http = TestBed.inject(HttpTestingController);
    let count = -1;
    service.newerCount('2026-11-16T10:00:00').subscribe(found => count = found);
    const newer = http.expectOne(call => call.url.endsWith('/network/feed/newer'));
    expect(newer.request.params.get('since')).toBe('2026-11-16T10:00:00');
    // Asked again and again while the feed is seen: a failure is not told.
    expect(newer.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    newer.flush({ count: 3 });
    expect(count).toBe(3);
    service.trendingTags().subscribe();
    http.expectOne(call => call.url.endsWith('/network/tags/trending'));
    service.mentions('ca').subscribe();
    expect(http.expectOne(call => call.url.endsWith('/network/mentions')).request.params.get('q')).toBe('ca');
    service.suggestTags('ka').subscribe();
    const tags = http.expectOne(call => call.url.endsWith('/network/tags/suggest'));
    expect(tags.request.params.get('q')).toBe('ka');
    expect(tags.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    service.trendingTags(true).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/network/tags/trending')).request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    service.suggestions(true).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/network/suggestions')).request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    service.searchMembers('bob mar', 1).subscribe();
    const members = http.expectOne(call => call.url.endsWith('/network/search/members'));
    expect(members.request.params.get('q')).toBe('bob mar');
    expect(members.request.params.get('page')).toBe('1');
    service.searchPosts('kafka').subscribe();
    const posts = http.expectOne(call => call.url.endsWith('/network/search/posts'));
    expect(posts.request.params.get('q')).toBe('kafka');
    expect(posts.request.params.get('page')).toBe('0');
    expect(posts.request.params.has('kind')).toBeFalse();
    service.searchPosts('kafka', 0, { kinds: ['MISSION', 'POLL'], days: 7, followed: true }).subscribe();
    const filtered = http.expectOne(call => call.url.endsWith('/network/search/posts'));
    expect(filtered.request.params.getAll('kind')).toEqual(['MISSION', 'POLL']);
    expect(filtered.request.params.get('days')).toBe('7');
    expect(filtered.request.params.get('followed')).toBe('true');
    service.missions(1, { skill: 'Kafka', city: '', remote: 3, rate: null, before: '2027-01-31', hideTaken: true }).subscribe();
    const narrowed = http.expectOne(call => call.url.endsWith('/network/feed/missions'));
    expect(narrowed.request.params.get('skill')).toBe('Kafka');
    expect(narrowed.request.params.has('city')).toBeFalse();
    expect(narrowed.request.params.get('remote')).toBe('3');
    expect(narrowed.request.params.get('before')).toBe('2027-01-31');
    expect(narrowed.request.params.get('hideTaken')).toBe('true');
    service.setOpenToWork(true).subscribe();
    expect(http.expectOne(call => call.method === 'PUT' && call.url.endsWith('/network/membership/open-to-work')).request.params.get('on'))
      .toBe('true');
    service.directory({ now: true }).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/network/members')).request.params.get('now')).toBe('true');
    service.searchMembers('kafka', 0, { city: 'Lyon', availability: 'LISTENING', remote: true, now: true }).subscribe();
    const narrowedMembers = http.expectOne(call => call.url.endsWith('/network/search/members'));
    expect(narrowedMembers.request.params.get('city')).toBe('Lyon');
    expect(narrowedMembers.request.params.get('availability')).toBe('LISTENING');
    expect(narrowedMembers.request.params.get('remote')).toBe('true');
    expect(narrowedMembers.request.params.get('now')).toBe('true');
    http.verify();
  });

  it('reads, joins and leaves the network, checks handles and reads members\' cards', () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const service = TestBed.inject(NetworkService);
    const http = TestBed.inject(HttpTestingController);
    const fields = { photo: true, headline: true, stack: true, location: false, availability: true, languages: true, remote: true };
    service.membership().subscribe();
    http.expectOne(call => call.method === 'GET' && call.url.endsWith('/network/membership'));
    const availability = { mode: 'LISTENING' as const, date: null };
    service.join('camille', fields, availability).subscribe();
    expect(http.expectOne(call => call.method === 'PUT' && call.url.endsWith('/network/membership')).request.body)
      .toEqual({ handle: 'camille', fields, availability });
    service.verify().subscribe();
    http.expectOne(call => call.method === 'POST' && call.url.endsWith('/network/membership/verification'));
    service.leave().subscribe();
    http.expectOne(call => call.method === 'DELETE' && call.url.endsWith('/network/membership'));
    service.handle('cam ille').subscribe();
    http.expectOne(call => call.url.endsWith('/network/handles/cam%20ille'));
    service.directory({ skill: ' Kafka ', city: '', availability: 'LISTENING', remote: true, page: 2 }).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/network/members')).request.params.toString())
      .toBe('page=2&skill=Kafka&availability=LISTENING&remote=true');
    service.directory({}).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/network/members')).request.params.toString()).toBe('page=0');
    service.post('Bonjour').subscribe();
    expect(http.expectOne(call => call.method === 'POST' && call.url.endsWith('/network/posts')).request.body).toEqual({ text: 'Bonjour', kind: 'POST', details: null, poll: null });
    service.vote(5, 1).subscribe();
    expect(http.expectOne(call => call.method === 'PUT' && call.url.endsWith('/network/posts/5/vote')).request.params.get('choice')).toBe('1');
    service.react(5, 'BRAVO').subscribe();
    expect(http.expectOne(call => call.method === 'PUT' && call.url.endsWith('/network/posts/5/like')).request.params.get('reaction'))
      .toBe('BRAVO');
    service.react(5, null).subscribe();
    http.expectOne(call => call.method === 'DELETE' && call.url.endsWith('/network/posts/5/like'));
    service.likers(5).subscribe();
    http.expectOne(call => call.url.endsWith('/network/posts/5/likes'));
    service.comments(5).subscribe();
    http.expectOne(call => call.method === 'GET' && call.url.endsWith('/network/posts/5/comments'));
    service.comment(5, 'Merci', 3).subscribe();
    expect(http.expectOne(call => call.method === 'POST' && call.url.endsWith('/network/posts/5/comments')).request.body)
      .toEqual({ text: 'Merci', parentId: 3 });
    service.deleteComment(3).subscribe();
    http.expectOne(call => call.method === 'DELETE' && call.url.endsWith('/network/comments/3'));
    service.hideComment(3, true).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/network/comments/3/hidden')).request.params.get('hidden')).toBe('true');
    service.closeComments(5, false).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/network/posts/5/comments-closed')).request.params.get('closed')).toBe('false');
    service.pinComment(5, 3).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/network/posts/5/pinned-comment')).request.params.get('commentId')).toBe('3');
    service.pinComment(5, null).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/network/posts/5/pinned-comment')).request.params.keys()).toEqual([]);
    service.editPost(5, 'Revu').subscribe();
    expect(http.expectOne(call => call.method === 'PUT' && call.url.endsWith('/network/posts/5')).request.body).toEqual({ text: 'Revu' });
    service.drafts().subscribe();
    http.expectOne(call => call.method === 'GET' && call.url.endsWith('/network/drafts'));
    service.createDraft('Plus tard', '2026-11-16T08:00:00.000Z').subscribe();
    expect(http.expectOne(call => call.method === 'POST' && call.url.endsWith('/network/drafts')).request.body)
      .toEqual({ text: 'Plus tard', scheduledAt: '2026-11-16T08:00:00.000Z' });
    service.deleteDraft(2).subscribe();
    http.expectOne(call => call.method === 'DELETE' && call.url.endsWith('/network/drafts/2'));
    service.publishDraft(2).subscribe();
    http.expectOne(call => call.method === 'POST' && call.url.endsWith('/network/drafts/2/publish'));
    service.repost(5, 'À lire').subscribe();
    expect(http.expectOne(call => call.method === 'POST' && call.url.endsWith('/network/posts/5/reposts')).request.body).toEqual({ text: 'À lire' });
    service.repostsOff(5, true).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/network/posts/5/reposts-off')).request.params.get('off')).toBe('true');
    service.bookmark(5, true).subscribe();
    http.expectOne(call => call.method === 'PUT' && call.url.endsWith('/network/posts/5/bookmark'));
    service.bookmark(5, false).subscribe();
    http.expectOne(call => call.method === 'DELETE' && call.url.endsWith('/network/posts/5/bookmark'));
    service.saved('kafka', 1).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/network/bookmarks')).request.params.toString()).toBe('tag=kafka&page=1');
    service.saved(null).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/network/bookmarks')).request.params.toString()).toBe('page=0');
    service.tagPage('kafka', 1).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/network/tags/kafka')).request.params.get('page')).toBe('1');
    service.followedTags().subscribe();
    http.expectOne(call => call.method === 'GET' && call.url.endsWith('/network/tags'));
    service.followTag('kafka', true).subscribe();
    http.expectOne(call => call.method === 'PUT' && call.url.endsWith('/network/tags/kafka/follow'));
    service.followTag('kafka', false).subscribe();
    http.expectOne(call => call.method === 'DELETE' && call.url.endsWith('/network/tags/kafka/follow'));
    service.postVersions(5).subscribe();
    http.expectOne(call => call.url.endsWith('/network/posts/5/versions'));
    service.deletePost(5).subscribe();
    http.expectOne(call => call.method === 'DELETE' && call.url.endsWith('/network/posts/5'));
    service.feed().subscribe();
    expect(http.expectOne(call => call.url.endsWith('/network/feed')).request.params.get('page')).toBe('0');
    service.memberPosts('leo', 2).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/network/members/leo/posts')).request.params.get('page')).toBe('2');
    service.notifications().subscribe();
    http.expectOne(call => call.method === 'GET' && call.url.endsWith('/network/notifications'));
    service.unreadNotifications().subscribe();
    expect(http.expectOne(call => call.url.endsWith('/network/notifications/unread')).request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    service.readNotifications().subscribe();
    http.expectOne(call => call.method === 'POST' && call.url.endsWith('/network/notifications/read'));
    service.notificationSettings().subscribe();
    http.expectOne(call => call.method === 'GET' && call.url.endsWith('/network/notifications/settings'));
    service.saveNotificationSettings(['LIKE']).subscribe();
    expect(http.expectOne(call => call.method === 'PUT' && call.url.endsWith('/network/notifications/settings')).request.body)
      .toEqual({ off: ['LIKE'] });
    service.saveNotificationSettings([], ['LIKE']).subscribe();
    expect(http.expectOne(call => call.method === 'PUT' && call.url.endsWith('/network/notifications/settings')).request.body)
      .toEqual({ off: [], emailed: ['LIKE'] });
    service.suggestions().subscribe();
    http.expectOne(call => call.url.endsWith('/network/suggestions'));
    service.member('camille').subscribe();
    http.expectOne(call => call.url.endsWith('/network/members/camille'));
    service.recommendations('camille').subscribe();
    expect(http.expectOne(call => call.url.endsWith('/network/members/camille/recommendations')).request.context.get(SILENT_HTTP_ERRORS))
      .toBeTrue();
    service.notInterested(4, true).subscribe();
    http.expectOne(call => call.method === 'PUT' && call.url.endsWith('/network/posts/4/not-interested'));
    service.notInterested(4, false).subscribe();
    http.expectOne(call => call.method === 'DELETE' && call.url.endsWith('/network/posts/4/not-interested'));
    service.pinPost(4, true).subscribe();
    http.expectOne(call => call.method === 'PUT' && call.url.endsWith('/network/posts/4/pin'));
    service.pinPost(4, false).subscribe();
    http.expectOne(call => call.method === 'DELETE' && call.url.endsWith('/network/posts/4/pin'));
    service.memberAbout('camille').subscribe();
    http.expectOne(call => call.url.endsWith('/network/members/camille/about'));
    service.myAbout().subscribe();
    http.expectOne(call => call.method === 'GET' && call.url.endsWith('/network/membership/about'));
    service.saveAbout({ about: 'Hi', showMissions: true }).subscribe();
    expect(http.expectOne(call => call.method === 'PUT' && call.url.endsWith('/network/membership/about')).request.body)
      .toEqual({ about: 'Hi', showMissions: true });
    service.dismissNotification('LIKE', 4).subscribe();
    const dismissed = http.expectOne(call => call.method === 'DELETE' && call.url.endsWith('/network/notifications'));
    expect(dismissed.request.params.get('type')).toBe('LIKE');
    expect(dismissed.request.params.get('postId')).toBe('4');
    service.dismissNotification('FOLLOW', null).subscribe();
    expect(http.expectOne(call => call.method === 'DELETE' && call.url.endsWith('/network/notifications')).request.params.has('postId'))
      .toBeFalse();
    service.mutual('camille').subscribe();
    http.expectOne(call => call.url.endsWith('/network/members/camille/mutual'));
    service.postStats(4).subscribe();
    http.expectOne(call => call.url.endsWith('/network/posts/4/stats'));
    service.activity(true).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/network/activity')).request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    service.recordView('camille').subscribe();
    expect(http.expectOne(call => call.method === 'POST' && call.url.endsWith('/network/members/camille/views')).request.context
      .get(SILENT_HTTP_ERRORS)).toBeTrue();
    service.pageViews(true).subscribe();
    http.expectOne(call => call.method === 'GET' && call.url.endsWith('/network/page-views'));
    service.setPrivateViewing(true).subscribe();
    expect(http.expectOne(call => call.method === 'PUT' && call.url.endsWith('/network/page-views/private')).request.params.get('on'))
      .toBe('true');
    service.page('camille').subscribe();
    http.expectOne(call => call.url.endsWith('/network/members/camille/page'));
    service.follow('camille').subscribe();
    http.expectOne(call => call.method === 'PUT' && call.url.endsWith('/network/members/camille/follow'));
    service.unfollow('camille').subscribe();
    http.expectOne(call => call.method === 'DELETE' && call.url.endsWith('/network/members/camille/follow'));
    service.followers('camille').subscribe();
    http.expectOne(call => call.url.endsWith('/network/members/camille/followers'));
    service.following('camille').subscribe();
    http.expectOne(call => call.url.endsWith('/network/members/camille/following'));
    service.mute('leo', true).subscribe();
    http.expectOne(call => call.method === 'PUT' && call.url.endsWith('/network/members/leo/mute'));
    service.mute('leo', false).subscribe();
    http.expectOne(call => call.method === 'DELETE' && call.url.endsWith('/network/members/leo/mute'));
    service.block('leo', true).subscribe();
    http.expectOne(call => call.method === 'PUT' && call.url.endsWith('/network/members/leo/block'));
    service.block('leo', false).subscribe();
    http.expectOne(call => call.method === 'DELETE' && call.url.endsWith('/network/members/leo/block'));
    service.restrictions().subscribe();
    http.expectOne(call => call.url.endsWith('/network/restrictions'));
    service.removeFollower('leo').subscribe();
    http.expectOne(call => call.method === 'DELETE' && call.url.endsWith('/network/followers/leo'));
    http.verify();
  });

  it('sends the posts\', members\' and follow requests\' actions to their endpoints', () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const service = TestBed.inject(NetworkService);
    const http = TestBed.inject(HttpTestingController);
    const one = (method: string, path: string) => http.expectOne(call => call.method === method && call.url.endsWith(`/network${path}`));
    service.take(7, true).subscribe();
    expect(one('POST', '/posts/7/pipeline').request.params.get('named')).toBe('true');
    service.takers(7).subscribe();
    one('GET', '/posts/7/takers');
    service.onePost(7, true).subscribe();
    expect(one('GET', '/posts/7').request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    service.answer(7, 9).subscribe();
    expect(one('PUT', '/posts/7/answer').request.params.get('commentId')).toBe('9');
    service.answer(7, null).subscribe();
    expect(one('PUT', '/posts/7/answer').request.params.has('commentId')).toBeFalse();
    service.likeComment(9, true).subscribe();
    one('PUT', '/comments/9/like');
    service.likeComment(9, false).subscribe();
    one('DELETE', '/comments/9/like');
    service.missions(0, { bestMatch: true }).subscribe();
    expect(one('GET', '/feed/missions').request.params.get('bestMatch')).toBe('true');
    service.missionMatches([1, 2]).subscribe();
    expect(one('GET', '/feed/missions/matches').request.params.get('ids')).toBe('1,2');
    service.forYou(2).subscribe();
    expect(one('GET', '/feed/for-you').request.params.get('page')).toBe('2');
    service.report('members', 'léa b', 'SPAM', null).subscribe();
    expect(one('POST', '/members/l%C3%A9a%20b/report').request.body).toEqual({ reason: 'SPAM', details: null });
    service.checkConfidentiality('Chez Acme').subscribe();
    const check = one('POST', '/confidentiality');
    expect(check.request.body).toEqual({ text: 'Chez Acme' });
    expect(check.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    service.setEsnSuggestions(true).subscribe();
    expect(one('PUT', '/membership/esn-suggestions').request.params.get('on')).toBe('true');
    service.setContactSuggestions(false).subscribe();
    expect(one('PUT', '/membership/contact-suggestions').request.params.get('on')).toBe('false');
    service.setPrivate(true).subscribe();
    expect(one('PUT', '/membership/private').request.params.get('private')).toBe('true');
    service.followRequests(true).subscribe();
    expect(one('GET', '/follow-requests').request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    service.sentFollowRequests().subscribe();
    one('GET', '/follow-requests/sent');
    service.answerFollowRequest('leo_m', true).subscribe();
    one('PUT', '/follow-requests/leo_m');
    service.answerFollowRequest('leo_m', false).subscribe();
    one('DELETE', '/follow-requests/leo_m');
    http.verify();
  });

  it('reads the notification settings and the restrictions beside the page, silently', () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const service = TestBed.inject(NetworkService);
    const http = TestBed.inject(HttpTestingController);
    service.notificationSettings().subscribe();
    expect(http.expectOne(call => call.url.endsWith('/network/notifications/settings')).request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    service.restrictions().subscribe();
    expect(http.expectOne(call => call.url.endsWith('/network/restrictions')).request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    http.verify();
  });

  it('covers post files, poll retraction/close, preview actions, drafts with extras, savedDocuments and paged pageViews', () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const service = TestBed.inject(NetworkService);
    const http = TestBed.inject(HttpTestingController);
    const one = (method: string, path: string) => http.expectOne(call => call.method === method && call.url.endsWith(`/network${path}`));
    const files = [{ id: 1, alt: 'slide' }];
    const details = { role: 'Architect', rateMin: 700, rateMax: 800, city: 'Paris', remoteDays: 3, start: null, client: null, stack: ['Java'] };
    const poll = { choices: ['A', 'B'], days: 3 };

    service.post('With file', 'MISSION', details, poll, files).subscribe();
    expect(one('POST', '/posts').request.body).toEqual({ text: 'With file', kind: 'MISSION', details, poll, files });

    service.retractVote(8).subscribe();
    one('DELETE', '/posts/8/vote');
    service.closePoll(8).subscribe();
    one('POST', '/posts/8/poll/close');
    service.dismissPreview(8).subscribe();
    one('DELETE', '/posts/8/preview');
    service.refreshPreview(8).subscribe();
    one('POST', '/posts/8/preview/refresh');
    service.resetForYouDismissals().subscribe();
    one('DELETE', '/feed/for-you/dismissals');

    service.editPost(8, 'Updated', details).subscribe();
    expect(one('PUT', '/posts/8').request.body).toEqual({ text: 'Updated', details });

    service.createDraft('Rich draft', null, 'MISSION', details, poll, files).subscribe();
    expect(one('POST', '/drafts').request.body).toEqual({ text: 'Rich draft', scheduledAt: null, kind: 'MISSION', details, poll, files });

    service.updateDraft(3, 'Minimal', null).subscribe();
    expect(one('PUT', '/drafts/3').request.body).toEqual({ text: 'Minimal', scheduledAt: null });

    service.updateDraft(3, 'Full', '2026-12-20T09:00:00Z', 'POLL', details, poll, files).subscribe();
    expect(one('PUT', '/drafts/3').request.body).toEqual({
      text: 'Full', scheduledAt: '2026-12-20T09:00:00Z', kind: 'POLL', details, poll, files
    });

    service.savedDocuments(2).subscribe();
    expect(one('GET', '/bookmarks/documents').request.params.get('page')).toBe('2');

    service.pageViews(false, 2).subscribe();
    expect(one('GET', '/page-views').request.params.get('page')).toBe('2');

    http.verify();
  });

  it('covers searchMembers filters, searchPosts filters, missions filters, followTag, and default silent params', () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const service = TestBed.inject(NetworkService);
    const http = TestBed.inject(HttpTestingController);
    const one = (method: string, path: string) => http.expectOne(call => call.method === method && call.url.endsWith(`/network${path}`));

    service.searchMembers('java', 1, { city: 'Paris', availability: 'AVAILABLE', remote: true, now: true }, true).subscribe();
    const sm = one('GET', '/search/members');
    expect(sm.request.params.get('city')).toBe('Paris');
    expect(sm.request.params.get('availability')).toBe('AVAILABLE');
    expect(sm.request.params.get('remote')).toBe('true');
    expect(sm.request.params.get('now')).toBe('true');
    expect(sm.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();

    service.searchPosts('kafka', 0, { kinds: ['MISSION', 'POST'], days: 7 }).subscribe();
    const sp = one('GET', '/search/posts');
    expect(sp.request.params.getAll('kind')).toEqual(['MISSION', 'POST']);
    expect(sp.request.params.get('days')).toBe('7');

    service.missions(1, { skill: 'Java', city: 'Lyon', remote: 2, rate: 600, before: '2026-12-31', hideTaken: true, bestMatch: true }, true).subscribe();
    const ms = one('GET', '/feed/missions');
    expect(ms.request.params.get('skill')).toBe('Java');
    expect(ms.request.params.get('hideTaken')).toBe('true');

    service.followTag('java', true).subscribe();
    one('PUT', '/tags/java/follow');
    service.followTag('java', false).subscribe();
    one('DELETE', '/tags/java/follow');

    service.trendingTags(true).subscribe();
    expect(one('GET', '/tags/trending').request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    service.myAbout(true).subscribe();
    expect(one('GET', '/membership/about').request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    service.activity(true).subscribe();
    expect(one('GET', '/activity').request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    service.tagPage('java', 1, 'liked').subscribe();
    expect(one('GET', '/tags/java').request.params.get('sort')).toBe('liked');

    // Default arguments & POST kind draft / empty files array
    service.onePost(7).subscribe();
    expect(one('GET', '/posts/7').request.context.get(SILENT_HTTP_ERRORS)).toBeFalse();
    service.createDraft('Plain post draft', null, 'POST', null, null, []).subscribe();
    expect(one('POST', '/drafts').request.body).toEqual({ text: 'Plain post draft', scheduledAt: null });
    service.savedDocuments().subscribe();
    expect(one('GET', '/bookmarks/documents').request.params.get('page')).toBe('0');
    service.comment(5, 'Top level').subscribe();
    expect(one('POST', '/posts/5/comments').request.body).toEqual({ text: 'Top level', parentId: null });
    service.feed(2).subscribe();
    expect(one('GET', '/feed').request.params.get('page')).toBe('2');
    service.missions().subscribe();
    expect(one('GET', '/feed/missions').request.params.get('page')).toBe('0');
    service.forYou().subscribe();
    expect(one('GET', '/feed/for-you').request.params.get('page')).toBe('0');
    service.memberPosts('leo').subscribe();
    expect(one('GET', '/members/leo/posts').request.params.get('page')).toBe('0');
    service.tagPage('java').subscribe();
    const defaultTag = one('GET', '/tags/java');
    expect(defaultTag.request.params.get('page')).toBe('0');
    expect(defaultTag.request.params.get('sort')).toBe('recent');
    service.activity().subscribe();
    expect(one('GET', '/activity').request.context.get(SILENT_HTTP_ERRORS)).toBeFalse();
    service.pageViews().subscribe();
    const defaultViews = one('GET', '/page-views');
    expect(defaultViews.request.context.get(SILENT_HTTP_ERRORS)).toBeFalse();
    expect(defaultViews.request.params.has('page')).toBeFalse();
    service.searchMembers('bob').subscribe();
    const defaultMembers = one('GET', '/search/members');
    expect(defaultMembers.request.params.get('page')).toBe('0');
    expect(defaultMembers.request.context.get(SILENT_HTTP_ERRORS)).toBeFalse();
    service.followRequests().subscribe();
    expect(one('GET', '/follow-requests').request.context.get(SILENT_HTTP_ERRORS)).toBeFalse();

    // Optional @Version query params on Pass 17 versioned post & comment mutations
    service.repostsOff(5, true, 2).subscribe();
    expect(one('PUT', '/posts/5/reposts-off').request.params.get('version')).toBe('2');
    service.closePoll(5, 3).subscribe();
    expect(one('POST', '/posts/5/poll/close').request.params.get('version')).toBe('3');
    service.closeComments(5, true, 4).subscribe();
    expect(one('PUT', '/posts/5/comments-closed').request.params.get('version')).toBe('4');
    service.pinComment(5, 9, 5).subscribe();
    expect(one('PUT', '/posts/5/pinned-comment').request.params.get('version')).toBe('5');
    service.answer(5, 9, 6).subscribe();
    expect(one('PUT', '/posts/5/answer').request.params.get('version')).toBe('6');
    service.hideComment(9, true, 7).subscribe();
    expect(one('PUT', '/comments/9/hidden').request.params.get('version')).toBe('7');

    http.verify();
  });

  it('tracks shared NetworkMember @Version across member-backed calls and invalidates on 409/pin/leave', () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const service = TestBed.inject(NetworkService);
    const http = TestBed.inject(HttpTestingController);
    const one = (method: string, path: string) => http.expectOne(call => call.method === method && call.url.endsWith(`/network${path}`));

    expect(service.currentMemberVersion()).toBeUndefined();
    service.membership().subscribe();
    one('GET', '/membership').flush({ joined: true, handle: 'alice', fields: { photo: true, headline: true, stack: true, location: true, availability: true, languages: true, remote: false }, version: 4 });
    expect(service.currentMemberVersion()).toBe(4);

    service.setOpenToWork(true).subscribe();
    const openReq = one('PUT', '/membership/open-to-work');
    expect(openReq.request.params.get('version')).toBe('4');
    openReq.flush({ joined: true, handle: 'alice', fields: { photo: true, headline: true, stack: true, location: true, availability: true, languages: true, remote: false }, version: 5 });
    expect(service.currentMemberVersion()).toBe(5);

    service.setPrivateViewing(true).subscribe();
    const pvReq = one('PUT', '/page-views/private');
    expect(pvReq.request.params.get('version')).toBe('5');
    pvReq.flush({ viewers: 0, viewsThisWeek: 0, named: [], anonymous: 0, privateViewing: true, version: 6 });
    expect(service.currentMemberVersion()).toBe(6);

    service.saveNotificationSettings(['LIKE'], ['MENTION']).subscribe();
    const noticeReq = one('PUT', '/notifications/settings');
    expect(noticeReq.request.body).toEqual({ off: ['LIKE'], emailed: ['MENTION'], version: 6 });
    noticeReq.flush({ off: ['LIKE'], emailed: ['MENTION'], version: 7 });
    expect(service.currentMemberVersion()).toBe(7);

    // 409 invalidates cached version so the next mutation never falls back to a stale local version
    service.setEsnSuggestions(true).subscribe({ error: () => undefined });
    const esnReq = one('PUT', '/membership/esn-suggestions');
    expect(esnReq.request.params.get('version')).toBe('7');
    esnReq.flush({ message: 'changed meanwhile' }, { status: 409, statusText: 'Conflict' });
    expect(service.currentMemberVersion()).toBeUndefined();
    expect(service.resolveMemberVersion(7)).toBeUndefined();

    // Refresh preview passes explicit post version
    service.refreshPreview(12, 3).subscribe();
    expect(one('POST', '/posts/12/preview/refresh').request.params.get('version')).toBe('3');

    // Pin post invalidates member version on success
    service.syncMemberVersion(9);
    service.pinPost(12, true).subscribe();
    const pinReq = one('PUT', '/posts/12/pin');
    expect(pinReq.request.params.get('version')).toBe('9');
    pinReq.flush(null);
    expect(service.currentMemberVersion()).toBeUndefined();

    http.verify();
  });
});
