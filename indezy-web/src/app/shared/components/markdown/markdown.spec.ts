import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Router, provideRouter } from '@angular/router';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { BehaviorSubject } from 'rxjs';

import { ThemeService } from '../../theme/theme.service';
import { headingId, plainText, renderMarkdown } from './markdown';
import { MarkdownViewComponent } from './markdown-view.component';

describe('renderMarkdown', () => {
  it('gives the second-level headings ids and lists them, and frames the images with their caption', () => {
    const rendered = renderMarkdown('Intro\n\n## Créer une facture\n\n1. **Nouvelle facture**\n\n### Détail\n\n![Le tableau](/assets/help/screens/x-fr.jpg)');
    expect(rendered.headings).toEqual([{ id: 'creer-une-facture', text: 'Créer une facture' }]);
    expect(rendered.html).toContain('<h2 id="creer-une-facture">Créer une facture</h2>');
    expect(rendered.html).toContain('<h3>Détail</h3>');
    expect(rendered.html).toContain('<strong>Nouvelle facture</strong>');
    expect(rendered.html).toContain('<img src="/assets/help/screens/x-fr.jpg" alt="Le tableau" loading="lazy"><figcaption>Le tableau</figcaption>');
  });

  it('reads an article as plain text for the search, and names headings without accents', () => {
    expect(plainText('## Titre\n\n![image](/a.jpg) Voir [la facture](/help/x), **gras**')).toBe('Titre Voir la facture, gras');
    expect(headingId('Écrire à l’ESN !')).toBe('ecrire-a-l-esn');
    expect(headingId('Mise en œuvre')).toBe('mise-en-oeuvre');
    expect(renderMarkdown("## La page d'une opportunité").headings).toEqual([{ id: 'la-page-d-une-opportunite', text: "La page d'une opportunité" }]);
  });

  it('deduplicates heading ids, blocks unsafe links/HTML, adds external link attrs, and swaps dark screenshots', () => {
    const rendered = renderMarkdown('## Tips\n\n## Tips\n\n## !!!\n\n[Bad](javascript:alert(1))\n\n[Proto](//evil.example/phish)\n\n[Ext](https://example.org "External")\n\n[Mail](mailto:test@example.org)\n\n[Anchor](#tips)\n\n<script>x</script>\n\n![Unsafe](javascript:alert(1))\n\n![ProtoImg](//evil.example/a.png)\n\n![Shot](/assets/screens/offers-en-light.jpg)', { dark: true });
    expect(rendered.headings.map(h => h.id)).toEqual(['tips', 'tips-2', 'section-3']);
    expect(rendered.html).not.toContain('javascript:');
    expect(rendered.html).not.toContain('//evil.example');
    expect(rendered.html).not.toContain('<script>');
    expect(rendered.html).toContain('title="External" target="_blank" rel="noopener noreferrer"');
    expect(rendered.html).toContain('href="mailto:test@example.org"');
    expect(rendered.html).toContain('href="#tips"');
    expect(rendered.html).toContain('Unsafe');
    expect(rendered.html).toContain('ProtoImg');
    expect(rendered.html).toContain('/assets/screens/offers-en-dark.jpg');
  });
});

describe('MarkdownViewComponent', () => {
  function create(language: string) {
    TestBed.configureTestingModule({ imports: [MarkdownViewComponent, TranslateModule.forRoot()],
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])] });
    TestBed.inject(TranslateService).use(language);
    const fixture = TestBed.createComponent(MarkdownViewComponent);
    fixture.componentRef.setInput('folder', 'help');
    fixture.componentRef.setInput('name', 'network');
    fixture.detectChanges();
    return fixture;
  }

  it('loads the article in the interface\'s language, and follows its links within the app in place', () => {
    const fixture = create('en');
    const http = TestBed.inject(HttpTestingController);
    const headings: unknown[] = [];
    fixture.componentInstance.headings.subscribe(found => headings.push(found));
    http.expectOne('assets/help/en/network.md').flush('## Posts\n\nSee [the offers](/help/offers) or [the site](https://example.org).');
    fixture.detectChanges();
    const element: HTMLElement = fixture.nativeElement;
    expect(element.querySelector('h2#posts')?.textContent).toBe('Posts');
    expect(headings).toEqual([[{ id: 'posts', text: 'Posts' }]]);
    const navigate = spyOn(TestBed.inject(Router), 'navigateByUrl').and.resolveTo(true);
    (element.querySelector('a[href="/help/offers"]') as HTMLAnchorElement).click();
    expect(navigate).toHaveBeenCalledWith('/help/offers');
    const outside = element.querySelector('a[href="https://example.org"]') as HTMLAnchorElement;
    outside.addEventListener('click', event => event.preventDefault());
    outside.click();
    expect(outside.getAttribute('target')).toBe('_blank');
    expect(outside.getAttribute('rel')).toBe('noopener noreferrer');
  });

  it('reads French by default, and says when the article cannot be loaded', () => {
    const fixture = create('fr');
    const http = TestBed.inject(HttpTestingController);
    http.expectOne('assets/help/fr/network.md').flush('', { status: 404, statusText: 'Not Found' });
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('[data-markdown-missing]')).not.toBeNull();

    // Retry reloads the article
    fixture.componentInstance.retry();
    http.expectOne('assets/help/fr/network.md').flush('## OK');
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('h2#ok')).not.toBeNull();
  });

  it('rewrites localized help links, honors linkHandler & modifier clicks, reloads on input change, and swaps dark theme images', () => {
    const isDark$ = new BehaviorSubject(false);
    TestBed.configureTestingModule({
      imports: [MarkdownViewComponent, TranslateModule.forRoot()],
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([]),
        { provide: ThemeService, useValue: { isDark$ } }]
    });
    TestBed.inject(TranslateService).use('fr');
    const fixture = TestBed.createComponent(MarkdownViewComponent);
    fixture.componentRef.setInput('folder', 'help');
    fixture.componentRef.setInput('name', 'offers');
    fixture.componentRef.setInput('helpBasePath', '/aide');
    fixture.detectChanges();
    // Theme flip and direct renderCurrent() while sourceText is still null are safe no-ops
    isDark$.next(true);
    isDark$.next(false);
    (fixture.componentInstance as unknown as { renderCurrent(): void }).renderCurrent();

    const http = TestBed.inject(HttpTestingController);
    http.expectOne('assets/help/fr/offers.md')
      .flush('[All](/help) [Sub](/help/pipeline) [Inv](/invoices) ![Img](/assets/screens/a-fr-light.jpg)');
    fixture.detectChanges();

    const navigate = spyOn(TestBed.inject(Router), 'navigateByUrl').and.resolveTo(true);
    const el = fixture.nativeElement as HTMLElement;

    // Localized rewrites for /help, /help/*, and pass-through for /invoices
    (el.querySelector('a[href="/help"]') as HTMLAnchorElement).click();
    expect(navigate).toHaveBeenCalledWith('/aide');
    (el.querySelector('a[href="/help/pipeline"]') as HTMLAnchorElement).click();
    expect(navigate).toHaveBeenCalledWith('/aide/pipeline');
    (el.querySelector('a[href="/invoices"]') as HTMLAnchorElement).click();
    expect(navigate).toHaveBeenCalledWith('/invoices');

    // Ctrl+click is ignored (prevent default on host after component handler so Chrome does not open a new tab)
    navigate.calls.reset();
    const invLink = el.querySelector('a[href="/invoices"]')!;
    const prevent = (event: Event) => event.preventDefault();
    el.addEventListener('click', prevent);
    const ctrlEvt = new MouseEvent('click', { bubbles: true, cancelable: true, ctrlKey: true });
    invLink.dispatchEvent(ctrlEvt);
    el.removeEventListener('click', prevent);
    expect(navigate).not.toHaveBeenCalled();

    // Custom linkHandler intercepts when returning true
    const handler = jasmine.createSpy('linkHandler').and.returnValue(true);
    fixture.componentRef.setInput('linkHandler', handler);
    fixture.detectChanges();
    http.expectOne('assets/help/fr/offers.md').flush('[Sub](/help/pipeline) ![Img](/assets/screens/a-fr-light.jpg)');
    fixture.detectChanges();
    (el.querySelector('a[href="/help/pipeline"]') as HTMLAnchorElement).click();
    expect(handler).toHaveBeenCalledWith('/help/pipeline', jasmine.any(MouseEvent));
    expect(navigate).not.toHaveBeenCalled();

    // Dark theme switch re-renders images
    isDark$.next(true);
    fixture.detectChanges();
    expect(el.innerHTML).toContain('/assets/screens/a-fr-dark.jpg');

    // Protocol-relative anchor and href-less anchor are NOT routed internally via Router.navigateByUrl
    navigate.calls.reset();
    const fakeProto = document.createElement('a');
    fakeProto.setAttribute('href', '//evil.example/phish');
    el.appendChild(fakeProto);
    const bareAnchor = document.createElement('a');
    el.appendChild(bareAnchor);
    el.addEventListener('click', prevent);
    fakeProto.click();
    bareAnchor.click();
    el.removeEventListener('click', prevent);
    expect(navigate).not.toHaveBeenCalled();

    // linkHandler returning false falls through to router.navigateByUrl; clicking non-link is a no-op
    handler.and.returnValue(false);
    (el.querySelector('a[href="/help/pipeline"]') as HTMLAnchorElement).click();
    expect(navigate).toHaveBeenCalledWith('/aide/pipeline');
    navigate.calls.reset();
    el.click();
    expect(navigate).not.toHaveBeenCalled();

    // Language switch reloads article
    TestBed.inject(TranslateService).use('en');
    http.expectOne('assets/help/en/offers.md').flush('## English');
    fixture.detectChanges();
    expect(el.querySelector('h2#english')).not.toBeNull();
  });
});
