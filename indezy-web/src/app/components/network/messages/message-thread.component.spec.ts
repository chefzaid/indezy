import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { ComponentFixture, TestBed, discardPeriodicTasks, fakeAsync, tick } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { provideRouter } from '@angular/router';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { Observable, Subject, of, throwError } from 'rxjs';

import { Conversation, Message, MessageThread, Offer, ProjectDto } from '../../../models';
import { OfferService } from '../../../services/offer/offer.service';
import { NetworkMessagesService } from '../../../services/network/network-messages.service';
import { NetworkNoticesService } from '../../../services/network/network-notices.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { MessageDraftsService } from '../../../services/network/message-drafts.service';
import { MessageThreadComponent, THREAD_REFRESH_MS, TYPING_EVERY_MS, TYPING_SHOWN_MS, withMessage } from './message-thread.component';
import { seenMessageId } from './message-thread.utils';
import { NetworkEvent, NetworkStreamService } from '../../../services/network/network-stream.service';
import { ReportDialogComponent } from '../report-dialog/report-dialog.component';
import { GroupDialogComponent } from './group-dialog.component';
import { ProjectService } from '../../../services/project/project.service';
import { AuthService } from '../../../services/auth/auth.service';
import { ConfidentialityGuardService } from '../confidentiality/confidentiality-guard.service';
import en from '../../../../assets/i18n/en.json';

describe('MessageThreadComponent', () => {
  let api: jasmine.SpyObj<NetworkMessagesService>;
  let notices: jasmine.SpyObj<NetworkNoticesService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  let confirm: jasmine.SpyObj<ConfirmDialogService>;
  let projects: jasmine.SpyObj<ProjectService>;
  let guard: jasmine.SpyObj<ConfidentialityGuardService>;
  let fixture: ComponentFixture<MessageThreadComponent>;
  let emitted: Conversation[];
  let events: Subject<NetworkEvent>;
  let stream: { events: Observable<NetworkEvent>; connected: boolean };
  const conversation: Conversation = { id: 4, with: { handle: 'leo_m', firstName: 'Léo', lastName: 'Martin', avatar: null, headline: null,
    stack: [], city: null, remote: false, availability: null, availabilityDate: null, languages: [], verified: false }, group: null, last: null, unread: 1,
    muted: false, archived: false, closed: null, lastMessageAt: '2026-11-16T09:00:00' };
  const message = (id: number, changes: Partial<Message> = {}): Message => ({ id, mine: false, from: null, text: `Message ${id}`,
    sentAt: `2026-11-1${id < 3 ? 5 : 6}T09:0${id}:00`, edited: false, deleted: false, editable: false, replyTo: null, reactions: [],
    myReaction: null, card: null, ...changes });
  const thread = (messages: Message[], changes: Partial<MessageThread> = {}): MessageThread => ({ conversation, messages, more: false,
    ...changes });

  function create(first = of(thread([message(1), message(2), message(3, { mine: true, editable: true })], { more: true })),
                  extraProviders: unknown[] = []): HTMLElement {
    api = jasmine.createSpyObj('NetworkMessagesService', ['thread', 'read', 'send', 'edit', 'remove', 'react', 'settings', 'pdf', 'take', 'addMembers', 'removeMember', 'renameGroup', 'leaveGroup', 'typing', 'answerRequest']);
    api.thread.and.returnValue(first);
    api.typing.and.returnValue(of(undefined));
    events = new Subject<NetworkEvent>();
    stream = { events: events.asObservable(), connected: false };
    api.read.and.returnValue(of({ ...conversation, unread: 0 }));
    notices = jasmine.createSpyObj('NetworkNoticesService', ['refreshMessages']);
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    confirm = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    projects = jasmine.createSpyObj('ProjectService', ['getByFreelanceId']);
    guard = jasmine.createSpyObj('ConfidentialityGuardService', ['review']);
    guard.review.and.callFake((text: string) => of({ action: 'publish' as const, text }));
    TestBed.configureTestingModule({
      imports: [MessageThreadComponent, TranslateModule.forRoot()],
      providers: [provideRouter([]), { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: NetworkMessagesService, useValue: api }, { provide: NetworkNoticesService, useValue: notices },
        { provide: NotificationService, useValue: notifications }, { provide: ConfirmDialogService, useValue: confirm },
        { provide: ProjectService, useValue: projects }, { provide: AuthService, useValue: { getUser: () => ({ id: 3 }) } },
        { provide: ConfidentialityGuardService, useValue: guard }, { provide: NetworkStreamService, useValue: stream },
        ...(extraProviders as never[])]
    });
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('en', en);
    translate.use('en');
    fixture = TestBed.createComponent(MessageThreadComponent);
    emitted = [];
    fixture.componentInstance.changed.subscribe(changed => emitted.push(changed));
    fixture.componentRef.setInput('conversationId', 4);
    fixture.detectChanges();
    return fixture.nativeElement;
  }

  it('shows a message sent once, though the thread read again brought it before the answer to sending it', () => {
    const one = { id: 1, text: 'Bonjour' };
    const sent = { id: 2, text: 'Ça va ?' };
    expect(withMessage([one], sent)).toEqual([one, sent]);
    expect(withMessage([one, sent], { ...sent, text: 'Ça va ? (modifié)' })).toEqual([one, { id: 2, text: 'Ça va ? (modifié)' }]);
    expect(seenMessageId([], '2026-11-16T09:05:00')).toBeNull();
    expect(seenMessageId([], null)).toBeNull();
  });

  it('shows the messages by day, the reader\'s on the right, reads them, and loads earlier ones', fakeAsync(() => {
    const element = create();
    expect(element.querySelectorAll('[data-message]').length).toBe(3);
    expect(element.querySelectorAll('.day').length).toBe(2);
    expect(element.querySelector('[data-message="3"]')?.classList).toContain('mine');
    expect(element.querySelector('[data-message="1"] [data-message-edit]')).toBeNull();
    expect(element.querySelector('[data-message="3"] [data-message-edit]')).not.toBeNull();
    tick();
    expect(api.read).toHaveBeenCalledWith(4);
    expect(notices.refreshMessages).toHaveBeenCalled();
    expect(emitted.at(-1)?.unread).toBe(0);

    api.thread.and.returnValue(of(thread([message(0)], { more: false })));
    (element.querySelector('[data-thread-older]') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(api.thread).toHaveBeenCalledWith(4, 1);
    expect(fixture.componentInstance.messages.map(item => item.id)).toEqual([0, 1, 2, 3]);
    expect(element.querySelector('[data-thread-older]')).toBeNull();
    discardPeriodicTasks();
  }));

  it('shows the card of a message\'s first link, opening the page in a new tab', fakeAsync(() => {
    const element = create(of(thread([message(1, { text: 'Lu sur https://blog.example.org/kafka', preview: { url: 'https://blog.example.org/kafka',
      site: 'Le blog', title: 'Kafka en prod', description: 'Un retour' } }), message(2, { preview: { url: 'https://a.example.org', site: 'A',
      title: 'Sans description', description: null } })])));
    const link = element.querySelector('[data-message="1"] [data-message-preview]') as HTMLAnchorElement;
    expect(link.href).toBe('https://blog.example.org/kafka');
    expect(link.target).toBe('_blank');
    expect(link.rel).toContain('noopener');
    expect(link.textContent).toContain('Kafka en prod');
    expect(link.textContent).toContain('Un retour');
    expect(element.querySelector('[data-message="2"] .link-description')).toBeNull();
    discardPeriodicTasks();
  }));

  it('replies to a message swiped to the right on a touch screen, unless it was deleted', fakeAsync(() => {
    const element = create(of(thread([message(1), message(2, { deleted: true, text: '' })])));
    const swipe = (id: number): void => {
      const bubble = element.querySelector(`[data-message="${id}"] .bubble`)!;
      for (const [type, clientX] of [['pointerdown', 0], ['pointermove', 70], ['pointerup', 70]] as const) {
        bubble.dispatchEvent(new PointerEvent(type, { clientX, pointerType: 'touch', isPrimary: true }));
      }
      fixture.detectChanges();
    };
    swipe(2);
    expect(fixture.componentInstance.replyTo).toBeNull();
    swipe(1);
    expect(fixture.componentInstance.replyTo?.id).toBe(1);
    discardPeriodicTasks();
  }));

  it('follows the stream: reads again when a message comes or is read, shows who is typing, and polls no more while open', fakeAsync(() => {
    const element = create();
    tick();
    stream.connected = true;
    tick(THREAD_REFRESH_MS);
    expect(api.thread).toHaveBeenCalledTimes(1);

    events.next({ type: 'typing', conversationId: 4, name: 'Léo' });
    fixture.detectChanges();
    expect(element.querySelector('[data-thread-typing]')?.textContent).toContain('Léo is typing…');
    events.next({ type: 'typing', conversationId: 9, name: 'Paul' });
    tick(TYPING_SHOWN_MS);
    fixture.detectChanges();
    expect(element.querySelector('[data-thread-typing]')).toBeNull();

    events.next({ type: 'typing', conversationId: 4, name: '' });
    fixture.detectChanges();
    expect(element.querySelector('[data-thread-typing]')?.textContent).toContain(`${fixture.componentInstance.label} is typing…`);
    api.thread.and.returnValue(of(thread([message(1), message(2), message(3, { mine: true })],
      { conversation: { ...conversation, unread: 0, seenAt: '2026-11-16T09:05:00' } })));
    events.next({ type: 'read', conversationId: 4 });
    fixture.detectChanges();
    expect(api.thread).toHaveBeenCalledTimes(2);
    expect(element.querySelector('[data-thread-typing]')).toBeNull();
    expect(element.querySelector('[data-message="3"] [data-message-seen]')?.textContent).toContain('Seen');
    expect(element.querySelector('[data-message="1"] [data-message-seen]')).toBeNull();
    discardPeriodicTasks();
  }));

  it('tells the others the reader is typing, every four seconds at most, never while editing', fakeAsync(() => {
    create();
    const component = fixture.componentInstance;
    component.draft.setValue('B');
    component.draft.setValue('Bo');
    expect(api.typing).toHaveBeenCalledOnceWith(4);
    tick(TYPING_EVERY_MS);
    component.draft.setValue(' ');
    component.editing = message(3, { mine: true });
    component.draft.setValue('Changé');
    expect(api.typing).toHaveBeenCalledTimes(1);
    component.editing = null;
    api.typing.and.returnValue(throwError(() => new Error('down')));
    component.draft.setValue('Bonjour');
    expect(api.typing).toHaveBeenCalledTimes(2);
    discardPeriodicTasks();
  }));

  it('keeps the message being written with its conversation, never sending it to the next one', fakeAsync(() => {
    create();
    const component = fixture.componentInstance;
    component.draft.setValue('Pour Léa');
    fixture.componentRef.setInput('conversationId', 5);
    fixture.detectChanges();
    expect(component.draft.value).toBe('');

    // Coming back finds it; a message being edited is not kept.
    component.draft.setValue('Pour Hugo');
    fixture.componentRef.setInput('conversationId', 4);
    fixture.detectChanges();
    expect(component.draft.value).toBe('Pour Léa');
    component.editing = message(3, { mine: true });
    component.draft.setValue('Changé');
    fixture.componentRef.setInput('conversationId', 5);
    fixture.detectChanges();
    expect(component.draft.value).toBe('Pour Hugo');
    expect(TestBed.inject(MessageDraftsService).of(4)).toBe('Pour Léa');

    // Closed, the thread keeps it for the next time it opens.
    component.editing = null;
    component.draft.setValue('Pour Hugo, à finir');
    fixture.destroy();
    expect(TestBed.inject(MessageDraftsService).of(5)).toBe('Pour Hugo, à finir');
    discardPeriodicTasks();
  }));

  it('sends the files picked, a message of files alone going without a text', fakeAsync(() => {
    create();
    tick();
    const component = fixture.componentInstance;
    const picker = { refs: () => [{ id: 8 }], valid: true, picked: [{}], clear: jasmine.createSpy('clear') };
    component.picker = picker as never;
    api.send.and.returnValue(of(message(9, { mine: true, text: '', files: [] })));
    component.submit();
    expect(guard.review).not.toHaveBeenCalled();
    expect(api.send).toHaveBeenCalledWith(4, '', null, null, [{ id: 8 }]);
    expect(picker.clear).toHaveBeenCalled();
    picker.valid = false;
    component.draft.setValue('Avec la photo');
    component.submit();
    expect(api.send).toHaveBeenCalledTimes(1);
    discardPeriodicTasks();
  }));

  it('reads a conversation with a former member, closed to new messages', fakeAsync(() => {
    const element = create(of(thread([message(1)], { conversation: { ...conversation, with: null, closed: 'LEFT' } })));
    expect(element.querySelector('[data-thread-former-member]')?.textContent).toContain('Former member');
    expect(fixture.componentInstance.label).toBe('Former member');
    expect(element.querySelector('[data-thread-closed]')).not.toBeNull();
    discardPeriodicTasks();
  }));

  it('answers a message request: accepted, the reader writes; declined, it leaves the list', fakeAsync(() => {
    const element = create(of(thread([message(1)], { conversation: { ...conversation, closed: 'REQUEST_RECEIVED' } })));
    const left: number[] = [];
    fixture.componentInstance.left.subscribe(id => left.push(id));
    expect(element.querySelector('[data-thread-request]')?.textContent).toContain('Léo is not one of your connections');
    expect(element.querySelector('[data-thread-composer]')).toBeNull();
    api.answerRequest.and.returnValue(of({ ...conversation, closed: null }));
    (element.querySelector('[data-request-accept]') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(api.answerRequest).toHaveBeenCalledWith(4, true);
    expect(emitted.at(-1)?.closed).toBeNull();
    expect(element.querySelector('[data-thread-request]')).toBeNull();
    expect(element.querySelector('[data-thread-composer]')).not.toBeNull();
    expect(notices.refreshMessages).toHaveBeenCalled();
    api.answerRequest.and.returnValue(of(null));
    confirm.confirm.and.returnValue(of(false));
    fixture.componentInstance.answerRequest(false);
    expect(api.answerRequest).toHaveBeenCalledTimes(1);
    confirm.confirm.and.returnValue(of(true));
    fixture.componentInstance.answerRequest(false);
    expect(api.answerRequest).toHaveBeenCalledWith(4, false);
    expect(left).toEqual([4]);
    expect(notifications.success).toHaveBeenCalledWith('network.messages.request.declined');
    api.answerRequest.and.returnValue(throwError(() => new Error('down')));
    fixture.componentInstance.answerRequest(true);
    expect(notifications.error).toHaveBeenCalledWith('network.messages.changeError');
    fixture.componentInstance.conversation = { ...conversation, version: 5, memberVersion: 9 };
    api.answerRequest.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    fixture.componentInstance.answerRequest(true);
    expect(api.answerRequest).toHaveBeenCalledWith(4, true, 5);
    expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile');
    fixture.componentInstance.conversation = { ...conversation, version: 5, memberVersion: 9 };
    api.settings.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    fixture.componentInstance.set({ muted: true });
    expect(api.settings).toHaveBeenCalledWith(4, { muted: true, version: 9 });
    discardPeriodicTasks();
  }));

  it('tells the sender of a message request that it waits for an answer', fakeAsync(() => {
    const element = create(of(thread([message(1, { mine: true })], { conversation: { ...conversation, closed: 'REQUEST_SENT' } })));
    expect(element.querySelector('[data-thread-closed]')?.textContent).toContain('Your message request waits for Léo’s answer.');
    expect(element.querySelector('[data-thread-composer]')).toBeNull();
    discardPeriodicTasks();
  }));

  it('asks for new messages every ten seconds while seen, keeping the earlier ones loaded', fakeAsync(() => {
    create();
    api.thread.and.returnValue(of(thread([message(2, { edited: true }), message(3, { mine: true }), message(4)],
      { conversation: { ...conversation, unread: 1 } })));
    tick(THREAD_REFRESH_MS);
    // Opened loudly, read again silently: a failure of the poll is not told.
    expect(api.thread.calls.first().args[2]).toBeFalse();
    expect(api.thread.calls.mostRecent().args[2]).toBeTrue();
    expect(fixture.componentInstance.messages.map(item => item.id)).toEqual([1, 2, 3, 4]);
    expect(fixture.componentInstance.messages[1].edited).toBeTrue();
    expect(api.read).toHaveBeenCalledTimes(2);
    spyOnProperty(document, 'hidden').and.returnValue(true);
    tick(THREAD_REFRESH_MS);
    expect(api.thread).toHaveBeenCalledTimes(2);
    discardPeriodicTasks();
  }));

  it('sends with Enter, replies quoting a message, and edits or deletes the reader\'s own', fakeAsync(() => {
    const element = create();
    const component = fixture.componentInstance;
    const field = element.querySelector('[data-thread-text]') as HTMLTextAreaElement;
    api.send.and.returnValue(of(message(5, { mine: true, text: 'Avec plaisir', replyTo: { id: 1, mine: false, excerpt: 'Message 1',
      deleted: false } })));
    (element.querySelector('[data-message="1"] [data-message-reply]') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(element.querySelector('[data-thread-context]')?.textContent).toContain('Message 1');
    component.draft.setValue('Avec plaisir');
    field.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', shiftKey: true }));
    expect(api.send).not.toHaveBeenCalled();
    field.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter' }));
    fixture.detectChanges();
    expect(api.send).toHaveBeenCalledWith(4, 'Avec plaisir', 1, null, []);
    expect(element.querySelector('[data-message="5"] [data-message-quote]')?.textContent).toContain('Message 1');
    expect(emitted.at(-1)?.last?.text).toBe('Avec plaisir');
    expect(component.draft.value).toBe('');

    component.startEditing(component.messages.find(item => item.id === 3)!);
    fixture.detectChanges();
    expect(component.draft.value).toBe('Message 3');
    field.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
    expect(component.editing).toBeNull();
    expect(component.draft.value).toBe('');
    component.startEditing(component.messages.find(item => item.id === 3)!);
    component.draft.setValue('Message corrigé');
    api.edit.and.returnValue(of(message(3, { mine: true, text: 'Message corrigé', edited: true })));
    component.submit();
    expect(api.edit).toHaveBeenCalledWith(3, 'Message corrigé');
    expect(component.messages.find(item => item.id === 3)?.edited).toBeTrue();

    confirm.confirm.and.returnValue(of(false));
    component.remove(component.messages.find(item => item.id === 3)!);
    expect(api.remove).not.toHaveBeenCalled();
    confirm.confirm.and.returnValue(of(true));
    api.remove.and.returnValue(of(message(3, { mine: true, text: '', deleted: true })));
    component.remove(component.messages.find(item => item.id === 3)!);
    fixture.detectChanges();
    expect(element.querySelector('[data-message="3"]')?.textContent).toContain('Message deleted');
    api.remove.and.returnValue(throwError(() => new Error('down')));
    component.remove(message(5));
    expect(notifications.error).toHaveBeenCalledWith('network.messages.changeError');
    component.submit();
    expect(api.send).toHaveBeenCalledTimes(1);

    // Past its 15 minutes, an edit or a deletion says so; the edit's text stays, to send anew.
    const late = new HttpErrorResponse({ status: 409, error: { message: 'A message can only be edited in the 15 minutes after it is sent' } });
    component.startEditing(component.messages.find(item => item.id === 3)!);
    component.draft.setValue('Trop tard');
    api.edit.and.returnValue(throwError(() => late));
    component.submit();
    expect(notifications.error).toHaveBeenCalledWith('network.messages.editWindow');
    expect(component.editing).toBeNull();
    expect(component.draft.value).toBe('Trop tard');
    notifications.error.calls.reset();
    api.remove.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409,
      error: { message: 'A message can only be deleted in the 15 minutes after it is sent' } })));
    component.remove(message(5));
    expect(notifications.error).toHaveBeenCalledWith('network.messages.editWindow');
    discardPeriodicTasks();
  }));

  it('shares one of the reader\'s opportunities as a card, which the other member adds to their pipeline once', fakeAsync(() => {
    const card = { role: 'Lead Kafka', dailyRate: 720, city: 'Lyon', startDate: '2026-12-01', remoteDaysPerMonth: 8, stack: ['Kafka'],
      takenProjectId: null };
    const element = create(of(thread([message(1, { text: '', card })])));
    const component = fixture.componentInstance;
    const shown = element.querySelector('[data-message="1"] [data-message-card]')!;
    expect(shown.textContent).toContain('Lead Kafka');
    expect(shown.textContent).toContain('720 € a day');
    expect(shown.textContent).toContain('8 remote days a month');
    expect(element.querySelector('[data-message="1"] .text')).toBeNull();

    api.take.and.returnValue(of({ id: 42 } as ProjectDto));
    (shown.querySelector('[data-card-take]') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(api.take).toHaveBeenCalledWith(1);
    expect(notifications.success).toHaveBeenCalledWith('network.pipeline.added');
    expect(element.querySelector('[data-card-open]')?.getAttribute('href')).toBe('/projects/42');
    api.take.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    component.take(component.messages[0]);
    expect(notifications.error).toHaveBeenCalledWith('network.messages.cardAlready');
    api.take.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    component.take(component.messages[0]);
    expect(notifications.error).toHaveBeenCalledWith('network.messages.cardError');

    projects.getByFreelanceId.and.returnValue(of([{ id: 7, role: 'Lead Java', dailyRate: 650 }, { id: 8, role: 'Ancienne', archivedAt: '2026-01-01' },
      { id: 9, role: 'Data' }] as ProjectDto[]));
    component.loadOpportunities();
    component.loadOpportunities();
    expect(projects.getByFreelanceId).toHaveBeenCalledOnceWith(3);
    expect(component.opportunities?.map(project => project.id)).toEqual([9, 7]);
    api.send.and.returnValue(of(message(5, { mine: true, text: 'Pour toi', card: { ...card, role: 'Lead Java' } })));
    component.draft.setValue('Pour toi');
    component.share(component.opportunities![1]);
    fixture.detectChanges();
    expect(api.send).toHaveBeenCalledWith(4, 'Pour toi', null, 7);
    expect(element.querySelector('[data-message="5"] [data-message-card]')?.textContent).toContain('Lead Java');
    expect(element.querySelector('[data-message="5"] [data-card-take]')).toBeNull();
    api.send.and.returnValue(throwError(() => new Error('down')));
    component.share(component.opportunities![0]);
    expect(notifications.error).toHaveBeenCalledWith('network.messages.sendError');
    discardPeriodicTasks();
  }));

  it('says when the opportunities to share cannot be loaded', fakeAsync(() => {
    create();
    projects.getByFreelanceId.and.returnValue(throwError(() => new Error('down')));
    fixture.componentInstance.loadOpportunities();
    expect(fixture.componentInstance.opportunities).toEqual([]);
    expect(notifications.error).toHaveBeenCalledWith('network.messages.loadError');
    discardPeriodicTasks();
  }));

  it('shows a group by its name, who wrote each message, and lets its creator add members, rename it, and anyone leave it', fakeAsync(() => {
    const ines = { ...conversation.with!, handle: 'ines_b', firstName: 'Inès', lastName: 'Bernard' };
    const group: Conversation = { ...conversation, with: null, group: { title: 'Mission Kafka', members: [conversation.with!, ines], size: 3,
      creator: 'camille', admin: true } };
    const element = create(of(thread([message(1, { from: ines }), message(3, { mine: true })], { conversation: group })));
    const component = fixture.componentInstance;
    const left: number[] = [];
    component.left.subscribe(id => left.push(id));
    expect(element.querySelector('[data-thread-group]')?.textContent).toContain('Mission Kafka');
    expect(element.querySelector('[data-thread-group]')?.textContent).toContain('3 members');
    expect(component.memberNames(group.group!.members)).toBe('Léo Martin, Inès Bernard');
    expect(element.querySelector('[data-message="1"] [data-message-sender]')?.textContent).toContain('Inès Bernard');
    expect(element.querySelector('[data-message="3"] [data-message-sender]')).toBeNull();
    expect(element.querySelector('[data-thread-text]')?.getAttribute('placeholder')).toContain('Mission Kafka');

    const open = spyOn(GroupDialogComponent, 'open').and.returnValue(of({ title: 'Mission Kafka', handles: ['paul_d'] }));
    api.addMembers.and.returnValue(of({ ...group, group: { ...group.group!, size: 4 } }));
    component.addMembers();
    expect(open).toHaveBeenCalledWith(jasmine.anything(), { title: 'Mission Kafka', present: ['leo_m', 'ines_b'], room: 17 });
    expect(api.addMembers).toHaveBeenCalledWith(4, ['paul_d']);
    expect(component.conversation?.group?.size).toBe(4);
    api.addMembers.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    component.addMembers();
    expect(notifications.error).toHaveBeenCalledWith('network.groups.refused');
    open.and.returnValue(of(undefined));
    component.addMembers();
    expect(api.addMembers).toHaveBeenCalledTimes(2);

    component.rename();
    fixture.detectChanges();
    tick();
    expect(element.querySelector('[data-group-title-field]')).not.toBeNull();
    component.renaming!.setValue(' ');
    component.saveTitle();
    expect(api.renameGroup).not.toHaveBeenCalled();
    component.renaming!.setValue('Équipe Kafka');
    api.renameGroup.and.returnValue(throwError(() => new Error('down')));
    component.saveTitle();
    expect(notifications.error).toHaveBeenCalledWith('network.groups.error');
    api.renameGroup.and.returnValue(of({ ...group, group: { ...group.group!, title: 'Équipe Kafka' } }));
    component.saveTitle();
    fixture.detectChanges();
    expect(component.renaming).toBeNull();
    expect(element.querySelector('[data-thread-group]')?.textContent).toContain('Équipe Kafka');

    confirm.confirm.and.returnValue(of(false));
    component.leave();
    expect(api.leaveGroup).not.toHaveBeenCalled();
    confirm.confirm.and.returnValue(of(true));
    api.leaveGroup.and.returnValue(throwError(() => new Error('down')));
    component.leave();
    expect(left).toEqual([]);
    api.leaveGroup.and.returnValue(of(undefined));
    component.leave();
    expect(left).toEqual([4]);
    discardPeriodicTasks();
  }));

  it('reports another member\'s message, never the reader\'s own', fakeAsync(() => {
    const element = create();
    expect(element.querySelector('[data-message="3"] [data-message-report]')).toBeNull();
    const open = spyOn(ReportDialogComponent, 'open').and.returnValue(of(true));
    (element.querySelector('[data-message="1"] [data-message-report]') as HTMLButtonElement).click();
    expect(open).toHaveBeenCalledWith(jasmine.anything(), { target: 'messages', id: 1 });
    discardPeriodicTasks();
  }));

  it('downloads the conversation as a PDF in the page\'s language, or says it could not', fakeAsync(() => {
    create();
    const component = fixture.componentInstance;
    const click = spyOn(HTMLAnchorElement.prototype, 'click');
    api.pdf.and.returnValue(of(new Blob(['%PDF'], { type: 'application/pdf' })));
    component.downloadPdf();
    expect(api.pdf).toHaveBeenCalledWith(4, 'EN');
    expect(click).toHaveBeenCalled();
    TestBed.inject(TranslateService).use('fr');
    api.pdf.and.returnValue(throwError(() => new Error('down')));
    component.downloadPdf();
    expect(api.pdf).toHaveBeenCalledWith(4, 'FR');
    expect(notifications.error).toHaveBeenCalledWith('network.messages.pdfError');
    discardPeriodicTasks();
  }));

  it('points out the workspace\'s names before a message goes, sending what the reader chose', fakeAsync(() => {
    create();
    const component = fixture.componentInstance;
    guard.review.and.returnValue(of({ action: 'edit' as const, text: 'Une mission chez un client à Paris' }));
    component.draft.setValue('Une mission chez Société Générale');
    component.submit();
    expect(guard.review).toHaveBeenCalledWith('Une mission chez Société Générale');
    expect(api.send).not.toHaveBeenCalled();
    expect(component.draft.value).toBe('Une mission chez un client à Paris');
    expect(notifications.success).toHaveBeenCalledWith('network.confidentiality.anonymized');
    guard.review.and.returnValue(of(null));
    component.submit();
    expect(api.send).not.toHaveBeenCalled();
    expect(component.sending).toBeFalse();
    discardPeriodicTasks();
  }));

  it('reacts to a message, takes the same reaction back, and mutes or archives the conversation', fakeAsync(() => {
    const element = create();
    const component = fixture.componentInstance;
    api.react.and.returnValue(of(message(1, { reactions: [{ reaction: 'BRAVO', count: 1 }], myReaction: 'BRAVO' })));
    component.react(component.messages[0], 'BRAVO');
    fixture.detectChanges();
    expect(api.react).toHaveBeenCalledWith(1, 'BRAVO');
    const chip = element.querySelector('[data-message="1"] [data-message-reactions] button') as HTMLButtonElement;
    expect(chip.textContent).toContain('👏 1');
    api.react.and.returnValue(of(message(1)));
    chip.click();
    expect(api.react).toHaveBeenCalledWith(1, null);
    api.react.and.returnValue(throwError(() => new Error('down')));
    component.react(component.messages[0], 'WOW');
    expect(notifications.error).toHaveBeenCalledWith('network.messages.changeError');

    api.settings.and.returnValue(of({ ...conversation, muted: true }));
    component.set({ muted: true });
    fixture.detectChanges();
    expect(api.settings).toHaveBeenCalledWith(4, { muted: true });
    expect(element.querySelector('[data-thread-muted]')).not.toBeNull();
    expect(emitted.at(-1)?.muted).toBeTrue();
    api.settings.and.returnValue(throwError(() => new Error('down')));
    component.set({ archived: true });
    expect(notifications.error).toHaveBeenCalledTimes(2);
    discardPeriodicTasks();
  }));

  it('says why no message can go, and says when sending fails or the conversation is gone', fakeAsync(() => {
    const element = create(of(thread([message(1)], { conversation: { ...conversation, closed: 'NOT_FOLLOWED' } })));
    const component = fixture.componentInstance;
    expect(element.querySelector('[data-thread-closed]')?.textContent).toContain('Léo does not follow you');
    expect(element.querySelector('[data-thread-composer]')).toBeNull();
    expect(element.querySelector('[data-message-reply]')).toBeNull();
    component.draft.setValue('Toujours là ?');
    component.submit();
    expect(api.send).not.toHaveBeenCalled();

    component.conversation = { ...conversation };
    api.send.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    component.submit();
    expect(notifications.error).toHaveBeenCalledWith('network.messages.closedError');
    expect(component.conversation?.closed).toBe('NOT_FOLLOWED');
    component.conversation = { ...conversation };
    api.send.and.returnValue(throwError(() => new HttpErrorResponse({ status: 429 })));
    component.submit();
    expect(notifications.error).toHaveBeenCalledWith('network.messages.tooMany');
    api.send.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    component.submit();
    expect(notifications.error).toHaveBeenCalledWith('network.messages.sendError');

    api.thread.and.returnValue(throwError(() => new HttpErrorResponse({ status: 404 })));
    component.load(false);
    fixture.detectChanges();
    expect(element.querySelector('[data-thread-missing]')).not.toBeNull();
    api.thread.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    component.load(true);
    expect(notifications.error).toHaveBeenCalledWith('network.messages.loadError');
    component.loadOlder();
    expect(notifications.error).toHaveBeenCalledTimes(5);
    discardPeriodicTasks();
  }));

  it('loads feed offers, shares feed offers and opportunities with confidentiality checks, and removes group members', fakeAsync(() => {
    const offers = jasmine.createSpyObj<OfferService>('OfferService', ['search']);
    offers.search.and.returnValue(of({
      content: [{ id: 88, title: 'Architecte Java' } as Offer], totalElements: 1, totalPages: 1, page: 0, size: 10,
      distanceAvailable: false, matchAvailable: false
    }));
    create(undefined, [{ provide: OfferService, useValue: offers }]);
    const component = fixture.componentInstance;

    projects.getByFreelanceId.and.returnValue(of([]));
    component.loadOpportunities();
    expect(component.feedOffers?.map(o => o.id)).toEqual([88]);

    // shareOffer with empty draft -> sends directly and emits changed for the sidebar list
    const offer = { id: 88, title: 'Architecte Java' } as Offer;
    emitted.length = 0;
    api.send.and.returnValue(of(message(10, { mine: true, text: '', sentAt: '2026-11-16T10:10:00' })));
    component.shareOffer(offer);
    expect(api.send).toHaveBeenCalledWith(4, '', null, null, [], 88);
    expect(emitted.at(-1)?.last?.sentAt).toBe('2026-11-16T10:10:00');
    expect(emitted.at(-1)?.lastMessageAt).toBe('2026-11-16T10:10:00');

    // shareOffer with draft text: publish, anonymize, cancel, error, closed guard
    component.draft.setValue('Regarde cette offre');
    guard.review.and.returnValue(of({ action: 'publish' as const, text: 'Regarde cette offre' }));
    api.send.and.returnValue(of(message(11, { mine: true, text: 'Regarde cette offre', sentAt: '2026-11-16T10:11:00' })));
    component.shareOffer(offer);
    expect(api.send).toHaveBeenCalledWith(4, 'Regarde cette offre', null, null, [], 88);
    expect(emitted.at(-1)?.last?.text).toBe('Regarde cette offre');

    component.draft.setValue('Chez SecretClient');
    guard.review.and.returnValue(of({ action: 'edit' as const, text: 'Chez [Client]' }));
    component.shareOffer(offer);
    expect(component.draft.value).toBe('Chez [Client]');
    expect(notifications.success).toHaveBeenCalledWith('network.confidentiality.anonymized');

    guard.review.and.returnValue(of(null));
    component.shareOffer(offer);
    expect(component.sending).toBeFalse();

    component.draft.setValue('');
    api.send.and.returnValue(throwError(() => new Error('down')));
    component.shareOffer(offer);
    expect(notifications.error).toHaveBeenCalledWith('network.messages.sendError');

    // share(project) with no draft and undefined project.id updates sidebar list via changed event
    const proj = { id: 7, role: 'Lead Java' } as ProjectDto;
    emitted.length = 0;
    api.send.and.returnValue(of(message(12, { mine: true, text: '', sentAt: '2026-11-16T10:12:00' })));
    component.reply(message(1));
    component.share({ role: 'No id' } as ProjectDto);
    expect(api.send).toHaveBeenCalledWith(4, '', 1, null);
    expect(emitted.at(-1)?.lastMessageAt).toBe('2026-11-16T10:12:00');

    // share(project) confidentiality anonymize & cancel + closed guard
    component.draft.setValue('Chez ClientX');
    guard.review.and.returnValue(of({ action: 'edit' as const, text: 'Chez un client' }));
    component.share(proj);
    expect(component.draft.value).toBe('Chez un client');

    guard.review.and.returnValue(of(null));
    component.share(proj);
    expect(component.sending).toBeFalse();

    component.conversation = { ...conversation, closed: 'BLOCKED' };
    api.send.calls.reset();
    component.shareOffer(offer);
    component.share(proj);
    expect(api.send).not.toHaveBeenCalled();

    // removeGroupMember: cancel, success, error
    const member = conversation.with!;
    confirm.confirm.and.returnValue(of(false));
    component.removeGroupMember(member);
    expect(api.removeMember).not.toHaveBeenCalled();

    confirm.confirm.and.returnValue(of(true));
    api.removeMember.and.returnValue(of(conversation));
    component.removeGroupMember(member);
    expect(api.removeMember).toHaveBeenCalledWith(4, 'leo_m');

    api.removeMember.and.returnValue(throwError(() => new Error('down')));
    component.removeGroupMember(member);
    expect(notifications.error).toHaveBeenCalledWith('network.groups.error');

    // onKeydown Escape cancels reply/edit; Shift+Enter does not submit; cancel() resets draft when editing
    component.conversation = { ...conversation };
    component.startEditing(message(3, { mine: true, text: 'Edit me' }));
    component.onKeydown(new KeyboardEvent('keydown', { key: 'Enter', shiftKey: true }));
    expect(api.edit).not.toHaveBeenCalled();
    component.onKeydown(new KeyboardEvent('keydown', { key: 'Escape' }));
    expect(component.editing).toBeNull();
    expect(component.draft.value).toBe('');

    // Enter without shift triggers submit()
    component.draft.setValue('Quick send');
    guard.review.and.returnValue(of({ action: 'publish' as const, text: 'Quick send' }));
    api.send.and.returnValue(of(message(15, { mine: true, text: 'Quick send' })));
    component.onKeydown(new KeyboardEvent('keydown', { key: 'Enter' }));
    expect(api.send).toHaveBeenCalled();

    // remove() cancelled and error with pastEditWindow reloads thread
    confirm.confirm.and.returnValue(of(false));
    component.remove(message(3, { mine: true }));
    expect(api.remove).not.toHaveBeenCalled();
    confirm.confirm.and.returnValue(of(true));
    api.remove.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409, error: { message: 'A message can only be deleted within 15 minutes' } })));
    component.remove(message(3, { mine: true }));
    expect(notifications.error).toHaveBeenCalledWith('network.messages.editWindow');

    // Stale-version 409 on remove reports recordChangedMeanwhile, while non-409 uses changeError
    notifications.error.calls.reset();
    api.remove.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    component.remove(message(3, { mine: true }));
    expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile');
    notifications.error.calls.reset();
    api.remove.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    component.remove(message(3, { mine: true }));
    expect(notifications.error).toHaveBeenCalledWith('network.messages.changeError');

    discardPeriodicTasks();
  }));

  it('handles stale loads, empty threads, feed-offer errors, silent markRead errors, group PDF fallback, and addMembers generic errors', fakeAsync(() => {
    const delayed = new Subject<MessageThread>();
    const offers = jasmine.createSpyObj<OfferService>('OfferService', ['search']);
    offers.search.and.returnValue(throwError(() => new Error('down')));
    create(delayed.asObservable(), [
      { provide: OfferService, useValue: offers },
      { provide: AuthService, useValue: { getUser: () => null } }
    ]);
    const component = fixture.componentInstance;

    // Stale load response ignored when conversationId changed before response arrived
    api.thread.and.returnValue(of(thread([], { conversation: { ...conversation, id: 9, with: null,
      group: { title: 'Group', members: [], size: 2, creator: 'camille', admin: true } } })));
    api.read.and.returnValue(throwError(() => new Error('read-fail')));
    fixture.componentRef.setInput('conversationId', 9);
    fixture.detectChanges();
    delayed.next(thread([message(1)]));
    tick();
    expect(component.messages).toEqual([]);

    // Typing event with undefined name falls back to empty string
    events.next({ type: 'typing', conversationId: 9 });
    expect(component.typing).toBe('');

    // loadOpportunities with null user and failing offerService search
    projects.getByFreelanceId.and.returnValue(of([]));
    component.loadOpportunities();
    expect(projects.getByFreelanceId).toHaveBeenCalledWith(0);
    expect(component.feedOffers).toEqual([]);

    // take() with multiple messages and project without id leaves unrelated messages intact
    const card = { role: 'Dev', dailyRate: 600, city: 'Paris', startDate: null, remoteDaysPerMonth: null, stack: [], takenProjectId: null };
    component.messages = [message(1, { card }), message(2)];
    api.take.and.returnValue(of({} as ProjectDto));
    component.take(component.messages[0]);
    expect(component.messages[0].card?.takenProjectId).toBeNull();
    expect(component.messages[1].card).toBeNull();

    // downloadPdf without `with` handle falls back to conversationId in filename
    const click = spyOn(HTMLAnchorElement.prototype, 'click');
    api.pdf.and.returnValue(of(new Blob(['%PDF'], { type: 'application/pdf' })));
    component.downloadPdf();
    expect(click).toHaveBeenCalled();

    // addMembers non-409 error reports generic group error
    spyOn(GroupDialogComponent, 'open').and.returnValue(of({ title: 'Group', handles: ['paul_d'] }));
    api.addMembers.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    component.addMembers();
    expect(notifications.error).toHaveBeenCalledWith('network.groups.error');
    discardPeriodicTasks();
  }));

  it('aborts sending, sharing a project, and sharing an offer if conversationId changes while confidentiality review is open', fakeAsync(() => {
    const reviewSubject = new Subject<{ action: 'publish'; text: string } | null>();
    create();
    const component = fixture.componentInstance;
    const guard = TestBed.inject(ConfidentialityGuardService);
    (guard.review as jasmine.Spy).and.returnValue(reviewSubject.asObservable());
    api.send.calls.reset();

    // 1. Regular message submit switched mid-review
    component.draft.setValue('Client Acme secret');
    component.submit();
    expect(component.sending).toBeTrue();
    api.thread.and.returnValue(of(thread([], { conversation: { ...conversation, id: 12 } })));
    fixture.componentRef.setInput('conversationId', 12);
    fixture.detectChanges();
    expect(component.sending).toBeFalse();
    reviewSubject.next({ action: 'publish', text: 'Client Acme secret' });
    expect(api.send).not.toHaveBeenCalled();

    // 2. share() switched mid-review
    const review2 = new Subject<{ action: 'publish'; text: string } | null>();
    (guard.review as jasmine.Spy).and.returnValue(review2.asObservable());
    component.draft.setValue('Check Acme');
    component.share({ id: 7, role: 'Java' } as ProjectDto);
    api.thread.and.returnValue(of(thread([], { conversation: { ...conversation, id: 13 } })));
    fixture.componentRef.setInput('conversationId', 13);
    fixture.detectChanges();
    review2.next({ action: 'publish', text: 'Check Acme' });
    expect(api.send).not.toHaveBeenCalled();

    // 3. shareOffer() switched mid-review
    const review3 = new Subject<{ action: 'publish'; text: string } | null>();
    (guard.review as jasmine.Spy).and.returnValue(review3.asObservable());
    component.draft.setValue('Check offer Acme');
    component.shareOffer({ id: 88 } as Offer);
    api.thread.and.returnValue(of(thread([], { conversation: { ...conversation, id: 14 } })));
    fixture.componentRef.setInput('conversationId', 14);
    fixture.detectChanges();
    review3.next({ action: 'publish', text: 'Check offer Acme' });
    expect(api.send).not.toHaveBeenCalled();

    discardPeriodicTasks();
  }));

  it('forwards @Version on message edit and group rename and reloads on stale-version 409', fakeAsync(() => {
    const versionedGroup: Conversation = {
      ...conversation,
      with: null,
      version: 2,
      group: { title: 'Squad', members: [conversation.with!], size: 2, creator: 'alice', admin: true }
    };
    const versionedMsg = message(6, { mine: true, editable: true, text: 'Initial', version: 1 });
    create(of(thread([versionedMsg], { conversation: versionedGroup })));
    const component = fixture.componentInstance;

    // Stale message edit -> errors.recordChangedMeanwhile + reload
    component.startEditing(versionedMsg);
    component.draft.setValue('Updated text');
    api.edit.and.returnValue(throwError(() => new HttpErrorResponse({
      status: 409, error: { message: 'Concurrent modification' }
    })));
    component.submit();
    expect(api.edit).toHaveBeenCalledWith(6, 'Updated text', 1);
    expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile');
    expect(component.editing).toBeNull();

    // Stale group rename -> errors.recordChangedMeanwhile + reload
    component.rename();
    component.renaming!.setValue('Renamed Squad');
    api.renameGroup.and.returnValue(throwError(() => new HttpErrorResponse({
      status: 409, error: { message: 'Concurrent modification' }
    })));
    component.saveTitle();
    expect(api.renameGroup).toHaveBeenCalledWith(4, 'Renamed Squad', 2);
    expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile');
    expect(component.renaming).toBeNull();
    discardPeriodicTasks();
  }));
});
