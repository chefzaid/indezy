import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { TestBed, fakeAsync, tick } from '@angular/core/testing';
import { SwUpdate, VersionEvent, UnrecoverableStateEvent } from '@angular/service-worker';
import { AppComponent } from './app.component';
import { NotificationService } from './services/notification/notification.service';
import { AuthService } from './services/auth/auth.service';
import { RouterTestingModule } from '@angular/router/testing';
import { MatToolbarModule } from '@angular/material/toolbar';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatSidenavModule } from '@angular/material/sidenav';
import { MatListModule } from '@angular/material/list';
import { MatMenuModule } from '@angular/material/menu';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { BehaviorSubject, Subject, of, throwError } from 'rxjs';
import { UserManagementService } from './services/user-management/user-management.service';
import { OfferAlertsService } from './services/offer/offer-alerts.service';
import { NetworkNoticesService } from './services/network/network-notices.service';
import { CapabilitiesService, DEFAULT_CAPABILITIES } from './services/admin/capabilities.service';
import { Capabilities, UserPreferences } from './models';
import { Router, provideRouter } from '@angular/router';
import { ThemeService } from './shared/theme/theme.service';
import { HelpPanelService } from './components/help/help-panel.service';
import { LANGUAGE_STORAGE_KEY } from './shared/locale/app-locale';

describe('AppComponent', () => {
  let mockAuthService: jasmine.SpyObj<AuthService>;

  beforeEach(async () => {
    mockAuthService = jasmine.createSpyObj('AuthService', ['isAuthenticated', 'logout'], {
      currentUser$: of(null)
    });

    await TestBed.configureTestingModule({
      imports: [
        AppComponent,
        RouterTestingModule,
        MatToolbarModule,
        MatButtonModule,
        MatIconModule,
        MatSidenavModule,
        MatListModule,
        MatMenuModule,
        TranslateModule.forRoot()
      ],
      providers: [
        { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: AuthService, useValue: mockAuthService },
        provideHttpClient(),
        provideHttpClientTesting()
      ]
    }).compileComponents();
  });

  it('should create the app', () => {
    const fixture = TestBed.createComponent(AppComponent);
    const app = fixture.componentInstance;
    expect(app).toBeTruthy();
  });

  it('says when the browser is offline', () => {
    mockAuthService.isAuthenticated.and.returnValue(true);
    const fixture = TestBed.createComponent(AppComponent);
    fixture.detectChanges();
    const element: HTMLElement = fixture.nativeElement;
    expect(element.querySelector('[data-offline-banner]')).toBeNull();
    window.dispatchEvent(new Event('offline'));
    fixture.detectChanges();
    expect(element.querySelector('[data-offline-banner]')!.getAttribute('role')).toBe('status');
    window.dispatchEvent(new Event('online'));
    fixture.detectChanges();
    expect(element.querySelector('[data-offline-banner]')).toBeNull();
  });

  it('should have title', () => {
    const fixture = TestBed.createComponent(AppComponent);
    const app = fixture.componentInstance;
    expect(app.title).toEqual('Indezy');
  });

  it('renders the shared site footer for both public and authenticated views', () => {
    mockAuthService.isAuthenticated.and.returnValue(false);
    const fixture = TestBed.createComponent(AppComponent);
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('app-site-footer [data-site-footer]')).not.toBeNull();

    mockAuthService.isAuthenticated.and.returnValue(true);
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('.app-main-layout app-site-footer [data-site-footer]')).not.toBeNull();
  });

  it('gives each shell one main landmark and a skip link first that focuses it (WCAG 2.4.1)', () => {
    mockAuthService.isAuthenticated.and.returnValue(false);
    const fixture = TestBed.createComponent(AppComponent);
    fixture.detectChanges();
    const element: HTMLElement = fixture.nativeElement;
    expect(element.querySelectorAll('main#main-content').length).toBe(1);
    expect(element.querySelector('[data-skip-link]')).not.toBeNull();

    mockAuthService.isAuthenticated.and.returnValue(true);
    fixture.detectChanges();
    expect(element.querySelectorAll('main').length).toBe(1);
    const skip = element.querySelector<HTMLAnchorElement>('[data-skip-link]')!;
    expect(element.querySelector('a, button')).toBe(skip);
    document.body.appendChild(element);
    skip.click();
    expect(document.activeElement).toBe(element.querySelector('main#main-content'));
    element.remove();
  });

  it('moves the keyboard to the page shown after a link took it to another one, not on the first page', fakeAsync(() => {
    mockAuthService.isAuthenticated.and.returnValue(true);
    const router = TestBed.inject(Router);
    router.resetConfig([{ path: 'invoices', children: [] }, { path: 'quotes', children: [] }]);
    const fixture = TestBed.createComponent(AppComponent);
    fixture.detectChanges();
    const element: HTMLElement = fixture.nativeElement;
    document.body.appendChild(element);
    const main = element.querySelector<HTMLElement>('main#main-content')!;

    router.navigateByUrl('/invoices');
    tick();
    expect(document.activeElement).not.toBe(main);

    router.navigateByUrl('/invoices?tab=paid');
    tick();
    expect(document.activeElement).not.toBe(main);

    router.navigateByUrl('/quotes');
    tick();
    expect(document.activeElement).toBe(main);
    element.remove();
  }));
});

describe('AppComponent offer alerts', () => {
  let user$: BehaviorSubject<{ id: number; email: string; firstName: string; lastName: string } | null>;
  let count$: BehaviorSubject<number>;
  let alerts: jasmine.SpyObj<OfferAlertsService>;
  let capabilities: Capabilities;
  let read: Capabilities | null;
  let badge: boolean | 'error';
  const capabilitiesService = {
    refresh: () => {
      read = capabilities;
      return of(capabilities);
    },
    clear: () => read = null,
    snapshot: () => read ?? DEFAULT_CAPABILITIES
  };

  beforeEach(async () => {
    capabilities = DEFAULT_CAPABILITIES;
    read = null;
    badge = true;
    user$ = new BehaviorSubject<{ id: number; email: string; firstName: string; lastName: string } | null>(null);
    count$ = new BehaviorSubject(0);
    alerts = jasmine.createSpyObj('OfferAlertsService', ['start', 'stop', 'refresh'], { newOffers$: count$.asObservable() });
    const auth = jasmine.createSpyObj('AuthService', ['isAuthenticated', 'logout', 'getToken'], { currentUser$: user$.asObservable() });
    auth.getToken.and.returnValue(null);
    auth.isAuthenticated.and.callFake(() => user$.value !== null);
    await TestBed.configureTestingModule({
      imports: [AppComponent, RouterTestingModule, TranslateModule.forRoot()],
      providers: [
        { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: AuthService, useValue: auth },
        { provide: OfferAlertsService, useValue: alerts },
        { provide: CapabilitiesService, useValue: capabilitiesService },
        { provide: UserManagementService, useValue: {
          getNotificationSettings: () => badge === 'error' ? throwError(() => new Error('offline')) :
            of({ weeklyReports: false, weeklyDigestSections: [], bookingEmails: true, messageEmails: true, newOffersBadge: badge, emailsAvailable: true }),
          getUserPreferences: () => of({})
        } },
        provideHttpClient(),
        provideHttpClientTesting()
      ]
    }).compileComponents();
  });

  it('counts new offers while signed in and shows them on Offers', () => {
    const fixture = TestBed.createComponent(AppComponent);
    fixture.detectChanges();
    expect(alerts.stop).toHaveBeenCalled();

    user$.next({ id: 1, email: 'john@example.com', firstName: 'John', lastName: 'Doe' });
    fixture.detectChanges();
    expect(alerts.start).toHaveBeenCalled();
    expect(fixture.nativeElement.querySelector('[data-nav-badge]')).toBeNull();

    count$.next(3);
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('[data-nav-badge] [aria-hidden="true"]').textContent.trim()).toBe('3');
    // A screen reader hears what the number counts.
    expect(fixture.nativeElement.querySelector('[data-nav-badge] .cdk-visually-hidden').textContent.trim()).toBe('nav.newOffers');
    count$.next(240);
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('[data-nav-badge] [aria-hidden="true"]').textContent.trim()).toBe('99+');
  });

  function menuRoutes(fixture: { nativeElement: HTMLElement }): (string | null)[] {
    return Array.from(fixture.nativeElement.querySelectorAll('mat-sidenav a[href]')).map(link => link.getAttribute('href'));
  }

  it('hides the features turned off, and shows the admin console to administrators only', () => {
    const fixture = TestBed.createComponent(AppComponent);
    fixture.detectChanges();
    user$.next({ id: 1, email: 'john@example.com', firstName: 'John', lastName: 'Doe' });
    fixture.detectChanges();
    expect(menuRoutes(fixture)).toEqual(['/dashboard', '/calendar', '/offers', '/projects', '/network', '/clients', '/contacts',
      '/sources', '/review', '/activity-reports', '/expenses', '/cashflow', '/simulators', '/invoices', '/quotes', '/documents', '/archive', '/help']);

    capabilities = { admin: true, features: { ...DEFAULT_CAPABILITIES.features, OFFER_FEED: false, YEARLY_REVIEW: false,
      SOCIAL_NETWORK: false } };
    alerts.start.calls.reset();
    user$.next({ id: 2, email: 'chief@example.com', firstName: 'Chief', lastName: 'Admin' });
    fixture.detectChanges();
    expect(alerts.start).not.toHaveBeenCalled();
    expect(menuRoutes(fixture)).toContain('/admin');
    expect(menuRoutes(fixture)).not.toContain('/offers');
    expect(menuRoutes(fixture)).not.toContain('/review');
    expect(menuRoutes(fixture)).not.toContain('/network');

    user$.next(null);
    fixture.detectChanges();
    expect(read).toBeNull();
  });

  it('leaves the badge off when the account turned it off, and on when its settings cannot be read', () => {
    badge = false;
    const fixture = TestBed.createComponent(AppComponent);
    fixture.detectChanges();
    user$.next({ id: 1, email: 'john@example.com', firstName: 'John', lastName: 'Doe' });
    expect(alerts.start).not.toHaveBeenCalled();

    badge = 'error';
    user$.next({ id: 2, email: 'jane@example.com', firstName: 'Jane', lastName: 'Doe' });
    expect(alerts.start).toHaveBeenCalled();
  });

  it('cancels in-flight capability and notification calls on logout so polling never restarts after sign-out', () => {
    const pendingCapabilities = new Subject<Capabilities>();
    const notices = TestBed.inject(NetworkNoticesService);
    const startNotices = spyOn(notices, 'start');
    const stopNotices = spyOn(notices, 'stop');
    spyOn(capabilitiesService, 'refresh').and.returnValue(pendingCapabilities.asObservable());

    const fixture = TestBed.createComponent(AppComponent);
    fixture.detectChanges();
    alerts.start.calls.reset();
    startNotices.calls.reset();

    user$.next({ id: 1, email: 'john@example.com', firstName: 'John', lastName: 'Doe' });
    user$.next(null);
    pendingCapabilities.next({ admin: false, features: { ...DEFAULT_CAPABILITIES.features, OFFER_FEED: true, SOCIAL_NETWORK: true } });
    pendingCapabilities.complete();

    expect(alerts.start).not.toHaveBeenCalled();
    expect(startNotices).not.toHaveBeenCalled();
    expect(stopNotices).toHaveBeenCalled();
  });

  it('folds the side menu to its icons with the burger, remembering it, and opens the drawer on a narrow screen', () => {
    localStorage.removeItem(AppComponent.MENU_COLLAPSED_KEY);
    const fixture = TestBed.createComponent(AppComponent);
    const component = fixture.componentInstance;
    component.isCompactLayout = false;
    expect(component.railed).toBeFalse();
    component.toggleMenu();
    expect(component.menuCollapsed).toBeTrue();
    expect(component.railed).toBeTrue();
    expect(localStorage.getItem(AppComponent.MENU_COLLAPSED_KEY)).toBe('true');
    component.toggleMenu();
    expect(localStorage.getItem(AppComponent.MENU_COLLAPSED_KEY)).toBe('false');

    component.menuCollapsed = true;
    component.isCompactLayout = true;
    expect(component.railed).toBeFalse();
    const toggle = jasmine.createSpy('toggle');
    component.sidenav = { toggle } as never;
    component.toggleMenu();
    expect(toggle).toHaveBeenCalled();
    expect(component.menuCollapsed).toBeTrue();

    spyOn(localStorage, 'setItem').and.throwError('blocked');
    component.isCompactLayout = false;
    expect(() => component.toggleMenu()).not.toThrow();
    localStorage.removeItem(AppComponent.MENU_COLLAPSED_KEY);
  });
});

describe('AppComponent toolbar', () => {
  let preferences: jasmine.SpyObj<UserManagementService>;
  let theme: jasmine.SpyObj<ThemeService>;
  let help: jasmine.SpyObj<HelpPanelService>;
  let auth: jasmine.SpyObj<AuthService>;

  beforeEach(async () => {
    preferences = jasmine.createSpyObj('UserManagementService', ['getUserPreferences', 'updateUserPreferences', 'getNotificationSettings']);
    preferences.getUserPreferences.and.returnValue(of({ theme: 'light', language: 'fr' } as unknown as UserPreferences));
    preferences.updateUserPreferences.and.returnValue(of({} as UserPreferences));
    theme = jasmine.createSpyObj('ThemeService', ['apply', 'isDark']);
    help = jasmine.createSpyObj('HelpPanelService', ['openForPage']);
    help.openForPage.and.resolveTo();
    auth = jasmine.createSpyObj('AuthService', ['isAuthenticated', 'logout', 'getToken'], { currentUser$: of(null) });
    auth.getToken.and.returnValue(null);
    await TestBed.configureTestingModule({
      imports: [AppComponent, TranslateModule.forRoot()],
      providers: [
        provideRouter([{ path: '**', children: [] }]),
        { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: AuthService, useValue: auth },
        { provide: UserManagementService, useValue: preferences },
        { provide: ThemeService, useValue: theme },
        { provide: HelpPanelService, useValue: help },
        provideHttpClient(),
        provideHttpClientTesting()
      ]
    }).compileComponents();
  });

  it('flips the theme and saves it on the account, keeping it in this browser when saving fails', () => {
    const component = TestBed.createComponent(AppComponent).componentInstance;
    theme.isDark.and.returnValue(false);
    component.toggleTheme();
    expect(theme.apply).toHaveBeenCalledWith('dark');
    expect(preferences.updateUserPreferences).toHaveBeenCalledWith({ theme: 'dark' });

    theme.isDark.and.returnValue(true);
    preferences.updateUserPreferences.and.returnValue(throwError(() => new Error('offline')));
    expect(() => component.toggleTheme()).not.toThrow();
    expect(theme.apply).toHaveBeenCalledWith('light');

    expect(theme.apply).toHaveBeenCalledTimes(2);
  });

  it('opens the help of the page in use, passes the keys on to the shortcuts and signs out', () => {
    const fixture = TestBed.createComponent(AppComponent);
    const component = fixture.componentInstance;
    component.openHelp();
    expect(help.openForPage).toHaveBeenCalledWith(globalThis.location.pathname);

    const handle = spyOn(component.shortcuts, 'handle');
    const key = new KeyboardEvent('keydown', { key: '?' });
    document.dispatchEvent(key);
    expect(handle).toHaveBeenCalledWith(key);

    component.logout();
    expect(auth.logout).toHaveBeenCalled();
  });

  it('says the language its pages are read in, and follows the language shown', () => {
    const component = TestBed.createComponent(AppComponent).componentInstance;
    expect(document.documentElement.lang).toBe(component.currentLang);
    const other = component.currentLang === 'fr' ? 'en' : 'fr';
    TestBed.inject(TranslateService).use(other);
    expect(document.documentElement.lang).toBe(other);
    TestBed.inject(TranslateService).use(component.currentLang);
  });

  it('reloads in another language only, remembering it', () => {
    const component = TestBed.createComponent(AppComponent).componentInstance;
    const reload = spyOn(component, 'reloadPage');
    const saved = localStorage.getItem(LANGUAGE_STORAGE_KEY);
    component.switchLanguage(component.currentLang);
    expect(reload).not.toHaveBeenCalled();

    const other = component.currentLang === 'fr' ? 'en' : 'fr';
    component.switchLanguage(other);
    expect(localStorage.getItem(LANGUAGE_STORAGE_KEY)).toBe(other);
    expect(reload).toHaveBeenCalled();
    if (saved === null) {
      localStorage.removeItem(LANGUAGE_STORAGE_KEY);
    } else {
      localStorage.setItem(LANGUAGE_STORAGE_KEY, saved);
    }
  });

  it('knows the presentation page and the Messages page as the router goes there', async () => {
    const fixture = TestBed.createComponent(AppComponent);
    const router = TestBed.inject(Router);
    await router.navigateByUrl('/en?from=menu');
    expect(fixture.componentInstance.onHomePage()).toBeTrue();
    expect(fixture.componentInstance.onMessagesPage()).toBeFalse();

    await router.navigateByUrl('/network/messages/4');
    expect(fixture.componentInstance.onHomePage()).toBeFalse();
    expect(fixture.componentInstance.onMessagesPage()).toBeTrue();
  });

  it('unfolds the menu when this browser keeps nothing', () => {
    spyOn(localStorage, 'getItem').and.throwError('blocked');
    expect(TestBed.createComponent(AppComponent).componentInstance.menuCollapsed).toBeFalse();
  });

  it('handles PWA install prompts, skip-to-content, storage-blocked language switch, and SwUpdate reload notifications', async () => {
    const versionUpdates$ = new Subject<VersionEvent>();
    const unrecoverable$ = new Subject<UnrecoverableStateEvent>();
    const swUpdate = {
      isEnabled: true,
      versionUpdates: versionUpdates$.asObservable(),
      unrecoverable: unrecoverable$.asObservable(),
      activateUpdate: jasmine.createSpy('activateUpdate').and.resolveTo(true)
    };
    const updateAction$ = new Subject<void>();
    const notifications = jasmine.createSpyObj<NotificationService>('NotificationService', ['successWithAction']);
    notifications.successWithAction.and.returnValue(updateAction$.asObservable());

    TestBed.resetTestingModule();
    await TestBed.configureTestingModule({
      imports: [AppComponent, TranslateModule.forRoot()],
      providers: [
        provideRouter([{ path: '**', children: [] }]),
        { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: AuthService, useValue: auth },
        { provide: UserManagementService, useValue: preferences },
        { provide: ThemeService, useValue: theme },
        { provide: HelpPanelService, useValue: help },
        { provide: SwUpdate, useValue: swUpdate },
        { provide: NotificationService, useValue: notifications },
        provideHttpClient(),
        provideHttpClientTesting()
      ]
    }).compileComponents();

    const fixture = TestBed.createComponent(AppComponent);
    fixture.detectChanges();
    const component = fixture.componentInstance;
    const reload = spyOn(component, 'reloadPage');

    // installApp() no-op when no prompt captured
    await component.installApp();

    // Capture beforeinstallprompt, trigger installApp, and reset on appinstalled
    const promptSpy = jasmine.createSpy('prompt').and.resolveTo();
    const installEvent = Object.assign(new Event('beforeinstallprompt', { cancelable: true }), {
      prompt: promptSpy,
      userChoice: Promise.resolve({ outcome: 'accepted' as const })
    });
    component.onBeforeInstallPrompt(installEvent);
    expect(installEvent.defaultPrevented).toBeTrue();
    expect(component.installPrompt).not.toBeNull();
    await component.installApp();
    expect(promptSpy).toHaveBeenCalledTimes(1);
    expect(component.installPrompt).toBeNull();

    component.onBeforeInstallPrompt(installEvent);
    component.onAppInstalled();
    expect(component.installPrompt).toBeNull();

    // skipToContent focuses #main-content
    const existingMain = document.getElementById('main-content');
    const main = existingMain ?? Object.assign(document.createElement('main'), { id: 'main-content', tabIndex: -1 });
    if (!existingMain) {
      document.body.appendChild(main);
    }
    const focusSpy = spyOn(main, 'focus');
    try {
      const evt = new Event('click', { cancelable: true });
      component.skipToContent(evt);
      expect(evt.defaultPrevented).toBeTrue();
      expect(focusSpy).toHaveBeenCalled();
    } finally {
      if (!existingMain) {
        main.remove();
      }
    }

    // SwUpdate VERSION_READY -> notification action -> activateUpdate -> reloadPage
    versionUpdates$.next({ type: 'VERSION_DETECTED' } as VersionEvent);
    expect(notifications.successWithAction).not.toHaveBeenCalled();
    versionUpdates$.next({ type: 'VERSION_READY' } as VersionEvent);
    expect(notifications.successWithAction).toHaveBeenCalledWith('offline.updateReady', 'offline.reload', 15000);
    updateAction$.next();
    await Promise.resolve();
    expect(swUpdate.activateUpdate).toHaveBeenCalled();
    expect(reload).toHaveBeenCalledTimes(1);

    // Unrecoverable cache triggers immediate reload
    unrecoverable$.next({ type: 'UNRECOVERABLE_STATE', reason: 'corrupt' } as UnrecoverableStateEvent);
    expect(reload).toHaveBeenCalledTimes(2);

    // switchLanguage still reloads when localStorage throws
    spyOn(localStorage, 'setItem').and.throwError('denied');
    const other = component.currentLang === 'fr' ? 'en' : 'fr';
    component.switchLanguage(other);
    expect(reload).toHaveBeenCalledTimes(3);
  });

  it('keeps focus on focused inputs or overlays across route changes, toggles messengerShown, and handles theme sync edge cases', fakeAsync(() => {
    const user$ = new BehaviorSubject<{ id: number; email: string; firstName: string; lastName: string } | null>(null);
    const localAuth = jasmine.createSpyObj('AuthService', ['isAuthenticated', 'logout', 'getToken'], { currentUser$: user$.asObservable() });
    localAuth.isAuthenticated.and.returnValue(true);
    localAuth.getToken.and.returnValue(null);
    preferences.getUserPreferences.and.returnValue(throwError(() => new Error('offline')));
    preferences.getNotificationSettings.and.returnValue(of({ weeklyReports: false, weeklyDigestSections: [], bookingEmails: true, messageEmails: true, newOffersBadge: false, emailsAvailable: true }));

    TestBed.resetTestingModule();
    TestBed.configureTestingModule({
      imports: [AppComponent, TranslateModule.forRoot()],
      providers: [
        provideRouter([{ path: 'a', children: [] }, { path: 'b', children: [] }, { path: 'c', children: [] }]),
        { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: AuthService, useValue: localAuth },
        { provide: UserManagementService, useValue: preferences },
        { provide: ThemeService, useValue: theme },
        { provide: HelpPanelService, useValue: help },
        provideHttpClient(),
        provideHttpClientTesting()
      ]
    });

    const fixture = TestBed.createComponent(AppComponent);
    const component = fixture.componentInstance;
    const router = TestBed.inject(Router);
    fixture.detectChanges();

    // Emitting the same user twice only syncs theme once; error on getUserPreferences is swallowed
    user$.next({ id: 7, email: 'a@b.c', firstName: 'A', lastName: 'B' });
    user$.next({ id: 7, email: 'a@b.c', firstName: 'A', lastName: 'B' });
    expect(preferences.getUserPreferences).toHaveBeenCalledTimes(1);

    // messengerShown reflects SOCIAL_NETWORK and compact layout
    component.isCompactLayout = false;
    expect(component.messengerShown).toBeTrue();
    component.isCompactLayout = true;
    expect(component.messengerShown).toBeFalse();
    component.sidenav = undefined;
    expect(() => component.toggleMenu()).not.toThrow();

    // Focus stays on a focused input inside #main-content across route changes
    const element = fixture.nativeElement as HTMLElement;
    document.body.appendChild(element);
    const main = element.querySelector<HTMLElement>('main#main-content')!;
    const input = document.createElement('input');
    main.appendChild(input);
    const overlay = document.createElement('div');
    overlay.className = 'cdk-overlay-container';
    const overlayBtn = document.createElement('button');
    overlay.appendChild(overlayBtn);
    document.body.appendChild(overlay);
    try {
      router.navigateByUrl('/a');
      tick();
      input.focus();
      router.navigateByUrl('/b');
      tick();
      expect(document.activeElement).toBe(input);

      overlayBtn.focus();
      router.navigateByUrl('/c');
      tick();
      expect(document.activeElement).toBe(overlayBtn);
    } finally {
      overlay.remove();
      element.remove();
    }
  }));
});
