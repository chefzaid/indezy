import { Injectable, Injector, inject } from '@angular/core';
import { Title } from '@angular/platform-browser';
import { RouterStateSnapshot, TitleStrategy } from '@angular/router';
import { TranslateService } from '@ngx-translate/core';
import { BehaviorSubject, Subject, combineLatest, map, merge, of, switchMap } from 'rxjs';

/** The browser tab's name on a page whose route names none, and after each page's own. */
export const APP_NAME = 'Indezy';

/**
 * Names each page in the browser tab, its history and for screen readers (WCAG 2.4.2): a route's `title` is a translation
 * key, shown as "Invoices – Indezy" in the language chosen and again when it changes. A route without one shows "Indezy",
 * so a page never keeps the name of the one before; pages naming themselves (the home page, a public profile) set their
 * own title once they have loaded, and a record's page names its record with {@link nameCurrentPage}.
 */
@Injectable({ providedIn: 'root' })
export class TranslatedTitleStrategy extends TitleStrategy {
  private readonly title = inject(Title);
  /** Read on the first page shown, not when the router is made: the translations' loader reaches the router itself. */
  private readonly injector = inject(Injector);
  private translate?: TranslateService;
  private readonly keys = new Subject<string | undefined>();
  /** The record the page shows, once loaded: "Développeur Java · Acme – Indezy"; forgotten on the next page. */
  private readonly record = new BehaviorSubject<string | undefined>(undefined);

  private start(): TranslateService {
    const translate = this.injector.get(TranslateService);
    this.keys.pipe(
      // Named again once the translations arrive (the first page is often shown before) and when the language changes.
      switchMap(key => combineLatest([key ? merge(of(key), translate.onLangChange, translate.onFallbackLangChange,
        translate.onTranslationChange).pipe(map(() => this.named(translate, key))) : of(APP_NAME), this.record]).pipe(
        map(([section, record]) => record ? `${record} – ${APP_NAME}` : section)))
    ).subscribe(title => this.title.setTitle(title));
    return translate;
  }

  /** The page's name, or the app's alone while its translation has not arrived. */
  private named(translate: TranslateService, key: string): string {
    const name: unknown = translate.instant(key);
    return typeof name === 'string' && name !== key ? `${name} – ${APP_NAME}` : APP_NAME;
  }

  override updateTitle(snapshot: RouterStateSnapshot): void {
    this.translate ??= this.start();
    this.record.next(undefined);
    this.keys.next(this.buildTitle(snapshot));
  }

  /** Names the page after the record it shows (blank parts left out), instead of its section, until the next page. */
  nameCurrentPage(...parts: (string | null | undefined)[]): void {
    const name = parts.map(part => part?.trim()).filter(part => !!part).join(' · ');
    this.record.next(name || undefined);
  }
}
