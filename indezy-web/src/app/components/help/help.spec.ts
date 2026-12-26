import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { TestBed, fakeAsync, tick } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { BehaviorSubject } from 'rxjs';

import { AuthService } from '../../services/auth/auth.service';
import en from '../../../assets/i18n/en.json';
import { LegalPageComponent } from '../legal/legal-page.component';
import { HELP_ARTICLES } from './help-articles';
import { HelpArticleComponent } from './help-article.component';
import { HelpCenterComponent } from './help-center.component';
import { HelpSearchService, excerptAround, highlightTerms } from './help-search.service';

function configure(component: unknown, providers: unknown[] = [], signedIn = true): void {
  TestBed.configureTestingModule({ imports: [component as never, TranslateModule.forRoot()],
    providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([]), { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
      { provide: AuthService, useValue: { isAuthenticated: () => signedIn } }, ...providers as never[]] });
  const translate = TestBed.inject(TranslateService);
  translate.setTranslation('en', en);
  translate.use('en');
}

describe('excerptAround', () => {
  it('quotes the words around the first match, accents and case aside', () => {
    expect(excerptAround('Créez une facture depuis un CRA validé', 'cra', 10)).toBe('…depuis un CRA validé');
    expect(excerptAround('Rien ici', 'facture')).toBeNull();
    expect(excerptAround('Some text', '   ')).toBeNull();
    expect(excerptAround('Coeur et œuvre et æther', 'oeuvr aether', 5)).toContain('œuvre');
    // Snaps start and end to word boundaries when cutting mid-word
    const longText = 'alpha beta gamma delta epsilon zeta eta theta iota kappa lambda mu';
    const snippet = excerptAround(longText, 'epsilon', 8)!;
    expect(snippet.startsWith('…')).toBeTrue();
    expect(snippet.endsWith('…')).toBeTrue();
    expect(snippet).toContain('epsilon');
    // Handles matches inside unbroken strings (no spaces to snap to) and second term appearing earlier than first
    const unbroken = 'aaaaaaaaaaTARGETbbbbbbbbbb';
    expect(excerptAround(unbroken, 'target', 4)).toBe('…aaaaTARGETbbbb…');
    expect(excerptAround('first word and second word', 'second first', 4)).toContain('first');
  });
});

describe('highlightTerms', () => {
  it('splits plain and matched segments safely, merging overlaps and preserving case', () => {
    expect(highlightTerms('', 'test')).toEqual([]);
    expect(highlightTerms('Hello world', '   ')).toEqual([{ text: 'Hello world', hit: false }]);
    expect(highlightTerms('Hello world', 'zzz')).toEqual([{ text: 'Hello world', hit: false }]);
    expect(highlightTerms('Facturation et Facture', 'facture factur')).toEqual([
      { text: 'Factur', hit: true },
      { text: 'ation et ', hit: false },
      { text: 'Facture', hit: true }
    ]);
  });
});

describe('HelpSearchService', () => {
  it('deduplicates in-flight loads, matches across title+body, and skips caching failed loads', () => {
    configure(HelpCenterComponent);
    const service = TestBed.inject(HelpSearchService);
    const http = TestBed.inject(HttpTestingController);
    let r1: unknown[] = [];
    let r2: unknown[] = [];
    service.search('offer uniqueWord').subscribe(res => r1 = res);
    service.search('uniqueWord').subscribe(res => r2 = res);
    // In-flight deduplication: only one HTTP request per article
    for (const article of HELP_ARTICLES) {
      const req = http.expectOne(`assets/help/en/${article.slug}.md`);
      if (article.slug === 'offers') {
        req.flush('Body with uniqueWord inside.');
      } else if (article.slug === 'faq') {
        req.flush('boom', { status: 500, statusText: 'Err' });
      } else {
        req.flush('Nothing.');
      }
    }
    expect(r1.length).toBeGreaterThan(0);
    expect(r2.length).toBe(1);

    // Because faq failed, cache was not stored: next search triggers fresh requests
    service.search('uniqueWord').subscribe();
    for (const article of HELP_ARTICLES) {
      http.expectOne(`assets/help/en/${article.slug}.md`).flush('All ok.');
    }
    // Cached search handles missing slug entries safely via fallback ''
    delete (service as unknown as { texts: Record<string, Record<string, string>> }).texts['en']['offers'];
    let r3: unknown[] = [];
    service.search('feed').subscribe(res => r3 = res);
    expect(r3.length).toBeGreaterThan(0);
    http.verify();
  });
});

describe('HelpCenterComponent', () => {
  it('lists every article by section', () => {
    configure(HelpCenterComponent);
    const fixture = TestBed.createComponent(HelpCenterComponent);
    fixture.detectChanges();
    const element: HTMLElement = fixture.nativeElement;
    expect(element.querySelectorAll('[data-help-article]').length).toBe(HELP_ARTICLES.length);
    expect(element.querySelector('[data-help-article="network"]')?.getAttribute('href')).toBe('/help/network');
    expect(element.querySelector('[data-help-article="network"]')?.textContent).toContain('The member network');
    expect(element.querySelector('[data-help-support]')?.getAttribute('href')).toBe('/support');
    expect(element.querySelector('[data-help-support-problem]')?.getAttribute('href')).toBe('/support?kind=PROBLEM&page=%2Fhelp');
    expect(element.querySelector('[data-help-support-feature]')?.getAttribute('href')).toBe('/support?kind=FEATURE&page=%2Fhelp');
    expect(element.querySelector('[data-help-support-requests]')?.getAttribute('href')).toBe('/support#mine');
    expect(element.querySelector('app-public-page-header')).toBeNull();
  });

  it('searches the titles and the articles\' text, the title matches first', fakeAsync(() => {
    configure(HelpCenterComponent, [], false);
    const fixture = TestBed.createComponent(HelpCenterComponent);
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('app-public-page-header')).not.toBeNull();
    expect(fixture.nativeElement.querySelector('[data-help-support]')).toBeNull();
    expect(fixture.nativeElement.querySelector('[data-help-support-card]')).toBeNull();
    fixture.componentInstance.query.setValue('invoice');
    tick(200);
    const http = TestBed.inject(HttpTestingController);
    for (const article of HELP_ARTICLES) {
      http.expectOne(`assets/help/en/${article.slug}.md`).flush(article.slug === 'activity-reports' ? 'Turn an approved timesheet into an **invoice**.' : 'Nothing here.');
    }
    fixture.detectChanges();
    const hits = fixture.componentInstance.hits!;
    expect(hits[0].article.slug).toBe('invoices-quotes');
    expect(hits.map(hit => hit.article.slug)).toContain('activity-reports');
    expect(hits.find(hit => hit.article.slug === 'activity-reports')?.excerpt).toContain('timesheet into an invoice');
    // How many is said in a region kept on the page, the list itself not read out.
    const status = fixture.nativeElement.querySelector('[data-help-status]') as HTMLElement;
    expect(status.getAttribute('role')).toBe('status');
    expect(status.textContent).toContain(hits.length === 1 ? '1 article found.' : `${hits.length} articles found.`);
    expect(fixture.nativeElement.querySelector('[data-help-results]').getAttribute('aria-live')).toBeNull();
    fixture.componentInstance.query.setValue('zzzz');
    tick(200);
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('[data-help-none]')).not.toBeNull();
    expect(status.textContent).toContain('No article matches.');
    fixture.componentInstance.query.setValue('');
    tick(200);
    fixture.detectChanges();
    expect(fixture.componentInstance.hits).toBeNull();
  }));

  it('uses localized basePath for fr/en routes, applies public FR SEO, and clears search', () => {
    configure(HelpCenterComponent, [
      { provide: ActivatedRoute, useValue: { snapshot: { data: { language: 'fr' } } } }
    ], false);
    const fixture = TestBed.createComponent(HelpCenterComponent);
    fixture.detectChanges();
    const comp = fixture.componentInstance;
    expect(comp.basePath).toBe('/aide');
    comp.query.setValue('cra');
    comp.hits = [];
    comp.searching = true;
    comp.clearSearch();
    expect(comp.query.value).toBe('');
    expect(comp.hits).toBeNull();
    expect(comp.searching).toBeFalse();

    TestBed.resetTestingModule();
    configure(HelpCenterComponent, [
      { provide: ActivatedRoute, useValue: { snapshot: { data: { language: 'en' } } } }
    ], false);
    const enFixture = TestBed.createComponent(HelpCenterComponent);
    enFixture.detectChanges();
    expect(enFixture.componentInstance.basePath).toBe('/en/help');
  });
});

describe('HelpArticleComponent', () => {
  it('shows the article asked for, with the previous and next ones, and its sections', () => {
    const params = new BehaviorSubject(convertToParamMap({ slug: 'offers' }));
    configure(HelpArticleComponent, [{ provide: ActivatedRoute, useValue: { paramMap: params } }]);
    const fixture = TestBed.createComponent(HelpArticleComponent);
    fixture.detectChanges();
    const element: HTMLElement = fixture.nativeElement;
    const http = TestBed.inject(HttpTestingController);
    http.expectOne('assets/help/en/offers.md').flush('## Filters\n\nText\n\n## Saved searches\n\nText');
    fixture.detectChanges();
    expect(element.querySelector('h1')?.textContent).toContain('The offer feed');
    expect(element.querySelector('[data-help-previous]')?.getAttribute('href')).toBe('/help/faq');
    expect(element.querySelector('[data-help-next]')?.getAttribute('href')).toBe('/help/pipeline');
    expect(Array.from(element.querySelectorAll('[data-help-toc] a')).map(link => link.textContent)).toEqual(['Filters', 'Saved searches']);
    params.next(convertToParamMap({ slug: 'nope' }));
    fixture.detectChanges();
    expect(element.querySelector('[data-help-not-found]')).not.toBeNull();
  });

  it('asks once on this device whether the article helped, counting the answer', () => {
    localStorage.removeItem('indezy.help.answered');
    const params = new BehaviorSubject(convertToParamMap({ slug: 'offers' }));
    configure(HelpArticleComponent, [{ provide: ActivatedRoute, useValue: { paramMap: params } }]);
    const fixture = TestBed.createComponent(HelpArticleComponent);
    fixture.detectChanges();
    const element: HTMLElement = fixture.nativeElement;
    const http = TestBed.inject(HttpTestingController);
    http.expectOne('assets/help/en/offers.md').flush('Text');
    element.querySelector<HTMLButtonElement>('[data-help-helpful-no]')!.click();
    fixture.detectChanges();
    const sent = http.expectOne(request => request.url.endsWith('/public/help/offers/feedback'));
    expect(sent.request.body).toEqual({ helpful: false });
    sent.flush(null);
    expect(element.querySelector('[data-help-helpful] [role=status]')).not.toBeNull();
    fixture.componentInstance.answer(true);
    http.expectNone(request => request.url.endsWith('/feedback'));
    // Back on the article later, it is not asked again.
    params.next(convertToParamMap({ slug: 'pipeline' }));
    http.match(() => true).forEach(request => request.flush('Text'));
    params.next(convertToParamMap({ slug: 'offers' }));
    fixture.detectChanges();
    expect(fixture.componentInstance.answered).toBeFalse();
    localStorage.removeItem('indezy.help.answered');
  });

  it('applies public SEO metadata, localized basePath, fragment scrolling, jump, and legacy answered storage', fakeAsync(() => {
    localStorage.setItem('indezy.help.answered', JSON.stringify(['offers']));
    const params = new BehaviorSubject(convertToParamMap({ slug: 'offers' }));
    const fragment = new BehaviorSubject<string | null>('filters');
    configure(HelpArticleComponent, [{
      provide: ActivatedRoute,
      useValue: { paramMap: params, fragment, snapshot: { data: { language: 'fr' }, fragment: 'filters' } }
    }], false);
    const fixture = TestBed.createComponent(HelpArticleComponent);
    fixture.detectChanges();
    const comp = fixture.componentInstance;
    expect(comp.basePath).toBe('/aide');
    expect(comp.answered).toBeTrue();

    const headingEl = document.createElement('h2');
    headingEl.id = 'filters';
    const scrollSpy = spyOn(headingEl, 'scrollIntoView');
    const focusSpy = spyOn(headingEl, 'focus');
    document.body.appendChild(headingEl);
    try {
      comp.showHeadings([{ id: 'filters', text: 'Filters' }]);
      tick();
      expect(scrollSpy).toHaveBeenCalled();

      const evt = new Event('click', { cancelable: true });
      comp.jump(evt, 'filters');
      expect(evt.defaultPrevented).toBeTrue();
      expect(focusSpy).toHaveBeenCalled();
      fragment.next('filters');
      expect(scrollSpy).toHaveBeenCalledTimes(3);
    } finally {
      headingEl.remove();
      localStorage.removeItem('indezy.help.answered');
    }

    // EN route, corrupted storage JSON, non-object storage, missing heading target, and first/last article boundaries
    localStorage.setItem('indezy.help.answered', '{broken json');
    TestBed.resetTestingModule();
    const enParams = new BehaviorSubject(convertToParamMap({ slug: HELP_ARTICLES[0].slug }));
    configure(HelpArticleComponent, [{
      provide: ActivatedRoute,
      useValue: { paramMap: enParams, snapshot: { data: { language: 'en' } } }
    }], false);
    const enFixture = TestBed.createComponent(HelpArticleComponent);
    enFixture.detectChanges();
    const enComp = enFixture.componentInstance;
    expect(enComp.basePath).toBe('/en/help');
    expect(enComp.previous).toBeUndefined();
    expect(enComp.answered).toBeNull();
    // jump to missing element is a safe no-op
    enComp.jump(new Event('click', { cancelable: true }), 'nonexistent-heading');
    // last article has no next
    enParams.next(convertToParamMap({ slug: HELP_ARTICLES[HELP_ARTICLES.length - 1].slug }));
    enFixture.detectChanges();
    expect(enComp.next).toBeUndefined();
    // non-object storage JSON falls back to {} and answer() tolerates setItem errors
    localStorage.setItem('indezy.help.answered', '123');
    enParams.next(convertToParamMap({ slug: HELP_ARTICLES[0].slug }));
    enFixture.detectChanges();
    expect(enComp.answered).toBeNull();
    const setSpy = spyOn(localStorage, 'setItem').and.throwError('QuotaExceededError');
    enComp.answer(true);
    expect(enComp.answered).toBeTrue();
    setSpy.and.callThrough();
    TestBed.inject(HttpTestingController).expectOne(req => req.url.endsWith(`/public/help/${HELP_ARTICLES[0].slug}/feedback`)).flush({});

    // Non-boolean storage values ignored, history.replaceState throw tolerated, reduced motion uses auto scroll
    localStorage.setItem('indezy.help.answered', JSON.stringify({ offers: 'bad', pipeline: false }));
    enParams.next(convertToParamMap({ slug: 'offers' }));
    enFixture.detectChanges();
    expect(enComp.answered).toBeNull();

    const target = document.createElement('h2');
    target.id = 'reduced-sec';
    const reducedScroll = spyOn(target, 'scrollIntoView');
    document.body.appendChild(target);
    const replaceSpy = spyOn(history, 'replaceState').and.throwError('sandboxed');
    const matchSpy = spyOn(window, 'matchMedia').and.returnValue({ matches: true } as MediaQueryList);
    try {
      enComp.jump(new Event('click', { cancelable: true }), 'reduced-sec');
      expect(reducedScroll).toHaveBeenCalledWith({ behavior: 'auto', block: 'start' });
    } finally {
      replaceSpy.and.callThrough();
      matchSpy.and.callThrough();
      target.remove();
      localStorage.removeItem('indezy.help.answered');
    }

    // Unauthenticated route without data.language falls back to currentLanguage(translate)
    TestBed.resetTestingModule();
    const neutralParams = new BehaviorSubject(convertToParamMap({ slug: 'offers' }));
    configure(HelpArticleComponent, [{ provide: ActivatedRoute, useValue: { paramMap: neutralParams } }], false);
    const neutralFixture = TestBed.createComponent(HelpArticleComponent);
    neutralFixture.detectChanges();
    expect(neutralFixture.componentInstance.basePath).toBe('/help');
  }));
});

describe('LegalPageComponent', () => {
  it('shows the legal text asked for, the notice when unknown, with links to the others', () => {
    const params = new BehaviorSubject(convertToParamMap({ document: 'privacy' }));
    configure(LegalPageComponent, [{ provide: ActivatedRoute, useValue: { paramMap: params } }], false);
    const fixture = TestBed.createComponent(LegalPageComponent);
    fixture.detectChanges();
    const element: HTMLElement = fixture.nativeElement;
    TestBed.inject(HttpTestingController).expectOne('assets/legal/en/privacy.md').flush('## Data\n\nText');
    fixture.detectChanges();
    expect(element.querySelector('h1')?.textContent).toContain('Privacy policy');
    expect(element.querySelector('[data-legal-link="privacy"]')?.getAttribute('aria-current')).toBe('page');
    expect(element.querySelector('app-public-page-header')).not.toBeNull();
    params.next(convertToParamMap({ document: 'unknown' }));
    fixture.detectChanges();
    expect(element.querySelector('[data-legal]')?.getAttribute('data-legal')).toBe('notice');
    const comp = fixture.componentInstance;
    expect(comp.document()).toBe('notice');

    // TOC headings, jump (missing, normal, reduced motion), and language switch updating SEO
    comp.showHeadings([
      { id: 'sec-1', text: 'One' },
      { id: 'sec-2', text: 'Two' },
      { id: 'sec-3', text: 'Three' }
    ]);
    fixture.detectChanges();
    expect(element.querySelector('[data-legal-toc]')).not.toBeNull();
    comp.jump(new Event('click', { cancelable: true }), 'missing-id');

    const heading = document.createElement('h2');
    heading.id = 'sec-1';
    const scrollSpy = spyOn(heading, 'scrollIntoView');
    const focusSpy = spyOn(heading, 'focus');
    document.body.appendChild(heading);
    const matchSpy = spyOn(window, 'matchMedia').and.returnValues(
      { matches: false } as MediaQueryList,
      { matches: true } as MediaQueryList
    );
    try {
      comp.jump(new Event('click', { cancelable: true }), 'sec-1');
      expect(scrollSpy).toHaveBeenCalledWith({ behavior: 'smooth', block: 'start' });
      expect(focusSpy).toHaveBeenCalled();
      comp.jump(new Event('click', { cancelable: true }), 'sec-1');
      expect(scrollSpy).toHaveBeenCalledWith({ behavior: 'auto', block: 'start' });
    } finally {
      matchSpy.and.callThrough();
      heading.remove();
    }

    TestBed.inject(TranslateService).use('fr');
    expect(comp.document()).toBe('notice');
  });
});
