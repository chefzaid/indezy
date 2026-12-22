import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { TranslateModule, TranslateService } from '@ngx-translate/core';

import { PublicPageHeaderComponent } from './public-page-header.component';
import { LANGUAGE_STORAGE_KEY } from '../../locale/app-locale';

describe('PublicPageHeaderComponent', () => {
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
});
