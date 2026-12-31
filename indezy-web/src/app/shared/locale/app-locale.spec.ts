import { LOCALE_ID } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { MAT_DATE_LOCALE } from '@angular/material/core';
import { AppDateAdapter, LANGUAGE_STORAGE_KEY, currentLanguage, documentLanguage, fromIsoDate, getAppLocale, getSavedLanguage, provideAppLocale, resolvedLocale, toIsoDate } from './app-locale';

describe('app locale helpers', () => {
  it('serializes local calendar days without a UTC shift', () => {
    expect(toIsoDate(new Date(2026, 9, 15, 0, 30))).toBe('2026-10-15');
    expect(toIsoDate('2026-10-15T00:00:00')).toBe('2026-10-15');
    expect(toIsoDate(null)).toBeUndefined();
    expect(toIsoDate(new Date('invalid'))).toBeUndefined();
  });

  it('parses ISO calendar days as local dates', () => {
    const date = fromIsoDate('2026-10-15')!;
    expect([date.getFullYear(), date.getMonth(), date.getDate()]).toEqual([2026, 9, 15]);
    expect(fromIsoDate(undefined)).toBeNull();
  });

  it('reads a date written another way as the browser does, and nothing from what is no date', () => {
    expect(fromIsoDate('October 15, 2026')!.getDate()).toBe(15);
    expect(fromIsoDate('not a date')).toBeNull();
    expect(toIsoDate('2026-10')).toBe('2026-10');
  });

  it('speaks the language saved in the toolbar, French by default or when the browser keeps nothing', () => {
    localStorage.setItem(LANGUAGE_STORAGE_KEY, 'en');
    expect(getSavedLanguage()).toBe('en');
    expect(getAppLocale()).toBe('en-US');
    localStorage.removeItem(LANGUAGE_STORAGE_KEY);
    expect(getSavedLanguage()).toBe('fr');
    expect(getAppLocale('fr')).toBe('fr-FR');
    spyOn(localStorage, 'getItem').and.throwError('storage blocked');
    expect(getSavedLanguage()).toBe('fr');
  });

  it('reads active ngx-translate language via getCurrentLang() first and maps to document language', () => {
    expect(currentLanguage({ getCurrentLang: () => 'en', currentLang: 'fr' })).toBe('en');
    expect(currentLanguage({ getCurrentLang: () => '', currentLang: 'fr' })).toBe('fr');
    expect(currentLanguage({ currentLang: 'en' })).toBe('en');
    expect(currentLanguage({ currentLang: 'de' })).toBe('fr');
    expect(currentLanguage(null, 'en')).toBe('en');
    expect(documentLanguage({ getCurrentLang: () => 'en' })).toBe('EN');
    expect(documentLanguage({ getCurrentLang: () => 'fr' })).toBe('FR');
  });
});

describe('AppDateAdapter', () => {
  function adapterFor(locale: string): AppDateAdapter {
    TestBed.configureTestingModule({
      providers: [AppDateAdapter, { provide: MAT_DATE_LOCALE, useValue: locale }]
    });
    return TestBed.inject(AppDateAdapter);
  }

  it('reads day-first input in French', () => {
    const date = adapterFor('fr-FR').parse('12/08/2026', null)!;
    expect([date.getFullYear(), date.getMonth(), date.getDate()]).toEqual([2026, 7, 12]);
  });

  it('rejects impossible day-first dates', () => {
    const adapter = adapterFor('fr-FR');
    expect(adapter.isValid(adapter.parse('31/02/2026', null)!)).toBeFalse();
  });

  it('keeps month-first parsing for US English', () => {
    const date = adapterFor('en-US').parse('12/08/2026', null)!;
    expect([date.getMonth(), date.getDate()]).toEqual([11, 8]);
  });

  it('wires LOCALE_ID and MAT_DATE_LOCALE via provideAppLocale()', () => {
    localStorage.setItem(LANGUAGE_STORAGE_KEY, 'en');
    TestBed.configureTestingModule({ providers: [provideAppLocale()] });
    expect(TestBed.inject(LOCALE_ID)).toBe('en-US');
    expect(TestBed.inject(MAT_DATE_LOCALE)).toBe('en-US');
    localStorage.removeItem(LANGUAGE_STORAGE_KEY);
  });

  it('resolves active formatting locale dynamically with LOCALE_ID fallback', () => {
    expect(resolvedLocale({ getCurrentLang: () => 'en' }, 'fr-FR')).toBe('en-US');
    expect(resolvedLocale({ getCurrentLang: () => 'fr' }, 'en-US')).toBe('fr-FR');
    expect(resolvedLocale({ getCurrentLang: () => '' }, 'en-US')).toBe('en-US');
    expect(resolvedLocale(null, undefined)).toBe('fr-FR');
  });
});
