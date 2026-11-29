import { Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { Title } from '@angular/platform-browser';
import { TitleStrategy, provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { TranslateModule, TranslateService } from '@ngx-translate/core';

import en from '../../../assets/i18n/en.json';
import fr from '../../../assets/i18n/fr.json';
import { routes } from '../../app.routes';
import { TranslatedTitleStrategy } from './translated-title.strategy';

@Component({ selector: 'app-blank', template: '' })
class BlankComponent {
}

describe('TranslatedTitleStrategy', () => {
  let title: Title;
  let translate: TranslateService;

  beforeEach(() => {
    TestBed.configureTestingModule({
      imports: [TranslateModule.forRoot()],
      providers: [
        provideRouter([
          { path: 'invoices', title: 'invoices.title', component: BlankComponent },
          { path: 'clients', title: 'clients.title', children: [{ path: ':id', component: BlankComponent }] },
          { path: 'shared-cv', component: BlankComponent }
        ]),
        { provide: TitleStrategy, useExisting: TranslatedTitleStrategy }
      ]
    });
    translate = TestBed.inject(TranslateService);
    translate.setTranslation('en', { invoices: { title: 'Invoices' }, clients: { title: 'Clients' },
      help: { articles: { faq: { title: 'Questions' } } } });
    translate.setTranslation('fr', { invoices: { title: 'Factures' }, clients: { title: 'Clients' },
      help: { articles: { faq: { title: 'Questions fréquentes' } } } });
    translate.use('en');
    title = TestBed.inject(Title);
  });

  it('names each page in the language chosen, again when it changes', async () => {
    const harness = await RouterTestingHarness.create();
    await harness.navigateByUrl('/invoices');
    expect(title.getTitle()).toBe('Invoices – Indezy');

    translate.use('fr');
    expect(title.getTitle()).toBe('Factures – Indezy');

    // A page of a section takes the section's name.
    await harness.navigateByUrl('/clients/4');
    expect(title.getTitle()).toBe('Clients – Indezy');
  });

  it("names a record's page after the record until the next page", async () => {
    const harness = await RouterTestingHarness.create();
    const strategy = TestBed.inject(TranslatedTitleStrategy);
    await harness.navigateByUrl('/clients/4');
    strategy.nameCurrentPage('Acme', ' ', null);
    expect(title.getTitle()).toBe('Acme – Indezy');
    strategy.nameCurrentPage('Développeur Java', 'Acme');
    expect(title.getTitle()).toBe('Développeur Java · Acme – Indezy');

    translate.use('fr');
    expect(title.getTitle()).toBe('Développeur Java · Acme – Indezy');

    await harness.navigateByUrl('/invoices');
    expect(title.getTitle()).toBe('Factures – Indezy');
    strategy.nameCurrentPage('', undefined);
    expect(title.getTitle()).toBe('Factures – Indezy');

    // A record named by a translation key, a help article, follows the language.
    strategy.nameCurrentPageAfter('help.articles.faq.title');
    expect(title.getTitle()).toBe('Questions fréquentes – Indezy');
    translate.use('en');
    expect(title.getTitle()).toBe('Questions – Indezy');
  });

  it('names a page whose route names none after the app, never after the page before', async () => {
    const harness = await RouterTestingHarness.create();
    await harness.navigateByUrl('/invoices');
    await harness.navigateByUrl('/shared-cv');
    expect(title.getTitle()).toBe('Indezy');

    translate.use('fr');
    expect(title.getTitle()).toBe('Indezy');
  });

  it('gives the pages of the app titles that both languages translate', () => {
    const keys: string[] = [];
    const walk = (list: typeof routes) => list.forEach(route => {
      if (typeof route.title === 'string') {
        keys.push(route.title);
      }
      walk(route.children ?? []);
    });
    walk(routes);
    const text = (translations: object, key: string) => key.split('.').reduce<unknown>((node, part) =>
      (node as Record<string, unknown> | undefined)?.[part], translations);
    expect(keys.length).toBeGreaterThan(50);
    expect(keys.filter(key => typeof text(en, key) !== 'string' || typeof text(fr, key) !== 'string')).toEqual([]);
  });
});
