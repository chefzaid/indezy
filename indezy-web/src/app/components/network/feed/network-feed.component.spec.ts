import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { ComponentFixture, TestBed, discardPeriodicTasks, fakeAsync, tick } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { CapabilitiesService } from '../../../services/admin/capabilities.service';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { Subject, of, throwError } from 'rxjs';

import { HeldForReview, MemberPage, MemberSuggestion, NetworkDraft, NetworkPost, NetworkPosts, Offer, OfferPage } from '../../../models';
import { OfferService } from '../../../services/offer/offer.service';
import { NetworkService } from '../../../services/network/network.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { ConfidentialityGuardService } from '../confidentiality/confidentiality-guard.service';
import { NEWER_EVERY_MS, NetworkFeedComponent } from './network-feed.component';
import en from '../../../../assets/i18n/en.json';
import { stubNetworkNav } from '../nav/network-nav.stub';

describe('NetworkFeedComponent', () => {
  let network: jasmine.SpyObj<NetworkService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  let confirm: jasmine.SpyObj<ConfirmDialogService>;
  let guard: jasmine.SpyObj<ConfidentialityGuardService>;
  const post = (id: number, own = false): NetworkPost => ({ id, text: `Post ${id}`, tags: [], createdAt: '2026-11-14T10:00:00', own, likes: 0, liked: false, comments: 0, commentsClosed: false, edited: false, bookmarked: false, repostOf: null, reposts: 0, repostsOff: false, kind: 'POST' as const, details: null, answerCommentId: null, poll: null, taken: null, reactions: [], myReaction: null, preview: null,
    author: { handle: 'leo_m', firstName: 'Léo', lastName: 'Martin', avatar: null, headline: null, stack: [], city: null, remote: false,
      availability: null, availabilityDate: null, languages: [], verified: false } });

  const suggestion = (handle: string, reason: MemberSuggestion['reason'], followedBy = 0): MemberSuggestion => ({ reason, followedBy,
    followedByName: followedBy ? 'Léo' : null, sharedSkills: reason === 'SAME_STACK' ? ['Kafka'] : [], esn: reason === 'SAME_ESN' ? 'Acme Conseil' : null, card: { ...post(0).author, handle,
      city: 'Lyon' } });

  function create(feed = of({ posts: [post(2), post(1, true)], page: 0, more: true })): ComponentFixture<NetworkFeedComponent> {
    network = jasmine.createSpyObj('NetworkService', ['feed', 'post', 'deletePost', 'followedTags', 'suggestions', 'follow', 'createDraft', 'forYou', 'membership', 'trendingTags', 'newerCount', 'missions', 'page', 'notInterested', 'missionMatches']);
    network.page.and.returnValue(throwError(() => new Error('not here')));
    network.newerCount.and.returnValue(of(0));
    network.missionMatches.and.returnValue(of({}));
    network.trendingTags.and.returnValue(of([{ tag: 'kafka', posts: 4 }, { tag: 'java', posts: 1 }]));
    network.feed.and.returnValue(feed);
    network.followedTags.and.returnValue(of(['kafka']));
    network.membership.and.returnValue(of({ joined: true, handle: 'camille', card: null, privateCard: false, esnSuggestions: false,
      availability: { mode: 'AUTO', date: null }, fields: { photo: true, headline: true, stack: true, location: true, availability: true,
        languages: true, remote: false } }));
    network.suggestions.and.returnValue(of([suggestion('ines_b', 'FOLLOWED_BY', 3), suggestion('paul_d', 'SAME_STACK'),
      suggestion('zoe_l', 'SAME_CITY'), suggestion('jade_k', 'FOLLOWED_BY', 1), suggestion('marc_c', 'CONTACT')]));
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error', 'successWithAction']);
    confirm = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    guard = jasmine.createSpyObj('ConfidentialityGuardService', ['review']);
    guard.review.and.callFake((text: string) => of({ action: 'publish' as const, text }));
    TestBed.configureTestingModule({
      imports: [NetworkFeedComponent, TranslateModule.forRoot()],
      providers: [provideRouter([]), { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: NetworkService, useValue: network }, { provide: NotificationService, useValue: notifications },
        { provide: ConfirmDialogService, useValue: confirm }, { provide: ConfidentialityGuardService, useValue: guard }]
    });
    stubNetworkNav(NetworkFeedComponent);
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('en', en);
    translate.use('en');
    const fixture = TestBed.createComponent(NetworkFeedComponent);
    fixture.detectChanges();
    return fixture;
  }

  it('loads the next page once, near the end, shows the trending tags and offers the newer posts', fakeAsync(() => {
    const fixture = create();
    const component = fixture.componentInstance;
    const element: HTMLElement = fixture.nativeElement;
    expect(element.querySelector('[data-trending-tag="kafka"]')?.textContent).toContain('4 posts');
    expect(element.querySelector('[data-trending-tag="java"]')?.textContent).toContain('1 post');
    expect(element.querySelector('[data-trending-tag="kafka"]')?.getAttribute('href')).toBe('/network/tags/kafka');

    const next = new Subject<NetworkPosts>();
    network.feed.and.returnValue(next);
    component.loadMore();
    component.loadMore();
    fixture.detectChanges();
    expect(network.feed).toHaveBeenCalledTimes(2);
    expect(element.querySelector('[data-feed-more]')).toBeNull();
    next.next({ posts: [post(0)], page: 1, more: false });
    component.loadMore();
    expect(network.feed).toHaveBeenCalledTimes(2);

    network.newerCount.and.returnValue(of(3));
    tick(NEWER_EVERY_MS);
    fixture.detectChanges();
    expect(network.newerCount).toHaveBeenCalledWith('2026-11-14T10:00:00');
    expect(element.querySelector('[data-feed-newer]')?.textContent).toContain('3 new posts');
    network.feed.and.returnValue(of({ posts: [post(5), post(2)], page: 0, more: false }));
    (element.querySelector('[data-feed-newer]') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(component.posts.map(item => item.id)).toEqual([5, 2]);
    expect(element.querySelector('[data-feed-newer]')).toBeNull();
    network.newerCount.and.returnValue(of(1));
    component.checkNewer();
    fixture.detectChanges();
    expect(element.querySelector('[data-feed-newer]')?.textContent).toContain('1 new post');

    // Not on For you, nor when the server cannot say.
    network.forYou.and.returnValue(of({ posts: [post(4)], page: 0, more: false }));
    component.show('forYou');
    expect(component.newer).toBe(0);
    component.checkNewer();
    expect(network.newerCount).toHaveBeenCalledTimes(2);
    component.show('following');
    network.newerCount.and.returnValue(throwError(() => new Error('down')));
    component.checkNewer();
    expect(component.newer).toBe(0);
    discardPeriodicTasks();
  }));

  it('opens the composer full screen on a phone, focused, and closes it on Escape or once published', fakeAsync(() => {
    const fixture = create();
    const component = fixture.componentInstance;
    const element: HTMLElement = fixture.nativeElement;
    const opener = element.querySelector('[data-composer-open]') as HTMLButtonElement;
    spyOnProperty(document, 'activeElement').and.returnValue(opener);
    const refocus = spyOn(opener, 'focus');
    opener.click();
    fixture.detectChanges();
    tick();
    const form = element.querySelector('[data-composer]')!;
    expect(form.classList).toContain('full');
    // The dialog's role on the form's wrapper: a form allows none.
    expect(form.getAttribute('role')).toBeNull();
    expect(element.querySelector('.composer-dialog')!.getAttribute('role')).toBe('dialog');
    expect(element.querySelector('[data-composer-fab]')).toBeNull();
    form.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
    fixture.detectChanges();
    tick();
    expect(component.composerOpen).toBeFalse();
    expect(refocus).toHaveBeenCalled();
    component.closeComposer();
    expect(component.composerOpen).toBeFalse();

    (element.querySelector('[data-composer-fab]') as HTMLButtonElement).click();
    network.post.and.returnValue(of(post(9, true)));
    component.draft.setValue('Bonjour');
    component.publish();
    tick();
    expect(component.composerOpen).toBeFalse();
    discardPeriodicTasks();
  }));

  it('opens the composer on a phone with what was shared to the network', fakeAsync(() => {
    expect(NetworkFeedComponent.onPhone()).toBe(window.innerWidth < 600);
    spyOn(NetworkFeedComponent, 'onPhone').and.returnValue(true);
    spyOnProperty(history, 'state').and.returnValue({ networkShare: { text: 'Un an de freelance', kind: 'POST', details: null } });
    spyOn(history, 'replaceState');
    const fixture = create();
    tick();
    expect(fixture.componentInstance.composerOpen).toBeTrue();
    expect(fixture.componentInstance.draft.value).toBe('Un an de freelance');
    discardPeriodicTasks();
  }));

  it('shows the posts, pages through them, publishes a post on top and deletes one once confirmed', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    const element: HTMLElement = fixture.nativeElement;
    expect(element.querySelectorAll('[data-post]').length).toBe(2);
    expect(element.querySelector('[data-followed-tags] a')?.getAttribute('href')).toBe('/network/tags/kafka');
    network.feed.and.returnValue(of({ posts: [post(0)], page: 1, more: false }));
    (element.querySelector('[data-feed-more]') as HTMLButtonElement).click();
    expect(network.feed).toHaveBeenCalledWith(1);
    expect(component.posts.map(item => item.id)).toEqual([2, 1, 0]);
    expect(component.more).toBeFalse();

    component.publish();
    expect(network.post).not.toHaveBeenCalled();
    network.post.and.returnValue(of(post(9, true)));
    component.draft.setValue('  Bonjour #Kafka  ');
    component.publish();
    expect(network.post).toHaveBeenCalledWith('Bonjour #Kafka', 'POST', null, null, []);
    expect(component.posts[0].id).toBe(9);
    expect(component.draft.value).toBe('');
    guard.review.and.returnValue(of({ action: 'edit' as const, text: 'Chez un client à Paris' }));
    component.draft.setValue('Chez Société Générale');
    component.publish();
    expect(component.draft.value).toBe('Chez un client à Paris');
    expect(notifications.success).toHaveBeenCalledWith('network.confidentiality.anonymized');
    expect(component.isPosting).toBeFalse();
    guard.review.and.returnValue(of(null));
    network.post.calls.reset();
    component.publish();
    expect(network.post).not.toHaveBeenCalled();
    expect(component.draft.value).toBe('Chez un client à Paris');
    guard.review.and.callFake((text: string) => of({ action: 'publish' as const, text }));
    network.post.and.returnValue(of({ held: true }));
    component.draft.setValue('Achetez');
    component.publish();
    expect(notifications.success).toHaveBeenCalledWith('network.feed.held');
    expect(component.posts[0].id).toBe(9);
    expect(component.draft.value).toBe('');
    network.post.and.returnValue(throwError(() => new Error('down')));
    component.draft.setValue('Again');
    component.publish();
    expect(notifications.error).toHaveBeenCalledWith('network.feed.postError');
    network.post.and.returnValue(throwError(() => new HttpErrorResponse({ status: 429 })));
    component.publish();
    expect(notifications.error).toHaveBeenCalledWith('network.feed.tooManyPosts');

    confirm.confirm.and.returnValue(of(false));
    component.remove(post(1, true));
    expect(network.deletePost).not.toHaveBeenCalled();
    confirm.confirm.and.returnValue(of(true));
    network.deletePost.and.returnValue(of(undefined));
    component.remove(post(1, true));
    expect(component.posts.some(item => item.id === 1)).toBeFalse();
    network.deletePost.and.returnValue(throwError(() => new Error('down')));
    component.remove(post(2));
    expect(notifications.error).toHaveBeenCalledTimes(3);
  });

  it('keeps the text as a draft, or schedules it at the time chosen', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    component.keep();
    expect(network.createDraft).not.toHaveBeenCalled();
    network.createDraft.and.returnValue(of({ id: 1, text: 'Plus tard', scheduledAt: null, updatedAt: '2026-11-14T10:00:00' }));
    component.draft.setValue(' Plus tard ');
    component.keep();
    expect(network.createDraft).toHaveBeenCalledWith('Plus tard', null);
    expect(notifications.success).toHaveBeenCalledWith('network.drafts.keptDone');
    component.draft.setValue('Lundi');
    component.scheduleAt.setValue('2026-11-16T09:00');
    component.keep();
    expect(network.createDraft).toHaveBeenCalledWith('Lundi', new Date('2026-11-16T09:00').toISOString());
    expect(notifications.success).toHaveBeenCalledWith('network.drafts.scheduledDone');
    expect(component.scheduleAt.value).toBe('');
    for (const [status, key] of [[400, 'network.drafts.scheduleError'], [409, 'network.drafts.limit'], [500, 'network.drafts.saveError']] as const) {
      network.createDraft.and.returnValue(throwError(() => new HttpErrorResponse({ status })));
      component.draft.setValue('Encore');
      component.keep();
      expect(notifications.error).toHaveBeenCalledWith(key);
    }
  });

  it('suggests members to follow with their reason, and follows one', () => {
    const fixture = create();
    const element: HTMLElement = fixture.nativeElement;
    const text = (handle: string) => element.querySelector(`[data-suggestion="${handle}"] .why`)?.textContent?.replace(/\s+/g, ' ').trim();
    expect(text('ines_b')).toBe('Followed by Léo and 2 other members you follow');
    expect(text('jade_k')).toBe('Followed by Léo, whom you follow');
    expect(text('paul_d')).toBe('Also on Kafka');
    expect(text('zoe_l')).toBe('Also in Lyon');
    expect(text('marc_c')).toBe('In your contacts');
    network.follow.and.returnValue(of({} as MemberPage));
    (element.querySelector('[data-suggestion="paul_d"] [data-suggestion-follow]') as HTMLButtonElement).click();
    expect(network.follow).toHaveBeenCalledWith('paul_d');
    expect(fixture.componentInstance.suggestions.length).toBe(4);
    expect(network.feed).toHaveBeenCalledTimes(2);
    network.follow.and.returnValue(throwError(() => new HttpErrorResponse({ status: 429 })));
    fixture.componentInstance.follow(fixture.componentInstance.suggestions[0]);
    expect(notifications.error).toHaveBeenCalledWith('network.page.tooManyFollows');
    network.follow.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    fixture.componentInstance.follow(fixture.componentInstance.suggestions[0]);
    expect(notifications.error).toHaveBeenCalledWith('network.page.followError');
  });

  it('asks a visitor to join, says when the posts cannot be loaded, and when there are none', () => {
    let fixture = create(throwError(() => new HttpErrorResponse({ status: 409 })));
    expect((fixture.nativeElement as HTMLElement).querySelector('[data-feed-not-member]')).not.toBeNull();
    TestBed.resetTestingModule();
    fixture = create(throwError(() => new HttpErrorResponse({ status: 500 })));
    expect(notifications.error).toHaveBeenCalledWith('network.feed.loadError');
    TestBed.resetTestingModule();
    fixture = create(of({ posts: [], page: 0, more: false }));
    expect((fixture.nativeElement as HTMLElement).querySelector('[data-feed-empty]')).not.toBeNull();
  });

  it('fills the composer with what another page shared, once', () => {
    history.replaceState({ networkShare: { text: 'Une mission que je ne prends pas.', kind: 'MISSION', details: null } }, '');
    const fixture = create();
    expect(fixture.componentInstance.draft.value).toBe('Une mission que je ne prends pas.');
    expect(fixture.componentInstance.shared?.kind).toBe('MISSION');
    expect((history.state as Record<string, unknown>)['networkShare']).toBeNull();
  });

  it('shows For you, ranked by the server, and the members followed again', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    network.forYou.and.returnValue(of({ posts: [post(9)], page: 0, more: false }));
    component.show('forYou');
    expect(network.forYou).toHaveBeenCalledWith(0);
    expect(component.posts.map(found => found.id)).toEqual([9]);
    expect(component.more).toBeFalse();
    component.show('forYou');
    expect(network.forYou).toHaveBeenCalledTimes(1);
    network.feed.calls.reset();
    component.show('following');
    expect(network.feed).toHaveBeenCalledWith(0);
  });

  it('shows the missions members pass on in their own tab, with what the tab is for', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    const element: HTMLElement = fixture.nativeElement;
    expect(element.querySelector('[data-feed-missions-hint]')).toBeNull();
    network.missions.and.returnValue(of({ posts: [{ ...post(5), kind: 'MISSION' as const }], page: 0, more: true }));
    (element.querySelector('[data-feed-tab-missions]') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(network.missions).toHaveBeenCalledWith(0, { skill: '', city: '', remote: null, rate: null, before: '', hideTaken: false, bestMatch: false });
    expect(component.posts.map(found => found.id)).toEqual([5]);
    expect(element.querySelector('[data-feed-tab-missions]')?.getAttribute('aria-selected')).toBe('true');
    expect(element.querySelector('[data-feed-missions-hint]')).not.toBeNull();
    network.missions.and.returnValue(of({ posts: [], page: 1, more: false }));
    component.loadMore();
    expect(network.missions).toHaveBeenCalledWith(1, jasmine.anything());
    component.posts = [];
    fixture.detectChanges();
    expect(element.textContent).toContain(en.network.feed.missionsNone);
  });

  it('shows the job boards\' offers matching the profile after the members\' missions, the skill filtered', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    const offers = TestBed.inject(OfferService);
    const offer = { id: 42, title: 'Lead Kafka', siteName: 'Free-Work', rateMin: 650, rateMax: 700, city: 'Lyon' } as Offer;
    const search = spyOn(offers, 'searchQuietly').and.returnValue(of({ content: [offer], totalElements: 1 } as OfferPage));
    network.missions.and.returnValue(of({ posts: [{ ...post(5), kind: 'MISSION' as const }], page: 0, more: true }));
    component.show('missions');
    fixture.detectChanges();
    const element: HTMLElement = fixture.nativeElement;
    expect(search).toHaveBeenCalledWith(jasmine.objectContaining({ matchesProfile: true, sort: 'MATCH', size: 5, skills: [] }));
    // The members' missions come first: the job boards wait for their end.
    expect(element.querySelector('[data-feed-board]')).toBeNull();
    network.missions.and.returnValue(of({ posts: [], page: 1, more: false }));
    component.loadMore();
    fixture.detectChanges();
    const board = element.querySelector('[data-feed-board]') as HTMLElement;
    expect(board.querySelector('[data-feed-board-offer="42"]')?.getAttribute('href')).toBe('/offers/42');
    expect(board.textContent).toContain('Job board · Free-Work');
    expect(board.textContent).toContain('650–700 €');
    component.missionFilters.patchValue({ skill: 'Kafka' });
    component.filterMissions();
    expect(search).toHaveBeenCalledWith(jasmine.objectContaining({ skills: ['Kafka'] }));
  });

  it('narrows the missions with filters, read again from their first page', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    network.missions.and.returnValue(of({ posts: [], page: 0, more: false }));
    component.show('missions');
    fixture.detectChanges();
    const element: HTMLElement = fixture.nativeElement;
    component.missionFilters.patchValue({ skill: 'Kafka', city: 'Lyon', rate: 600, before: '2027-01-31' });
    component.filterMissions();
    expect(network.missions).toHaveBeenCalledWith(0, { skill: 'Kafka', city: 'Lyon', remote: null, rate: 600, before: '2027-01-31',
      hideTaken: false, bestMatch: false });
    (element.querySelector('[data-mission-filter-remote="3"]') as HTMLButtonElement).click();
    expect(component.missionFilters.value.remote).toBe(3);
    component.pickRemote(3);
    expect(component.missionFilters.value.remote).toBeNull();
    (element.querySelector('[data-mission-filter-hide-taken]') as HTMLButtonElement).click();
    expect(network.missions).toHaveBeenCalledWith(0, jasmine.objectContaining({ hideTaken: true }));
    fixture.detectChanges();
    expect(component.filteringMissions).toBeTrue();
    (element.querySelector('[data-mission-filter-clear]') as HTMLButtonElement).click();
    expect(component.filteringMissions).toBeFalse();
    expect(network.missions).toHaveBeenCalledWith(0, { skill: '', city: '', remote: null, rate: null, before: '', hideTaken: false, bestMatch: false });
  });

  it('ranks the missions by how they fit the profile when asked, each showing its match', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    network.missionMatches.and.returnValue(of({ 5: { score: 85, skills: ['Kafka'], rate: 'MEETS' } }));
    network.missions.and.returnValue(of({ posts: [{ ...post(5), kind: 'MISSION' as const }, { ...post(6), kind: 'MISSION' as const }], page: 0,
      more: false }));
    component.show('missions');
    fixture.detectChanges();
    const element: HTMLElement = fixture.nativeElement;
    expect(network.missionMatches).toHaveBeenCalledWith([5, 6]);
    const badge = element.querySelector('[data-mission-match="5"]')!;
    expect(badge.textContent).toContain('85% match for your profile · Kafka');
    expect(badge.classList).toContain('good');
    expect(element.querySelector('[data-mission-match="6"]')).toBeNull();
    (element.querySelector('[data-mission-filter-best-match]') as HTMLButtonElement).click();
    expect(network.missions).toHaveBeenCalledWith(0, jasmine.objectContaining({ bestMatch: true }));
    // Matches already read are not asked again.
    expect(network.missionMatches).toHaveBeenCalledTimes(2);
    expect(network.missionMatches.calls.mostRecent().args[0]).toEqual([6]);
  });

  it('hides a post of For you the reader is not interested in, Undo bringing it back where it was', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    network.forYou.and.returnValue(of({ posts: [post(7), post(8), post(9)], page: 0, more: false }));
    component.show('forYou');
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('[data-post="8"] app-post-card, [data-post="8"]')).not.toBeNull();
    const undo = new Subject<void>();
    notifications.successWithAction.and.returnValue(undo);
    network.notInterested.and.returnValue(of(undefined));
    component.notInterested(component.posts[1]);
    expect(network.notInterested).toHaveBeenCalledWith(8, true);
    expect(component.posts.map(item => item.id)).toEqual([7, 9]);
    undo.next();
    expect(network.notInterested).toHaveBeenCalledWith(8, false);
    expect(component.posts.map(item => item.id)).toEqual([7, 8, 9]);
    network.notInterested.and.returnValue(throwError(() => new Error('down')));
    component.notInterested(component.posts[0]);
    expect(notifications.error).toHaveBeenCalledWith('network.feed.postError');
    expect(component.posts.length).toBe(3);
  });

  it('says why each member is suggested, opens the time to publish on its own, and shows the reader\'s avatar', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    const card = { handle: 'paul_d', firstName: 'Paul', lastName: 'Dupont', avatar: null, headline: null, stack: [], city: 'Lyon',
      remote: false, availability: null, availabilityDate: null, languages: [], verified: false };
    const suggestion = (reason: MemberSuggestion['reason'], followedBy = 0): MemberSuggestion =>
      ({ card, reason, followedBy, followedByName: 'Léo', sharedSkills: ['Kafka'], esn: 'Acme Conseil' });
    expect(component.reason(suggestion('CONTACT'))).toBe('In your contacts');
    expect(component.reason(suggestion('FOLLOWED_BY', 1))).toBe('Followed by Léo, whom you follow');
    expect(component.reason(suggestion('FOLLOWED_BY', 3))).toBe('Followed by Léo and 2 other members you follow');
    expect(component.reason(suggestion('SAME_STACK'))).toBe('Also on Kafka');
    expect(component.reason(suggestion('SAME_ESN'))).toBe('Also through Acme Conseil');
    expect(component.reason(suggestion('SAME_CITY'))).toBe('Also in Lyon');

    const element: HTMLElement = fixture.nativeElement;
    expect(element.querySelector('[data-schedule-at]')).toBeNull();
    (element.querySelector('[data-schedule-toggle]') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(element.querySelector('[data-schedule-at]')).not.toBeNull();
    component.scheduleAt.setValue('2026-11-20T09:00');
    component.toggleScheduling();
    expect(component.scheduleAt.value).toBe('');
    expect(component.scheduling).toBeFalse();

    component.me = card;
    fixture.detectChanges();
    expect(element.querySelector('[data-composer] app-member-avatar')).not.toBeNull();
    // The network's sections, My page among them, are the bar's (network-nav.component.spec.ts).
    expect(element.querySelector('[data-network-nav]')).not.toBeNull();
  });

  it('checks newer posts, refreshes feed, formats single-rate offers, handles confidentiality edits and drafts', () => {
    const fixture = create();
    const component = fixture.componentInstance;

    // rate() single rate vs range
    expect(component.rate({ rateMin: 700, rateMax: 700 } as Offer)).toBe('700 €');
    expect(component.rate({ rateMin: 650, rateMax: null } as unknown as Offer)).toBe('650 €');

    // show() same tab is a no-op
    network.feed.calls.reset();
    component.show('following');
    expect(network.feed).not.toHaveBeenCalled();

    // checkNewer() success and error, and showNewer() reloads from page 0
    component.posts = [post(10)];
    network.newerCount.and.returnValue(of(3));
    component.checkNewer();
    expect(component.newer).toBe(3);

    network.newerCount.and.returnValue(throwError(() => new Error('down')));
    component.checkNewer();
    expect(component.newer).toBe(0);

    network.feed.and.returnValue(of({ posts: [post(11)], page: 0, more: false }));
    component.showNewer();
    expect(component.newer).toBe(0);
    expect(network.feed).toHaveBeenCalledWith(0);

    // Confidentiality review returning anonymized text replaces draft instead of posting
    guard.review.and.returnValue(of({ action: 'edit', text: 'Anonymized post' }));
    component.draft.setValue('Client Secret post');
    component.publish();
    expect(component.draft.value).toBe('Anonymized post');
    expect(notifications.success).toHaveBeenCalledWith('network.confidentiality.anonymized');
    expect(component.isPosting).toBeFalse();

    // Held post notification and 429 rate-limit error
    guard.review.and.returnValue(of({ action: 'publish', text: 'Held text' }));
    network.post.and.returnValue(of({ held: true } as HeldForReview));
    component.draft.setValue('Held text');
    component.publish();
    expect(notifications.success).toHaveBeenCalledWith('network.feed.held');

    network.post.and.returnValue(throwError(() => new HttpErrorResponse({ status: 429 })));
    component.draft.setValue('Too fast');
    component.publish();
    expect(notifications.error).toHaveBeenCalledWith('network.feed.tooManyPosts');

    // Saving a plain draft and a scheduled draft
    network.createDraft.and.returnValue(of({} as NetworkDraft));
    component.draft.setValue('Draft body');
    component.scheduleAt.setValue('');
    component.keep();
    expect(notifications.success).toHaveBeenCalledWith('network.drafts.keptDone');

    component.draft.setValue('Scheduled body');
    component.scheduleAt.setValue('2026-12-01T09:00');
    component.keep();
    expect(notifications.success).toHaveBeenCalledWith('network.drafts.scheduledDone');
  });

  it('covers empty draft guards, confidentiality cancel, non-429 post error, keep error, and structured mission/poll drafts', () => {
    const fixture = create();
    const component = fixture.componentInstance;

    // Empty draft publish & keep return early
    component.draft.setValue('   ');
    component.publish();
    component.keep();
    expect(guard.review).not.toHaveBeenCalled();
    expect(network.createDraft).not.toHaveBeenCalled();

    // Confidentiality review cancelled (returns null) stops posting without modifying draft
    guard.review.and.returnValue(of(null));
    component.draft.setValue('Confidential client');
    component.publish();
    expect(component.isPosting).toBeFalse();
    expect(network.post).not.toHaveBeenCalled();

    // Generic 500 error on post
    guard.review.and.returnValue(of({ action: 'publish', text: 'Normal post' }));
    network.post.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    component.draft.setValue('Normal post');
    component.publish();
    expect(notifications.error).toHaveBeenCalledWith('network.feed.postError');

    // keep() error resets isPosting and notifies error
    network.createDraft.and.returnValue(throwError(() => new Error('down')));
    component.draft.setValue('Failing draft');
    component.keep();
    expect(component.isPosting).toBeFalse();
    expect(notifications.error).toHaveBeenCalledWith('network.feed.postError');

    // Structured MISSION draft calls 6-arg createDraft overload
    component.kindFields = {
      kind: { value: 'MISSION' },
      valid: true,
      facts: () => ({ role: 'Java Lead', client: 'Bank', city: 'Paris' }),
      poll: () => null,
      reset: jasmine.createSpy('reset')
    } as never;
    network.createDraft.and.returnValue(of({} as NetworkDraft));
    component.draft.setValue('Structured mission');
    component.keep();
    expect(network.createDraft).toHaveBeenCalledWith('Structured mission', null, 'MISSION',
      jasmine.objectContaining({ role: 'Java Lead' }), null, []);

    // publish() with extras anonymization preserves all original lines
    guard.review.and.returnValue(of({ action: 'edit', text: 'Anon line 1\nAnon line 2\nExtra' }));
    component.draft.setValue('Original line 1\nOriginal line 2');
    component.publish();
    expect(component.draft.value).toBe('Anon line 1\nAnon line 2');

    // publish() blocks when kindFields is invalid
    component.kindFields = { kind: { value: 'POLL' }, valid: false, facts: () => null, poll: () => null, reset: () => undefined } as never;
    guard.review.calls.reset();
    component.draft.setValue('Invalid poll post');
    component.publish();
    expect(guard.review).not.toHaveBeenCalled();

    // resetDismissed success & error
    confirm.confirm.and.returnValue(of(true));
    network.resetForYouDismissals = jasmine.createSpy('resetForYouDismissals').and.returnValue(of(undefined));
    component.resetDismissed();
    expect(notifications.success).toHaveBeenCalledWith('network.feed.dismissalsReset');
    network.resetForYouDismissals.and.returnValue(throwError(() => new Error('down')));
    component.resetDismissed();
    expect(notifications.error).toHaveBeenCalledWith('network.feed.postError');

    // notInterested undo failure notifies error
    const undo = new Subject<void>();
    notifications.successWithAction.and.returnValue(undo);
    network.notInterested.and.callFake((_id: number, dismissed: boolean) => dismissed ? of(undefined) : throwError(() => new Error('down')));
    component.posts = [post(7)];
    component.notInterested(component.posts[0]);
    undo.next();
    expect(notifications.error).toHaveBeenCalledWith('network.feed.postError');
  });

  it('restores mission filters from URL, handles remote=5 board offers, feature-off, and init side-read failures', () => {
    network = jasmine.createSpyObj('NetworkService', ['feed', 'post', 'deletePost', 'followedTags', 'suggestions', 'follow', 'createDraft',
      'forYou', 'membership', 'trendingTags', 'newerCount', 'missions', 'page', 'notInterested', 'missionMatches', 'resetForYouDismissals']);
    network.missions.and.returnValue(of({ posts: [{ ...post(5), kind: 'MISSION' as const }], page: 0, more: false }));
    network.followedTags.and.returnValue(throwError(() => new Error('down')));
    network.suggestions.and.returnValue(throwError(() => new Error('down')));
    network.trendingTags.and.returnValue(throwError(() => new Error('down')));
    network.membership.and.returnValue(throwError(() => new Error('down')));
    network.missionMatches.and.returnValue(throwError(() => new Error('down')));
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error', 'successWithAction']);
    confirm = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    guard = jasmine.createSpyObj('ConfidentialityGuardService', ['review']);
    const capabilities = { snapshot: jasmine.createSpy('snapshot').and.returnValue({ features: { OFFER_FEED: true } }) };
    const offers = jasmine.createSpyObj('OfferService', ['searchQuietly']);
    offers.searchQuietly.and.returnValue(throwError(() => new Error('down')));

    TestBed.configureTestingModule({
      imports: [NetworkFeedComponent, TranslateModule.forRoot()],
      providers: [
        provideRouter([]),
        {
          provide: ActivatedRoute,
          useValue: {
            snapshot: {
              queryParamMap: convertToParamMap({
                tab: 'missions', skill: 'Java', city: 'Paris', remote: '5', rate: '700', before: '2027-01-01', hideTaken: 'true', bestMatch: 'true'
              })
            }
          }
        },
        { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: NetworkService, useValue: network },
        { provide: NotificationService, useValue: notifications },
        { provide: ConfirmDialogService, useValue: confirm },
        { provide: ConfidentialityGuardService, useValue: guard },
        { provide: CapabilitiesService, useValue: capabilities },
        { provide: OfferService, useValue: offers }
      ]
    });
    stubNetworkNav(NetworkFeedComponent);
    const fixture = TestBed.createComponent(NetworkFeedComponent);
    fixture.detectChanges();
    const component = fixture.componentInstance;

    expect(component.tab).toBe('missions');
    expect(component.missionFilters.getRawValue()).toEqual({
      skill: 'Java', city: 'Paris', remote: 5, rate: 700, before: '2027-01-01', hideTaken: true, bestMatch: true
    });
    expect(offers.searchQuietly).toHaveBeenCalledWith(jasmine.objectContaining({ workModes: ['REMOTE'], rateMin: 700, q: 'Paris' }));
    expect(component.boardOffers).toBeNull();
    expect(component.tags).toEqual([]);
    expect(component.suggestions).toEqual([]);
    expect(component.trending).toEqual([]);
    expect(component.me).toBeNull();

    // OFFER_FEED disabled skips offer search
    offers.searchQuietly.calls.reset();
    capabilities.snapshot.and.returnValue({ features: { OFFER_FEED: false } });
    component.filterMissions();
    expect(offers.searchQuietly).not.toHaveBeenCalled();

    // Duplicate concurrent follow() on same handle is ignored until settled
    const pendingFollow = new Subject<unknown>();
    network.follow.and.returnValue(pendingFollow.asObservable() as never);
    const sug: MemberSuggestion = {
      card: { handle: 'dup_u', firstName: 'Dup', lastName: 'User', avatar: null, headline: null, stack: [], city: null,
        remote: false, availability: null, availabilityDate: null, languages: [], verified: false },
      reason: 'CONTACT', followedBy: 0, followedByName: null, sharedSkills: [], esn: null
    };
    component.suggestions = [sug];
    component.follow(sug);
    component.follow(sug);
    expect(network.follow).toHaveBeenCalledTimes(1);
    pendingFollow.next({});
    pendingFollow.complete();
    expect(component.suggestions).toEqual([]);

    // keep() HTTP 400 & 409 error codes + invalid scheduleAt / filePicker guard
    network.createDraft.and.returnValue(throwError(() => new HttpErrorResponse({ status: 400 })));
    component.draft.setValue('Bad schedule');
    component.keep();
    expect(notifications.error).toHaveBeenCalledWith('network.drafts.scheduleError');
    network.createDraft.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    component.keep();
    expect(notifications.error).toHaveBeenCalledWith('network.drafts.limit');

    // closeComposer() when not open is a safe no-op; openComposer + closeComposer toggles cleanly
    component.closeComposer();
    component.openComposer();
    expect(component.composerOpen).toBeTrue();
    component.closeComposer();
    expect(component.composerOpen).toBeFalse();
  });

  it('covers rate min/max fallbacks, reduced-motion showNewer, non-HTMLElement opener, filePicker invalid/refs, and empty anonymization fallback', () => {
    const fixture = create();
    const component = fixture.componentInstance;

    // rate() with missing rateMin or missing rateMax
    expect(component.rate({ rateMin: null, rateMax: 700 } as never)).toBe('700 €');
    expect(component.rate({ rateMin: 600, rateMax: null } as never)).toBe('600 €');

    // openComposer when activeElement is null (not an HTMLElement)
    spyOnProperty(document, 'activeElement', 'get').and.returnValue(null);
    component.openComposer();
    expect(component['opener']).toBeNull();
    component.closeComposer();

    // showNewer with prefers-reduced-motion: reduce true vs false
    const scrollIntoView = jasmine.createSpy('scrollIntoView');
    component['feedTop'] = { nativeElement: { scrollIntoView } } as never;
    const mqSpy = spyOn(window, 'matchMedia').and.returnValue({ matches: true } as MediaQueryList);
    component.showNewer();
    expect(scrollIntoView).toHaveBeenCalledWith({ behavior: 'auto', block: 'start' });
    mqSpy.and.returnValue({ matches: false } as MediaQueryList);
    component.showNewer();
    expect(scrollIntoView).toHaveBeenCalledWith({ behavior: 'smooth', block: 'start' });

    // filePicker invalid blocks both publish() and keep()
    component.filePicker = { valid: false, refs: () => [], clear: jasmine.createSpy('clear') } as never;
    component.draft.setValue('Blocked by file');
    guard.review.calls.reset();
    network.createDraft.calls.reset();
    component.publish();
    component.keep();
    expect(guard.review).not.toHaveBeenCalled();
    expect(network.createDraft).not.toHaveBeenCalled();

    // publish() with extras (poll choices) & empty anonymized text falls back to original text, then publishes with filePicker refs
    component.filePicker = { valid: true, refs: () => [{ id: 1 }], clear: jasmine.createSpy('clear') } as never;
    component.kindFields = {
      kind: { value: 'POLL' },
      valid: true,
      facts: () => null,
      poll: () => ({ question: 'Q', choices: ['Yes', 'No'] }),
      reset: jasmine.createSpy('reset')
    } as never;
    guard.review.and.returnValue(of({ action: 'edit', text: '' }));
    component.draft.setValue('Keep original');
    component.publish();
    expect(component.draft.value).toBe('Keep original');

    // publish() with extras & action=publish keeps original text and sends refs
    guard.review.and.returnValue(of({ action: 'publish', text: 'Modified' }));
    network.post.and.returnValue(of(post(88)));
    component.publish();
    expect(network.post).toHaveBeenCalledWith('Keep original', 'POLL', null, jasmine.any(Object), [{ id: 1 }] as never);

    // keep() with filePicker refs triggers 6-arg createDraft even when kindFields is undefined
    component.kindFields = undefined;
    network.createDraft.and.returnValue(of({} as NetworkDraft));
    component.draft.setValue('Draft with file');
    component.keep();
    expect(network.createDraft).toHaveBeenCalledWith('Draft with file', null, 'POST', null, null, [{ id: 1 }] as never);

    // publish() and keep() with undefined kindFields & filePicker fall back to 'POST', null, null, []
    component.filePicker = undefined;
    guard.review.and.returnValue(of({ action: 'publish', text: 'Plain post without pickers' }));
    network.post.and.returnValue(of(post(89)));
    component.draft.setValue('Plain post without pickers');
    component.publish();
    expect(network.post).toHaveBeenCalledWith('Plain post without pickers', 'POST', null, null, []);

    network.createDraft.and.returnValue(of({} as NetworkDraft));
    component.draft.setValue('Plain draft without picker');
    component.keep();
    expect(network.createDraft).toHaveBeenCalledWith('Plain draft without picker', null);
  });
});
