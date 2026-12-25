import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { ThemeService } from '../../theme/theme.service';
import { TranslateModule, TranslateService } from '@ngx-translate/core';

import { AuthService } from '../../../services/auth/auth.service';
import { PublicPageHeaderComponent } from './public-page-header.component';
import { LANGUAGE_STORAGE_KEY } from '../../locale/app-locale';

describe('PublicPageHeaderComponent', () => {
  afterEach(() => {
    localStorage.removeItem(LANGUAGE_STORAGE_KEY);
    localStorage.removeItem('indezy-theme');
    document.documentElement.classList.remove('dark-theme');
  });

  it('switches the language with a reload that keeps the address', () => {
    TestBed.configureTestingModule({
      imports: [PublicPageHeaderComponent, TranslateModule.forRoot()],
      providers: [provideRouter([])]
    });
    const fixture = TestBed.createComponent(PublicPageHeaderComponent);
    fixture.detectChanges();
    const header = fixture.componentInstance;
    const reload = spyOn(header, 'reloadPage');
    const store = spyOn(localStorage, 'setItem');

    header.switchLanguage(header.language);
    expect(reload).not.toHaveBeenCalled();

    const other = header.language === 'fr' ? 'en' : 'fr';
    (fixture.nativeElement as HTMLElement).querySelector<HTMLButtonElement>(`button[lang="${other}"]`)!.click();
    expect(store).toHaveBeenCalledWith(LANGUAGE_STORAGE_KEY, other);
    expect(reload).toHaveBeenCalled();
  });

  it('navigates between localized help URLs (/aide <-> /en/help) instead of reloading', () => {
    TestBed.configureTestingModule({
      imports: [PublicPageHeaderComponent, TranslateModule.forRoot()],
      providers: [provideRouter([])]
    });
    const router = TestBed.inject(Router);
    spyOnProperty(router, 'url', 'get').and.returnValue('/aide/offers');
    const navigate = spyOn(router, 'navigateByUrl').and.resolveTo(true);
    TestBed.inject(TranslateService).use('fr');
    const fixture = TestBed.createComponent(PublicPageHeaderComponent);
    fixture.detectChanges();
    const header = fixture.componentInstance;
    const reload = spyOn(header, 'reloadPage');

    header.switchLanguage('en');
    expect(navigate).toHaveBeenCalledWith('/en/help/offers');
    expect(reload).not.toHaveBeenCalled();
    expect(header.homeRoute).toBe('/en');
  });

  it('toggles light and dark theme on public pages', () => {
    TestBed.configureTestingModule({
      imports: [PublicPageHeaderComponent, TranslateModule.forRoot()],
      providers: [provideRouter([])]
    });
    const fixture = TestBed.createComponent(PublicPageHeaderComponent);
    fixture.detectChanges();
    const header = fixture.componentInstance;
    const before = header.isDark;
    (fixture.nativeElement as HTMLElement).querySelector<HTMLButtonElement>('[data-public-theme-toggle]')!.click();
    fixture.detectChanges();
    expect(header.isDark).toBe(!before);
    localStorage.removeItem('indezy-theme');
    document.documentElement.classList.remove('dark-theme');
  });

  it('hides when authenticated unless showWhenAuthenticated is true and reacts to language changes', () => {
    const auth = { isAuthenticated: jasmine.createSpy('isAuthenticated').and.returnValue(true) };
    TestBed.configureTestingModule({
      imports: [PublicPageHeaderComponent, TranslateModule.forRoot()],
      providers: [provideRouter([]), { provide: AuthService, useValue: auth }]
    });
    const fixture = TestBed.createComponent(PublicPageHeaderComponent);
    fixture.detectChanges();
    const header = fixture.componentInstance;

    expect(header.visible).toBeFalse();
    fixture.componentRef.setInput('showWhenAuthenticated', true);
    expect(header.visible).toBeTrue();

    const translate = TestBed.inject(TranslateService);
    translate.use('en');
    expect(header.language).toBe('en');
    expect(header.homeRoute).toBe('/en');
    translate.use('fr');
    expect(header.language).toBe('fr');
    expect(header.homeRoute).toBe('/');
  });

  it('maps calculator, facturx and English help URLs with query/hash and tolerates storage errors', () => {
    TestBed.configureTestingModule({
      imports: [PublicPageHeaderComponent, TranslateModule.forRoot()],
      providers: [provideRouter([])]
    });
    const router = TestBed.inject(Router);
    let currentUrl = '/en/help/offers?tab=1#top';
    spyOnProperty(router, 'url', 'get').and.callFake(() => currentUrl);
    const navigate = spyOn(router, 'navigateByUrl').and.resolveTo(true);
    spyOn(localStorage, 'setItem').and.throwError('QuotaExceededError');

    const fixture = TestBed.createComponent(PublicPageHeaderComponent);
    fixture.detectChanges();
    const header = fixture.componentInstance;
    expect(header.language).toBe('en');

    header.switchLanguage('fr');
    expect(navigate).toHaveBeenCalledWith('/aide/offers?tab=1#top');

    currentUrl = '/calculateur-tjm?tjm=650#res';
    header.switchLanguage('en');
    expect(navigate).toHaveBeenCalledWith('/en/tjm-calculator?tjm=650#res');

    currentUrl = '/en/tjm-calculator?tjm=650';
    header.switchLanguage('fr');
    expect(navigate).toHaveBeenCalledWith('/calculateur-tjm?tjm=650');

    currentUrl = '/verificateur-facturx#check';
    header.switchLanguage('en');
    expect(navigate).toHaveBeenCalledWith('/en/facturx-checker#check');

    currentUrl = '/en/facturx-checker?v=2';
    header.switchLanguage('fr');
    expect(navigate).toHaveBeenCalledWith('/verificateur-facturx?v=2');
  });

  it('detects French from /aide routes when translate has no current language', () => {
    TestBed.configureTestingModule({
      imports: [PublicPageHeaderComponent, TranslateModule.forRoot()],
      providers: [provideRouter([])]
    });
    const router = TestBed.inject(Router);
    spyOnProperty(router, 'url', 'get').and.returnValue('/aide/guide');
    const fixture = TestBed.createComponent(PublicPageHeaderComponent);
    fixture.detectChanges();
    expect(fixture.componentInstance.language).toBe('fr');

    // Toggle theme from dark back to light covers both branches
    fixture.componentInstance.isDark = true;
    fixture.componentInstance.toggleTheme();
    expect(fixture.componentInstance.isDark).toBeFalse();
    localStorage.removeItem('indezy-theme');
    document.documentElement.classList.remove('dark-theme');
  });

  it('falls back to saved language on non-localized routes when translate has no active language', () => {
    localStorage.setItem(LANGUAGE_STORAGE_KEY, 'en');
    try {
      TestBed.configureTestingModule({
        imports: [PublicPageHeaderComponent, TranslateModule.forRoot()],
        providers: [provideRouter([])]
      });
      const router = TestBed.inject(Router);
      spyOnProperty(router, 'url', 'get').and.returnValue('/contact');
      const fixture = TestBed.createComponent(PublicPageHeaderComponent);
      fixture.detectChanges();
      expect(fixture.componentInstance.language).toBe('en');
    } finally {
      localStorage.removeItem(LANGUAGE_STORAGE_KEY);
    }
  });

  it('handles bare localized routes without query/hash and works without optional Router or ThemeService', () => {
    // Without ThemeService (optional) and with router cleared
    TestBed.configureTestingModule({
      imports: [PublicPageHeaderComponent, TranslateModule.forRoot()],
      providers: [
        provideRouter([]),
        { provide: ThemeService, useValue: null },
        { provide: AuthService, useValue: null }
      ]
    });
    const bareFixture = TestBed.createComponent(PublicPageHeaderComponent);
    bareFixture.componentRef.setInput('showLogo', false);
    bareFixture.detectChanges();
    const bare = bareFixture.componentInstance;
    (bare as unknown as { router: Router | null }).router = null;
    expect(bare['detectLanguage']()).toBe('fr');
    const bareReload = spyOn(bare, 'reloadPage');
    bare.switchLanguage(bare.language === 'fr' ? 'en' : 'fr');
    expect(bareReload).toHaveBeenCalled();

    // Bare /aide, /calculateur-tjm, /verificateur-facturx without slug/query/hash
    TestBed.resetTestingModule();
    TestBed.configureTestingModule({
      imports: [PublicPageHeaderComponent, TranslateModule.forRoot()],
      providers: [provideRouter([])]
    });
    const router = TestBed.inject(Router);
    let url = '/aide';
    spyOnProperty(router, 'url', 'get').and.callFake(() => url);
    const navigate = spyOn(router, 'navigateByUrl').and.resolveTo(true);
    const fixture = TestBed.createComponent(PublicPageHeaderComponent);
    fixture.detectChanges();
    const header = fixture.componentInstance;

    header.switchLanguage('en');
    expect(navigate).toHaveBeenCalledWith('/en/help');

    url = '/calculateur-tjm';
    header.language = 'fr';
    header.switchLanguage('en');
    expect(navigate).toHaveBeenCalledWith('/en/tjm-calculator');

    url = '/verificateur-facturx';
    header.language = 'fr';
    header.switchLanguage('en');
    expect(navigate).toHaveBeenCalledWith('/en/facturx-checker');
  });
});
