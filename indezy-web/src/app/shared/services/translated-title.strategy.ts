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
  /** The record the page shows, once loaded, as text or a translation key; forgotten on the next page. */
  private readonly record = new BehaviorSubject<{ text?: string; key?: string } | undefined>(undefined);

  private start(): TranslateService {
    const translate = this.injector.get(TranslateService);
    this.keys.pipe(
      // Named again once the translations arrive (the first page is often shown before) and when the language changes.
      switchMap(key => combineLatest([this.record, merge(of(key), translate.onLangChange, translate.onFallbackLangChange,
        translate.onTranslationChange)]).pipe(map(([record]) => {
        // The record's name, else the section's, else the app's alone.
        const name = (record?.key ? this.translated(translate, record.key) : record?.text) ?? this.translated(translate, key);
        return name ? `${name} – ${APP_NAME}` : APP_NAME;
      })))
    ).subscribe(title => this.title.setTitle(title));
    return translate;
  }

  /** The text of a key, none while its translation has not arrived. */
  private translated(translate: TranslateService, key: string | undefined): string | undefined {
    const name: unknown = key ? translate.instant(key) : undefined;
    return typeof name === 'string' && name !== key && name.trim() ? name : undefined;
  }

  override updateTitle(snapshot: RouterStateSnapshot): void {
    this.translate ??= this.start();
    this.record.next(undefined);
    this.keys.next(this.buildTitle(snapshot));
  }

  /** Names the page after the record it shows (blank parts left out), instead of its section, until the next page. */
  nameCurrentPage(...parts: (string | null | undefined)[]): void {
    const name = parts.map(part => part?.trim()).filter(part => !!part).join(' · ');
    this.record.next(name ? { text: name } : undefined);
  }

  /** Names the page after a record whose name is a translation key (a help article), in the language chosen. */
  nameCurrentPageAfter(key: string): void {
    this.record.next({ key });
  }
}
