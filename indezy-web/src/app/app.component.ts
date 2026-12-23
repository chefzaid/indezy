import { Component, DestroyRef, OnInit, ChangeDetectionStrategy, HostListener, ViewChild, inject } from '@angular/core';
import { AsyncPipe, DOCUMENT } from '@angular/common';
import { SwUpdate } from '@angular/service-worker';
import { EMPTY, Observable, catchError, filter, map, merge, switchMap, tap } from 'rxjs';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { BreakpointObserver } from '@angular/cdk/layout';

import { NavigationEnd, NavigationStart, Router, RouterOutlet, RouterModule } from '@angular/router';
import { MatToolbarModule } from '@angular/material/toolbar';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatSidenav, MatSidenavModule } from '@angular/material/sidenav';
import { MatListModule } from '@angular/material/list';
import { MatMenuModule } from '@angular/material/menu';
import { MatTooltipModule } from '@angular/material/tooltip';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { AuthService, HOME_PAGE_PATHS } from './services/auth/auth.service';
import { LANGUAGE_STORAGE_KEY, getSavedLanguage } from './shared/locale/app-locale';
import { ConnectivityService } from './shared/services/connectivity.service';
import { ThemeService } from './shared/theme/theme.service';
import { LogoComponent } from './shared/components/logo/logo.component';
import { UserManagementService } from './services/user-management/user-management.service';
import { KeyboardShortcutsService } from './shared/shortcuts/keyboard-shortcuts.service';
import { OfferAlertsService } from './services/offer/offer-alerts.service';
import { NetworkNoticesService } from './services/network/network-notices.service';
import { CapabilitiesService } from './services/admin/capabilities.service';
import { MessageDraftsService } from './services/network/message-drafts.service';
import { PostImpressionsService } from './services/network/post-impressions.service';
import { BackNavigationService } from './shared/services/back-navigation.service';
import { PublicSeoService } from './shared/services/public-seo.service';
import { SharedReads } from './services/shared-reads/shared-reads.service';
import { FeatureFlag } from './models';
import { HelpPanelService } from './components/help/help-panel.service';
import { NotificationService } from './services/notification/notification.service';
import { MessengerDockComponent } from './components/network/messenger-dock/messenger-dock.component';
import { SiteFooterComponent } from './shared/components/site-footer/site-footer.component';

interface BeforeInstallPromptEvent extends Event {
  prompt(): Promise<void>;
  readonly userChoice: Promise<{ outcome: 'accepted' | 'dismissed' }>;
}

interface MenuItem {
  labelKey: string;
  route: string;
  icon: string;
  /** A count shown next to the item when not zero. */
  badge$?: Observable<number>;
  /** Translation key describing the badge count for screen readers. */
  badgeLabelKey?: string;
  /** Shown while this feature is on. */
  feature?: FeatureFlag;
  /** Shown to administrators only. */
  admin?: boolean;
  /** Visual section divider shown before this item. */
  dividerBefore?: boolean;
}

@Component({
    selector: 'app-root',
    imports: [
    RouterOutlet,
    RouterModule,
    MatToolbarModule,
    MatButtonModule,
    MatIconModule,
    MatSidenavModule,
    MatListModule,
    MatMenuModule,
    MatTooltipModule,
    TranslateModule,
    AsyncPipe,
    LogoComponent,
    MessengerDockComponent,
    SiteFooterComponent
],
    templateUrl: './app.component.html',
    changeDetection: ChangeDetectionStrategy.Eager,
    styleUrls: ['./app.component.scss']
})
export class AppComponent implements OnInit {
  readonly shortcuts = inject(KeyboardShortcutsService);

  @HostListener('document:keydown', ['$event'])
  onShortcut(event: KeyboardEvent): void { this.shortcuts.handle(event); }

  /** Deferred browser install prompt captured on {@code beforeinstallprompt}, when available. */
  installPrompt: BeforeInstallPromptEvent | null = null;

  @HostListener('window:beforeinstallprompt', ['$event'])
  onBeforeInstallPrompt(event: Event): void {
    event.preventDefault();
    this.installPrompt = event as BeforeInstallPromptEvent;
  }

  @HostListener('window:appinstalled')
  onAppInstalled(): void {
    this.installPrompt = null;
  }

  title = 'Indezy';
  currentUser: { id: number; email: string; firstName: string; lastName: string; role?: string } | null = null;
  currentLang = 'fr';
  /** Below this width the navigation becomes an overlay drawer instead of a permanent side panel. */
  static readonly COMPACT_LAYOUT_QUERY = '(max-width: 1023.98px)';
  /** Where this browser remembers the menu folded to its icons. */
  static readonly MENU_COLLAPSED_KEY = 'indezy.menuCollapsed';
  isCompactLayout = false;
  /** The side menu shows its icons only, each name on hover; kept in this browser. */
  menuCollapsed = AppComponent.savedCollapsed();

  private readonly destroyRef = inject(DestroyRef);
  private readonly document = inject(DOCUMENT);
  private readonly breakpointObserver = inject(BreakpointObserver);
  private readonly userManagementService = inject(UserManagementService);
  private readonly offerAlerts = inject(OfferAlertsService);
  private readonly networkNotices = inject(NetworkNoticesService);
  private readonly capabilities = inject(CapabilitiesService);
  private readonly messageDrafts = inject(MessageDraftsService);
  private readonly postImpressions = inject(PostImpressionsService);
  private readonly backNavigation = inject(BackNavigationService);
  private readonly publicSeo = inject(PublicSeoService);
  private readonly sharedReads = inject(SharedReads);
  readonly themeService = inject(ThemeService);
  @ViewChild('sidenav') sidenav?: MatSidenav;
  readonly connectivity = inject(ConnectivityService);
  private readonly router = inject(Router);
  private readonly helpPanel = inject(HelpPanelService);
  private readonly swUpdate = inject(SwUpdate, { optional: true });
  private readonly notifications = inject(NotificationService);
  /** The presentation page shows without the app's menu, signed in or not. */
  readonly onHomePage = toSignal(this.router.events.pipe(
    filter(event => event instanceof NavigationEnd),
    map(event => HOME_PAGE_PATHS.includes((event as NavigationEnd).urlAfterRedirects.split(/[?#]/)[0]))
  ), { initialValue: HOME_PAGE_PATHS.includes(globalThis.location?.pathname ?? '') });
  /** The Messages page, which the messenger corner leaves to itself: no room is kept for the corner there. */
  readonly onMessagesPage = toSignal(this.router.events.pipe(
    filter(event => event instanceof NavigationEnd),
    map(event => (event as NavigationEnd).urlAfterRedirects.startsWith('/network/messages'))
  ), { initialValue: false });
  /** Account id whose saved theme preference has been applied. */
  private themeSyncedFor: number | null = null;

  menuItems: MenuItem[] = [
    { labelKey: 'nav.dashboard', route: '/dashboard', icon: 'dashboard' },
    { labelKey: 'nav.calendar', route: '/calendar', icon: 'calendar_month' },
    { labelKey: 'nav.offers', route: '/offers', icon: 'travel_explore', badge$: this.offerAlerts.newOffers$, badgeLabelKey: 'nav.newOffers', feature: 'OFFER_FEED' },
    { labelKey: 'nav.projects', route: '/projects', icon: 'work' },
    { labelKey: 'nav.network', route: '/network', icon: 'diversity_3', badge$: this.networkNotices.total$, badgeLabelKey: 'nav.networkNotices', feature: 'SOCIAL_NETWORK' },
    { labelKey: 'nav.clients', route: '/clients', icon: 'business', dividerBefore: true },
    { labelKey: 'nav.contacts', route: '/contacts', icon: 'contacts' },
    { labelKey: 'nav.sources', route: '/sources', icon: 'source' },
    { labelKey: 'nav.review', route: '/review', icon: 'auto_graph', feature: 'YEARLY_REVIEW', dividerBefore: true },
    { labelKey: 'nav.activityReports', route: '/activity-reports', icon: 'edit_calendar' },
    { labelKey: 'nav.expenses', route: '/expenses', icon: 'payments' },
    { labelKey: 'nav.cashflow', route: '/cashflow', icon: 'account_balance_wallet' },
    { labelKey: 'nav.simulators', route: '/simulators', icon: 'calculate' },
    { labelKey: 'nav.invoices', route: '/invoices', icon: 'receipt_long' },
    { labelKey: 'nav.quotes', route: '/quotes', icon: 'request_quote' },
    { labelKey: 'nav.documents', route: '/documents', icon: 'folder_shared' },
    { labelKey: 'nav.archive', route: '/archive', icon: 'inventory_2' },
    { labelKey: 'nav.help', route: '/help', icon: 'help', dividerBefore: true },
    { labelKey: 'nav.admin', route: '/admin', icon: 'admin_panel_settings', admin: true }
  ];

  /** The messenger corner shows while the member network is on, on a screen wide enough for the menu to stay. */
  get messengerShown(): boolean {
    return this.capabilities.snapshot().features.SOCIAL_NETWORK === true && !this.isCompactLayout;
  }

  /** The items the account may open: features left on, and the admin console for administrators. */
  get visibleMenuItems(): MenuItem[] {
    const capabilities = this.capabilities.snapshot();
    return this.menuItems.filter(item => (!item.feature || capabilities.features[item.feature] !== false) &&
      (!item.admin || capabilities.admin));
  }

  constructor(
    public authService: AuthService,
    private readonly translate: TranslateService
  ) {
    this.currentLang = getSavedLanguage();
    this.translate.use(this.currentLang);
    // The page says the language it is read in (index.html says French), so a screen reader speaks English as English;
    // and follows it when a page shows another (the presentation page and the help at their English address).
    this.document.documentElement.lang = this.currentLang;
    this.translate.onLangChange.pipe(takeUntilDestroyed()).subscribe(change => this.document.documentElement.lang = change.lang);
    this.focusEachNewPage();
  }

  /**
   * Moves the keyboard to the page shown after a link took it to another one (its path, not only its query or fragment):
   * focus would stay on the link, or fall back to the top of the document, and a screen reader would announce nothing.
   * Not on the first page, nor away from a field the page focused itself.
   */
  private focusEachNewPage(): void {
    let shown: string | undefined;
    this.router.events.pipe(filter(event => event instanceof NavigationStart), takeUntilDestroyed(this.destroyRef)).subscribe(event => {
      const nextPath = (event as NavigationStart).url.split(/[?#]/)[0];
      if (shown !== undefined && nextPath !== shown) {
        this.publicSeo.clear();
      }
    });
    this.router.events.pipe(filter(event => event instanceof NavigationEnd), takeUntilDestroyed(this.destroyRef)).subscribe(event => {
      const path = (event as NavigationEnd).urlAfterRedirects.split(/[?#]/)[0];
      const moved = shown !== undefined && path !== shown;
      shown = path;
      if (moved) {
        setTimeout(() => {
          const main = document.getElementById('main-content');
          const focused = document.activeElement;
          const typing = focused instanceof HTMLElement && main?.contains(focused) && focused.matches('input, textarea, select, [contenteditable]');
          if (main && !typing && !focused?.closest('.cdk-overlay-container')) {
            main.focus({ preventScroll: true });
          }
        });
      }
    });
  }

  /** Counts new offers in the menu unless the account turned the badge off; on when its settings cannot be read. */
  private startOfferAlertsIfWanted$(): Observable<unknown> {
    return this.userManagementService.getNotificationSettings().pipe(
      tap(settings => {
        if (settings.newOffersBadge !== false) {
          this.offerAlerts.start();
        }
      }),
      catchError(() => {
        this.offerAlerts.start();
        return EMPTY;
      })
    );
  }

  ngOnInit(): void {
    this.authService.currentUser$.pipe(
      switchMap(user => {
        this.currentUser = user;
        if (!user || !this.authService.isAuthenticated()) {
          this.themeSyncedFor = null;
          this.capabilities.clear();
          this.offerAlerts.stop();
          this.networkNotices.stop();
          this.messageDrafts.clear();
          this.postImpressions.clear();
          this.backNavigation.reset();
          this.sharedReads.forget();
          return EMPTY;
        }
        const theme$ = this.syncThemeFromAccount$(user.id);
        const services$ = this.capabilities.refresh().pipe(
          switchMap(capabilities => {
            if (capabilities.features.SOCIAL_NETWORK === true) {
              this.networkNotices.start();
            } else {
              this.networkNotices.stop();
            }
            return capabilities.features.OFFER_FEED !== false ? this.startOfferAlertsIfWanted$() : EMPTY;
          })
        );
        return merge(theme$, services$);
      }),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe();
    this.breakpointObserver.observe(AppComponent.COMPACT_LAYOUT_QUERY)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(state => this.isCompactLayout = state.matches);
    this.watchServiceWorkerUpdates();
  }

  /** Prompts to reload when a new PWA build is ready, and reloads cleanly if the service worker cache breaks. */
  private watchServiceWorkerUpdates(): void {
    if (!this.swUpdate?.isEnabled) {
      return;
    }
    this.swUpdate.versionUpdates.pipe(
      filter(event => event.type === 'VERSION_READY'),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe(() => {
      this.notifications.successWithAction('offline.updateReady', 'offline.reload', 15000)
        .pipe(takeUntilDestroyed(this.destroyRef))
        .subscribe(() => {
          void this.swUpdate?.activateUpdate().then(() => this.reloadPage());
        });
    });
    this.swUpdate.unrecoverable.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(() => this.reloadPage());
  }

  /** Triggers the deferred browser PWA install dialog when offered. */
  async installApp(): Promise<void> {
    const prompt = this.installPrompt;
    if (!prompt) {
      return;
    }
    this.installPrompt = null;
    await prompt.prompt();
    await prompt.userChoice;
  }

  /** Whether the menu shows as a rail of icons: folded, on a screen wide enough for the menu to stay. */
  get railed(): boolean {
    return this.menuCollapsed && !this.isCompactLayout;
  }

  /** The burger: folds the side menu to its icons, or unfolds it; on a narrow screen, opens or closes the drawer. */
  /** Moves the keyboard to the page itself, without changing the address (the router owns the fragment). */
  skipToContent(event: Event): void {
    event.preventDefault();
    document.getElementById('main-content')?.focus();
  }

  toggleMenu(): void {
    if (this.isCompactLayout) {
      void this.sidenav?.toggle();
      return;
    }
    this.menuCollapsed = !this.menuCollapsed;
    try {
      localStorage.setItem(AppComponent.MENU_COLLAPSED_KEY, String(this.menuCollapsed));
    } catch {
      // Not remembered in this browser; the menu still folds.
    }
  }

  private static savedCollapsed(): boolean {
    try {
      return localStorage.getItem(AppComponent.MENU_COLLAPSED_KEY) === 'true';
    } catch {
      return false;
    }
  }

  switchLanguage(lang: string): void {
    if (lang === this.currentLang) {
      return;
    }
    try {
      localStorage.setItem(LANGUAGE_STORAGE_KEY, lang);
    } catch {
      // Storage unavailable (e.g. private browsing); reload still runs.
    }
    // Number, currency and date formats are bound to the locale chosen at startup,
    // so reload to apply the new language consistently across every screen.
    this.reloadPage();
  }

  /** Separated so tests can stub the full page reload. */
  reloadPage(): void {
    window.location.reload();
  }

  /** Applies the theme saved on the account once per signed-in user. */
  private syncThemeFromAccount$(accountId: number): Observable<unknown> {
    if (accountId === this.themeSyncedFor) {
      return EMPTY;
    }
    this.themeSyncedFor = accountId;
    return this.userManagementService.getUserPreferences().pipe(
      tap(preferences => this.themeService.apply(preferences.theme)),
      catchError(() => EMPTY)
    );
  }

  /** Opens the help of the page in use in a panel at the side, loaded on first use to keep it out of the first page. */
  openHelp(): void {
    void this.helpPanel.openForPage(globalThis.location?.pathname ?? this.router.url);
  }

  /** Toolbar shortcut: flips between light and dark and saves it as the account preference. */
  toggleTheme(): void {
    const next = this.themeService.isDark() ? 'light' : 'dark';
    this.themeService.apply(next);
    // The theme alone: the other preferences stay as the server has them.
    this.userManagementService.updateUserPreferences({ theme: next }).subscribe({
      error: () => { /* the theme still applies in this browser */ }
    });
  }

  logout(): void {
    this.authService.logout();
  }
}
