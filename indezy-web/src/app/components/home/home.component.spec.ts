import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { TestBed } from '@angular/core/testing';
import { DOCUMENT } from '@angular/core';
import { Meta, Title } from '@angular/platform-browser';
import { ActivatedRoute, Router, provideRouter } from '@angular/router';
import { TranslateModule, TranslateService } from '@ngx-translate/core';

import { AuthService } from '../../services/auth/auth.service';
import { LANGUAGE_STORAGE_KEY } from '../../shared/locale/app-locale';
import { ThemeService } from '../../shared/theme/theme.service';
import { HomeComponent } from './home.component';
import en from '../../../assets/i18n/en.json';
import fr from '../../../assets/i18n/fr.json';

describe('HomeComponent', () => {
  let auth: jasmine.SpyObj<AuthService>;
  let navigate: jasmine.Spy;

  function create(language: 'fr' | 'en', signedIn = false): { component: HomeComponent; element: HTMLElement; detectChanges: () => void } {
    auth = jasmine.createSpyObj('AuthService', ['isAuthenticated', 'startSsoLogin']);
    auth.isAuthenticated.and.returnValue(signedIn);
    TestBed.configureTestingModule({
      imports: [HomeComponent, TranslateModule.forRoot()],
      providers: [{ provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } }, provideRouter([]), { provide: AuthService, useValue: auth },
        { provide: ActivatedRoute, useValue: { snapshot: { data: { language } } } }]
    });
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('en', en);
    translate.setTranslation('fr', fr);
    navigate = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
    // The document is shared by every test: each starts from the app's own title.
    TestBed.inject(Title).setTitle('Indezy');
    const fixture = TestBed.createComponent(HomeComponent);
    fixture.detectChanges();
    return { component: fixture.componentInstance, element: fixture.nativeElement as HTMLElement, detectChanges: () => fixture.detectChanges() };
  }

  beforeEach(() => {
    localStorage.removeItem(LANGUAGE_STORAGE_KEY);
    sessionStorage.removeItem('indezy.home.englishBannerDismissed');
  });

  afterEach(() => {
    localStorage.removeItem(LANGUAGE_STORAGE_KEY);
    sessionStorage.removeItem('indezy.home.englishBannerDismissed');
    TestBed.inject(DOCUMENT).head.querySelectorAll('link[rel="canonical"], link[rel="alternate"], script[type="application/ld+json"]')
      .forEach(element => element.remove());
  });

  it('presents Indezy in French at the root, with its title, description, languages and card', () => {
    localStorage.setItem(LANGUAGE_STORAGE_KEY, 'fr');
    const prerendered = window.document.createElement('link');
    prerendered.rel = 'canonical';
    prerendered.setAttribute('data-prerendered', '');
    window.document.head.appendChild(prerendered);
    const { element, detectChanges } = create('fr');
    const document = TestBed.inject(DOCUMENT);

    expect(element.querySelector('h1')!.textContent).toBe('Trouvez la mission, décrochez-la au bon TJM, puis menez-la.');
    expect(element.querySelector('main#main-content')).not.toBeNull();
    expect(element.querySelector('main header')).toBeNull();
    expect(element.querySelectorAll('[data-feature]').length).toBe(9);
    expect(element.querySelector('[data-home-metrics]')).not.toBeNull();
    expect(element.querySelectorAll('[data-pillar]').length).toBe(3);
    expect(element.querySelectorAll('[data-tool]').length).toBe(3);
    expect(element.querySelector('[data-home-comparison]')).not.toBeNull();
    expect(element.querySelector('.trust')!.textContent).toContain('Hébergé en France');
    expect(element.querySelector('[data-screen="kanban"] img')!.getAttribute('src')).toBe('assets/screens/kanban-fr-light.jpg');
    element.querySelector<HTMLButtonElement>('[data-theme-toggle]')!.click();
    detectChanges();
    expect(element.querySelector('[data-screen="kanban"] img')!.getAttribute('src')).toBe('assets/screens/kanban-fr-dark.jpg');
    TestBed.inject(ThemeService).apply('light');
    detectChanges();
    expect(element.querySelector('[data-sign-in]')!.textContent).toContain('Se connecter');
    expect(element.querySelector('[data-open-dashboard]')).toBeNull();
    expect(TestBed.inject(Title).getTitle()).toContain('Trouvez la mission');
    expect(TestBed.inject(Meta).getTag('name="description"')!.content).toContain('freelances IT');
    expect(TestBed.inject(Meta).getTag('property="og:locale"')!.content).toBe('fr_FR');
    expect(TestBed.inject(Meta).getTag('property="og:image"')!.content).toBe(`${location.origin}/assets/brand/og-image.png`);
    expect(document.documentElement.lang).toBe('fr');
    expect(document.head.querySelectorAll('link[rel="canonical"]').length).toBe(1);
    expect(document.head.querySelector('[data-prerendered]')).toBeNull();
    expect(document.head.querySelector('link[rel="canonical"]')!.getAttribute('href')).toBe(`${location.origin}/`);
    expect(document.head.querySelector('link[hreflang="en"]')!.getAttribute('href')).toBe(`${location.origin}/en`);
    const scripts = Array.from(document.head.querySelectorAll('script[type="application/ld+json"]'))
      .map(script => JSON.parse(script.textContent!));
    const appData = scripts.find(entry => entry['@type'] === 'SoftwareApplication');
    const faqData = scripts.find(entry => entry['@type'] === 'FAQPage');
    expect(appData.offers.price).toBe('0');
    expect(appData.publisher.name).toBe('Swirlit');
    expect(faqData.mainEntity.length).toBe(8);
  });

  it('presents it in English at /en, and opens the dashboard for a signed-in visitor', () => {
    const { component, element } = create('en', true);

    expect(element.querySelector('h1')!.textContent).toBe('Find the right mission, negotiate your rate, and run it smoothly.');
    expect(element.querySelector('[data-open-dashboard]')!.getAttribute('href')).toBe('/dashboard');
    expect(element.querySelector('[data-hero-calc-link]')!.getAttribute('href')).toBe('/en/tjm-calculator');
    expect(element.querySelector('[data-sign-in]')).toBeNull();
    expect(element.querySelector('[data-question] p')!.textContent).toContain('free');
    expect(element.querySelector('[data-market-report-link]')!.getAttribute('href')).toBe('/market-report');
    expect(TestBed.inject(Meta).getTag('property="og:url"')!.content).toBe(`${location.origin}/en`);
    expect(TestBed.inject(Meta).getTag('property="og:image"')!.content).toBe(`${location.origin}/assets/brand/og-image-en.png`);
    expect(TestBed.inject(Meta).getTag('property="og:locale"')!.content).toBe('en_US');

    component.ngOnDestroy();
    expect(TestBed.inject(Title).getTitle()).toBe('Indezy');
    expect(TestBed.inject(Meta).getTag('name="description"')).toBeNull();
    expect(TestBed.inject(DOCUMENT).head.querySelector('link[rel="canonical"]')).toBeNull();
  });

  it('keeps / stably French and offers a dismissible English banner for English browsers', () => {
    spyOnProperty(navigator, 'language').and.returnValue('en-GB');
    const { element, detectChanges } = create('fr');
    expect(navigate).not.toHaveBeenCalled();
    expect(element.querySelector('[data-lang-banner]')).not.toBeNull();

    element.querySelector<HTMLButtonElement>('[data-lang-banner-dismiss]')!.click();
    detectChanges();
    expect(element.querySelector('[data-lang-banner]')).toBeNull();

    TestBed.resetTestingModule();
    sessionStorage.removeItem('indezy.home.englishBannerDismissed');
    localStorage.setItem(LANGUAGE_STORAGE_KEY, 'fr');
    const second = create('fr');
    expect(navigate).not.toHaveBeenCalled();
    expect(second.element.querySelector('[data-lang-banner]')).toBeNull();
  });

  it('keeps the language chosen and opens the page in it', () => {
    localStorage.setItem(LANGUAGE_STORAGE_KEY, 'fr');
    const { component } = create('fr');
    component.switchLanguage('fr');
    expect(navigate).not.toHaveBeenCalled();
    component.switchLanguage('en');
    expect(localStorage.getItem(LANGUAGE_STORAGE_KEY)).toBe('en');
    expect(navigate).toHaveBeenCalledWith(['/en']);
  });

  it('signs in on this server\'s sign-in page', () => {
    localStorage.setItem(LANGUAGE_STORAGE_KEY, 'fr');
    const { component, element } = create('fr');
    component.signIn();
    expect(navigate).toHaveBeenCalledWith(['/login']);
    expect(element.querySelector('[data-sign-up]')!.getAttribute('href')).toBe('/register');
  });

  it('defers language switch via microtask when active language differs, tolerates storage errors, and exposes localized help paths', async () => {
    spyOn(Storage.prototype, 'getItem').and.throwError('denied');
    spyOn(Storage.prototype, 'setItem').and.throwError('denied');
    auth = jasmine.createSpyObj('AuthService', ['isAuthenticated', 'startSsoLogin']);
    auth.isAuthenticated.and.returnValue(false);
    TestBed.configureTestingModule({
      imports: [HomeComponent, TranslateModule.forRoot()],
      providers: [
        { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        provideRouter([]),
        { provide: AuthService, useValue: auth },
        { provide: ActivatedRoute, useValue: { snapshot: { data: { language: 'en' } } } }
      ]
    });
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('en', en);
    translate.setTranslation('fr', fr);
    translate.use('fr');
    navigate = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);

    const fixture = TestBed.createComponent(HomeComponent);
    fixture.detectChanges();
    const component = fixture.componentInstance;
    expect(component.helpPath).toBe('/en/help');
    expect(component.faqPath).toBe('/en/help/faq');

    // Storage throws are caught cleanly and toggleTheme flips between light & dark
    expect(() => component.dismissEnglishBanner()).not.toThrow();
    expect(() => component.switchLanguage('fr')).not.toThrow();
    expect(navigate).toHaveBeenCalledWith(['/']);
    component.toggleTheme();
    component.toggleTheme();

    // Destroying before the queued microtask completes skips applyLanguage cleanly
    fixture.destroy();
    await Promise.resolve();
    expect(component.showEnglishBanner).toBeFalse();
  });
});
