import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { ComponentFixture, TestBed, discardPeriodicTasks, fakeAsync, tick } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { Router, provideRouter } from '@angular/router';
import { Component, EventEmitter, Input, Output } from '@angular/core';
import { TranslateModule } from '@ngx-translate/core';
import { Subject, of, throwError } from 'rxjs';

import { Conversation, MemberCard } from '../../../models';
import { NetworkService } from '../../../services/network/network.service';
import { NetworkMessagesService } from '../../../services/network/network-messages.service';
import { NetworkEvent, NetworkStreamService } from '../../../services/network/network-stream.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { DOCK_REFRESH_MS, DOCK_SETTLE_MS, MessengerDockComponent } from './messenger-dock.component';
import { MessageThreadComponent } from '../messages/message-thread.component';

@Component({ template: '' })
class BlankComponent {}

/** The conversation itself, tested on its own: here only what the window gives it. */
@Component({ selector: 'app-message-thread', template: '' })
class ThreadStubComponent {
  @Input() conversationId!: number;
  @Input() compact = false;
  @Output() readonly changed = new EventEmitter<Conversation>();
  @Output() readonly left = new EventEmitter<number>();
}

describe('MessengerDockComponent', () => {
  let fixture: ComponentFixture<MessengerDockComponent>;
  let api: jasmine.SpyObj<NetworkMessagesService>;
  let events: Subject<NetworkEvent>;
  const card = (handle: string, firstName: string): MemberCard => ({ handle, firstName, lastName: 'Martin', avatar: null, headline: null,
    stack: [], city: null, remote: false, availability: null, availabilityDate: null, languages: [], verified: false });
  const conversation = (id: number, extra: Partial<Conversation> = {}): Conversation => ({ id, with: card(`m${id}`, `Léo${id}`), group: null,
    last: { mine: false, text: `Message ${id}`, deleted: false, sentAt: '2026-11-18T09:00:00' }, unread: 0, muted: false, archived: false,
    closed: null, lastMessageAt: `2026-11-18T09:0${id}:00`, online: false, ...extra });

  function create(answer = of([conversation(1, { unread: 2, online: true }), conversation(2), conversation(3, { unread: 1, muted: true })])) {
    api = jasmine.createSpyObj('NetworkMessagesService', ['conversations', 'requests', 'open']);
    api.conversations.and.returnValue(answer);
    api.requests.and.returnValue(of([]));
    events = new Subject<NetworkEvent>();
    TestBed.configureTestingModule({
      imports: [MessengerDockComponent, TranslateModule.forRoot()],
      providers: [provideRouter([{ path: '**', component: BlankComponent }]), { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: NetworkMessagesService, useValue: api },
        { provide: NetworkStreamService, useValue: { events: events.asObservable(), connected: true } }]
    });
    TestBed.overrideComponent(MessengerDockComponent, { remove: { imports: [MessageThreadComponent] }, add: { imports: [ThreadStubComponent] } });
    fixture = TestBed.createComponent(MessengerDockComponent);
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  }

  it('counts the unread conversations, the muted aside, and lists them with who is online', fakeAsync(() => {
    const element = create();
    expect(api.conversations).toHaveBeenCalledWith(false, true);
    expect(element.querySelector('[data-dock-unread] [aria-hidden="true"]')?.textContent?.trim()).toBe('1');
    expect(element.querySelector('[data-dock-unread] .cdk-visually-hidden')?.textContent?.trim()).toBe('network.dock.unread');
    expect(element.querySelector('[data-dock-list]')).toBeNull();
    (element.querySelector('[data-dock-toggle]') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(element.querySelectorAll('[data-dock-conversation]').length).toBe(3);
    expect(element.querySelectorAll('[data-dock-list] .online-dot').length).toBe(1);
    expect(element.querySelector('[data-dock-all]')?.getAttribute('href')).toBe('/network/messages');
    discardPeriodicTasks();
  }));

  it('opens a conversation as a chat window, folds and closes it, a few at once', fakeAsync(() => {
    const element = create();
    const component = fixture.componentInstance;
    spyOnProperty(window, 'innerWidth').and.returnValue(1440);
    component.toggleList();
    fixture.detectChanges();
    (element.querySelector('[data-dock-conversation="1"]') as HTMLButtonElement).click();
    fixture.detectChanges();
    const chat = element.querySelector('[data-dock-chat="1"]')!;
    expect(chat.textContent).toContain('Léo1 Martin');
    expect(chat.querySelector('[data-dock-online]')).not.toBeNull();
    expect(chat.querySelector('app-message-thread')).not.toBeNull();
    const thread = fixture.debugElement.query(debug => debug.componentInstance instanceof ThreadStubComponent).componentInstance as ThreadStubComponent;
    expect(thread.conversationId).toBe(1);
    expect(thread.compact).toBeTrue();
    expect(chat.querySelector('[data-dock-full]')?.getAttribute('href')).toBe('/network/messages/1');
    // Opened again, it stays one window; folded, its body goes.
    component.openChat(1);
    expect(component.windows.length).toBe(1);
    component.fold(component.windows[0]);
    fixture.detectChanges();
    expect(chat.querySelector('app-message-thread')).toBeNull();
    // Three at most on a wide screen, the oldest closing first.
    component.openChat(2);
    component.openChat(3);
    component.openChat(4);
    expect(component.windows.map(window => window.id)).toEqual([2, 3, 4]);
    expect(component.listOpen).toBeTrue();
    component.close(3);
    expect(component.windows.map(window => window.id)).toEqual([2, 4]);
    component.left(4);
    expect(component.windows.map(window => window.id)).toEqual([2]);
    expect(component.conversations.map(item => item.id)).not.toContain(4);
    discardPeriodicTasks();
  }));

  it('keeps the windows that fit as the screen narrows, and gives a narrow screen to the chat opened', fakeAsync(() => {
    const element = create();
    const component = fixture.componentInstance;
    const width = spyOnProperty(window, 'innerWidth').and.returnValue(1440);
    component.openChat(1);
    component.openChat(2);
    component.openChat(3);
    // A narrower screen keeps the latest two, then the latest one; widened again, none comes back.
    width.and.returnValue(1200);
    window.dispatchEvent(new Event('resize'));
    expect(component.windows.map(window => window.id)).toEqual([2, 3]);
    width.and.returnValue(700);
    window.dispatchEvent(new Event('resize'));
    expect(component.windows.map(window => window.id)).toEqual([3]);
    width.and.returnValue(1440);
    window.dispatchEvent(new Event('resize'));
    expect(component.windows.map(window => window.id)).toEqual([3]);
    // On a phone, the list makes way for the chat opened from it.
    width.and.returnValue(700);
    component.toggleList();
    fixture.detectChanges();
    (element.querySelector('[data-dock-conversation="1"]') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(component.listOpen).toBeFalse();
    expect(element.querySelector('[data-dock-list]')).toBeNull();
    expect(component.windows.map(window => window.id)).toEqual([1]);
    discardPeriodicTasks();
  }));

  it('follows the stream and reads the list again every so often, for who is online', fakeAsync(() => {
    create();
    events.next({ type: 'message', conversationId: 1 });
    events.next({ type: 'read', conversationId: 1 });
    tick(DOCK_SETTLE_MS);
    expect(api.conversations).toHaveBeenCalledTimes(2);
    tick(DOCK_REFRESH_MS);
    expect(api.conversations).toHaveBeenCalledTimes(3);
    const component = fixture.componentInstance;
    component.changed(conversation(2, { lastMessageAt: '2026-11-18T10:00:00' }));
    expect(component.conversations[0].id).toBe(2);
    expect(component.title(undefined)).toBe('');
    expect(component.title(conversation(5, { with: null, group: { title: 'Équipe', members: [], size: 3, creator: 'x', admin: false } })))
      .toBe('Équipe');
    discardPeriodicTasks();
  }));

  it('hides on the Messages page, and for a visitor who has not joined the network', fakeAsync(() => {
    let element = create();
    void TestBed.inject(Router).navigateByUrl('/network/messages/1');
    tick();
    fixture.detectChanges();
    expect(element.querySelector('[data-messenger-dock]')).toBeNull();
    // The page reads the conversations itself: the dock leaves them alone there, and reads them again once out.
    events.next({ type: 'message', conversationId: 1 });
    tick(DOCK_REFRESH_MS);
    expect(api.conversations).toHaveBeenCalledTimes(1);
    void TestBed.inject(Router).navigateByUrl('/projects');
    tick();
    fixture.detectChanges();
    expect(element.querySelector('[data-messenger-dock]')).not.toBeNull();
    expect(api.conversations).toHaveBeenCalledTimes(2);
    discardPeriodicTasks();
    TestBed.resetTestingModule();
    element = create(throwError(() => new HttpErrorResponse({ status: 409 })));
    expect(element.querySelector('[data-messenger-dock]')).toBeNull();
    tick(DOCK_REFRESH_MS);
    expect(api.conversations).toHaveBeenCalledTimes(1);
    discardPeriodicTasks();
    // Out of reach, the server says nothing yet: no corner until the conversations are read.
    TestBed.resetTestingModule();
    element = create(throwError(() => new HttpErrorResponse({ status: 0 })));
    expect(element.querySelector('[data-messenger-dock]')).toBeNull();
    api.conversations.and.returnValue(of([]));
    tick(DOCK_REFRESH_MS);
    fixture.detectChanges();
    expect(element.querySelector('[data-messenger-dock]')).not.toBeNull();
    discardPeriodicTasks();
  }));

  it('filters conversations, searches members, starts a new conversation, handles requests and archiving', fakeAsync(() => {
    const reqConv = conversation(99, { with: card('zoe', 'Zoé'), last: { mine: false, text: 'Salut', deleted: false, sentAt: '2026-11-18T09:00:00' } });
    const notifications = jasmine.createSpyObj<NotificationService>('NotificationService', ['error']);
    const network = jasmine.createSpyObj<NetworkService>('NetworkService', ['searchMembers']);
    api = jasmine.createSpyObj('NetworkMessagesService', ['conversations', 'requests', 'open']);
    api.conversations.and.returnValue(of([conversation(1, { unread: 1 }), conversation(2)]));
    api.requests.and.returnValue(of([reqConv]));
    events = new Subject<NetworkEvent>();
    TestBed.configureTestingModule({
      imports: [MessengerDockComponent, TranslateModule.forRoot()],
      providers: [
        provideRouter([{ path: '**', component: BlankComponent }]),
        { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: NetworkMessagesService, useValue: api },
        { provide: NetworkService, useValue: network },
        { provide: NotificationService, useValue: notifications },
        { provide: NetworkStreamService, useValue: { events: events.asObservable(), connected: true } }
      ]
    });
    TestBed.overrideComponent(MessengerDockComponent, { remove: { imports: [MessageThreadComponent] }, add: { imports: [ThreadStubComponent] } });
    fixture = TestBed.createComponent(MessengerDockComponent);
    fixture.detectChanges();
    const comp = fixture.componentInstance;

    // Unread counts both unread conversations and incoming requests; conversation() resolves requests too
    expect(comp.unread).toBe(2);
    expect(comp.conversation(99)?.id).toBe(99);

    // Search filters by title, handle or last message
    comp.search.setValue('m2');
    expect(comp.filteredConversations.map(c => c.id)).toEqual([2]);
    comp.search.setValue('message 1');
    expect(comp.filteredConversations.map(c => c.id)).toEqual([1]);
    comp.search.setValue('');

    // Toggle new-message composer & search members
    comp.toggleNewMessage();
    expect(comp.composingNew).toBeTrue();
    network.searchMembers.and.returnValue(of({
      members: [card('sam', 'Sam')], page: 0, size: 20, total: 1, more: false, followed: [], requested: [], privateCards: []
    }));
    comp.memberQuery.setValue('sam');
    tick(250);
    expect(comp.foundMembers.map(m => m.handle)).toEqual(['sam']);

    // Start conversation: 429 rate-limit error, generic error, then success
    api.open.and.returnValue(throwError(() => new HttpErrorResponse({ status: 429 })));
    comp.startConversation(card('sam', 'Sam'));
    expect(notifications.error).toHaveBeenCalledWith('network.messages.tooManyNew');

    api.open.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    comp.startConversation(card('sam', 'Sam'));
    expect(notifications.error).toHaveBeenCalledWith('network.messages.openError');

    api.open.and.returnValue(of(conversation(55, { with: card('sam', 'Sam') })));
    comp.startConversation(card('sam', 'Sam'));
    expect(comp.composingNew).toBeFalse();
    expect(comp.windows.map(w => w.id)).toContain(55);

    // Archiving a conversation closes its window and removes it from list
    comp.changed(conversation(55, { archived: true }));
    expect(comp.windows.map(w => w.id)).not.toContain(55);
    expect(comp.conversations.map(c => c.id)).not.toContain(55);

    // Toggling off resets member query
    comp.toggleNewMessage();
    comp.memberQuery.setValue('abc');
    comp.toggleNewMessage();
    expect(comp.foundMembers).toEqual([]);

    // Blank memberQuery and searchMembers error return empty array; requests error is silent
    comp.toggleNewMessage();
    comp.memberQuery.setValue('   ');
    tick(250);
    expect(comp.foundMembers).toEqual([]);

    network.searchMembers.and.returnValue(throwError(() => new Error('down')));
    comp.memberQuery.setValue('err');
    tick(250);
    expect(comp.foundMembers).toEqual([]);

    api.requests.and.returnValue(throwError(() => new Error('down')));
    comp.load();

    // Group with no member/last message, title() fallback, null lastMessageAt sorting, unfolding via openChat()
    const bare = conversation(77, { with: null, group: null, last: null, lastMessageAt: null });
    const bare2 = conversation(78, { with: null, group: null, last: null, lastMessageAt: null });
    expect(comp.title(bare)).toBe('');
    comp.changed(bare);
    comp.changed(bare2);

    // startConversation returns early when api.open is absent
    const origOpen = api.open;
    (api as unknown as { open: unknown }).open = undefined;
    comp.startConversation(card('sam', 'Sam'));
    api.open = origOpen;
    comp.search.setValue('zzz');
    expect(comp.filteredConversations).toEqual([]);
    comp.search.setValue('');

    comp.openChat(1);
    comp.fold(comp.windows[0]);
    expect(comp.windows[0].folded).toBeTrue();
    comp.openChat(1);
    expect(comp.windows[0].folded).toBeFalse();

    // Polling skips reload when tab is hidden
    api.conversations.calls.reset();
    spyOnProperty(document, 'hidden').and.returnValue(true);
    tick(DOCK_REFRESH_MS);
    expect(api.conversations).not.toHaveBeenCalled();

    // When router has already navigated, ngOnInit reads router.url directly
    const router = TestBed.inject(Router) as unknown as { navigated: boolean; url: string };
    const prevNavigated = router.navigated;
    router.navigated = true;
    spyOnProperty(TestBed.inject(Router), 'url', 'get').and.returnValue('/network/messages');
    comp.ngOnInit();
    expect(comp.onMessagesPage).toBeTrue();
    router.navigated = prevNavigated;
    discardPeriodicTasks();
  }));
});
