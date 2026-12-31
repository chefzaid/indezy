import { HttpErrorResponse } from '@angular/common/http';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { MatSlideToggleChange } from '@angular/material/slide-toggle';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { Subject, of, throwError } from 'rxjs';

import en from '../../../../assets/i18n/en.json';
import { NotificationService } from '../../../services/notification/notification.service';
import { PushEvent, WebPushService } from '../../../services/push/web-push.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { PushToggleComponent } from './push-toggle.component';

describe('PushToggleComponent', () => {
  let push: jasmine.SpyObj<WebPushService> & { supported: boolean };
  let notifications: jasmine.SpyObj<NotificationService>;
  let confirm: jasmine.SpyObj<ConfirmDialogService>;

  function create(supported = true, key: string | null | 'unreadable' = 'BKey', subscribed = false,
    eventsRead = true): ComponentFixture<PushToggleComponent> {
    push = Object.assign(jasmine.createSpyObj('WebPushService', ['key', 'enable', 'disable', 'events', 'setEvents']), { supported,
      subscribed$: of(subscribed) });
    push.events.and.returnValue(eventsRead ? of({ NETWORK: true, MESSAGES: true, INTERVIEWS: true, FOLLOW_UPS: true, OFFERS: true,
      BOOKINGS: true, ACTIVITY_REPORTS: true, INVOICES: true }) :
      throwError(() => new Error('down')));
    push.key.and.returnValue(key === 'unreadable' ? throwError(() => new Error('down')) : of(key));
    push.enable.and.resolveTo();
    push.disable.and.resolveTo();
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    confirm = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    confirm.confirm.and.returnValue(of(true));
    TestBed.configureTestingModule({
      imports: [PushToggleComponent, TranslateModule.forRoot()],
      providers: [{ provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } }, { provide: WebPushService, useValue: push },
        { provide: NotificationService, useValue: notifications }, { provide: ConfirmDialogService, useValue: confirm }]
    });
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('en', en);
    translate.use('en');
    const fixture = TestBed.createComponent(PushToggleComponent);
    fixture.detectChanges();
    return fixture;
  }

  it('follows the browser\'s subscription while shown only', () => {
    const fixture = create();
    const subscription = new Subject<boolean>();
    Object.defineProperty(push, 'subscribed$', { value: subscription });
    fixture.componentInstance.ngOnInit();
    subscription.next(true);
    expect(fixture.componentInstance.on).toBeTrue();
    fixture.destroy();
    expect(subscription.observed).toBeFalse();
  });

  const change = (checked: boolean) => ({ checked, source: { checked } }) as unknown as MatSlideToggleChange;

  it('turns push on and off in this browser with the server\'s key', async () => {
    const component = create().componentInstance;
    await component.toggle(change(true));
    expect(push.enable).toHaveBeenCalledWith('BKey');
    expect(component.on).toBeTrue();
    expect(notifications.success).toHaveBeenCalledWith('profile.push.enabled');
    await component.toggle(change(false));
    expect(push.disable).toHaveBeenCalled();
    expect(component.on).toBeFalse();
  });

  it('puts the switch back when the browser refuses', async () => {
    const component = create().componentInstance;
    push.enable.and.rejectWith(new Error('denied'));
    const event = change(true);
    await component.toggle(event);
    expect(event.source.checked).toBeFalse();
    expect(notifications.error).toHaveBeenCalledWith('profile.push.error');
    expect(component.saving).toBeFalse();
  });

  it('says push is on in as many browsers as an account keeps when the server refuses one more', async () => {
    const component = create().componentInstance;
    push.enable.and.rejectWith(new HttpErrorResponse({ status: 409 }));
    const event = change(true);
    await component.toggle(event);
    expect(event.source.checked).toBeFalse();
    expect(notifications.error).toHaveBeenCalledWith('profile.push.tooMany');
  });

  it('says why push is not available: the browser or the server', () => {
    const browser = create(false);
    expect(browser.nativeElement.querySelector('[data-push-unavailable="browser"]')).not.toBeNull();
    expect(push.key).not.toHaveBeenCalled();
    TestBed.resetTestingModule();
    const server = create(true, null);
    expect(server.nativeElement.querySelector('[data-push-unavailable="server"]')).not.toBeNull();
    expect(server.componentInstance.publicKey).toBeNull();
  });

  it('turns each pushed event on or off for the account once push is on, put back when it cannot be', () => {
    const fixture = create(true, 'BKey', true);
    const element = fixture.nativeElement as HTMLElement;
    expect(element.querySelectorAll('[data-push-event]').length).toBe(8);
    expect(element.querySelector('[data-push-event="FOLLOW_UPS"]')!.textContent).toContain('follow-ups due');
    push.setEvents.and.returnValue(of({ NETWORK: true, MESSAGES: false, INTERVIEWS: true, FOLLOW_UPS: true, OFFERS: true,
      BOOKINGS: true, ACTIVITY_REPORTS: true, INVOICES: true }));
    const checkbox = { checked: false, source: { checked: false } } as unknown as import('@angular/material/checkbox').MatCheckboxChange;
    fixture.componentInstance.setEvent('MESSAGES', checkbox);
    expect(push.setEvents).toHaveBeenCalledWith({ MESSAGES: false });
    expect(fixture.componentInstance.events?.MESSAGES).toBeFalse();
    push.setEvents.and.returnValue(throwError(() => new Error('down')));
    fixture.componentInstance.setEvent('NETWORK', checkbox);
    expect(checkbox.source.checked).toBeTrue();
    expect(notifications.error).toHaveBeenCalledWith('profile.push.error');

    fixture.componentInstance.events = null;
    push.setEvents.and.returnValue(of({ NETWORK: true, MESSAGES: false, INTERVIEWS: true, FOLLOW_UPS: true, OFFERS: true,
      BOOKINGS: true, ACTIVITY_REPORTS: true, INVOICES: true }));
    fixture.componentInstance.setEvent('MESSAGES', checkbox);
    expect((fixture.componentInstance.events as Record<PushEvent, boolean> | null)?.MESSAGES).toBeFalse();
  });

  it('holds each event while it is saved, keeping it as saved when the answers come in another order', () => {
    const fixture = create(true, 'BKey', true);
    const component = fixture.componentInstance;
    const messages = new Subject<Record<PushEvent, boolean>>();
    const offers = new Subject<Record<PushEvent, boolean>>();
    push.setEvents.and.returnValues(messages, offers);
    const off = () => ({ checked: false, source: { checked: false } }) as unknown as import('@angular/material/checkbox').MatCheckboxChange;

    let mutated = 0;
    component.userMutated.subscribe(() => mutated++);
    component.setEvent('MESSAGES', off());
    component.setEvent('OFFERS', off());
    fixture.detectChanges();
    const box = (event: string) => fixture.nativeElement.querySelector(`[data-push-event="${event}"] input`) as HTMLInputElement;
    expect(box('MESSAGES').disabled).toBeTrue();
    expect(box('NETWORK').disabled).toBeFalse();
    offers.next({ NETWORK: true, MESSAGES: false, INTERVIEWS: true, FOLLOW_UPS: true, OFFERS: false, BOOKINGS: true, ACTIVITY_REPORTS: true, INVOICES: true });
    // Read before the offers changed.
    messages.next({ NETWORK: true, MESSAGES: false, INTERVIEWS: true, FOLLOW_UPS: true, OFFERS: true, BOOKINGS: true, ACTIVITY_REPORTS: true, INVOICES: true });
    messages.complete();
    offers.complete();
    fixture.detectChanges();

    expect(component.events).toEqual(jasmine.objectContaining({ MESSAGES: false, OFFERS: false }));
    expect(box('MESSAGES').disabled).toBeFalse();
    expect(mutated).toBe(2);
  });

  it('hides the events while push is off in this browser', () => {
    const fixture = create();
    expect((fixture.nativeElement as HTMLElement).querySelector('[data-push-events]')).toBeNull();
  });

  it('says push is unavailable when the server\'s key cannot be read, leaving the switch off', async () => {
    const fixture = create(true, 'unreadable');
    expect(fixture.nativeElement.querySelector('[data-push-unavailable="server"]')).not.toBeNull();
    const event = change(true);
    await fixture.componentInstance.toggle(event);
    expect(event.source.checked).toBeFalse();
    expect(push.enable).not.toHaveBeenCalled();
  });

  it('says the browser blocks notifications, at once and after a refusal, and keeps the events unread when they cannot be', async () => {
    const permission = spyOnProperty(Notification, 'permission', 'get').and.returnValue('denied');
    const blocked = create();
    expect(blocked.componentInstance.unavailable).toBe('denied');
    TestBed.resetTestingModule();

    permission.and.returnValue('default');
    const component = create().componentInstance;
    expect(component.unavailable).toBeNull();
    permission.and.returnValue('denied');
    push.enable.and.rejectWith(new Error('denied'));
    await component.toggle(change(true));
    expect(component.unavailable).toBe('denied');
    TestBed.resetTestingModule();

    permission.and.returnValue('default');
    const unread = create(true, 'BKey', true, false);
    expect(unread.componentInstance.events).toBeNull();
    expect((unread.nativeElement as HTMLElement).querySelector('[data-push-event]')).toBeNull();
  });

  it('lists and revokes registered devices and sends a test notification with concurrency guards', () => {
    const fixture = create(true, 'BKey', true);
    const component = fixture.componentInstance;
    const device = { id: 10, userAgent: 'Chrome', createdAt: '2026-12-01T10:00:00Z', lastUsedAt: null } as unknown as import('../../../services/push/web-push.service').PushDevice;
    push.subscriptions = jasmine.createSpy('subscriptions').and.returnValue(of([device]));
    push.removeSubscription = jasmine.createSpy('removeSubscription').and.returnValue(of(undefined));
    push.sendTest = jasmine.createSpy('sendTest').and.returnValue(of(undefined));

    component['loadDevices']();
    expect(component.devices).toEqual([device]);

    // Concurrency guard and cancel path on removeDevice & success / error paths
    component.removingDevices.add(10);
    component.removeDevice(device);
    expect(push.removeSubscription).not.toHaveBeenCalled();
    component.removingDevices.delete(10);

    confirm.confirm.and.returnValue(of(false));
    component.removeDevice(device);
    expect(push.removeSubscription).not.toHaveBeenCalled();
    confirm.confirm.and.returnValue(of(true));

    component.removeDevice(device);
    expect(component.devices).toEqual([]);
    expect(notifications.success).toHaveBeenCalledWith('profile.push.deviceRemoved');

    push.removeSubscription = jasmine.createSpy('removeSubscription').and.returnValue(throwError(() => new Error('down')));
    component.removeDevice(device);
    expect(notifications.error).toHaveBeenCalledWith('profile.push.error');

    // sendTest concurrency guard, success & error
    component.testing = true;
    component.sendTest();
    expect(push.sendTest).not.toHaveBeenCalled();
    component.testing = false;
    component.sendTest();
    expect(notifications.success).toHaveBeenCalledWith('profile.push.testSent');

    push.sendTest = jasmine.createSpy('sendTest').and.returnValue(throwError(() => new Error('down')));
    component.sendTest();
    expect(notifications.error).toHaveBeenCalledWith('profile.push.testError');

    // loadDevices error is silently ignored
    push.subscriptions = jasmine.createSpy('subscriptions').and.returnValue(throwError(() => new Error('down')));
    expect(() => component['loadDevices']()).not.toThrow();
  });
});

