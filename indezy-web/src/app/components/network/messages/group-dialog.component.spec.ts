import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MAT_DIALOG_DATA, MatDialog, MatDialogRef } from '@angular/material/dialog';
import { TranslateModule } from '@ngx-translate/core';
import { Subject, of, throwError } from 'rxjs';

import { MemberCard, NetworkMembership } from '../../../models';
import { NetworkService } from '../../../services/network/network.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { GroupDialogComponent, GroupRequest } from './group-dialog.component';

describe('GroupDialogComponent', () => {
  let network: jasmine.SpyObj<NetworkService>;
  let close: jasmine.Spy;
  const card = (handle: string, firstName: string): MemberCard => ({ handle, firstName, lastName: 'Durand', avatar: null, headline: null,
    stack: [], city: null, remote: false, availability: null, availabilityDate: null, languages: [], verified: false });

  function create(request: GroupRequest, followers = of([card('leo_m', 'Léo'), card('paul_d', 'Paul')]),
                  following = of([card('ines_b', 'Inès'), card('leo_m', 'Léo')])): ComponentFixture<GroupDialogComponent> {
    network = jasmine.createSpyObj('NetworkService', ['membership', 'followers', 'following']);
    network.membership.and.returnValue(of({ handle: 'camille' } as NetworkMembership));
    network.followers.and.returnValue(followers);
    network.following.and.returnValue(following);
    close = jasmine.createSpy('close');
    TestBed.configureTestingModule({
      imports: [GroupDialogComponent, TranslateModule.forRoot()],
      providers: [{ provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } }, { provide: NetworkService, useValue: network },
        { provide: MAT_DIALOG_DATA, useValue: request }, { provide: MatDialogRef, useValue: { close } }]
    });
    const fixture = TestBed.createComponent(GroupDialogComponent);
    fixture.detectChanges();
    return fixture;
  }

  it('names a new group and picks its members among those following the reader or followed by them, as many as there is room for', () => {
    const fixture = create({ title: null, present: ['paul_d'], room: 2 });
    const component = fixture.componentInstance;
    const element: HTMLElement = fixture.nativeElement;
    expect(network.followers).toHaveBeenCalledWith('camille');
    expect(network.following).toHaveBeenCalledWith('camille');
    // Each once, by name.
    expect(component.followers?.map(member => member.handle)).toEqual(['ines_b', 'leo_m']);
    component.filter.setValue('inè');
    expect(component.shown.map(member => member.handle)).toEqual(['ines_b']);
    component.filter.setValue('');
    expect(component.valid).toBeFalse();
    component.toggle('leo_m', true);
    component.toggle('ines_b', true);
    component.toggle('paul_d', true);
    expect([...component.chosen]).toEqual(['leo_m', 'ines_b']);
    component.toggle('ines_b', false);
    component.done();
    expect(close).not.toHaveBeenCalled();
    component.title.setValue('  Mission Kafka ');
    fixture.detectChanges();
    expect(element.querySelector('[data-group-title]')).not.toBeNull();
    component.done();
    expect(close).toHaveBeenCalledWith({ title: 'Mission Kafka', handles: ['leo_m'] });
  });

  it('adds members to a named group, and says when there is no follower to add', () => {
    let fixture = create({ title: 'Mission Kafka', present: [], room: 5 });
    expect((fixture.nativeElement as HTMLElement).querySelector('[data-group-title]')).toBeNull();
    fixture.componentInstance.toggle('leo_m', true);
    expect(fixture.componentInstance.valid).toBeTrue();
    TestBed.resetTestingModule();
    fixture = create({ title: 'Mission Kafka', present: [], room: 5 }, throwError(() => new Error('down')));
    expect(fixture.componentInstance.followers).toEqual([]);
    expect((fixture.nativeElement as HTMLElement).querySelector('[data-group-none]')).not.toBeNull();
  });

  it('picks the one member to write to, closing on the choice', () => {
    const fixture = create({ title: null, present: [], room: 1, direct: true });
    const element: HTMLElement = fixture.nativeElement;
    expect(element.querySelector('h2')?.textContent).toContain('network.messages.newTitle');
    expect(element.querySelector('[data-group-title]')).toBeNull();
    expect(element.querySelector('[data-group-done]')).toBeNull();
    expect(element.querySelectorAll('[data-direct-choice]').length).toBe(3);
    (element.querySelector('[data-direct-choice="paul_d"]') as HTMLButtonElement).click();
    expect(close).toHaveBeenCalledWith({ title: '', handles: ['paul_d'] });
    TestBed.resetTestingModule();
    const none = create({ title: null, present: [], room: 1, direct: true }, of([]), of([]));
    expect((none.nativeElement as HTMLElement).querySelector('[data-group-none]')?.textContent).toContain('network.messages.noOne');
  });

  it('opens as a dialog and answers what was chosen', () => {
    const dialog = jasmine.createSpyObj<MatDialog>('MatDialog', ['open']);
    dialog.open.and.returnValue({ afterClosed: () => of({ title: 'X', handles: ['leo_m'] }) } as never);
    let answer: unknown;
    GroupDialogComponent.open(dialog, { title: null, present: [], room: 19 }).subscribe(choice => answer = choice);
    expect(answer).toEqual({ title: 'X', handles: ['leo_m'] });
  });

  it('rejects whitespace-only group titles, handles null membership handle, and returns empty shown while loading', () => {
    const pendingFollowers = new Subject<MemberCard[]>();
    const fixture = create({ title: null, present: [], room: 2 }, pendingFollowers, of([]));
    const component = fixture.componentInstance;
    expect(component.followers).toBeNull();
    expect(component.shown).toEqual([]);

    component.toggle('leo_m', true);
    component.title.setValue('   ');
    component.title.markAsDirty();
    expect(component.valid).toBeFalse();
    component.done();
    expect(close).not.toHaveBeenCalled();
    pendingFollowers.complete();

    // Null membership handle skips followers/following calls cleanly
    TestBed.resetTestingModule();
    network = jasmine.createSpyObj('NetworkService', ['membership', 'followers', 'following']);
    network.membership.and.returnValue(of({ handle: null } as unknown as NetworkMembership));
    const backdrop = new Subject<MouseEvent>();
    const closed = new Subject<unknown>();
    const confirm = jasmine.createSpyObj<ConfirmDialogService>('ConfirmDialogService', ['confirm']);
    confirm.confirm.and.returnValue(of(false));
    const dialogRef = Object.assign(Object.create(MatDialogRef.prototype), {
      close,
      disableClose: false,
      backdropClick: () => backdrop.asObservable(),
      keydownEvents: () => new Subject<KeyboardEvent>().asObservable(),
      afterClosed: () => closed.asObservable()
    });
    TestBed.configureTestingModule({
      imports: [GroupDialogComponent, TranslateModule.forRoot()],
      providers: [{ provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } }, { provide: NetworkService, useValue: network },
        { provide: ConfirmDialogService, useValue: confirm },
        { provide: MAT_DIALOG_DATA, useValue: { title: null, present: [], room: 2 } }, { provide: MatDialogRef, useValue: dialogRef }]
    });
    const noHandle = TestBed.createComponent(GroupDialogComponent);
    noHandle.detectChanges();
    expect(network.followers).not.toHaveBeenCalled();
    expect(network.following).not.toHaveBeenCalled();
    expect(noHandle.componentInstance.followers).toEqual([]);
    // Dirty guard when title edited vs clean
    noHandle.componentInstance.title.markAsDirty();
    backdrop.next(new MouseEvent('click'));
    expect(confirm.confirm).toHaveBeenCalledTimes(1);
    expect(close).not.toHaveBeenCalled();
    noHandle.componentInstance.toggle('leo_m', true);
    backdrop.next(new MouseEvent('click'));
    expect(confirm.confirm).toHaveBeenCalledTimes(2);
    expect(close).not.toHaveBeenCalled();
    closed.complete();
  });
});
