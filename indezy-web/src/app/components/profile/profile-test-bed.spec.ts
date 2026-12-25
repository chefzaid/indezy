import { AiService } from '../../services/ai/ai.service';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { TestimonialService } from '../../services/testimonial/testimonial.service';
import { ContactService } from '../../services/contact/contact.service';
import { NetworkService } from '../../services/network/network.service';
import { provideNativeDateAdapter } from '@angular/material/core';
import { Router, provideRouter } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';
import { NEVER, Observable, isObservable, of } from 'rxjs';

import { SkillNamesService } from '../../services/skill/skill-names.service';
import { SkillNames } from '../../shared/utils/skill-names';
import { UserNotificationSettings, UserPreferences, UserProfile } from '../../models/user-management.models';
import { NotificationService } from '../../services/notification/notification.service';
import { PublicProfileService } from '../../services/public-profile/public-profile.service';
import { AccountSecurityService } from '../../services/account-security/account-security.service';
import { ProfileCvService } from '../../services/profile-cv/profile-cv.service';
import { CvProfileService } from '../../services/cv-profile/cv-profile.service';
import { CareerService } from '../../services/career/career.service';
import { WebhookService } from '../../services/webhook/webhook.service';
import { UserManagementService } from '../../services/user-management/user-management.service';
import { LANGUAGE_STORAGE_KEY } from '../../shared/locale/app-locale';
import { ThemeService } from '../../shared/theme/theme.service';
import { ProfileComponent } from './profile.component';

/** The profile page's test bed, shared by its spec files: services faked, the saved language put back after each test. */
export const profile: UserProfile = {
  id: 1, firstName: 'Ada', lastName: 'Lovelace', email: 'ada@example.com', phone: '0600000000', birthDate: '1990-05-12',
  city: 'Paris', position: 'Tech lead', skills: ['Java', 'Angular'], languages: ['Anglais'], targetDailyRate: 650,
  availabilityDate: '2026-11-02'
};

export const preferences: UserPreferences = { theme: 'dark', language: 'fr', inactivityDays: 30 };

export const notificationSettings: UserNotificationSettings = { weeklyReports: true, weeklyDigestSections: ['PIPELINE'],
  bookingEmails: true, messageEmails: true, newOffersBadge: true, emailsAvailable: true };

export interface ProfileTestBed {
  users: jasmine.SpyObj<UserManagementService>;
  notifications: jasmine.SpyObj<NotificationService>;
  theme: jasmine.SpyObj<ThemeService>;
  navigate: jasmine.Spy;
  consoleError: jasmine.Spy;
  create(loaded?: Observable<UserProfile>, prefs?: UserPreferences | Observable<UserPreferences>): ComponentFixture<ProfileComponent>;
  text(fixture: ComponentFixture<ProfileComponent>): string;
}

/** Registers the hooks of a profile spec and answers its test bed. */
export function profileTestBed(): ProfileTestBed {
  let savedLanguage: string | null;
  const bed = {
    create(loaded: Observable<UserProfile> = of(profile), prefs: UserPreferences | Observable<UserPreferences> = preferences): ComponentFixture<ProfileComponent> {
      bed.users = jasmine.createSpyObj('UserManagementService', ['getUserProfile', 'updateUserProfile', 'uploadAvatar',
        'changePassword', 'getUserPreferences', 'updateUserPreferences', 'getNotificationSettings', 'updateNotificationSettings',
        'getSecuritySettings', 'enableTwoFactor', 'verifyTwoFactor', 'disableTwoFactor', 'exportUserData', 'getStorageUsage']);
      bed.users.getUserProfile.and.returnValue(loaded);
      bed.users.getUserPreferences.and.returnValue(isObservable(prefs) ? prefs : of(prefs));
      bed.users.getNotificationSettings.and.returnValue(of(notificationSettings));
      bed.users.getSecuritySettings.and.returnValue(of({ twoFactorEnabled: false, lastPasswordChange: new Date() }));
      bed.users.getStorageUsage.and.returnValue(of({ usedBytes: 0, quotaBytes: 524_288_000, remainingBytes: 524_288_000,
        percentUsed: 0, breakdown: { projectAttachments: 0, complianceDocuments: 0, expenseReceipts: 0, profileCv: 0,
          billingDocuments: 0, networkFiles: 0, supportAttachments: 0 } }));
      bed.notifications = jasmine.createSpyObj('NotificationService', ['success', 'error', 'successWithAction', 'errorWithAction']);
      bed.theme = jasmine.createSpyObj('ThemeService', ['apply']);
      TestBed.configureTestingModule({
        imports: [ProfileComponent, TranslateModule.forRoot()],
        providers: [
          { provide: SkillNamesService, useValue: { names$: of(SkillNames.NONE) } },
          provideRouter([]),
          provideNativeDateAdapter(),
          { provide: UserManagementService, useValue: bed.users },
          { provide: NotificationService, useValue: bed.notifications },
          { provide: ThemeService, useValue: bed.theme },
          // The public profile tab has its own spec; here it loads hidden settings.
          { provide: PublicProfileService, useValue: { settings: () => of({ enabled: false, slug: null }) } },
          { provide: AccountSecurityService, useValue: { sessions: () => of([]), activity: () => of({ events: [], total: 0, page: 0, size: 20 }),
          apiTokens: () => of([]) } },
          { provide: WebhookService, useValue: { list: () => of([]) } },
          { provide: AiService, useValue: { status: () => NEVER, inboxWatcher: () => of({ available: false, address: null, recent: [] }) } },
          { provide: CareerService, useValue: { experiences: () => of([]), educations: () => of([]), changed: NEVER } },
          { provide: ProfileCvService, useValue: { info: () => of(null), changed: NEVER } },
          { provide: CvProfileService, useValue: { list: () => of([]), changed: NEVER } },
          { provide: TestimonialService, useValue: { list: () => of([]) } },
          { provide: ContactService, useValue: { getForCurrentFreelance: () => of([]) } },
          { provide: NetworkService, useValue: { membership: () => of({ joined: false, handle: 'john', card: null, privateCard: false,
            availability: { mode: 'AUTO', date: null }, fields: { photo: true, headline: true, stack: true, location: true,
              availability: true, languages: true, remote: false } }), handle: () => of({ handle: 'john', available: true }) } }
        ]
      });
      bed.navigate = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
      const fixture = TestBed.createComponent(ProfileComponent);
      fixture.detectChanges();
      return fixture;
    },
    text(fixture: ComponentFixture<ProfileComponent>): string {
      fixture.detectChanges();
      return (fixture.nativeElement as HTMLElement).textContent!.replace(/\s+/g, ' ');
    }
  } as ProfileTestBed;

  beforeEach(() => {
    savedLanguage = localStorage.getItem(LANGUAGE_STORAGE_KEY);
    bed.consoleError = spyOn(console, 'error');
  });

  afterEach(() => {
    if (savedLanguage === null) {
      localStorage.removeItem(LANGUAGE_STORAGE_KEY);
    } else {
      localStorage.setItem(LANGUAGE_STORAGE_KEY, savedLanguage);
    }
  });

  return bed;
}
