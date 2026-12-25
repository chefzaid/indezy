import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { TestBed } from '@angular/core/testing';
import { MAT_DIALOG_DATA, MatDialog, MatDialogRef } from '@angular/material/dialog';
import { TranslateModule } from '@ngx-translate/core';
import { Subject, of, throwError } from 'rxjs';

import { Conversation, MemberCard, Message, NetworkMembership, NetworkPost } from '../../../models';
import { NetworkMessagesService } from '../../../services/network/network-messages.service';
import { NetworkService } from '../../../services/network/network.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { SEND_ROOM, SendPostDialogComponent, SendTarget, postLink } from './send-post-dialog.component';

describe('SendPostDialogComponent', () => {
  let network: jasmine.SpyObj<NetworkService>;
  let messages: jasmine.SpyObj<NetworkMessagesService>;
  let dialogRef: jasmine.SpyObj<MatDialogRef<SendPostDialogComponent, number>>;
  const member = (handle: string, firstName: string): MemberCard => ({ handle, firstName, lastName: 'Martin', avatar: null, headline: null,
    stack: [], city: null, remote: false, availability: null, availabilityDate: null, languages: [], verified: false });
  const conversation = (id: number, changes: Partial<Conversation>): Conversation => ({ id, with: null, group: null, last: null, unread: 0,
    muted: false, archived: false, closed: null, lastMessageAt: null, ...changes });
  const post = { id: 4, text: 'Retour sur Kafka', author: member('camille', 'Camille') } as NetworkPost;

  function create() {
    network = jasmine.createSpyObj('NetworkService', ['membership', 'followers', 'following']);
    network.membership.and.returnValue(of({ handle: 'camille' } as NetworkMembership));
    network.followers.and.returnValue(of([member('leo_m', 'Léo'), member('zoe_l', 'Zoé')]));
    network.following.and.returnValue(of([member('leo_m', 'Léo'), member('ines_b', 'Inès')]));
    messages = jasmine.createSpyObj('NetworkMessagesService', ['conversations', 'open', 'send']);
    messages.conversations.and.returnValue(of([conversation(1, { with: member('leo_m', 'Léo') }),
      conversation(2, { group: { title: 'Collectif Kafka', members: [], size: 4, creator: null, admin: false } }),
      conversation(3, { with: member('paul_d', 'Paul'), closed: 'BLOCKED' })]));
    dialogRef = jasmine.createSpyObj('MatDialogRef', ['close']);
    TestBed.configureTestingModule({
      imports: [SendPostDialogComponent, TranslateModule.forRoot()],
      providers: [{ provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } }, { provide: MAT_DIALOG_DATA, useValue: post },
        { provide: MatDialogRef, useValue: dialogRef }, { provide: NetworkService, useValue: network },
        { provide: NetworkMessagesService, useValue: messages }]
    });
    const fixture = TestBed.createComponent(SendPostDialogComponent);
    fixture.detectChanges();
    return fixture;
  }

  it('offers the open conversations, then the members one can write to without one, and filters them', () => {
    const component = create().componentInstance;
    expect(component.targets?.map(target => target.key)).toEqual(['c1', 'c2', 'mines_b', 'mzoe_l']);
    expect(component.targets?.[1].label).toBe('Collectif Kafka');
    component.filter.setValue('zo');
    expect(component.shown.map(target => target.key)).toEqual(['mzoe_l']);
  });

  it("sends the post's link with a word to each choice, opening a conversation with a member, and says when one fails", () => {
    const fixture = create();
    const component = fixture.componentInstance;
    messages.send.and.returnValue(of({} as Message));
    messages.open.and.returnValue(of(conversation(9, { with: member('ines_b', 'Inès') })));
    component.toggle(component.targets![0]);
    component.toggle(component.targets![2]);
    component.note.setValue('  À lire  ');
    component.send();
    expect(messages.open).toHaveBeenCalledWith('ines_b');
    expect(messages.send).toHaveBeenCalledWith(1, `À lire\n${postLink(4)}`);
    expect(messages.send).toHaveBeenCalledWith(9, `À lire\n${postLink(4)}`);
    expect(dialogRef.close).toHaveBeenCalledWith(2);

    // Each choice reached is no longer chosen.
    expect(component.chosen.size).toBe(0);
    dialogRef.close.calls.reset();
    messages.send.and.returnValue(throwError(() => new Error('down')));
    component.note.setValue('');
    component.toggle(component.targets![0]);
    component.send();
    expect(messages.send).toHaveBeenCalledWith(1, postLink(4));
    expect(dialogRef.close).not.toHaveBeenCalled();
    expect(component.failed).toBeTrue();
    expect(component.sending).toBeFalse();
  });

  it('sends again only to the choices it did not reach, closing with how many it reached in all', () => {
    const component = create().componentInstance;
    messages.open.and.returnValue(of(conversation(9, { with: member('ines_b', 'Inès') })));
    messages.send.and.callFake((id: number) => id === 9 ? throwError(() => new Error('down')) : of({} as Message));
    component.toggle(component.targets![0]);
    component.toggle(component.targets![2]);
    component.send();
    expect(component.failed).toBeTrue();
    expect([...component.chosen]).toEqual([component.targets![2].key]);

    messages.send.calls.reset();
    messages.send.and.returnValue(of({} as Message));
    component.send();
    expect(messages.send).toHaveBeenCalledOnceWith(9, postLink(4));
    expect(dialogRef.close).toHaveBeenCalledWith(2);
  });

  it('keeps to ten choices, and opens as a dialog', () => {
    const component = create().componentInstance;
    component.targets = Array.from({ length: SEND_ROOM + 2 }, (_, index) => ({ key: `k${index}`, label: `${index}`, conversation: null,
      member: null }));
    component.targets.forEach(target => component.toggle(target));
    expect(component.chosen.size).toBe(SEND_ROOM);
    component.toggle(component.targets[0]);
    expect(component.chosen.has('k0')).toBeFalse();
    const dialog = jasmine.createSpyObj<MatDialog>('MatDialog', ['open']);
    dialog.open.and.returnValue({ afterClosed: () => of(1) } as never);
    SendPostDialogComponent.open(dialog, post).subscribe(sent => expect(sent).toBe(1));
    expect(dialog.open).toHaveBeenCalled();
  });

  it('handles load failures, null/handle filtering, and send guards', () => {
    const fixture = create();
    const component = fixture.componentInstance;

    // Filtering matches member handle and skips group without member cleanly
    component.filter.setValue('ines_b');
    expect(component.shown.map(t => t.key)).toEqual(['mines_b']);

    // send() guards: empty selection, note maxlength invalid, sending in flight, null targets
    messages.send.calls.reset();
    component.send();
    expect(messages.send).not.toHaveBeenCalled();

    component.toggle(component.targets![0]);
    component.note.setValue('x'.repeat(501));
    component.send();
    expect(messages.send).not.toHaveBeenCalled();

    component.note.setValue('ok');
    component.sending = true;
    component.send();
    expect(messages.send).not.toHaveBeenCalled();
    component.sending = false;

    component.targets = null;
    expect(component.shown).toEqual([]);
    component.send();
    expect(messages.send).not.toHaveBeenCalled();

    // Load errors fall back to empty lists without throwing
    network.membership.and.returnValue(throwError(() => new Error('down')));
    messages.conversations.and.returnValue(throwError(() => new Error('down')));
    component.ngOnInit();
    expect(component.targets ?? []).toEqual([]);

    // Null membership handle skips followers/following calls and handles conversations with missing member names
    network.followers.calls.reset();
    network.following.calls.reset();
    network.membership.and.returnValue(of({ handle: null } as unknown as NetworkMembership));
    messages.conversations.and.returnValue(of([conversation(11, { with: null, group: null })]));
    component.ngOnInit();
    expect(network.followers).not.toHaveBeenCalled();
    expect(network.following).not.toHaveBeenCalled();
    expect((component.targets as SendTarget[] | null)?.map(t => t.label)).toEqual(['']);

    // Case-insensitive handle filtering
    component.targets = [{ key: 'm1', label: 'Alice', conversation: null, member: member('Alice_Dev', 'Alice') }];
    component.filter.setValue('alice_dev');
    expect(component.shown.length).toBe(1);
  });

  it('asks before closing when recipients or a note were entered, unless sending', () => {
    const backdrop = new Subject<MouseEvent>();
    const closed = new Subject<number | undefined>();
    const confirm = jasmine.createSpyObj<ConfirmDialogService>('ConfirmDialogService', ['confirm']);
    confirm.confirm.and.returnValue(of(false));
    network = jasmine.createSpyObj('NetworkService', ['membership', 'followers', 'following']);
    network.membership.and.returnValue(of({ handle: 'camille' } as NetworkMembership));
    network.followers.and.returnValue(of([]));
    network.following.and.returnValue(of([]));
    messages = jasmine.createSpyObj('NetworkMessagesService', ['conversations', 'open', 'send']);
    messages.conversations.and.returnValue(of([]));
    const ref = Object.assign(Object.create(MatDialogRef.prototype), {
      close: jasmine.createSpy('close'),
      disableClose: false,
      backdropClick: () => backdrop.asObservable(),
      keydownEvents: () => new Subject<KeyboardEvent>().asObservable(),
      afterClosed: () => closed.asObservable()
    });
    TestBed.configureTestingModule({
      imports: [SendPostDialogComponent, TranslateModule.forRoot()],
      providers: [
        { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: MAT_DIALOG_DATA, useValue: post },
        { provide: MatDialogRef, useValue: ref },
        { provide: ConfirmDialogService, useValue: confirm },
        { provide: NetworkService, useValue: network },
        { provide: NetworkMessagesService, useValue: messages }
      ]
    });
    const fixture = TestBed.createComponent(SendPostDialogComponent);
    fixture.detectChanges();
    const component = fixture.componentInstance;

    // Clean dialog closes without prompting
    backdrop.next(new MouseEvent('click'));
    expect(confirm.confirm).not.toHaveBeenCalled();
    expect(ref.close).toHaveBeenCalledTimes(1);

    // Dirty note prompts and respects cancel
    component.note.setValue('Check this out');
    backdrop.next(new MouseEvent('click'));
    expect(confirm.confirm).toHaveBeenCalledTimes(1);
    expect(ref.close).toHaveBeenCalledTimes(1);

    // While sending, closes without prompting
    component.sending = true;
    backdrop.next(new MouseEvent('click'));
    expect(confirm.confirm).toHaveBeenCalledTimes(1);
    expect(ref.close).toHaveBeenCalledTimes(2);
    closed.complete();
  });
});
