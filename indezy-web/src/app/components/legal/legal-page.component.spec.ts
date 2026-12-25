import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { ActivatedRoute, Router, convertToParamMap, provideRouter } from '@angular/router';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { BehaviorSubject } from 'rxjs';

import { AuthService } from '../../services/auth/auth.service';
import { PublicSeoService } from '../../shared/services/public-seo.service';
import { TranslatedTitleStrategy } from '../../shared/services/translated-title.strategy';
import { LegalPageComponent } from './legal-page.component';

describe('LegalPageComponent', () => {
  let params$: BehaviorSubject<ReturnType<typeof convertToParamMap>>;
  let auth: jasmine.SpyObj<AuthService>;
  let pageTitle: jasmine.SpyObj<TranslatedTitleStrategy>;
  let seo: jasmine.SpyObj<PublicSeoService>;
  let router: Router;
  let fixture: ComponentFixture<LegalPageComponent>;

  function create(doc: string | null, authenticated = false, lang = 'fr'): LegalPageComponent {
    TestBed.resetTestingModule();
    params$ = new BehaviorSubject(convertToParamMap(doc ? { document: doc } : {}));
    auth = jasmine.createSpyObj('AuthService', ['isAuthenticated']);
    auth.isAuthenticated.and.returnValue(authenticated);
    pageTitle = jasmine.createSpyObj('TranslatedTitleStrategy', ['nameCurrentPageAfter']);
    seo = jasmine.createSpyObj('PublicSeoService', ['apply']);

    TestBed.configureTestingModule({
      imports: [LegalPageComponent, TranslateModule.forRoot()],
      providers: [
        provideRouter([]),
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: ActivatedRoute, useValue: { paramMap: params$.asObservable() } },
        { provide: AuthService, useValue: auth },
        { provide: TranslatedTitleStrategy, useValue: pageTitle },
        { provide: PublicSeoService, useValue: seo }
      ]
    });
    const translate = TestBed.inject(TranslateService);
    translate.use(lang);
    router = TestBed.inject(Router);
    spyOn(router, 'navigate').and.resolveTo(true);
    fixture = TestBed.createComponent(LegalPageComponent);
    fixture.detectChanges();
    return fixture.componentInstance;
  }

  it('loads valid legal documents, redirects invalid slugs, and updates SEO head when unauthenticated', () => {
    const component = create('privacy', false, 'en');
    expect(component.document()).toBe('privacy');
    expect(pageTitle.nameCurrentPageAfter).toHaveBeenCalledWith('legal.privacy');
    expect(seo.apply).toHaveBeenCalledWith(jasmine.objectContaining({ canonicalPath: '/legal/privacy', language: 'en' }));

    // Switching to an invalid slug falls back to notice and redirects
    params$.next(convertToParamMap({ document: 'unknown-doc' }));
    expect(component.document()).toBe('notice');
    expect(router.navigate).toHaveBeenCalledWith(['/legal/notice'], { replaceUrl: true });

    // Language change refreshes head
    seo.apply.calls.reset();
    TestBed.inject(TranslateService).use('fr');
    expect(seo.apply).toHaveBeenCalledWith(jasmine.objectContaining({ language: 'fr' }));
  });

  it('skips public SEO when authenticated and handles TOC headings and anchor jumps', () => {
    const component = create(null, true, 'fr');
    expect(component.document()).toBe('notice');
    expect(seo.apply).not.toHaveBeenCalled();

    component.showHeadings([
      { id: 'sec-1', text: 'Section 1' },
      { id: 'sec-2', text: 'Section 2' },
      { id: 'sec-3', text: 'Section 3' }
    ]);
    expect(component.headings.length).toBe(3);

    // Jump to missing element is a safe no-op
    const prevent = jasmine.createSpy('preventDefault');
    component.jump({ preventDefault: prevent } as unknown as Event, 'missing-id');
    expect(prevent).toHaveBeenCalled();

    // Jump to existing element scrolls and focuses it
    const target = document.createElement('h2');
    target.id = 'sec-1';
    document.body.appendChild(target);
    try {
      const scrollSpy = spyOn(target, 'scrollIntoView');
      const focusSpy = spyOn(target, 'focus');
      component.jump({ preventDefault: jasmine.createSpy() } as unknown as Event, 'sec-1');
      expect(scrollSpy).toHaveBeenCalled();
      expect(target.getAttribute('tabindex')).toBe('-1');
      expect(focusSpy).toHaveBeenCalledWith({ preventScroll: true });
    } finally {
      target.remove();
    }
  });
});
