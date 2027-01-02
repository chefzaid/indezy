import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { ComponentFixture, TestBed, fakeAsync, tick } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { provideRouter } from '@angular/router';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { Subject, of, throwError } from 'rxjs';

import { MemberCard, MemberPage, NetworkMembership, SentInvitation } from '../../../models';
import { MessagingSettings } from '../../../models/network-messages.models';
import { NetworkService, NoticeSettings } from '../../../services/network/network.service';
import { NetworkInvitationsService } from '../../../services/network/network-invitations.service';
import { NetworkMessagesService } from '../../../services/network/network-messages.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { ProfileNetworkComponent } from './profile-network.component';
import en from '../../../../assets/i18n/en.json';

describe('ProfileNetworkComponent', () => {
  let network: jasmine.SpyObj<NetworkService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  let confirm: jasmine.SpyObj<ConfirmDialogService>;
  let messagesApi: jasmine.SpyObj<NetworkMessagesService>;
  const fields = { photo: true, headline: true, stack: true, location: true, availability: true, languages: true, remote: false };
  const card: MemberCard = { handle: 'camille', firstName: 'Camille', lastName: 'Durand', avatar: null, headline: 'Architecte Java',
    stack: ['Java', 'Kafka'], city: 'Lyon', remote: true, availability: 'AVAILABLE', availabilityDate: '2026-12-02', languages: ['Français'],
    verified: false };
  const auto = { mode: 'AUTO' as const, date: null };
  const outside: NetworkMembership = { joined: false, handle: 'camille', fields, availability: auto, card: null, privateCard: false, esnSuggestions: false };
  const member: NetworkMembership = { joined: true, handle: 'camille', fields, availability: auto, card, privateCard: false, esnSuggestions: false };

  function create(membership = of(outside)): ComponentFixture<ProfileNetworkComponent> {
    network = jasmine.createSpyObj('NetworkService', ['membership', 'join', 'leave', 'handle', 'verify', 'restrictions', 'mute', 'block',
      'notificationSettings', 'saveNotificationSettings', 'followRequests', 'myAbout', 'saveAbout']);
    network.followRequests.and.returnValue(of([]));
    network.myAbout.and.returnValue(of({ about: 'Architecte Java', showMissions: false }));
    network.notificationSettings.and.returnValue(of({ off: ['REPOST'], emailed: ['LIKE'] }));
    network.membership.and.returnValue(membership);
    network.restrictions.and.returnValue(of({ muted: [], blocked: [] }));
    network.handle.and.returnValue(of({ handle: 'x', available: true }));
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    confirm = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    messagesApi = jasmine.createSpyObj('NetworkMessagesService', ['messaging', 'saveMessaging']);
    messagesApi.messaging.and.returnValue(of({ readReceipts: true, typing: true, presence: true }));
    TestBed.configureTestingModule({
      imports: [ProfileNetworkComponent, TranslateModule.forRoot()],
      providers: [provideRouter([]), { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } }, { provide: NetworkService, useValue: network },
        { provide: NotificationService, useValue: notifications }, { provide: ConfirmDialogService, useValue: confirm },
        { provide: NetworkMessagesService, useValue: messagesApi }]
    });
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('en', en);
    translate.use('en');
    const fixture = TestBed.createComponent(ProfileNetworkComponent);
    fixture.detectChanges();
    return fixture;
  }

  it('reads a membership sent without its availability as automatic', () => {
    const component = create(of({ ...outside, availability: undefined } as unknown as NetworkMembership)).componentInstance;
    expect(component.form.value.availability).toEqual({ mode: 'AUTO', date: '' });
  });

  it('offers the suggested handle, then joins with the fields chosen and shows the card', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    const element: HTMLElement = fixture.nativeElement;
    expect(component.form.value.handle).toBe('camille');
    expect(element.textContent).toContain('You are not a member.');
    expect(element.querySelector('[data-network-leave]')).toBeNull();

    network.join.and.returnValue(of(member));
    component.form.controls.fields.patchValue({ location: false, remote: true });
    component.save();
    expect(network.join).toHaveBeenCalledWith('camille', { ...fields, location: false, remote: true }, auto);
    expect(notifications.success).toHaveBeenCalledWith('profile.network.joined');
    fixture.detectChanges();
    expect(element.querySelector('[data-network-joined]')?.textContent).toContain('@camille');
    expect(element.querySelector('[data-network-page]')?.getAttribute('href')).toBe('/m/camille');
    const shown = element.querySelector('[data-member-card="camille"]')!;
    expect(shown.textContent).toContain('Camille Durand');
    expect(shown.textContent).toContain('Lyon');
    expect(shown.textContent).toContain('Remote');
    expect(shown.textContent).toContain('Available from');
    expect(shown.textContent).toContain('Speaks Français');
    expect(shown.querySelector('.initials')?.textContent).toBe('CD');

    component.form.controls.availability.setValue({ mode: 'ON_MISSION', date: '2027-03-31' });
    expect(component.dated).toBeTrue();
    component.save();
    expect(network.join).toHaveBeenCalledWith('camille', jasmine.any(Object), { mode: 'ON_MISSION', date: '2027-03-31' });
    expect(notifications.success).toHaveBeenCalledWith('profile.network.saved');
    component.form.controls.availability.setValue({ mode: 'LISTENING', date: '2027-03-31' });
    component.save();
    expect(network.join).toHaveBeenCalledWith('camille', jasmine.any(Object), { mode: 'LISTENING', date: null });
  });

  it('refuses a malformed handle, and says when another member holds it, while typing or on saving', fakeAsync(() => {
    const fixture = create();
    const component = fixture.componentInstance;
    component.form.controls.handle.setValue('Not a handle');
    component.save();
    expect(network.join).not.toHaveBeenCalled();

    network.handle.and.returnValue(of({ handle: 'taken_one', available: false }));
    component.form.controls.handle.setValue('taken_one');
    tick(300);
    expect(component.form.controls.handle.hasError('taken')).toBeTrue();
    network.handle.and.returnValue(of({ handle: 'free_one', available: true }));
    component.form.controls.handle.setValue('free_one');
    tick(300);
    expect(component.form.controls.handle.valid).toBeTrue();
    // A check that fails leaves the next ones asked.
    network.handle.and.returnValue(throwError(() => new HttpErrorResponse({ status: 503 })));
    component.form.controls.handle.setValue('down_one');
    tick(300);
    network.handle.and.returnValue(of({ handle: 'taken_two', available: false }));
    component.form.controls.handle.setValue('taken_two');
    tick(300);
    expect(component.form.controls.handle.hasError('taken')).toBeTrue();
    network.handle.and.returnValue(of({ handle: 'free_one', available: true }));
    component.form.controls.handle.setValue('free_one');
    tick(300);

    network.join.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    component.save();
    expect(component.form.controls.handle.hasError('taken')).toBeTrue();
    component.form.controls.handle.setValue('other_one');
    tick(300);
    network.join.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409,
      error: { message: "The moderators ended this account's membership" } })));
    component.save();
    expect(notifications.error).toHaveBeenCalledWith('profile.network.banned');
    network.join.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    component.save();
    expect(notifications.error).toHaveBeenCalledWith('profile.network.saveError');
  }));

  it('verifies the member with the registry, saying why it does not', () => {
    const fixture = create(of(member));
    const component = fixture.componentInstance;
    const element: HTMLElement = fixture.nativeElement;
    expect(element.querySelector('[data-network-verify]')).not.toBeNull();
    const refusal = (status: number, message?: string) => throwError(() => new HttpErrorResponse({ status, error: { message } }));
    const cases: [number, string | undefined, string][] = [
      [409, 'Add your SIRET in Profile → Billing to be verified', 'profile.network.verifyErrors.noSiret'],
      [409, 'The registry has no active establishment with this SIRET', 'profile.network.verifyErrors.notActive'],
      [409, 'The registry names someone else for this SIRET', 'profile.network.verifyErrors.someoneElse'],
      [503, undefined, 'profile.network.verifyErrors.unavailable'],
      [409, 'Something else', 'profile.network.saveError']
    ];
    for (const [status, message, key] of cases) {
      network.verify.and.returnValue(refusal(status, message));
      component.verify();
      expect(notifications.error).toHaveBeenCalledWith(key);
    }
    network.verify.and.returnValue(of({ ...member, card: { ...card, verified: true } }));
    component.verify();
    fixture.detectChanges();
    expect(notifications.success).toHaveBeenCalledWith('profile.network.verifiedDone');
    expect(element.querySelector('[data-network-verify]')).toBeNull();
    expect(element.querySelector('[data-card-verified]')).not.toBeNull();
  });

  it('lists the members muted and blocked, and lifts either', () => {
    const fixture = create(of(member));
    const component = fixture.componentInstance;
    const element: HTMLElement = fixture.nativeElement;
    fixture.detectChanges();
    expect(element.querySelector('[data-network-restrictions]')?.textContent).toContain('You mute and block no member.');
    const leo = { ...card, handle: 'leo_m', firstName: 'Léo' };
    const ines = { ...card, handle: 'ines_b', firstName: 'Inès' };
    component.restrictions = { muted: [leo], blocked: [ines] };
    fixture.detectChanges();
    expect(element.querySelector('[data-lift="muted:leo_m"]')).not.toBeNull();
    network.mute.and.returnValue(of({} as MemberPage));
    (element.querySelector('[data-lift="muted:leo_m"]') as HTMLButtonElement).click();
    expect(network.mute).toHaveBeenCalledWith('leo_m', false);
    expect(component.restrictions.muted).toEqual([]);
    network.block.and.returnValue(of({} as MemberPage));
    component.lift('blocked', ines);
    expect(network.block).toHaveBeenCalledWith('ines_b', false);
    expect(notifications.success).toHaveBeenCalledWith('network.page.unblockedDone');
    network.block.and.returnValue(throwError(() => new Error('down')));
    component.restrictions = { muted: [], blocked: [ines] };
    component.lift('blocked', ines);
    expect(component.restrictions.blocked.length).toBe(1);
    expect(notifications.error).toHaveBeenCalledWith('profile.network.saveError');
  });

  it('sends each kind of notification nowhere, to the app, or by email too', () => {
    const fixture = create(of(member));
    const component = fixture.componentInstance;
    fixture.detectChanges();
    const element: HTMLElement = fixture.nativeElement;
    expect(element.querySelector('[data-notice-channel="REPOST"] .mat-button-toggle-checked')?.textContent).toContain('Off');
    expect(component.channel('LIKE')).toBe('EMAIL');
    expect(component.channel('FOLLOW')).toBe('APP');
    network.saveNotificationSettings.and.returnValue(of({ off: ['REPOST', 'LIKE'], emailed: [] }));
    component.setChannel('LIKE', 'OFF');
    expect(network.saveNotificationSettings).toHaveBeenCalledWith(['REPOST', 'LIKE'], []);
    expect(component.noticesOff).toEqual(['REPOST', 'LIKE']);
    expect(component.noticesEmailed).toEqual([]);
    network.saveNotificationSettings.and.returnValue(of({ off: ['LIKE'], emailed: ['REPOST'] }));
    component.setChannel('REPOST', 'EMAIL');
    expect(network.saveNotificationSettings).toHaveBeenCalledWith(['LIKE'], ['REPOST']);
    network.saveNotificationSettings.and.returnValue(of({ off: [] } as unknown as NoticeSettings));
    component.setChannel('LIKE', 'APP');
    expect(network.saveNotificationSettings).toHaveBeenCalledWith([], ['REPOST']);
    expect(component.noticesEmailed).toEqual([]);
    network.saveNotificationSettings.and.returnValue(throwError(() => new Error('down')));
    component.setChannel('FOLLOW', 'OFF');
    expect(notifications.error).toHaveBeenCalledWith('profile.network.saveError');
  });

  it('shows or hides read receipts, who is typing and who is online, saying when it cannot', () => {
    const fixture = create(of(member));
    fixture.detectChanges();
    const element: HTMLElement = fixture.nativeElement;
    expect(element.querySelector('[data-messaging="readReceipts"] button')?.getAttribute('aria-checked')).toBe('true');
    expect(element.querySelector('[data-messaging="presence"] button')?.getAttribute('aria-checked')).toBe('true');
    messagesApi.saveMessaging.and.returnValue(of({ readReceipts: false, typing: true, presence: true }));
    (element.querySelector('[data-messaging="readReceipts"] button') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(messagesApi.saveMessaging).toHaveBeenCalledWith({ readReceipts: false });
    expect(fixture.componentInstance.messaging).toEqual({ readReceipts: false, typing: true, presence: true });
    messagesApi.saveMessaging.and.returnValue(throwError(() => new Error('down')));
    fixture.componentInstance.setMessaging('typing', false);
    expect(notifications.error).toHaveBeenCalledWith('profile.network.saveError');
    expect(fixture.componentInstance.messaging).toEqual({ readReceipts: false, typing: true, presence: true });
  });

  it('holds each messaging switch while it is saved, keeping it as saved when the answers come in another order', () => {
    const fixture = create(of(member));
    fixture.detectChanges();
    const element: HTMLElement = fixture.nativeElement;
    const button = (key: string) => element.querySelector(`[data-messaging="${key}"] button`) as HTMLButtonElement;
    const receipts = new Subject<MessagingSettings>();
    const typing = new Subject<MessagingSettings>();
    messagesApi.saveMessaging.and.returnValues(receipts, typing);

    fixture.componentInstance.setMessaging('readReceipts', false);
    fixture.componentInstance.setMessaging('typing', false);
    fixture.detectChanges();
    expect(button('readReceipts').disabled).toBeTrue();
    expect(button('presence').disabled).toBeFalse();
    typing.next({ readReceipts: false, typing: false, presence: true });
    // Read before typing changed.
    receipts.next({ readReceipts: false, typing: true, presence: true });
    receipts.complete();
    typing.complete();
    fixture.detectChanges();

    expect(fixture.componentInstance.messaging).toEqual(jasmine.objectContaining({ readReceipts: false, typing: false }));
    expect(button('readReceipts').disabled).toBeFalse();
  });

  it('writes the About section and lists the won missions, saying when it cannot be saved', () => {
    const fixture = create(of(member));
    fixture.detectChanges();
    const component = fixture.componentInstance;
    const element: HTMLElement = fixture.nativeElement;
    expect(component.aboutForm.getRawValue()).toEqual({ about: 'Architecte Java', showMissions: false });
    expect((element.querySelector('[data-network-about-save]') as HTMLButtonElement).disabled).toBeTrue();
    component.aboutForm.setValue({ about: 'Architecte Java, 12 ans', showMissions: true });
    component.aboutForm.markAsDirty();
    expect(component.hasUnsavedChanges()).toBeTrue();
    network.saveAbout.and.returnValue(of({ about: 'Architecte Java, 12 ans', showMissions: true }));
    component.saveAbout();
    expect(component.hasUnsavedChanges()).toBeFalse();
    expect(network.saveAbout).toHaveBeenCalledWith({ about: 'Architecte Java, 12 ans', showMissions: true });
    expect(notifications.success).toHaveBeenCalledWith('profile.network.aboutSaved');
    expect(component.aboutForm.pristine).toBeTrue();
    network.saveAbout.and.returnValue(of({ about: null, showMissions: false }));
    component.saveAbout();
    expect(component.aboutForm.controls.about.value).toBe('');
    network.saveAbout.and.returnValue(throwError(() => new Error('down')));
    component.saveAbout();
    expect(notifications.error).toHaveBeenCalledWith('profile.network.saveError');
    expect(component.isSavingAbout).toBeFalse();
    component.aboutForm.controls.about.setValue('x'.repeat(1001));
    component.saveAbout();
    expect(network.saveAbout).toHaveBeenCalledTimes(3);
  });

  it('leaves once confirmed, keeping the handle, and says when the membership cannot be read', () => {
    let fixture = create(of(member));
    const component = fixture.componentInstance;
    confirm.confirm.and.returnValue(of(false));
    component.leave();
    expect(network.leave).not.toHaveBeenCalled();
    confirm.confirm.and.returnValue(of(true));
    network.leave.and.returnValue(of(undefined));
    component.leave();
    expect(component.membership).toEqual({ ...member, joined: false, card: null });
    expect(notifications.success).toHaveBeenCalledWith('profile.network.left');
    network.leave.and.returnValue(throwError(() => new Error('down')));
    component.leave();
    expect(notifications.error).toHaveBeenCalledWith('profile.network.saveError');

    TestBed.resetTestingModule();
    fixture = create(throwError(() => new Error('down')));
    expect(notifications.error).toHaveBeenCalledWith('profile.network.loadError');
  });

  it('lists, resends, and cancels sent invitations and handles busy/error states across sections', () => {
    const inv1: SentInvitation = {
      id: 10, contactId: 100, contactName: 'Alice', companyName: 'ESN Co',
      invitedAt: '2026-11-01T10:00:00', resentAt: null, joinedAt: null, declined: false, canResend: true
    };
    const inv2: SentInvitation = { ...inv1, id: 11, contactId: 101, contactName: 'Bob' };
    const invitationsApi = jasmine.createSpyObj<NetworkInvitationsService>('NetworkInvitationsService', ['list', 'resend', 'cancel']);
    invitationsApi.list.and.returnValue(of([inv1, inv2]));

    network = jasmine.createSpyObj('NetworkService', ['membership', 'join', 'leave', 'handle', 'verify', 'restrictions', 'mute', 'block',
      'notificationSettings', 'saveNotificationSettings', 'followRequests', 'myAbout', 'saveAbout']);
    network.followRequests.and.returnValue(of([]));
    network.myAbout.and.returnValue(throwError(() => new Error('down')));
    network.notificationSettings.and.returnValue(throwError(() => new Error('down')));
    network.restrictions.and.returnValue(throwError(() => new Error('down')));
    network.membership.and.returnValue(of(member));
    network.handle.and.returnValue(of({ handle: 'x', available: true }));
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    confirm = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    messagesApi = jasmine.createSpyObj('NetworkMessagesService', ['messaging', 'saveMessaging']);
    messagesApi.messaging.and.returnValue(throwError(() => new Error('down')));
    TestBed.configureTestingModule({
      imports: [ProfileNetworkComponent, TranslateModule.forRoot()],
      providers: [provideRouter([]), { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: NetworkService, useValue: network },
        { provide: NetworkInvitationsService, useValue: invitationsApi },
        { provide: NotificationService, useValue: notifications },
        { provide: ConfirmDialogService, useValue: confirm },
        { provide: NetworkMessagesService, useValue: messagesApi }]
    });
    const fixture = TestBed.createComponent(ProfileNetworkComponent);
    fixture.detectChanges();
    const component = fixture.componentInstance;

    expect(component.messaging).toBeNull();
    expect(component.noticesOff).toBeNull();
    expect(component.restrictions).toBeNull();
    expect(component.sentInvitations).toEqual([inv1, inv2]);

    // setMessaging when messaging starts null (error then success)
    messagesApi.saveMessaging.and.returnValue(throwError(() => new Error('down')));
    component.setMessaging('presence', false);
    expect(component.messaging).toBeNull();
    messagesApi.saveMessaging.and.returnValue(of({ readReceipts: true, typing: true, presence: false }));
    component.setMessaging('presence', false);
    expect(component.messaging).toEqual({ readReceipts: true, typing: true, presence: false });

    // setChannel busy guard & save busy guard & AVAILABLE dated mode
    component.noticesOff = [];
    component.savingChannels.add('LIKE');
    component.setChannel('LIKE', 'OFF');
    expect(network.saveNotificationSettings).not.toHaveBeenCalled();
    component.form.controls.availability.setValue({ mode: 'AVAILABLE', date: '' });
    expect(component.dated).toBeTrue();
    component.isSaving = true;
    component.save();
    expect(network.join).not.toHaveBeenCalled();

    // Resend invitation: success, 429, generic error, and busy guard
    invitationsApi.resend.and.returnValue(of({ ...inv1, resentAt: '2026-12-15T10:00:00' }));
    component.resendInvitation(inv1);
    expect(notifications.success).toHaveBeenCalledWith('network.invite.resent');
    invitationsApi.resend.and.returnValue(throwError(() => new HttpErrorResponse({ status: 429 })));
    component.resendInvitation(inv1);
    expect(notifications.error).toHaveBeenCalledWith('network.invite.tooMany');
    invitationsApi.resend.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    component.resendInvitation(inv1);
    expect(notifications.error).toHaveBeenCalledWith('network.invite.error');
    component.busyInvitations.add(inv1.id);
    invitationsApi.resend.calls.reset();
    component.resendInvitation(inv1);
    expect(invitationsApi.resend).not.toHaveBeenCalled();
    component.busyInvitations.delete(inv1.id);

    // Cancel invitation: cancel dialog decline, error, success, and busy guard
    confirm.confirm.and.returnValue(of(false));
    component.cancelInvitation(inv2);
    expect(invitationsApi.cancel).not.toHaveBeenCalled();
    confirm.confirm.and.returnValue(of(true));

    invitationsApi.cancel.and.returnValue(throwError(() => new Error('down')));
    component.cancelInvitation(inv2);
    expect(notifications.error).toHaveBeenCalledWith('network.invite.error');
    invitationsApi.cancel.and.returnValue(of(undefined));
    component.cancelInvitation(inv2);
    expect(component.sentInvitations?.map(i => i.id)).toEqual([10]);
    expect(notifications.success).toHaveBeenCalledWith('network.invite.cancelled');
    component.busyInvitations.add(inv1.id);
    invitationsApi.cancel.calls.reset();
    component.cancelInvitation(inv1);
    expect(invitationsApi.cancel).not.toHaveBeenCalled();
    component.busyInvitations.delete(inv1.id);

    // Invitations list error falls back to empty list; resend/cancel when sentInvitations is null; null about & undefined emailed
    component.sentInvitations = null;
    invitationsApi.resend.and.returnValue(of(inv1));
    component.resendInvitation(inv1);
    expect(component.sentInvitations as SentInvitation[] | null).toEqual([]);

    component.sentInvitations = null;
    invitationsApi.cancel.and.returnValue(of(undefined));
    component.cancelInvitation(inv1);
    expect(component.sentInvitations as SentInvitation[] | null).toEqual([]);

    component.sentInvitations = null;
    (component as unknown as { aboutLoaded: boolean }).aboutLoaded = false;
    component.noticesOff = null;
    network.myAbout.and.returnValue(of({ about: null, showMissions: false }));
    network.notificationSettings.and.returnValue(of({ off: [], emailed: undefined as unknown as [] }));
    invitationsApi.list.and.returnValue(throwError(() => new Error('down')));
    component.load();
    expect(component.sentInvitations as SentInvitation[] | null).toEqual([]);
    expect(component.aboutForm.controls.about.value).toBe('');

    const inv = { id: 77, contactId: 1, contactName: 'Ana', companyName: null, invitedAt: '2026-01-01', resentAt: null, joinedAt: null, declined: false, canResend: true, version: 3 };
    invitationsApi.resend.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    invitationsApi.list.and.returnValue(of([{ ...inv, version: 4 }]));
    component.resendInvitation(inv);
    expect(invitationsApi.resend).toHaveBeenCalledWith(77, 3);
    expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile');
    expect((component.sentInvitations as SentInvitation[] | null)?.[0]?.version).toBe(4);

    // save() 409 'changed meanwhile' reloads cleanly instead of flagging handle as taken
    component.isSaving = false;
    component.membership = { ...member, version: 5 };
    component.form.controls.handle.setValue('camille_dev');
    network.join.and.returnValue(throwError(() => new HttpErrorResponse({
      status: 409,
      error: { message: 'This record was changed meanwhile' }
    })));
    component.save();
    expect(network.join).toHaveBeenCalledWith('camille_dev', jasmine.any(Object), jasmine.any(Object), 5);
    expect(component.form.controls.handle.errors).toBeNull();
    expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile');

    // setChannel & setMessaging 409 trigger recordChangedMeanwhile + reload
    component.noticesOff = [];
    component.savingChannels.clear();
    network.saveNotificationSettings.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    component.setChannel('LIKE', 'OFF');
    expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile');

    messagesApi.saveMessaging.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    component.setMessaging('typing', false);
    expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile');
  });
});
