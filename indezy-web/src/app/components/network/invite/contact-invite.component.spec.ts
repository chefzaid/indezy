import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { TestBed } from '@angular/core/testing';
import { HttpErrorResponse, provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { provideRouter } from '@angular/router';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';

import { ContactStanding, SentInvitation } from '../../../models';
import { CapabilitiesService } from '../../../services/admin/capabilities.service';
import { NetworkInvitationsService } from '../../../services/network/network-invitations.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import en from '../../../../assets/i18n/en.json';
import { ContactInviteComponent } from './contact-invite.component';

describe('ContactInviteComponent', () => {
  let invitations: jasmine.SpyObj<NetworkInvitationsService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  let confirm: jasmine.SpyObj<ConfirmDialogService>;
  const standing = (kind: ContactStanding['standing'], changes: Partial<ContactStanding> = {}): ContactStanding =>
    ({ standing: kind, invitedAt: null, handle: null, ...changes });

  function create(found = of(standing('INVITABLE')), network = true) {
    invitations = jasmine.createSpyObj('NetworkInvitationsService', ['standing', 'invite', 'resend', 'cancel']);
    invitations.standing.and.returnValue(found);
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    confirm = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    TestBed.configureTestingModule({ imports: [ContactInviteComponent, TranslateModule.forRoot()],
      providers: [provideRouter([]), { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: NetworkInvitationsService, useValue: invitations }, { provide: NotificationService, useValue: notifications },
        { provide: ConfirmDialogService, useValue: confirm },
        { provide: CapabilitiesService, useValue: { snapshot: () => ({ admin: false, features: { SOCIAL_NETWORK: network } }) } }] });
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('en', en);
    translate.use('en');
    const fixture = TestBed.createComponent(ContactInviteComponent);
    fixture.componentRef.setInput('contactId', 7);
    fixture.componentRef.setInput('name', 'Carol Test');
    fixture.detectChanges();
    return fixture;
  }

  it('invites an invitable contact once confirmed, then says when', () => {
    const fixture = create();
    const element: HTMLElement = fixture.nativeElement;
    expect(invitations.standing).toHaveBeenCalledWith(7);
    confirm.confirm.and.returnValue(of(false));
    (element.querySelector('[data-contact-invite-button]') as HTMLButtonElement).click();
    expect(invitations.invite).not.toHaveBeenCalled();
    confirm.confirm.and.returnValue(of(true));
    invitations.invite.and.returnValue(of(standing('INVITED', { invitedAt: '2026-11-20T10:00:00' })));
    fixture.componentInstance.invite();
    fixture.detectChanges();
    expect(invitations.invite).toHaveBeenCalledWith(7);
    expect(notifications.success).toHaveBeenCalledWith('network.invite.sent', undefined, { name: 'Carol Test' });
    expect(element.querySelector('[data-contact-invited]')?.textContent).toContain('Invited to the network on');
    invitations.invite.and.returnValue(throwError(() => new HttpErrorResponse({ status: 429 })));
    fixture.componentInstance.invite();
    expect(notifications.error).toHaveBeenCalledWith('network.invite.tooMany');

    invitations.invite.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    fixture.componentInstance.invite();
    expect(notifications.error).toHaveBeenCalledWith('network.invite.error');
  });

  it('resends and cancels a pending invitation, handling rate limits and errors', () => {
    const fixture = create(of(standing('INVITED', { invitedAt: '2026-11-20T10:00:00', invitationId: 55 })));
    const comp = fixture.componentInstance;

    invitations.resend.and.returnValue(of({ id: 55, invitedAt: '2026-11-20T10:00:00', resentAt: '2026-11-22T12:00:00' } as SentInvitation));
    comp.resend(55);
    expect(comp.standing?.invitedAt).toBe('2026-11-22T12:00:00');
    expect(notifications.success).toHaveBeenCalledWith('network.invite.resent');

    invitations.resend.and.returnValue(of({ id: 55, invitedAt: '2026-11-21T10:00:00', resentAt: null } as SentInvitation));
    comp.resend(55);
    expect(comp.standing?.invitedAt).toBe('2026-11-21T10:00:00');

    invitations.resend.and.returnValue(throwError(() => new HttpErrorResponse({ status: 429 })));
    comp.resend(55);
    expect(notifications.error).toHaveBeenCalledWith('network.invite.tooMany');

    invitations.resend.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    comp.resend(55);
    expect(notifications.error).toHaveBeenCalledWith('network.invite.error');

    confirm.confirm.and.returnValue(of(false));
    comp.cancel(55);
    expect(invitations.cancel).not.toHaveBeenCalled();
    confirm.confirm.and.returnValue(of(true));

    invitations.cancel.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    comp.cancel(55);
    expect(notifications.error).toHaveBeenCalledWith('network.invite.error');

    invitations.cancel.and.returnValue(of(undefined));
    comp.cancel(55);
    expect(comp.standing?.standing).toBe('INVITABLE');
    expect(notifications.success).toHaveBeenCalledWith('network.invite.cancelled');
  });

  it('links a member\'s page, says who declined, and shows nothing without an address or the network', () => {
    let element: HTMLElement = create(of(standing('MEMBER', { handle: 'carol_t' }))).nativeElement;
    expect(element.querySelector('[data-contact-member]')?.getAttribute('href')).toBe('/m/carol_t');
    TestBed.resetTestingModule();
    element = create(of(standing('DECLINED'))).nativeElement;
    expect(element.querySelector('[data-contact-declined]')).not.toBeNull();
    TestBed.resetTestingModule();
    element = create(of(standing('NO_EMAIL'))).nativeElement;
    expect(element.querySelector('[data-contact-invite]')).toBeNull();
    TestBed.resetTestingModule();
    element = create(throwError(() => new HttpErrorResponse({ status: 409 }))).nativeElement;
    expect(element.querySelector('[data-contact-invite]')).toBeNull();
    TestBed.resetTestingModule();
    create(of(standing('INVITABLE')), false);
    expect(invitations.standing).not.toHaveBeenCalled();
  });

  it('forwards invitationVersion on resend and reloads on 409', () => {
    const fixture = create(of(standing('INVITED', { invitationId: 55, invitationVersion: 2 })));
    const component = fixture.componentInstance;
    invitations.resend.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    invitations.standing.and.returnValue(of(standing('INVITED', { invitationId: 55, invitationVersion: 3 })));
    component.resend(55);
    expect(invitations.resend).toHaveBeenCalledWith(55, 2);
    expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile');
    expect(component.standing?.invitationVersion).toBe(3);
  });
});

describe('NetworkInvitationsService', () => {
  it('reads a contact\'s standing silently, invites, and reads or declines from the link', () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const service = TestBed.inject(NetworkInvitationsService);
    const http = TestBed.inject(HttpTestingController);
    const at = (method: string, path: string) => http.expectOne(call => call.method === method && call.url.endsWith(path));
    service.standing(7).subscribe();
    at('GET', '/network/invitations/contacts/7');
    service.invite(7).subscribe();
    at('POST', '/network/invitations/contacts/7');
    // The link's token goes in a header, never in the URL.
    service.read('a/b').subscribe();
    expect(at('GET', '/public/network-invitations').request.headers.get('X-Invitation-Token')).toBe('a/b');
    service.decline('tok').subscribe();
    expect(at('POST', '/public/network-invitations/decline').request.headers.get('X-Invitation-Token')).toBe('tok');
    http.verify();
  });
});
