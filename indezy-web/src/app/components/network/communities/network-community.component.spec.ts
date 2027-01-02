import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { TestBed, fakeAsync, tick } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { ActivatedRoute, Router, convertToParamMap, provideRouter } from '@angular/router';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { Observable, of, throwError } from 'rxjs';

import { CommunityMember, CommunityPage, MemberCard, NetworkPost } from '../../../models';
import { NetworkCommunitiesService } from '../../../services/network/network-communities.service';
import { NetworkService } from '../../../services/network/network.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { ConfidentialityGuardService } from '../confidentiality/confidentiality-guard.service';
import { NetworkCommunityComponent } from './network-community.component';
import en from '../../../../assets/i18n/en.json';
import { stubNetworkNav } from '../nav/network-nav.stub';
import { stubNetworkColumns } from '../side/network-columns.stub';

describe('NetworkCommunityComponent', () => {
  let communities: jasmine.SpyObj<NetworkCommunitiesService>;
  let network: jasmine.SpyObj<NetworkService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  let confirm: jasmine.SpyObj<ConfirmDialogService>;
  const card = (handle: string): MemberCard => ({ handle, firstName: 'Léo', lastName: 'Martin', avatar: null, headline: null, stack: [],
    city: null, remote: false, availability: null, availabilityDate: null, languages: [], verified: false });
  const page = (changes: Partial<CommunityPage['community']> = {}, creator = false): CommunityPage => ({ community: { slug: 'kafka',
    name: 'Kafka', description: 'Les fans', members: 3, joined: true, moderator: true, privateCommunity: false, requested: false, ...changes },
    moderators: [card('alice_d')], creator });
  const post = (id: number, own = false) => ({ id, text: `Post ${id}`, own, author: card('leo_m'), tags: [], createdAt: '2026-11-19T10:00:00',
    likes: 0, liked: false, comments: 0, commentsClosed: false, edited: false, bookmarked: false, repostOf: null, reposts: 0,
    repostsOff: false, kind: 'POST', details: null, answerCommentId: null, poll: null, taken: null, reactions: [], myReaction: null,
    preview: null }) as NetworkPost;

  function create(read: Observable<CommunityPage> = of(page()), slug: string | null = 'kafka') {
    communities = jasmine.createSpyObj('NetworkCommunitiesService', ['page', 'posts', 'post', 'join', 'leave', 'members', 'removePost',
      'removeMember', 'setModerator', 'update', 'remove', 'requests', 'answer', 'banned', 'unban', 'pinPost']);
    communities.page.and.returnValue(read);
    communities.posts.and.returnValue(of({ posts: [post(2), post(1, true)], page: 0, more: true }));
    network = jasmine.createSpyObj('NetworkService', ['deletePost']);
    network.deletePost.and.returnValue(of(undefined));
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    confirm = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    confirm.confirm.and.returnValue(of(true));
    TestBed.configureTestingModule({
      imports: [NetworkCommunityComponent, TranslateModule.forRoot()],
      providers: [provideRouter([]), { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: ActivatedRoute, useValue: { paramMap: of(convertToParamMap(slug ? { slug } : {})) } },
        { provide: NetworkCommunitiesService, useValue: communities }, { provide: NetworkService, useValue: network },
        { provide: NotificationService, useValue: notifications },
        { provide: ConfirmDialogService, useValue: confirm },
        { provide: ConfidentialityGuardService, useValue: { review: (text: string) => of({ action: 'publish', text }) } }]
    });
    stubNetworkNav(NetworkCommunityComponent);
    stubNetworkColumns(NetworkCommunityComponent);
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('en', en);
    translate.use('en');
    const fixture = TestBed.createComponent(NetworkCommunityComponent);
    fixture.detectChanges();
    return fixture;
  }

  it('shows the community and its feed, posts in it, pages through it and removes a post as a moderator', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    const element: HTMLElement = fixture.nativeElement;
    expect(element.querySelector('[data-community-page="kafka"] h1')?.textContent).toContain('Kafka');
    expect(element.querySelector('.mods')?.textContent).toContain('Léo Martin');
    // A moderator removes others' posts, not their own.
    expect(element.querySelector('[data-community-remove-post="2"]')).not.toBeNull();
    expect(element.querySelector('[data-community-remove-post="1"]')).toBeNull();
    communities.post.and.returnValue(of(post(3, true)));
    component.text.setValue('Bonjour');
    component.publish();
    expect(communities.post).toHaveBeenCalledWith('kafka', 'Bonjour');
    expect(component.posts.map(item => item.id)).toEqual([3, 2, 1]);
    communities.post.and.returnValue(of(null));
    component.text.setValue('Achetez');
    component.publish();
    expect(notifications.success).toHaveBeenCalledWith('network.feed.held');
    communities.post.and.returnValue(throwError(() => new Error('down')));
    component.text.setValue('Encore');
    component.publish();
    expect(notifications.error).toHaveBeenCalledWith('network.feed.postError');
    communities.posts.and.returnValue(of({ posts: [post(0)], page: 1, more: false }));
    (element.querySelector('[data-community-more]') as HTMLButtonElement).click();
    expect(communities.posts).toHaveBeenCalledWith('kafka', 1);
    communities.removePost.and.returnValue(of(undefined));
    component.removePost(post(2));
    expect(communities.removePost).toHaveBeenCalledWith('kafka', 2);
    expect(component.posts.map(item => item.id)).not.toContain(2);
  });

  it('joins and leaves, a member removed being told so', () => {
    const fixture = create(of(page({ joined: false, moderator: false })));
    const component = fixture.componentInstance;
    const element: HTMLElement = fixture.nativeElement;
    expect(element.querySelector('[data-community-composer]')).toBeNull();
    expect(element.querySelector('[data-community-join-hint]')).not.toBeNull();
    communities.join.and.returnValue(of(page({ joined: true, moderator: false })));
    (element.querySelector('[data-community-membership]') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(element.querySelector('[data-community-composer]')).not.toBeNull();
    communities.leave.and.returnValue(of(page({ joined: false, moderator: false })));
    component.toggleMembership();
    expect(communities.leave).toHaveBeenCalledWith('kafka');
    communities.join.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    component.toggleMembership();
    expect(notifications.error).toHaveBeenCalledWith('network.communities.removedFrom');
  });

  it('lists the members, the creator naming moderators and a moderator removing a member', () => {
    const fixture = create(of(page({}, true)));
    const component = fixture.componentInstance;
    const element: HTMLElement = fixture.nativeElement;
    const members: CommunityMember[] = [{ card: card('alice_d'), moderator: true }, { card: card('leo_m'), moderator: false }];
    communities.members.and.returnValue(of(members));
    (element.querySelector('[data-community-tab-members]') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(element.querySelectorAll('[data-community-member]').length).toBe(2);
    expect(element.querySelector('[data-community-remove-member="alice_d"]')).toBeNull();
    communities.setModerator.and.returnValue(of([{ card: card('alice_d'), moderator: true }, { card: card('leo_m'), moderator: true }]));
    (element.querySelector('[data-community-moderator="leo_m"]') as HTMLButtonElement).click();
    expect(communities.setModerator).toHaveBeenCalledWith('kafka', 'leo_m', true);
    communities.removeMember.and.returnValue(of(undefined));
    component.removeMember({ card: card('ines_b'), moderator: false });
    expect(communities.removeMember).toHaveBeenCalledWith('kafka', 'ines_b');
    expect(component.page?.community.members).toBe(2);
  });

  it('asks to join a private community, withdraws, and lets its moderators answer the requests', () => {
    let fixture = create(of(page({ privateCommunity: true, joined: false, moderator: false })));
    let element: HTMLElement = fixture.nativeElement;
    expect(element.querySelector('[data-community-is-private]')).not.toBeNull();
    expect(element.querySelector('[data-community-membership]')?.textContent).toContain('Ask to join');
    expect(element.querySelector('[data-community-tab-requests]')).toBeNull();
    communities.join.and.returnValue(of(page({ privateCommunity: true, joined: false, moderator: false, requested: true })));
    fixture.componentInstance.toggleMembership();
    fixture.detectChanges();
    expect(element.querySelector('[data-community-membership]')?.textContent).toContain('Withdraw the request');
    expect(element.querySelector('[data-community-join-hint]')?.textContent).toContain('waits for its moderators');
    communities.leave.and.returnValue(of(page({ privateCommunity: true, joined: false, moderator: false })));
    fixture.componentInstance.toggleMembership();
    expect(communities.leave).toHaveBeenCalledWith('kafka');

    TestBed.resetTestingModule();
    fixture = create(of(page({ privateCommunity: true })));
    element = fixture.nativeElement;
    communities.requests.and.returnValue(of([card('zoe_l'), card('paul_d')]));
    (element.querySelector('[data-community-tab-requests]') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(element.querySelectorAll('[data-community-request]').length).toBe(2);
    communities.answer.and.returnValue(of([card('paul_d')]));
    (element.querySelector('[data-community-accept="zoe_l"]') as HTMLButtonElement).click();
    expect(communities.answer).toHaveBeenCalledWith('kafka', 'zoe_l', true);
    expect(fixture.componentInstance.page?.community.members).toBe(4);
    communities.answer.and.returnValue(of([]));
    confirm.confirm.and.returnValue(of(false));
    fixture.componentInstance.answer(card('paul_d'), false);
    expect(communities.answer).not.toHaveBeenCalledWith('kafka', 'paul_d', false);
    confirm.confirm.and.returnValue(of(true));
    fixture.componentInstance.answer(card('paul_d'), false);
    expect(communities.answer).toHaveBeenCalledWith('kafka', 'paul_d', false);
    expect(fixture.componentInstance.page?.community.members).toBe(4);
    communities.requests.and.returnValue(throwError(() => new Error('down')));
    fixture.componentInstance.showRequests();
    expect(notifications.error).toHaveBeenCalledWith('network.communities.loadError');
  });

  it('edits and deletes the community, and says when it does not exist', () => {
    let fixture = create(of(page({}, true)));
    const component = fixture.componentInstance;
    component.startEditing();
    expect(component.name.value).toBe('Kafka');
    component.name.setValue('Kafka Lyon');
    communities.update.and.returnValue(of(page({ name: 'Kafka Lyon' }, true)));
    component.saveEdit();
    expect(communities.update).toHaveBeenCalledWith('kafka', 'Kafka Lyon', 'Les fans', false);
    expect(component.editing).toBeFalse();
    const navigate = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
    communities.remove.and.returnValue(of(undefined));
    component.deleteCommunity();
    expect(navigate).toHaveBeenCalledWith(['/network/communities']);
    TestBed.resetTestingModule();
    fixture = create(throwError(() => new Error('404')));
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('[data-community-missing]')).not.toBeNull();
  });

  it('says when the feed, the members or a change cannot be read or saved, and does nothing declined or empty', () => {
    const fixture = create(of(page({}, true)));
    const component = fixture.componentInstance;
    const down = () => throwError(() => new Error('down'));
    const leo: CommunityMember = { card: card('leo_m'), moderator: false };

    communities.posts.and.returnValue(down());
    component.loadPosts(1);
    communities.members.and.returnValue(down());
    component.showMembers();
    expect(notifications.error.calls.allArgs()).toEqual([['network.communities.loadError'], ['network.communities.loadError']]);
    expect(component.posts.map(item => item.id)).toEqual([2, 1]);

    notifications.error.calls.reset();
    communities.answer.and.returnValue(down());
    component.answer(card('ines_b'), true);
    expect(component.page?.community.members).toBe(3);
    communities.setModerator.and.returnValue(down());
    component.toggleModerator(leo);
    communities.removePost.and.returnValue(down());
    component.removePost(post(2));
    communities.removeMember.and.returnValue(down());
    component.removeMember(leo);
    communities.update.and.returnValue(down());
    component.startEditing();
    component.saveEdit();
    expect(component.editing).toBeTrue();
    communities.remove.and.returnValue(down());
    component.deleteCommunity();
    expect(notifications.error).toHaveBeenCalledTimes(6);
    expect(notifications.error.calls.allArgs().every(([key]) => key === 'network.communities.saveError')).toBeTrue();
    expect(component.posts.map(item => item.id)).toEqual([2, 1]);

    // Declined, nothing is removed; an empty post or a second one while posting is not sent; an empty name is not saved.
    confirm.confirm.and.returnValue(of(false));
    communities.removePost.calls.reset();
    communities.removeMember.calls.reset();
    communities.remove.calls.reset();
    component.removePost(post(2));
    component.removeMember(leo);
    component.deleteCommunity();
    expect(communities.removePost).not.toHaveBeenCalled();
    expect(communities.removeMember).not.toHaveBeenCalled();
    expect(communities.remove).not.toHaveBeenCalled();
    component.text.setValue('');
    component.publish();
    component.text.setValue('Bonjour');
    component.posting = true;
    component.publish();
    expect(communities.post).not.toHaveBeenCalled();
    communities.update.calls.reset();
    component.name.setValue('');
    component.saveEdit();
    expect(communities.update).not.toHaveBeenCalled();
  });

  it('reloads after a non-404 load error, manages banned members, pins/unpins posts, and keeps pinned post on top', () => {
    const fixture = create(throwError(() => new HttpErrorResponse({ status: 503 })));
    const component = fixture.componentInstance;
    expect(component.loadFailed).toBeTrue();
    expect(component.missing).toBeFalse();

    // Reload fails with 404 -> missing
    communities.page.and.returnValue(throwError(() => new HttpErrorResponse({ status: 404 })));
    component.reload();
    expect(component.missing).toBeTrue();

    // Reload succeeds -> loads posts
    communities.page.and.returnValue(of(page({}, true)));
    component.reload();
    expect(component.page?.community.slug).toBe('kafka');
    expect(component.posts.length).toBe(2);

    // Search posts passes query parameter
    communities.posts.calls.reset();
    component.postQuery.setValue('broker', { emitEvent: false });
    component.loadPosts(0);
    expect(communities.posts).toHaveBeenCalledWith('kafka', 0, 'broker');

    // Pin and unpin a post
    const target = component.posts[1]; // post(1)
    communities.pinPost.and.returnValue(of({ ...page({}, true), pinnedPostId: 1 }));
    component.togglePin(target);
    expect(communities.pinPost).toHaveBeenCalledWith('kafka', 1);
    expect(component.posts[0].id).toBe(1);
    expect(notifications.success).toHaveBeenCalledWith('network.communities.pinned');

    // Publishing while a post is pinned inserts the new post right below the pinned post
    communities.post.and.returnValue(of(post(99, true)));
    component.text.setValue('Under pinned');
    component.publish();
    expect(component.posts.map(p => p.id)).toEqual([1, 99, 2]);

    // Unpinning calls pinPost with null
    communities.pinPost.and.returnValue(of({ ...page({}, true), pinnedPostId: null }));
    component.togglePin(target);
    expect(communities.pinPost).toHaveBeenCalledWith('kafka', null);
    expect(notifications.success).toHaveBeenCalledWith('network.communities.unpinned');

    // Pin error + 409 conflict reload + setModerator version & 409 reload
    communities.pinPost.and.returnValue(throwError(() => new Error('down')));
    component.togglePin(target);
    expect(notifications.error).toHaveBeenCalledWith('network.communities.saveError');
    component.page = { ...page({}, true), community: { ...page({}, true).community, version: 5 } };
    communities.pinPost.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    component.togglePin(target);
    expect(communities.pinPost).toHaveBeenCalledWith('kafka', 1, 5);
    expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile');
    communities.setModerator.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    communities.members.and.returnValue(of([]));
    component.toggleModerator({ card: card('bob_x'), moderator: false, version: 4 });
    expect(communities.setModerator).toHaveBeenCalledWith('kafka', 'bob_x', true, 4);

    // Removing the pinned post clears pinnedPostId
    component.page = { ...page({}, true), pinnedPostId: 1 };
    component.removedPost(target);
    expect(component.page.pinnedPostId).toBeNull();

    // Banned tab + unban + error paths
    communities.banned.and.returnValue(of([card('bob_x')]));
    component.showBanned();
    expect(component.tab).toBe('banned');
    expect(component.banned?.map(b => b.handle)).toEqual(['bob_x']);

    communities.unban.and.returnValue(of(undefined));
    component.unban(card('bob_x'));
    expect(component.banned).toEqual([]);
    expect(notifications.success).toHaveBeenCalledWith('network.communities.unbanned');

    communities.unban.and.returnValue(throwError(() => new Error('down')));
    component.unban(card('bob_x'));
    expect(notifications.error).toHaveBeenCalledWith('network.communities.saveError');

    communities.banned.and.returnValue(throwError(() => new Error('down')));
    component.showBanned();
    expect(component.bannedFailed).toBeTrue();
  });

  it('handles confidentiality anonymization and cancel during publish', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    const guard = TestBed.inject(ConfidentialityGuardService);
    spyOn(guard, 'review').and.returnValue(of({ action: 'anonymize', text: 'Anon text' } as never));
    component.text.setValue('Secret Client Corp');
    component.publish();
    expect(component.text.value).toBe('Anon text');
    expect(component.posting).toBeFalse();
    expect(notifications.success).toHaveBeenCalledWith('network.confidentiality.anonymized');

    (guard.review as jasmine.Spy).and.returnValue(of(null));
    component.publish();
    expect(component.posting).toBeFalse();
    expect(communities.post).not.toHaveBeenCalled();
  });

  it('debounces post search, handles reload guards, structured kindFields publish, pinned removePost, and optional guard', fakeAsync(() => {
    const fixture = create();
    const component = fixture.componentInstance;

    // Debounced search query reloads page 0
    communities.posts.calls.reset();
    component.postQuery.setValue('kafka');
    tick(250);
    expect(communities.posts).toHaveBeenCalledWith('kafka', 0, 'kafka');

    // Empty slug reload is a no-op; 500 reload marks loadFailed
    communities.page.calls.reset();
    component.slug = '';
    component.reload();
    expect(communities.page).not.toHaveBeenCalled();
    component.slug = 'kafka';
    communities.page.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    component.reload();
    expect(component.loadFailed).toBeTrue();

    // Non-409 membership error shows generic saveError
    component.page = page({ joined: false, moderator: false, pinnedPostId: 2 } as Partial<CommunityPage['community']>);
    component.page = { ...page({ joined: false, moderator: false }), pinnedPostId: 2 };
    communities.join.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    component.toggleMembership();
    expect(notifications.error).toHaveBeenCalledWith('network.communities.saveError');

    // removePost clears pinnedPostId when moderator deletes the pinned post
    communities.removePost.and.returnValue(of(undefined));
    component.posts = [post(2), post(1, true)];
    component.removePost(post(2));
    expect(component.page?.pinnedPostId).toBeNull();

    // startEditing with null description + saveEdit with whitespace sends null
    component.page = page({ description: null }, true);
    component.startEditing();
    expect(component.description.value).toBe('');
    component.description.setValue('   ');
    communities.update.and.returnValue(of(page({ description: null }, true)));
    component.saveEdit();
    expect(communities.update).toHaveBeenCalledWith('kafka', 'Kafka', null, false);

    // Publish with structured kindFields (facts + poll) and confidentiality anonymize splitting first line
    const fakeKindFields = {
      valid: true,
      kind: { value: 'MISSION' },
      facts: () => ({ role: 'Lead Java', client: 'Acme', city: 'Paris' }),
      poll: () => ({ choices: ['Oui', 'Non'] }),
      reset: jasmine.createSpy('reset')
    };
    const fakePicker = { valid: true, refs: () => [{ id: 1 }], clear: jasmine.createSpy('clear') };
    component.kindFields = fakeKindFields as unknown as typeof component.kindFields;
    component.filePicker = fakePicker as unknown as typeof component.filePicker;

    const guard = TestBed.inject(ConfidentialityGuardService);
    spyOn(guard, 'review').and.returnValue(of({ action: 'edit', text: 'Anon line\nLead Java' }));
    component.text.setValue('Secret mission');
    component.publish();
    expect(component.text.value).toBe('Anon line');

    (guard.review as jasmine.Spy).and.returnValue(of({ action: 'publish', text: 'Ignored' }));
    communities.post.and.returnValue(of(post(77, true)));
    component.publish();
    expect(communities.post).toHaveBeenCalledWith('kafka', jasmine.objectContaining({
      text: 'Anon line', kind: 'MISSION', files: [{ id: 1 }]
    }));
    expect(fakeKindFields.reset).toHaveBeenCalled();
    expect(fakePicker.clear).toHaveBeenCalled();

    // Invalid kindFields blocks publish
    fakeKindFields.valid = false;
    communities.post.calls.reset();
    component.text.setValue('Blocked');
    component.publish();
    expect(communities.post).not.toHaveBeenCalled();

    // Empty first line in confidentiality edit falls back to raw text; null banned list; null confidentiality guard
    fakeKindFields.valid = true;
    (guard.review as jasmine.Spy).and.returnValue(of({ action: 'edit', text: '\nLead Java' }));
    component.text.setValue('Secret mission');
    component.publish();
    expect(component.text.value).toBe('Secret mission');

    component.banned = null;
    communities.unban.and.returnValue(of(undefined));
    component.unban(card('bob_x'));
    expect(component.banned as MemberCard[] | null).toEqual([]);

    // removeMember when members list has not been loaded yet (members === null) and missing route slug param
    component.members = null;
    component.page = page({ members: 3 }, true);
    confirm.confirm.and.returnValue(of(true));
    communities.removeMember.and.returnValue(of(undefined));
    component.removeMember({ card: card('bob_x'), moderator: false });
    expect(component.members as unknown as unknown[]).toEqual([]);

    const priv = component as unknown as { confidentiality: unknown };
    const origGuard = priv.confidentiality;
    priv.confidentiality = null;
    communities.post.and.returnValue(of(post(88, true)));
    component.text.setValue('Direct post');
    component.publish();
    expect(communities.post).toHaveBeenCalled();
    priv.confidentiality = origGuard;

    // Missing slug param defaults to ''
    TestBed.resetTestingModule();
    const emptySlug = create(of(page()), null).componentInstance;
    expect(emptySlug.slug).toBe('');
  }));

  it('recovers busy state on errors and blocks re-entrant moderation actions', () => {
    const fixture = create(of(page({ version: 2 }, true)));
    const component = fixture.componentInstance;

    // 409 on saveEdit closes editor, notifies and reloads
    component.startEditing();
    communities.update.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    communities.page.calls.reset();
    component.saveEdit();
    expect(component.editing).toBeFalse();
    expect(component.savingEdit).toBeFalse();
    expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile');
    expect(communities.page).toHaveBeenCalled();

    // Error paths clear busy flags cleanly
    const targetCard = card('bob_x');
    const targetMember = { card: targetCard, moderator: false };
    communities.unban.and.returnValue(throwError(() => new Error('err')));
    component.unban(targetCard);
    expect(component.isBusy('unban:bob_x')).toBeFalse();

    communities.answer.and.returnValue(throwError(() => new Error('err')));
    component.answer(targetCard, true);
    expect(component.isBusy('answer:bob_x')).toBeFalse();

    communities.pinPost.and.returnValue(throwError(() => new Error('err')));
    component.togglePin(post(10));
    expect(component.isBusy('pin:10')).toBeFalse();

    communities.setModerator.and.returnValue(throwError(() => new Error('err')));
    component.toggleModerator(targetMember);
    expect(component.isBusy('mod:bob_x')).toBeFalse();

    communities.removeMember.and.returnValue(throwError(() => new Error('err')));
    component.removeMember(targetMember);
    expect(component.isBusy('member:bob_x')).toBeFalse();

    communities.remove.and.returnValue(throwError(() => new Error('err')));
    component.deleteCommunity();
    expect(component.deletingCommunity).toBeFalse();
  });
});

