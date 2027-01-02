import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { MatSlideToggle, MatSlideToggleChange } from '@angular/material/slide-toggle';
import { MatCheckbox, MatCheckboxChange } from '@angular/material/checkbox';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { Subject, of, throwError } from 'rxjs';

import { DIGEST_SECTIONS, UserNotificationSettings } from '../../../models/user-management.models';
import { NetworkService, NoticeSettings } from '../../../services/network/network.service';
import { UserManagementService } from '../../../services/user-management/user-management.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { OfferAlertsService } from '../../../services/offer/offer-alerts.service';
import { CapabilitiesService, DEFAULT_CAPABILITIES } from '../../../services/admin/capabilities.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { ProfileNotificationsComponent } from './profile-notifications.component';
import en from '../../../../assets/i18n/en.json';

describe('ProfileNotificationsComponent', () => {
  let users: jasmine.SpyObj<UserManagementService>;
  let networkService: jasmine.SpyObj<NetworkService>;
  let confirm: jasmine.SpyObj<ConfirmDialogService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  let alerts: jasmine.SpyObj<OfferAlertsService>;
  const settings: UserNotificationSettings = { weeklyReports: false, weeklyDigestSections: [...DIGEST_SECTIONS], bookingEmails: true, messageEmails: true,
    newOffersBadge: true, emailsAvailable: true };

  function create(read = of(settings)): ComponentFixture<ProfileNotificationsComponent> {
    users.getNotificationSettings.and.returnValue(read);
    TestBed.configureTestingModule({
      imports: [ProfileNotificationsComponent, TranslateModule.forRoot()],
      providers: [
        provideRouter([]),
        { provide: UserManagementService, useValue: users },
        { provide: NetworkService, useValue: networkService },
        { provide: ConfirmDialogService, useValue: confirm },
        { provide: NotificationService, useValue: notifications },
        { provide: OfferAlertsService, useValue: alerts }
      ]
    });
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('en', en);
    translate.use('en');
    const fixture = TestBed.createComponent(ProfileNotificationsComponent);
    fixture.detectChanges();
    return fixture;
  }

  const change = (checked: boolean): MatSlideToggleChange => ({ checked, source: { checked } as MatSlideToggle });

  beforeEach(() => {
    users = jasmine.createSpyObj('UserManagementService', ['getNotificationSettings', 'updateNotificationSettings', 'sendTestDigest', 'unsubscribeAllEmails']);
    networkService = jasmine.createSpyObj('NetworkService', ['notificationSettings', 'saveNotificationSettings']);
    networkService.notificationSettings.and.returnValue(of({ off: ['LIKE'], emailed: ['FOLLOW'] }));
    confirm = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    alerts = jasmine.createSpyObj('OfferAlertsService', ['start', 'stop']);
  });

  it('shows the switches that do something, and says when emails cannot be sent', () => {
    const fixture = create(of({ ...settings, emailsAvailable: false }));
    const element: HTMLElement = fixture.nativeElement;

    expect(element.querySelectorAll('[data-switch]').length).toBe(4);
    expect(element.querySelector('[data-digest-sections]')).toBeNull();
    expect(element.querySelector('a[href="/calendar"]')).not.toBeNull();
    expect(element.textContent).toContain('Email me a weekly digest');
    expect(element.querySelector('[data-emails-unavailable]')).not.toBeNull();
    expect(element.querySelector('a[href="/offers"]')).not.toBeNull();
  });

  it('turns the weekly digest on at once', () => {
    const component = create().componentInstance;
    users.updateNotificationSettings.and.returnValue(of({ ...settings, weeklyReports: true }));

    component.changed('weeklyReports', change(true));

    expect(users.updateNotificationSettings).toHaveBeenCalledWith({ weeklyReports: true });
    expect(component.settings?.weeklyReports).toBeTrue();
    expect(alerts.start).not.toHaveBeenCalled();
    expect(alerts.stop).not.toHaveBeenCalled();
    expect(notifications.success).toHaveBeenCalledWith('profile.notificationsUpdated');
  });

  it('takes the badge off the menu and puts it back', () => {
    const component = create().componentInstance;
    users.updateNotificationSettings.and.returnValue(of({ ...settings, newOffersBadge: false }));
    component.changed('newOffersBadge', change(false));
    expect(alerts.stop).toHaveBeenCalled();

    users.updateNotificationSettings.and.returnValue(of(settings));
    component.changed('newOffersBadge', change(true));
    expect(alerts.start).toHaveBeenCalled();
  });

  it('puts the switch back when it cannot be saved, and says when the settings cannot be read', () => {
    const component = create().componentInstance;
    users.updateNotificationSettings.and.returnValue(throwError(() => new Error('500')));
    const failed = change(true);

    component.changed('weeklyReports', failed);

    expect(failed.source.checked).toBeFalse();
    expect(component.settings).toEqual(settings);
    expect(notifications.error).toHaveBeenCalledWith('profile.errors.updatingNotifications');

    TestBed.resetTestingModule();
    create(throwError(() => new Error('500')));
    expect(notifications.error).toHaveBeenCalledWith('profile.errors.loadingNotifications');
  });

  it('keeps or leaves out the digest\'s sections, the last one staying', () => {
    const fixture = create(of({ ...settings, weeklyReports: true, weeklyDigestSections: ['PIPELINE', 'OFFERS'] }));
    const element: HTMLElement = fixture.nativeElement;
    const box = (section: string): HTMLInputElement => element.querySelector(`[data-digest-section="${section}"] input`) as HTMLInputElement;
    expect(element.querySelectorAll('[data-digest-section]').length).toBe(11);
    expect(box('PIPELINE').checked).toBeTrue();
    expect(box('INTERVIEWS').checked).toBeFalse();
    expect(box('OFFERS').disabled).toBeFalse();

    const checkbox = (checked: boolean): MatCheckboxChange => ({ checked, source: { checked } as MatCheckbox });
    users.updateNotificationSettings.and.returnValue(of({ ...settings, weeklyReports: true, weeklyDigestSections: ['OFFERS'] }));
    fixture.componentInstance.sectionChanged('PIPELINE', checkbox(false));
    fixture.detectChanges();
    expect(users.updateNotificationSettings).toHaveBeenCalledWith({ weeklyDigestSections: ['OFFERS'] });
    expect(box('OFFERS').disabled).toBeTrue();

    users.updateNotificationSettings.and.returnValue(throwError(() => new Error('500')));
    const failed = checkbox(true);
    fixture.componentInstance.sectionChanged('INTERVIEWS', failed);
    expect(users.updateNotificationSettings).toHaveBeenCalledWith({ weeklyDigestSections: ['INTERVIEWS', 'OFFERS'] });
    expect(failed.source.checked).toBeFalse();
    expect(fixture.componentInstance.settings!.weeklyDigestSections).toEqual(['OFFERS']);
  });

  it('holds the digest\'s sections and sibling User settings switches while one is saved to prevent self-409', () => {
    const fixture = create(of({ ...settings, weeklyReports: true }));
    const element: HTMLElement = fixture.nativeElement;
    const boxes = () => Array.from(element.querySelectorAll<HTMLInputElement>('[data-digest-section] input'));
    const answer = new Subject<UserNotificationSettings>();
    users.updateNotificationSettings.and.returnValue(answer);

    fixture.componentInstance.sectionChanged('PIPELINE', { checked: false, source: { checked: false } as MatCheckbox });
    fixture.detectChanges();

    expect(boxes().every(box => box.disabled)).toBeTrue();
    expect((element.querySelector('[data-switch="bookingEmails"] button') as HTMLButtonElement).disabled).toBeTrue();
    answer.next({ ...settings, weeklyReports: true, weeklyDigestSections: DIGEST_SECTIONS.filter(section => section !== 'PIPELINE') });
    answer.complete();
    fixture.detectChanges();
    expect(boxes().filter(box => box.disabled)).toEqual([]);
    expect((element.querySelector('[data-switch="bookingEmails"] button') as HTMLButtonElement).disabled).toBeFalse();
    expect(fixture.componentInstance.saving.size).toBe(0);
  });

  it('serializes User notification switches under a single lock so concurrent clicks cannot self-409', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    const digest = new Subject<UserNotificationSettings>();
    users.updateNotificationSettings.and.returnValue(digest);

    const bookingToggle = change(false);
    component.changed('weeklyReports', change(true));
    component.changed('bookingEmails', bookingToggle);
    fixture.detectChanges();
    expect(users.updateNotificationSettings).toHaveBeenCalledTimes(1);
    expect(bookingToggle.source.checked).toBeTrue();
    expect((fixture.nativeElement.querySelector('[data-switch="weeklyReports"] button') as HTMLButtonElement).disabled).toBeTrue();
    expect((fixture.nativeElement.querySelector('[data-switch="bookingEmails"] button') as HTMLButtonElement).disabled).toBeTrue();
    digest.next({ ...settings, weeklyReports: true, bookingEmails: true });
    digest.complete();

    expect(component.settings).toEqual(jasmine.objectContaining({ weeklyReports: true, bookingEmails: true }));
  });

  it('offers the network\'s section while the member network is on, keeping it when another changes', () => {
    const fixture = create(of({ ...settings, weeklyReports: true, weeklyDigestSections: ['PIPELINE', 'NETWORK_TAGS'] }));
    const element: HTMLElement = fixture.nativeElement;
    const snapshot = spyOn(TestBed.inject(CapabilitiesService), 'snapshot').and.returnValue({ admin: false,
      features: { ...DEFAULT_CAPABILITIES.features, SOCIAL_NETWORK: false } });
    fixture.detectChanges();
    expect(element.querySelector('[data-digest-section="NETWORK_TAGS"]')).toBeNull();
    expect(element.querySelector('[data-digest-section="NETWORK_ACTIVITY"]')).toBeNull();
    users.updateNotificationSettings.and.returnValue(of({ ...settings, weeklyReports: true, weeklyDigestSections: ['NETWORK_TAGS'] }));
    fixture.componentInstance.sectionChanged('PIPELINE', { checked: false, source: { checked: false } as MatCheckbox });
    expect(users.updateNotificationSettings).toHaveBeenCalledWith({ weeklyDigestSections: ['NETWORK_TAGS'] });
    snapshot.and.returnValue({ admin: false, features: { ...DEFAULT_CAPABILITIES.features, SOCIAL_NETWORK: true } });
    fixture.detectChanges();
    expect(element.querySelector('[data-digest-section="NETWORK_TAGS"]')?.textContent).toContain('Most liked posts of the tags you follow');
    expect(element.querySelector('[data-digest-section="NETWORK_ACTIVITY"]')?.textContent).toContain('New followers and views of your page');
  });

  it('offers the unread messages email while the network is on, and turns it off', () => {
    const fixture = create();
    const element: HTMLElement = fixture.nativeElement;
    const snapshot = spyOn(TestBed.inject(CapabilitiesService), 'snapshot').and.returnValue({ admin: false,
      features: { ...DEFAULT_CAPABILITIES.features, SOCIAL_NETWORK: false } });
    fixture.detectChanges();
    expect(element.querySelector('[data-switch="messageEmails"]')).toBeNull();
    snapshot.and.returnValue({ admin: false, features: { ...DEFAULT_CAPABILITIES.features, SOCIAL_NETWORK: true } });
    fixture.detectChanges();
    expect(element.querySelector('[data-switch="messageEmails"]')?.textContent).toContain('Email me the messages unread for an hour');
    users.updateNotificationSettings.and.returnValue(of({ ...settings, messageEmails: false }));
    fixture.componentInstance.changed('messageEmails', change(false));
    expect(users.updateNotificationSettings).toHaveBeenCalledWith({ messageEmails: false });
    expect(fixture.componentInstance.settings?.messageEmails).toBeFalse();
  });

  it('turns the emails of booked calls off', () => {
    const component = create().componentInstance;
    users.updateNotificationSettings.and.returnValue(of({ ...settings, bookingEmails: false }));
    component.changed('bookingEmails', change(false));
    expect(users.updateNotificationSettings).toHaveBeenCalledWith({ bookingEmails: false });
    expect(component.settings?.bookingEmails).toBeFalse();
  });

  it('loads and updates unified network notification channels with busy guards and error handling', () => {
    const component = create().componentInstance;
    expect(component.channel('LIKE')).toBe('OFF');
    expect(component.channel('FOLLOW')).toBe('EMAIL');
    expect(component.channel('COMMENT')).toBe('APP');

    const pending = new Subject<NoticeSettings>();
    networkService.saveNotificationSettings.and.returnValue(pending);
    component.setChannel('COMMENT', 'EMAIL');
    component.setChannel('COMMENT', 'OFF');
    expect(networkService.saveNotificationSettings).toHaveBeenCalledTimes(1);
    expect(networkService.saveNotificationSettings).toHaveBeenCalledWith(['LIKE'], ['FOLLOW', 'COMMENT']);
    pending.next({ off: ['LIKE'], emailed: ['FOLLOW', 'COMMENT'] });
    pending.complete();
    expect(component.channel('COMMENT')).toBe('EMAIL');
    expect(notifications.success).toHaveBeenCalledWith('profile.notificationsUpdated');

    networkService.saveNotificationSettings.and.returnValue(of({ off: ['LIKE', 'FOLLOW'], emailed: ['COMMENT'] }));
    component.setChannel('FOLLOW', 'OFF');
    expect(networkService.saveNotificationSettings).toHaveBeenCalledWith(['LIKE', 'FOLLOW'], ['COMMENT']);

    networkService.saveNotificationSettings.and.returnValue(of({ off: ['FOLLOW'], emailed: undefined as unknown as NoticeSettings['emailed'] }));
    component.setChannel('LIKE', 'APP');
    expect(networkService.saveNotificationSettings).toHaveBeenCalledWith(['FOLLOW'], ['COMMENT']);
    expect(component.noticesEmailed).toEqual([]);

    // Loading network settings with undefined emailed defaults noticesEmailed to []
    networkService.notificationSettings.and.returnValue(of({ off: ['LIKE'], emailed: undefined as unknown as NoticeSettings['emailed'] }));
    component.load();
    expect(component.noticesEmailed).toEqual([]);

    networkService.saveNotificationSettings.and.returnValue(throwError(() => new Error('500')));
    component.setChannel('COMMENT', 'OFF');
    expect(notifications.error).toHaveBeenCalledWith('profile.errors.updatingNotifications');

    // When network notification settings fail to load, noticesOff stays null and setChannel is a no-op
    networkService.notificationSettings.and.returnValue(throwError(() => new Error('403')));
    networkService.saveNotificationSettings.calls.reset();
    component.load();
    expect(component.noticesOff).toBeNull();
    component.setChannel('LIKE', 'APP');
    expect(networkService.saveNotificationSettings).not.toHaveBeenCalled();
  });

  it('sends a test digest once at a time and handles errors', () => {
    const component = create().componentInstance;
    const pending = new Subject<void>();
    users.sendTestDigest.and.returnValue(pending);
    component.sendTestDigest();
    component.sendTestDigest();
    expect(users.sendTestDigest).toHaveBeenCalledTimes(1);
    pending.next();
    pending.complete();
    expect(component.sendingTestDigest).toBeFalse();
    expect(notifications.success).toHaveBeenCalledWith('profile.notifications.testDigestSent');

    users.sendTestDigest.and.returnValue(throwError(() => new Error('500')));
    component.sendTestDigest();
    expect(notifications.error).toHaveBeenCalledWith('profile.notifications.testDigestError');
  });

  it('unsubscribes from all emails after confirmation, guarding concurrent calls and errors', () => {
    const component = create().componentInstance;
    confirm.confirm.and.returnValue(of(false));
    component.unsubscribeAll();
    expect(users.unsubscribeAllEmails).not.toHaveBeenCalled();

    confirm.confirm.and.returnValue(of(true));
    const pending = new Subject<UserNotificationSettings>();
    users.unsubscribeAllEmails.and.returnValue(pending);
    component.unsubscribeAll();
    component.unsubscribeAll();
    expect(users.unsubscribeAllEmails).toHaveBeenCalledTimes(1);
    const unsubscribed: UserNotificationSettings = { ...settings, weeklyReports: false, bookingEmails: false, messageEmails: false };
    pending.next(unsubscribed);
    pending.complete();
    expect(component.unsubscribingAll).toBeFalse();
    expect(component.settings).toEqual(unsubscribed);
    expect(component.noticesEmailed).toEqual([]);
    expect(notifications.success).toHaveBeenCalledWith('profile.notifications.unsubscribedAll');

    users.unsubscribeAllEmails.and.returnValue(throwError(() => new Error('500')));
    component.unsubscribeAll();
    expect(notifications.error).toHaveBeenCalledWith('profile.errors.updatingNotifications');
  });
});
