import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { TestBed, fakeAsync, tick } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { BehaviorSubject, of, throwError } from 'rxjs';

import { NetworkIdea, NetworkIdeas } from '../../../models';
import { NetworkIdeasService } from '../../../services/network/network-ideas.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { NetworkIdeasComponent } from './network-ideas.component';
import en from '../../../../assets/i18n/en.json';
import { stubNetworkNav } from '../nav/network-nav.stub';
import { stubNetworkColumns } from '../side/network-columns.stub';

describe('NetworkIdeasComponent', () => {
  let ideas: jasmine.SpyObj<NetworkIdeasService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  let confirm: jasmine.SpyObj<ConfirmDialogService>;
  let params: BehaviorSubject<ReturnType<typeof convertToParamMap>>;
  const idea = (id: number, changes: Partial<NetworkIdea> = {}): NetworkIdea => ({ id, title: `Idée ${id}`, description: 'Le besoin',
    status: 'OPEN', statusNote: null, votes: 1, voted: false, own: false, author: null, createdAt: '2026-11-20T09:00:00',
    statusChangedAt: null, mergedInto: null, ...changes });
  const board = (list: NetworkIdea[], changes: Partial<NetworkIdeas> = {}): NetworkIdeas => ({ ideas: list, page: 0, more: false,
    administrator: false, ...changes });

  function create(first: NetworkIdeas = board([idea(1, { votes: 4 }), idea(2, { own: true, voted: true })]), focus: NetworkIdea | null = null) {
    ideas = jasmine.createSpyObj('NetworkIdeasService', ['list', 'get', 'create', 'update', 'remove', 'vote', 'setStatus', 'merge']);
    ideas.list.and.returnValue(of(first));
    if (focus) {
      ideas.get.and.returnValue(of(focus));
    }
    notifications = jasmine.createSpyObj('NotificationService', ['error', 'success']);
    confirm = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    params = new BehaviorSubject(convertToParamMap(focus ? { id: String(focus.id) } : {}));
    TestBed.configureTestingModule({
      imports: [NetworkIdeasComponent, TranslateModule.forRoot()],
      providers: [provideRouter([]), { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: ActivatedRoute, useValue: { paramMap: params } },
        { provide: NetworkIdeasService, useValue: ideas }, { provide: NotificationService, useValue: notifications },
        { provide: ConfirmDialogService, useValue: confirm }]
    });
    stubNetworkNav(NetworkIdeasComponent);
    stubNetworkColumns(NetworkIdeasComponent);
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('en', en);
    translate.use('en');
    const fixture = TestBed.createComponent(NetworkIdeasComponent);
    fixture.detectChanges();
    return fixture;
  }

  it('shows the board, the most supported first, each with its votes and status', () => {
    const fixture = create();
    expect(ideas.list).toHaveBeenCalledWith('TOP', null, '');
    const cards = fixture.nativeElement.querySelectorAll('[data-idea]') as NodeListOf<HTMLElement>;
    expect(Array.from(cards).map(card => card.getAttribute('data-idea'))).toEqual(['1', '2']);
    expect(cards[0].querySelector('[data-idea-votes]')?.textContent?.trim()).toBe('4');
    expect(cards[0].querySelector('[data-idea-status]')?.textContent).toContain('Open');
    expect(cards[1].querySelector('[data-idea-vote]')?.getAttribute('aria-pressed')).toBe('true');
    // Only the author's open idea has a menu, for a member.
    expect(cards[0].querySelector('[data-idea-actions]')).toBeNull();
    expect(cards[1].querySelector('[data-idea-actions]')).not.toBeNull();
  });

  it('orders by the newest and narrows to a status, from the first page', () => {
    const fixture = create();
    (fixture.nativeElement.querySelector('[data-ideas-sort-new]') as HTMLButtonElement).click();
    expect(ideas.list).toHaveBeenCalledWith('NEW', null, '');
    (fixture.nativeElement.querySelector('[data-ideas-status="PLANNED"]') as HTMLButtonElement).click();
    expect(ideas.list).toHaveBeenCalledWith('NEW', 'PLANNED', '');
    ideas.list.and.returnValue(of(board([])));
    fixture.componentInstance.narrow('DONE');
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('[data-ideas-none]').textContent).toContain('No idea matches.');
  });

  it('votes at once, the count following, and puts it back when the vote fails', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    ideas.vote.and.returnValue(of(idea(1, { votes: 5, voted: true })));
    component.vote(component.ideas![0]);
    expect(ideas.vote).toHaveBeenCalledWith(1, true);
    expect(component.ideas![0].votes).toBe(5);
    ideas.vote.and.returnValue(throwError(() => new Error('down')));
    component.vote(component.ideas![0]);
    expect(ideas.vote).toHaveBeenCalledWith(1, false);
    expect(component.ideas![0]).toEqual(jasmine.objectContaining({ votes: 5, voted: true }));
    expect(notifications.error).toHaveBeenCalledWith('network.ideas.saveError');
    // A shipped idea takes no more votes.
    ideas.vote.calls.reset();
    component.vote(idea(9, { status: 'DONE' }));
    expect(ideas.vote).not.toHaveBeenCalled();
  });

  it('shows the similar ideas while one is written, then proposes it first', fakeAsync(() => {
    const fixture = create();
    const component = fixture.componentInstance;
    (fixture.nativeElement.querySelector('[data-idea-new]') as HTMLButtonElement).click();
    fixture.detectChanges();
    ideas.list.and.returnValue(of(board([idea(1), idea(3), idea(4), idea(5)])));
    component.title.setValue('Export CSV');
    tick(300);
    fixture.detectChanges();
    expect(ideas.list).toHaveBeenCalledWith('TOP', null, 'Export CSV', 0, true);
    expect(fixture.nativeElement.querySelectorAll('[data-idea-similar-item]').length).toBe(3);
    // Unread, none is suggested, and the next words are looked up again.
    ideas.list.and.returnValue(throwError(() => new HttpErrorResponse({ status: 503 })));
    component.title.setValue('Export CSV mensuel');
    tick(300);
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelectorAll('[data-idea-similar-item]').length).toBe(0);
    ideas.list.and.returnValue(of(board([idea(1), idea(3)])));
    component.title.setValue('Export CSV');
    tick(300);
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelectorAll('[data-idea-similar-item]').length).toBe(2);
    ideas.create.and.returnValue(of(idea(7, { title: 'Export CSV', own: true, voted: true })));
    component.description.setValue('  ');
    component.create();
    tick(300);
    expect(ideas.create).toHaveBeenCalledWith('Export CSV', null);
    expect(component.ideas!.map(item => item.id)).toEqual([7, 1, 2]);
    expect(component.creating).toBeFalse();
    expect(notifications.success).toHaveBeenCalledWith('network.ideas.created');
    ideas.create.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    component.title.setValue('Une autre idée');
    component.create();
    tick(300);
    expect(notifications.error).toHaveBeenCalledWith('network.ideas.tooMany');
  }));

  it('lets its author change an open idea and delete it once confirmed', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    component.startEdit(component.ideas![1]);
    component.editTitle.setValue('Idée revue');
    ideas.update.and.returnValue(of(idea(2, { title: 'Idée revue', own: true })));
    component.saveEdit(component.ideas![1]);
    expect(ideas.update).toHaveBeenCalledWith(2, 'Idée revue', 'Le besoin');
    expect(component.ideas![1].title).toBe('Idée revue');
    expect(component.editing).toBeNull();
    confirm.confirm.and.returnValue(of(false));
    component.remove(component.ideas![1]);
    expect(ideas.remove).not.toHaveBeenCalled();
    confirm.confirm.and.returnValue(of(true));
    ideas.remove.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    component.remove(component.ideas![1]);
    expect(notifications.error).toHaveBeenCalledWith('network.ideas.cannotDelete');
    ideas.remove.and.returnValue(of(undefined));
    component.remove(component.ideas![1]);
    expect(component.ideas!.map(item => item.id)).toEqual([1]);
  });

  it('lets an administrator answer an idea and merge a duplicate into another', () => {
    const fixture = create(board([idea(1, { votes: 4 }), idea(2)], { administrator: true }));
    const component = fixture.componentInstance;
    expect(fixture.nativeElement.querySelectorAll('[data-idea-actions]').length).toBe(2);
    component.startAnswer(component.ideas![0]);
    component.answerStatus.setValue('PLANNED');
    component.answerNote.setValue(' Au printemps ');
    ideas.setStatus.and.returnValue(of(idea(1, { votes: 4, status: 'PLANNED', statusNote: 'Au printemps' })));
    component.saveAnswer(component.ideas![0]);
    fixture.detectChanges();
    expect(ideas.setStatus).toHaveBeenCalledWith(1, 'PLANNED', 'Au printemps');
    expect(fixture.nativeElement.querySelector('[data-idea="1"] [data-idea-note]').textContent).toContain('Au printemps');
    component.startMerge(component.ideas![1]);
    component.mergeInto.setValue(1);
    ideas.merge.and.returnValue(of(idea(1, { votes: 5, status: 'PLANNED' })));
    component.saveMerge(component.ideas![1]);
    expect(ideas.merge).toHaveBeenCalledWith(2, 1);
    expect(component.ideas!.map(item => item.id)).toEqual([1]);
    expect(component.ideas![0].votes).toBe(5);
    expect(notifications.success).toHaveBeenCalledWith('network.ideas.merged', undefined, { title: 'Idée 1' });
  });

  it('says why an idea could not be proposed or merged', () => {
    const fixture = create(board([idea(1, { votes: 4 }), idea(2)], { administrator: true }));
    const component = fixture.componentInstance;
    component.title.setValue('Export des factures en CSV');
    ideas.create.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    component.create();
    expect(notifications.error).toHaveBeenCalledWith('network.ideas.tooMany');
    expect(component.saving).toBeFalse();
    ideas.create.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    component.create();
    expect(notifications.error).toHaveBeenCalledWith('network.ideas.saveError');

    component.startMerge(component.ideas![1]);
    component.mergeInto.setValue(1);
    ideas.merge.and.returnValue(throwError(() => new HttpErrorResponse({ status: 404 })));
    component.saveMerge(component.ideas![1]);
    expect(notifications.error).toHaveBeenCalledWith('network.ideas.notFound');
    // Neither merged into itself nor left out of the board when the merge fails.
    component.mergeInto.setValue(2);
    component.saveMerge(component.ideas![1]);
    expect(ideas.merge).toHaveBeenCalledTimes(1);
    expect(component.ideas!.map(item => item.id)).toEqual([1, 2]);
  });

  it('shows the idea of its address first, and where a merged one went', () => {
    const fixture = create(board([idea(1)]), idea(2, { status: 'MERGED', mergedInto: { id: 1, title: 'Idée 1', status: 'OPEN' } }));
    expect(ideas.get).toHaveBeenCalledWith(2);
    const focused = fixture.nativeElement.querySelector('[data-idea-focused]') as HTMLElement;
    expect(focused.querySelector('[data-idea="2"]')).not.toBeNull();
    expect(focused.querySelector('[data-idea-merged-into]')?.textContent).toContain('#1 Idée 1');
    // The board's own address shows none first.
    params.next(convertToParamMap({}));
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('[data-idea-focused]')).toBeNull();
  });

  it('loads the next page once at a time, keeping each idea once, and says when a page or an idea cannot be read', () => {
    const fixture = create(board([idea(1), idea(2)], { more: true }));
    const component = fixture.componentInstance;
    ideas.list.and.returnValue(of(board([idea(2), idea(3)], { page: 1, more: false })));
    component.loadMore();
    expect(ideas.list).toHaveBeenCalledWith('TOP', null, '', 1);
    expect(component.ideas!.map(found => found.id)).toEqual([1, 2, 3]);
    expect(component.more).toBeFalse();
    component.loadingMore = true;
    ideas.list.calls.reset();
    component.loadMore();
    expect(ideas.list).not.toHaveBeenCalled();
    component.loadingMore = false;
    ideas.list.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    component.loadMore();
    expect(component.loadingMore).toBeFalse();
    component.load();
    expect(notifications.error).toHaveBeenCalledWith('network.ideas.loadError');
    ideas.get.and.returnValue(throwError(() => new HttpErrorResponse({ status: 404 })));
    params.next(convertToParamMap({ id: '99' }));
    expect(notifications.error).toHaveBeenCalledWith('network.ideas.notFound');
  });

  it('keeps the focused idea in step with an edit, an answer, a merge or a delete, and leaves invalid forms unsent', () => {
    const focused = idea(2, { own: true });
    const fixture = create(board([idea(1), focused], { administrator: true }), focused);
    const component = fixture.componentInstance;
    expect(component.focused?.id).toBe(2);

    // Nothing goes with an invalid title, answer or merge.
    component.title.setValue('');
    component.create();
    expect(ideas.create).not.toHaveBeenCalled();
    component.startEdit(focused);
    component.editTitle.setValue('');
    component.saveEdit(focused);
    expect(ideas.update).not.toHaveBeenCalled();
    component.answerNote.setValue('x'.repeat(5000));
    component.saveAnswer(focused);
    expect(ideas.setStatus).not.toHaveBeenCalled();
    component.startMerge(focused);
    component.mergeInto.setValue(2);
    component.saveMerge(focused);
    expect(ideas.merge).not.toHaveBeenCalled();

    // An edit that fails says so; one that goes replaces the focused idea.
    component.editTitle.setValue('Nouveau titre');
    ideas.update.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    component.saveEdit(focused);
    expect(notifications.error).toHaveBeenCalledWith('network.ideas.saveError');
    ideas.update.and.returnValue(of({ ...focused, title: 'Nouveau titre' }));
    component.saveEdit(focused);
    expect(component.focused?.title).toBe('Nouveau titre');

    component.answerNote.setValue('');
    ideas.setStatus.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    component.saveAnswer(focused);
    expect(notifications.error).toHaveBeenCalledTimes(2);

    // Merged into another, the focused idea goes; a number unknown says so.
    component.mergeInto.setValue(1);
    ideas.merge.and.returnValue(throwError(() => new HttpErrorResponse({ status: 404 })));
    component.saveMerge(focused);
    expect(notifications.error).toHaveBeenCalledWith('network.ideas.notFound');
    ideas.merge.and.returnValue(of(idea(1, { votes: 5 })));
    component.saveMerge(focused);
    expect(component.focused).toBeNull();
    expect(component.ideas!.map(found => found.id)).toEqual([1]);

    // Deleted while focused, it goes too.
    component.focused = idea(1);
    confirm.confirm.and.returnValue(of(true));
    ideas.remove.and.returnValue(of(undefined));
    component.remove(idea(1));
    expect(component.focused).toBeNull();
  });

  it('searches merge targets with local fallback, debounces filter input, and defaults merged status on answer', fakeAsync(() => {
    const fixture = create(board([
      idea(1, { title: 'Facturation PDF', status: 'OPEN' }),
      idea(2, { title: 'Export CSV', status: 'OPEN' }),
      idea(3, { title: 'Old dup', status: 'MERGED' })
    ], { administrator: true }));
    const component = fixture.componentInstance;

    expect(component.iconOf(idea(1, { status: 'DONE' }))).toBe('rocket_launch');
    // Same order / status is a no-op
    ideas.list.calls.reset();
    component.order('TOP');
    component.narrow(null);
    expect(ideas.list).not.toHaveBeenCalled();

    // Debounced board filter triggers reload
    ideas.list.and.returnValue(of(board([idea(1, { title: 'Facturation PDF' })], { administrator: true })));
    component.filter.setValue('PDF');
    tick(250);
    expect(ideas.list).toHaveBeenCalledWith('TOP', null, 'PDF');

    // startAnswer on MERGED defaults status to PLANNED
    component.startAnswer(idea(3, { status: 'MERGED', statusNote: null }));
    expect(component.answerStatus.value).toBe('PLANNED');

    // startMerge excludes self and MERGED ideas; mergeSearch queries server and falls back locally on error
    component.ideas = [idea(1, { title: 'Facturation PDF' }), idea(2, { title: 'Export CSV' }), idea(3, { status: 'MERGED' })];
    component.startMerge(component.ideas[0]);
    expect(component.mergeCandidates.map(c => c.id)).toEqual([2]);

    ideas.list.and.returnValue(of(board([idea(2, { title: 'Export CSV' }), idea(1), idea(3, { status: 'MERGED' })])));
    component.mergeSearch.setValue('Export');
    tick(200);
    expect(component.mergeCandidates.map(c => c.id)).toEqual([2]);

    ideas.list.and.returnValue(throwError(() => new Error('down')));
    component.mergeSearch.setValue('2');
    tick(200);
    expect(component.mergeCandidates.map(c => c.id)).toEqual([2]);

    component.mergeSearch.setValue('');
    tick(200);
    expect(component.mergeCandidates.map(c => c.id)).toEqual([2]);

    // mergeSearch when not merging returns empty candidates
    component.merging = null;
    component.mergeSearch.setValue('other');
    tick(200);
    expect(component.mergeCandidates).toEqual([]);

    // Non-409 remove error & non-404 merge error show generic saveError; edit with null/blank description
    const target = idea(2, { description: null, own: true });
    component.ideas = [idea(1), target];
    component.startEdit(target);
    expect(component.editDescription.value).toBe('');
    component.editDescription.setValue('   ');
    ideas.update.and.returnValue(of(target));
    component.saveEdit(target);
    expect(ideas.update).toHaveBeenCalledWith(2, 'Idée 2', null);

    confirm.confirm.and.returnValue(of(true));
    ideas.remove.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    component.remove(target);
    expect(notifications.error).toHaveBeenCalledWith('network.ideas.saveError');

    component.startMerge(target);
    component.mergeInto.setValue(1);
    ideas.merge.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    component.saveMerge(target);
    expect(notifications.error).toHaveBeenCalledWith('network.ideas.saveError');

    // replace() also updates similar list; loadMore & startMerge & create work when ideas is null
    component.similar = [idea(1, { votes: 1 })];
    ideas.vote.and.returnValue(of(idea(1, { votes: 2, voted: true })));
    component.vote(component.similar[0]);
    expect(component.similar[0].votes).toBe(2);

    component.ideas = null;
    component.startMerge(idea(1));
    expect(component.mergeCandidates).toEqual([]);
    component.mergeSearch.setValue('q');
    ideas.list.and.returnValue(throwError(() => new Error('down')));
    tick(200);
    expect(component.mergeCandidates).toEqual([]);

    // create, remove, saveMerge, replace when ideas is null + similar list containing non-matching items
    component.ideas = null;
    component.title.setValue('Fresh idea');
    ideas.create.and.returnValue(of(idea(20, { title: 'Fresh idea' })));
    component.create();
    expect(component.ideas as NetworkIdea[] | null).toEqual([jasmine.objectContaining({ id: 20 })]);

    component.ideas = null;
    confirm.confirm.and.returnValue(of(true));
    ideas.remove.and.returnValue(of(undefined));
    component.remove(idea(20));
    expect(component.ideas as NetworkIdea[] | null).toEqual([]);

    component.ideas = null;
    component.similar = [idea(1), idea(2)];
    component.startMerge(idea(20));
    component.mergeInto.setValue(1);
    ideas.merge.and.returnValue(of(idea(1, { votes: 9 })));
    component.saveMerge(idea(20));
    expect(component.similar[0].votes).toBe(9);
    expect(component.similar[1].id).toBe(2);

    component.ideas = null;
    (component as unknown as { replace(i: NetworkIdea): void }).replace(idea(1));
    expect(component.ideas as NetworkIdea[] | null).toEqual([]);

    component.ideas = null;
    ideas.list.and.returnValue(of(board([idea(9)], { page: 1, more: false })));
    component.loadMore();
    expect(component.ideas as NetworkIdea[] | null).toEqual([idea(9)]);
  }));
});
