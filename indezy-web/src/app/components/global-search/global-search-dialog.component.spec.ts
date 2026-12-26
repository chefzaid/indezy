import { ComponentFixture, TestBed, fakeAsync, tick } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { MatDialogRef } from '@angular/material/dialog';
import { TranslateModule } from '@ngx-translate/core';
import { Subject, of, throwError } from 'rxjs';
import { GlobalSearchResult } from '../../models/search.models';
import { GlobalSearchService } from '../../services/search/global-search.service';
import { AiService } from '../../services/ai/ai.service';
import { AiStatus } from '../../models/ai.models';
import { GlobalSearchDialogComponent } from './global-search-dialog.component';

describe('GlobalSearchDialogComponent', () => {
  let fixture: ComponentFixture<GlobalSearchDialogComponent>;
  let component: GlobalSearchDialogComponent;
  let search: jasmine.SpyObj<GlobalSearchService>;
  let close: jasmine.Spy;
  let navigate: jasmine.Spy;
  let ai: jasmine.SpyObj<AiService>;

  const found: GlobalSearchResult = {
    projects: [{ id: 4, title: 'Développeur Kafka', subtitle: 'Société Générale', excerpt: 'Flux Kafka temps réel' }],
    clients: [],
    contacts: [{ id: 7, title: 'Hélène Durand', subtitle: 'Société Générale' }],
    notes: [{ id: 9, title: 'Développeur Kafka', excerpt: 'Appel avec Hélène', projectId: 4 }],
    members: [],
    posts: [],
    messages: []
  };

  function create(available = false): void {
    ai = jasmine.createSpyObj('AiService', ['status', 'search']);
    ai.status.and.returnValue(of({ available } as unknown as AiStatus));
    search = jasmine.createSpyObj('GlobalSearchService', ['search']);
    search.search.and.returnValue(of(found));
    close = jasmine.createSpy('close');
    TestBed.configureTestingModule({
      imports: [GlobalSearchDialogComponent, TranslateModule.forRoot()],
      providers: [
        provideRouter([]),
        { provide: GlobalSearchService, useValue: search },
        { provide: AiService, useValue: ai },
        { provide: MatDialogRef, useValue: { close } }
      ]
    });
    navigate = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
    fixture = TestBed.createComponent(GlobalSearchDialogComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  }

  function type(value: string): void {
    component.query.setValue(value);
    tick(200);
    fixture.detectChanges();
  }

  function element(): HTMLElement {
    return fixture.nativeElement as HTMLElement;
  }

  function key(name: string): void {
    element().querySelector<HTMLInputElement>('.search-input')!.dispatchEvent(new KeyboardEvent('keydown', { key: name }));
    fixture.detectChanges();
  }

  it('waits for two characters, then lists the hits by kind with the words highlighted', fakeAsync(() => {
    create();
    expect(element().textContent).toContain('globalSearch.hint');

    type(' k ');
    expect(search.search).not.toHaveBeenCalled();

    type(' kafka ');
    expect(search.search).toHaveBeenCalledOnceWith('kafka');
    expect(Array.from(element().querySelectorAll('.search-group h2')).map(h => h.textContent!.trim()))
      .toEqual(['globalSearch.kinds.projects', 'globalSearch.kinds.contacts', 'globalSearch.kinds.notes']);
    expect(Array.from(element().querySelectorAll('mark')).map(mark => mark.textContent)).toEqual(['Kafka', 'Kafka', 'Kafka']);
    expect(element().querySelector('[role="option"].active')!.id).toBe('global-search-option-0');
    expect(element().querySelector('.search-input')!.getAttribute('aria-activedescendant')).toBe('global-search-option-0');
    // Told without leaving the field.
    expect(element().querySelector('[role="status"]')!.textContent).toContain('globalSearch.found');
  }));

  it('moves through the hits with the arrow keys, round, and opens one with Enter', fakeAsync(() => {
    create();
    type('helene');

    key('ArrowUp');
    expect(component.active).toBe(2);
    key('ArrowDown');
    key('ArrowDown');
    expect(component.active).toBe(1);
    key('Enter');

    expect(close).toHaveBeenCalled();
    expect(navigate).toHaveBeenCalledWith(['/contacts', 7]);
  }));

  it('opens a note on its opportunity, and any hit on a click', fakeAsync(() => {
    create();
    type('appel');
    element().querySelectorAll<HTMLElement>('[role="option"]')[2].click();
    expect(navigate).toHaveBeenCalledWith(['/projects', 4]);

    component.open(component.options[0]);
    expect(navigate).toHaveBeenCalledWith(['/projects', 4]);
    element().querySelectorAll<HTMLElement>('[role="option"]')[1].dispatchEvent(new Event('mouseenter'));
    expect(component.active).toBe(1);
  }));

  it('lists the network\'s members and posts, each opening the member\'s page', fakeAsync(() => {
    create();
    search.search.and.returnValue(of({ ...found, projects: [], contacts: [], notes: [],
      members: [{ id: 12, title: 'Léo Martin', subtitle: '@leo_m', excerpt: 'Kafka', handle: 'leo_m' }],
      posts: [{ id: 3, title: 'Inès B', subtitle: '@ines_b', excerpt: 'Retour sur Kafka', handle: 'ines_b' }],
      messages: [{ id: 8, title: 'Inès B', subtitle: '@ines_b', excerpt: 'Une mission Kafka ?', handle: 'ines_b' }] }));
    type('kafka');
    expect(Array.from(element().querySelectorAll('.search-group h2')).map(h => h.textContent!.trim()))
      .toEqual(['globalSearch.kinds.members', 'globalSearch.kinds.posts', 'globalSearch.kinds.messages']);
    element().querySelectorAll<HTMLElement>('[role="option"]')[0].click();
    expect(navigate).toHaveBeenCalledWith(['/m', 'leo_m']);
    component.open(component.options[1]);
    expect(navigate).toHaveBeenCalledWith(['/network/posts', 3]);
    component.open(component.options[2]);
    expect(navigate).toHaveBeenCalledWith(['/network/messages', 8]);
  }));

  it('reads an answer without the network\'s kinds', fakeAsync(() => {
    create();
    search.search.and.returnValue(of({ projects: found.projects, clients: [], contacts: [], notes: [] } as unknown as GlobalSearchResult));
    type('kafka');
    expect(component.options.length).toBe(1);
  }));

  it('says when nothing was found or the search failed, and ignores keys without hits', fakeAsync(() => {
    create();
    search.search.and.returnValues(of({ projects: [], clients: [], contacts: [], notes: [], members: [], posts: [], messages: [] }), throwError(() => new Error('down')));

    type('zzz');
    expect(element().textContent).toContain('globalSearch.empty');
    key('Enter');
    expect(navigate).not.toHaveBeenCalled();

    type('yyy');
    expect(element().textContent).toContain('globalSearch.error');
    expect(component.loading).toBe(false);
  }));

  it('keeps a note without its opportunity on its own id', () => {
    create();
    const link = component.kinds.find(kind => kind.kind === 'notes')!.link({ id: 3, title: 'x' });
    expect(link).toEqual(['/projects', 3]);
  });

  it('searches the opportunities and notes by meaning when the AI can answer, and opens what it found', fakeAsync(() => {
    create(true);
    expect(element().querySelector('[data-ai-search-button]')).toBeNull();
    type('missions perdues sur le prix');
    ai.search.and.returnValue(of([{ kind: 'NOTE', projectId: 4, noteId: 9, title: 'Développeur Kafka', excerpt: 'TJM trop élevé',
      why: 'Le TJM a été jugé trop haut.' }]));
    element().querySelector<HTMLButtonElement>('[data-ai-search-button]')!.click();
    fixture.detectChanges();
    expect(ai.search).toHaveBeenCalledWith('missions perdues sur le prix');
    const hit = element().querySelector<HTMLButtonElement>('[data-ai-hit="NOTE-9"]')!;
    expect(hit.textContent).toContain('Le TJM a été jugé trop haut.');
    hit.click();
    expect(close).toHaveBeenCalled();
    expect(navigate).toHaveBeenCalledWith(['/projects', 4]);

    ai.search.and.returnValue(of([]));
    component.searchByMeaning();
    fixture.detectChanges();
    expect(element().querySelector('[data-ai-search-empty]')).not.toBeNull();
    ai.search.and.returnValue(throwError(() => new Error('down')));
    component.searchByMeaning();
    fixture.detectChanges();
    expect(element().querySelector('[data-ai-search] [role=alert]')).not.toBeNull();
  }));

  it('does not offer the search by meaning without the AI', fakeAsync(() => {
    create(false);
    type('missions perdues');
    expect(element().querySelector('[data-ai-search-button]')).toBeNull();
  }));

  it('deep-links invoices, quotes, sources and expenses with query parameters', fakeAsync(() => {
    create();
    search.search.and.returnValue(of({
      ...found, projects: [], contacts: [], notes: [],
      invoices: [{ id: 1, title: 'FA-2026-0042', subtitle: 'Acme' }],
      quotes: [{ id: 2, title: 'DE-2026-0007', subtitle: 'Acme' }],
      expenses: [{ id: 3, title: 'Train', subtitle: 'Lead Java · 2026-10-14' }],
      sources: [{ id: 4, title: 'Free-Work', subtitle: 'JOB_BOARD' }]
    }));
    type('2026');
    component.open(component.options[0]);
    expect(navigate).toHaveBeenCalledWith(['/invoices'], { queryParams: { q: 'FA-2026-0042' } });
    component.open(component.options[1]);
    expect(navigate).toHaveBeenCalledWith(['/quotes'], { queryParams: { q: 'DE-2026-0007' } });
    component.open(component.options[2]);
    expect(navigate).toHaveBeenCalledWith(['/expenses'], { queryParams: { month: '2026-10' } });
    component.open(component.options[3]);
    expect(navigate).toHaveBeenCalledWith(['/sources'], { queryParams: { q: 'Free-Work' } });
  }));

  it('covers remaining hit kinds, AI status errors, searchByMeaning guards, non-navigation keys and AI hit routing', fakeAsync(() => {
    create(true);
    ai.status.and.returnValue(throwError(() => new Error('down')));
    component.ngOnInit();
    expect(component.aiAvailable).toBeFalse();

    search.search.and.returnValue(of({
      ...found, projects: [], contacts: [], notes: [],
      clients: [{ id: 1, title: 'Acme' }],
      invoices: [{ id: 2, title: '' }],
      quotes: [{ id: 3, title: '' }],
      expenses: [{ id: 4, title: 'Lunch', subtitle: 'No date' }, { id: 40, title: 'Coffee' }],
      sources: [{ id: 5, title: '' }],
      purchaseOrders: [{ id: 6, title: 'PO-1', projectId: 10 }, { id: 7, title: 'PO-2' }],
      trainings: [{ id: 8, title: 'K8s' }],
      documents: [{ id: 9, title: 'KBIS' }],
      interactions: [{ id: 10, title: 'Call' }],
      cvProfiles: [{ id: 11, title: 'Java' }],
      emailTemplates: [{ id: 12, title: 'Intro' }],
      members: [{ id: 13, title: 'Anon' }],
      communities: [{ id: 14, title: 'Java FR', handle: 'java-fr' }, { id: 15, title: 'No handle' }],
      events: [{ id: 16, title: 'Meetup' }],
      ideas: [{ id: 17, title: 'Feature' }]
    }));
    type('all');
    expect(component.options.length).toBe(18);
    for (const option of component.options) {
      component.open(option);
    }
    expect(navigate).toHaveBeenCalledWith(['/clients', 1]);
    expect(navigate).toHaveBeenCalledWith(['/projects', 10]);
    expect(navigate).toHaveBeenCalledWith(['/projects']);
    expect(navigate).toHaveBeenCalledWith(['/documents']);
    expect(navigate).toHaveBeenCalledWith(['/profile'], { queryParams: { tab: 'cv' } });
    expect(navigate).toHaveBeenCalledWith(['/profile'], { queryParams: { tab: 'emails' } });
    expect(navigate).toHaveBeenCalledWith(['/network/communities', 'java-fr']);
    expect(navigate).toHaveBeenCalledWith(['/network/events', 16]);
    expect(navigate).toHaveBeenCalledWith(['/network/ideas', 17]);

    // Non-handled key does not change active or navigate
    navigate.calls.reset();
    key('Tab');
    expect(navigate).not.toHaveBeenCalled();

    // searchByMeaning guards: short query and busy
    component.query.setValue('a');
    component.searchByMeaning();
    expect(ai.search).not.toHaveBeenCalled();

    const pendingAi = new Subject<never[]>();
    ai.search.and.returnValue(pendingAi);
    component.query.setValue('long question');
    component.searchByMeaning();
    component.searchByMeaning();
    expect(ai.search).toHaveBeenCalledTimes(1);
    pendingAi.complete();

    // openHit for contact, client, and fallback with no ids
    navigate.calls.reset();
    component.openHit({ kind: 'CONTACT', contactId: 21, title: 'Bob', excerpt: '', why: '' } as never);
    expect(navigate).toHaveBeenCalledWith(['/contacts', 21]);
    component.openHit({ kind: 'CLIENT', clientId: 31, title: 'Acme', excerpt: '', why: '' } as never);
    expect(navigate).toHaveBeenCalledWith(['/clients', 31]);
    navigate.calls.reset();
    component.openHit({ kind: 'OTHER', title: 'X', excerpt: '', why: '' } as never);
    expect(navigate).not.toHaveBeenCalled();
  }));
});
