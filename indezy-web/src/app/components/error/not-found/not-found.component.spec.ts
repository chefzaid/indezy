import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import en from '../../../../assets/i18n/en.json';
import { AuthService } from '../../../services/auth/auth.service';
import { NotFoundComponent } from './not-found.component';

describe('NotFoundComponent', () => {
  let auth: jasmine.SpyObj<AuthService>;

  beforeEach(() => {
    auth = jasmine.createSpyObj('AuthService', ['isAuthenticated']);
    auth.isAuthenticated.and.returnValue(true);
    TestBed.configureTestingModule({
      imports: [NotFoundComponent, TranslateModule.forRoot()],
      providers: [provideRouter([]), { provide: AuthService, useValue: auth }]
    });
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('en', en);
    translate.use('en');
  });

  it('explains that the page does not exist and links signed-in visitors to the dashboard', () => {
    const fixture = TestBed.createComponent(NotFoundComponent);
    fixture.detectChanges();
    const element = fixture.nativeElement as HTMLElement;

    expect(element.querySelector('.error-title')!.textContent!.trim()).toBe(en.errors.notFoundTitle);
    expect(element.querySelector('.error-message')!.textContent!.trim()).toBe(en.errors.notFoundMessage);
    expect(element.querySelector('.error-icon mat-icon')!.textContent).toBe('search_off');
    const link = element.querySelector<HTMLAnchorElement>('.error-actions a');
    expect(link).not.toBeNull();
    expect(link!.getAttribute('href')).toBe('/dashboard');
  });

  it('links signed-out visitors back to the public home page', () => {
    auth.isAuthenticated.and.returnValue(false);
    const fixture = TestBed.createComponent(NotFoundComponent);
    fixture.detectChanges();
    const link = (fixture.nativeElement as HTMLElement).querySelector<HTMLAnchorElement>('.error-actions a');
    expect(link!.getAttribute('href')).toBe('/');
  });
});
