import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { MatSlideToggleChange } from '@angular/material/slide-toggle';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';

import { MessagingSettings, NetworkMembership, PageViews } from '../../../models';
import { UserNotificationSettings } from '../../../models/user-management.models';
import { CapabilitiesService, DEFAULT_CAPABILITIES } from '../../../services/admin/capabilities.service';
import { NetworkMessagesService } from '../../../services/network/network-messages.service';
import { NetworkService } from '../../../services/network/network.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { UserManagementService } from '../../../services/user-management/user-management.service';
import en from '../../../../assets/i18n/en.json';
import { ProfilePrivacyComponent, ProfileTab } from './profile-privacy.component';

describe('ProfilePrivacyComponent', () => {
  let network: jasmine.SpyObj<NetworkService>;
  let messages: jasmine.SpyObj<NetworkMessagesService>;
  let users: jasmine.SpyObj<UserManagementService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  const membership = (changes: Partial<NetworkMembership> = {}): NetworkMembership => ({ joined: true, handle: 'camille', fields: {} as never,
    availability: {} as never, card: null, privateCard: false, esnSuggestions: false, ...changes });
  const messaging: MessagingSettings = { readReceipts: true, typing: true, presence: false, requests: true };
  const emails: UserNotificationSettings = { weeklyReports: true, weeklyDigestSections: [], bookingEmails: false, newOffersBadge: true,
    messageEmails: true, emailsAvailable: true };

  function create(joined = true, networkOn = true) {
    network = jasmine.createSpyObj('NetworkService', ['membership', 'pageViews', 'setContactSuggestions', 'setEsnSuggestions', 'setPrivate',
      'setPrivateViewing']);
    network.membership.and.returnValue(of(membership({ joined })));
    network.pageViews.and.returnValue(of({ privateViewing: false } as PageViews));
    messages = jasmine.createSpyObj('NetworkMessagesService', ['messaging', 'saveMessaging']);
    messages.messaging.and.returnValue(of(messaging));
    users = jasmine.createSpyObj('UserManagementService', ['getNotificationSettings', 'updateNotificationSettings', 'getUserPreferences',
      'updateUserPreferences']);
    users.getNotificationSettings.and.returnValue(of(emails));
    users.getUserPreferences.and.returnValue(of({ theme: 'auto', language: 'en', inactivityDays: 14, shareRates: false }));
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    TestBed.configureTestingModule({ imports: [ProfilePrivacyComponent, TranslateModule.forRoot()],
      providers: [provideRouter([]), { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } }, { provide: NetworkService, useValue: network },
        { provide: NetworkMessagesService, useValue: messages }, { provide: UserManagementService, useValue: users },
        { provide: NotificationService, useValue: notifications },
        { provide: CapabilitiesService, useValue: { snapshot: () => ({ admin: false, features: { ...DEFAULT_CAPABILITIES.features, SOCIAL_NETWORK: networkOn } }) } }] });
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('en', en);
    translate.use('en');
    const fixture = TestBed.createComponent(ProfilePrivacyComponent);
    fixture.detectChanges();
    return fixture;
  }

  const toggle = (element: HTMLElement, key: string) => element.querySelector(`[data-privacy-switch="${key}"] button[role="switch"]`) as HTMLButtonElement;

  it('gathers every switch, as each is saved, contact suggestions on by default', () => {
    const element: HTMLElement = create().nativeElement;
    for (const key of ['contactSuggestions', 'esnSuggestions', 'privateCard', 'shareRates', 'shareEsnRecords', 'privateViewing', 'requests', 'readReceipts', 'typing',
      'presence', 'weeklyReports', 'messageEmails', 'bookingEmails']) {
      expect(element.querySelector(`[data-privacy-switch="${key}"]`)).withContext(key).not.toBeNull();
    }
    expect(toggle(element, 'contactSuggestions').getAttribute('aria-checked')).toBe('true');
    expect(toggle(element, 'esnSuggestions').getAttribute('aria-checked')).toBe('false');
    // The ESN scorecards count the member's records unless turned off.
    expect(toggle(element, 'shareEsnRecords').getAttribute('aria-checked')).toBe('true');
    expect(toggle(element, 'presence').getAttribute('aria-checked')).toBe('false');
    expect(toggle(element, 'bookingEmails').getAttribute('aria-checked')).toBe('false');
    expect(element.querySelector('[data-privacy-switch="contactSuggestions"]')?.textContent).toContain('Suggestions by my contacts');
  });

  it('saves each switch where it belongs, and puts it back when it fails', () => {
    const fixture = create();
    const element: HTMLElement = fixture.nativeElement;
    network.setContactSuggestions.and.returnValue(of(membership({ contactSuggestions: false })));
    toggle(element, 'contactSuggestions').click();
    fixture.detectChanges();
    expect(network.setContactSuggestions).toHaveBeenCalledWith(false);
    expect(toggle(element, 'contactSuggestions').getAttribute('aria-checked')).toBe('false');
    expect(notifications.success).toHaveBeenCalledWith('profile.privacy.saved');
    messages.saveMessaging.and.returnValue(of({ ...messaging, presence: true }));
    toggle(element, 'presence').click();
    expect(messages.saveMessaging).toHaveBeenCalledWith({ presence: true });
    users.updateUserPreferences.and.returnValue(of({ theme: 'auto', language: 'en', inactivityDays: 14, shareRates: true }));
    toggle(element, 'shareRates').click();
    fixture.detectChanges();
    expect(users.updateUserPreferences).toHaveBeenCalledWith({ shareRates: true });
    expect(toggle(element, 'shareRates').getAttribute('aria-checked')).toBe('true');
    users.updateUserPreferences.and.returnValue(of({ theme: 'auto', language: 'en', inactivityDays: 14, shareEsnRecords: false }));
    toggle(element, 'shareEsnRecords').click();
    expect(users.updateUserPreferences).toHaveBeenCalledWith({ shareEsnRecords: false });
    network.setPrivateViewing.and.returnValue(of({ privateViewing: true } as PageViews));
    toggle(element, 'privateViewing').click();
    expect(network.setPrivateViewing).toHaveBeenCalledWith(true);
    users.updateNotificationSettings.and.returnValue(throwError(() => new Error('down')));
    toggle(element, 'weeklyReports').click();
    fixture.detectChanges();
    expect(users.updateNotificationSettings).toHaveBeenCalledWith({ weeklyReports: false });
    expect(notifications.error).toHaveBeenCalledWith('profile.privacy.saveError');
    expect(toggle(element, 'weeklyReports').getAttribute('aria-checked')).toBe('true');
  });

  it('leads to the tab of the settings that are not switches', () => {
    const fixture = create();
    const opened: ProfileTab[] = [];
    fixture.componentInstance.open.subscribe(tab => opened.push(tab));
    (fixture.nativeElement.querySelector('[data-privacy-elsewhere="contactRetention"] button') as HTMLButtonElement).click();
    (fixture.nativeElement.querySelector('[data-privacy-elsewhere="cardFields"] button') as HTMLButtonElement).click();
    (fixture.nativeElement.querySelector('[data-privacy-elsewhere="exportDelete"] button') as HTMLButtonElement).click();
    expect(opened).toEqual(['preferences', 'network', 'account']);
  });

  it('says the network\'s settings do not apply outside it, and leaves them out while it is off', () => {
    let element: HTMLElement = create(false).nativeElement;
    expect(element.querySelector('[data-privacy-not-member]')).not.toBeNull();
    expect(element.querySelector('[data-privacy-switch="contactSuggestions"]')).toBeNull();
    TestBed.resetTestingModule();
    element = create(true, false).nativeElement;
    expect(network.membership).not.toHaveBeenCalled();
    expect(element.querySelector('[data-privacy-switch="messageEmails"]')).toBeNull();
    expect(element.querySelector('[data-privacy-switch="weeklyReports"]')).not.toBeNull();
  });

  it('saves esnSuggestions and privateCard switches and sets loadFailed when any initial fetch fails', () => {
    const fixture = create();
    const element: HTMLElement = fixture.nativeElement;
    network.setEsnSuggestions.and.returnValue(of(membership({ esnSuggestions: true })));
    toggle(element, 'esnSuggestions').click();
    expect(network.setEsnSuggestions).toHaveBeenCalledWith(true);

    network.setPrivate.and.returnValue(of(membership({ privateCard: true })));
    toggle(element, 'privateCard').click();
    expect(network.setPrivate).toHaveBeenCalledWith(true);

    messages.saveMessaging.and.returnValue(of({ ...messaging, requests: false, readReceipts: false, typing: false }));
    toggle(element, 'requests').click();
    toggle(element, 'readReceipts').click();
    toggle(element, 'typing').click();
    expect(messages.saveMessaging).toHaveBeenCalledWith({ requests: false });
    expect(messages.saveMessaging).toHaveBeenCalledWith({ readReceipts: false });
    expect(messages.saveMessaging).toHaveBeenCalledWith({ typing: false });

    users.getNotificationSettings.and.returnValue(throwError(() => new Error('down')));
    users.getUserPreferences.and.returnValue(throwError(() => new Error('down')));
    network.membership.and.returnValue(throwError(() => new Error('down')));
    fixture.componentInstance.load();
    expect(fixture.componentInstance.loadFailed).toBeTrue();

    network.membership.and.returnValue(of(membership({ joined: true })));
    messages.messaging.and.returnValue(throwError(() => new Error('down')));
    network.pageViews.and.returnValue(throwError(() => new Error('down')));
    fixture.componentInstance.load();
    expect(fixture.componentInstance.loadFailed).toBeTrue();
  });

  it('passes shared NetworkMember @Version on privacy switches and reloads on 409', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    component.membership = membership({ joined: true, version: 8 });
    network.setContactSuggestions.and.returnValue(of(membership({ joined: true, contactSuggestions: false, version: 9 })));
    network.setEsnSuggestions.and.returnValue(of(membership({ joined: true, esnSuggestions: true, version: 10 })));
    network.setPrivateViewing.and.returnValue(of({ viewers: 0, viewsThisWeek: 0, named: [], anonymous: 0, privateViewing: true, version: 11 }));
    messages.saveMessaging.and.returnValue(of({ ...messaging, typing: false, version: 12 }));

    const source = { checked: false } as unknown as MatSlideToggleChange['source'];
    component.set('contactSuggestions', { checked: false, source });
    expect(network.setContactSuggestions).toHaveBeenCalledWith(false, 8);
    component.set('esnSuggestions', { checked: true, source });
    expect(network.setEsnSuggestions).toHaveBeenCalledWith(true, 9);
    component.set('privateViewing', { checked: true, source });
    expect(network.setPrivateViewing).toHaveBeenCalledWith(true, 10);
    component.set('typing', { checked: false, source });
    expect(messages.saveMessaging).toHaveBeenCalledWith({ typing: false, version: 10 });
  });
});
