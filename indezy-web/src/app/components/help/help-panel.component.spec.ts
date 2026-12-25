import { TestBed, fakeAsync, tick } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Router, provideRouter } from '@angular/router';
import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { MAT_DIALOG_DATA, MatDialogRef } from '@angular/material/dialog';
import { TranslateModule } from '@ngx-translate/core';
import { of } from 'rxjs';
import { HELP_ARTICLES } from './help-articles';
import { HelpPanelComponent, helpArticleFor } from './help-panel.component';
import { HelpSearchService } from './help-search.service';

describe('HelpPanelComponent', () => {
  it('finds the article of each page of the app, the getting started one elsewhere', () => {
    expect(helpArticleFor('/dashboard').slug).toBe('dashboard');
    expect(helpArticleFor('/projects/42?tab=journal').slug).toBe('pipeline');
    expect(helpArticleFor('/offers/7').slug).toBe('offers');
    expect(helpArticleFor('/contacts/2').slug).toBe('clients-contacts');
    expect(helpArticleFor('/invoices').slug).toBe('invoices-quotes');
    expect(helpArticleFor('/expenses').slug).toBe('invoices-quotes');
    expect(helpArticleFor('/network/messages').slug).toBe('network');
    expect(helpArticleFor('/profile#billing').slug).toBe('account');
    expect(helpArticleFor('/somewhere').slug).toBe('getting-started');
    expect(helpArticleFor('/aide/invoices-quotes').slug).toBe('invoices-quotes');
    expect(helpArticleFor('/en/help/simulators').slug).toBe('simulators');
    expect(helpArticleFor('/help/nonexistent-slug').slug).toBe(HELP_ARTICLES[0].slug);
  });

  it('shows the article and closes as it opens the full one', () => {
    const close = jasmine.createSpy('close');
    TestBed.configureTestingModule({
      imports: [HelpPanelComponent, TranslateModule.forRoot()],
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([]),
        { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: MAT_DIALOG_DATA, useValue: { slug: helpArticleFor('/offers').slug } }, { provide: MatDialogRef, useValue: { close } }]
    });
    const fixture = TestBed.createComponent(HelpPanelComponent);
    fixture.detectChanges();
    TestBed.inject(HttpTestingController).expectOne(request => request.url.endsWith('/offers.md')).flush('# The offer feed');
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('[data-help-panel]').textContent).toContain('The offer feed');
    fixture.componentInstance.close();
    expect(close).toHaveBeenCalled();
  });

  it('searches the help and opens what it finds in the panel', fakeAsync(() => {
    const invoices = HELP_ARTICLES.find(article => article.slug === 'invoices-quotes')!;
    const search = jasmine.createSpy('search').and.callFake((typed: string) => of(typed === 'zzz' ? [] : [{ article: invoices, excerpt: '…a CRA…' }]));
    TestBed.configureTestingModule({
      imports: [HelpPanelComponent, TranslateModule.forRoot()],
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([]),
        { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } }, { provide: HelpSearchService, useValue: { search } },
        { provide: MAT_DIALOG_DATA, useValue: { slug: helpArticleFor('/offers').slug } }, { provide: MatDialogRef, useValue: { close: () => undefined } }]
    });
    const fixture = TestBed.createComponent(HelpPanelComponent);
    const panel = fixture.componentInstance;
    fixture.detectChanges();
    const element = fixture.nativeElement as HTMLElement;
    // The support entries: a problem and a feature prefilled with the page, and the requests sent.
    expect(element.querySelector('[data-help-panel-problem]')!.getAttribute('href')).toContain('kind=PROBLEM');
    expect(element.querySelector('[data-help-panel-feature]')!.getAttribute('href')).toContain('kind=FEATURE');
    expect(element.querySelector('[data-help-panel-requests]')!.getAttribute('href')).toBe('/support#mine');

    panel.query.setValue('c');
    tick(200);
    expect(search).not.toHaveBeenCalled();
    panel.query.setValue('cra');
    tick(200);
    fixture.detectChanges();
    expect(element.querySelector('[data-help-panel-hit]')!.textContent).toContain('…a CRA…');
    // A screen reader hears how many, not the whole list.
    expect(element.querySelector('[data-help-panel-status]')!.getAttribute('role')).toBe('status');
    expect(element.querySelector('[data-help-panel-status]')!.textContent).toContain('help.found');
    element.querySelector<HTMLButtonElement>('[data-help-panel-hit="invoices-quotes"]')!.click();
    tick(200);
    fixture.detectChanges();
    expect(panel.article).toBe(invoices);
    expect(panel.hits).toBeNull();
    expect(panel.query.value).toBe('');

    panel.query.setValue('zzz');
    tick(200);
    fixture.detectChanges();
    expect(element.querySelector('[data-help-panel-no-hit]')).not.toBeNull();
    expect(element.querySelector('[data-help-panel-status]')!.textContent).toContain('help.noResult');
    TestBed.inject(HttpTestingController).match(() => true);
  }));

  it('scrolls to the section it was opened on, once', async () => {
    TestBed.configureTestingModule({
      imports: [HelpPanelComponent, TranslateModule.forRoot()],
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([]),
        { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: MAT_DIALOG_DATA, useValue: { slug: 'offers', section: { en: 'filter-and-sort', fr: 'filtrer-et-trier' } } },
        { provide: MatDialogRef, useValue: { close: () => undefined } }]
    });
    const fixture = TestBed.createComponent(HelpPanelComponent);
    fixture.detectChanges();
    const scroll = spyOn(Element.prototype, 'scrollIntoView');
    TestBed.inject(HttpTestingController).expectOne(request => request.url.endsWith('/fr/offers.md'))
      .flush('Intro\n\n## Lire le fil\n\nTexte\n\n## Filtrer et trier\n\nTexte');
    fixture.detectChanges();
    await new Promise(resolve => setTimeout(resolve));
    expect(scroll).toHaveBeenCalledTimes(1);
    expect((scroll.calls.mostRecent().object as Element).id).toBe('filtrer-et-trier');
    fixture.componentInstance.reveal();
    await new Promise(resolve => setTimeout(resolve));
    expect(scroll).toHaveBeenCalledTimes(1);
  });

  it('handles internal help links, app links, external links, unknown slug fallback, and clearSearch', fakeAsync(() => {
    const close = jasmine.createSpy('close');
    TestBed.configureTestingModule({
      imports: [HelpPanelComponent, TranslateModule.forRoot()],
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([]),
        { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: MAT_DIALOG_DATA, useValue: { slug: 'does-not-exist' } },
        { provide: MatDialogRef, useValue: { close } }]
    });
    const router = TestBed.inject(Router);
    const navSpy = spyOn(router, 'navigateByUrl').and.resolveTo(true);
    const fixture = TestBed.createComponent(HelpPanelComponent);
    const panel = fixture.componentInstance;
    fixture.detectChanges();

    // Unknown slug falls back to the first article
    expect(panel.article).toBe(HELP_ARTICLES[0]);

    // Known /help/:slug link switches article inside the panel
    expect(panel.handleLink('/help/simulators#rates')).toBeTrue();
    expect(panel.article.slug).toBe('simulators');
    expect(close).not.toHaveBeenCalled();

    // External and protocol-relative links return false and do not close or navigate
    expect(panel.handleLink('https://example.com')).toBeFalse();
    expect(panel.handleLink('//evil.example/phish')).toBeFalse();
    expect(close).not.toHaveBeenCalled();
    expect(navSpy).not.toHaveBeenCalled();

    // Unknown /help/:slug falls through to internal route navigation and closes
    expect(panel.handleLink('/help/unknown-article')).toBeTrue();
    expect(close).toHaveBeenCalledTimes(1);
    expect(navSpy).toHaveBeenCalledWith('/help/unknown-article');

    // Regular internal link closes and navigates
    expect(panel.handleLink('/invoices')).toBeTrue();
    expect(close).toHaveBeenCalledTimes(2);
    expect(navSpy).toHaveBeenCalledWith('/invoices');

    // clearSearch is a no-op when query is empty
    const emptyEvent = new KeyboardEvent('keydown', { key: 'Escape' });
    const emptyStop = spyOn(emptyEvent, 'stopPropagation');
    panel.clearSearch(emptyEvent);
    expect(emptyStop).not.toHaveBeenCalled();

    // clearSearch resets query, hits, searching and stops propagation when non-empty
    panel.query.setValue('cra');
    panel.hits = [];
    panel.searching = true;
    const activeEvent = new KeyboardEvent('keydown', { key: 'Escape' });
    const activeStop = spyOn(activeEvent, 'stopPropagation');
    panel.clearSearch(activeEvent);
    expect(activeStop).toHaveBeenCalled();
    expect(panel.query.value).toBe('');
    expect(panel.hits).toBeNull();
    expect(panel.searching).toBeFalse();

    // clearSearch without an event argument (e.g. clicking the clear button)
    panel.query.setValue('tva');
    panel.clearSearch();
    expect(panel.query.value).toBe('');

    tick(200);
    TestBed.inject(HttpTestingController).match(() => true);
  }));

  it('falls back to regex escaping when CSS.escape is unavailable', async () => {
    TestBed.configureTestingModule({
      imports: [HelpPanelComponent, TranslateModule.forRoot()],
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([]),
        { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: MAT_DIALOG_DATA, useValue: { slug: 'offers', section: { en: 'missing', fr: 'missing' } } },
        { provide: MatDialogRef, useValue: { close: () => undefined } }]
    });
    const fixture = TestBed.createComponent(HelpPanelComponent);
    const originalEscape = CSS.escape;
    Object.defineProperty(CSS, 'escape', { value: undefined, configurable: true, writable: true });
    try {
      fixture.detectChanges();
      TestBed.inject(HttpTestingController).expectOne(request => request.url.endsWith('/fr/offers.md')).flush('# Intro');
      fixture.detectChanges();
      await new Promise(resolve => setTimeout(resolve));
      expect(fixture.componentInstance.article.slug).toBe('offers');
    } finally {
      Object.defineProperty(CSS, 'escape', { value: originalEscape, configurable: true, writable: true });
    }
  });
});
