import { HttpErrorResponse } from '@angular/common/http';
import { TestBed } from '@angular/core/testing';
import { ActivatedRoute, Router, convertToParamMap, provideRouter } from '@angular/router';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';
import en from '../../../../assets/i18n/en.json';
import fr from '../../../../assets/i18n/fr.json';
import { LoginResponse } from '../../../models/auth.models';
import { AuthService } from '../../../services/auth/auth.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { LoginComponent } from './login.component';

describe('LoginComponent', () => {
  let auth: jasmine.SpyObj<AuthService>;
  let notification: jasmine.SpyObj<NotificationService>;
  let navigateByUrl: jasmine.Spy;

  /** Creates the page as opened from `/login`, optionally with the `returnUrl` a guard added. */
  function create(returnUrl?: string, params: Record<string, string> = {}): LoginComponent {
    auth = jasmine.createSpyObj('AuthService', ['login', 'isAuthenticated', 'startSsoLogin', 'restoreSso', 'resendVerification']);
    notification = jasmine.createSpyObj('NotificationService', ['success', 'info', 'errorText', 'error', 'release']);
    TestBed.configureTestingModule({
      imports: [LoginComponent, TranslateModule.forRoot()],
      providers: [
        provideRouter([]),
        { provide: ActivatedRoute, useValue: { snapshot: { queryParamMap: convertToParamMap(returnUrl ? { returnUrl, ...params } : params) } } },
        { provide: AuthService, useValue: auth },
        { provide: NotificationService, useValue: notification }
      ]
    });
    navigateByUrl = spyOn(TestBed.inject(Router), 'navigateByUrl');
    return TestBed.createComponent(LoginComponent).componentInstance;
  }

  function fill(component: LoginComponent, email = 'jean.dupont@example.test', password = 'Password123!'): void {
    component.loginForm.patchValue({ email, password });
    component.loginForm.markAllAsTouched();
  }

  function failWith(error: HttpErrorResponse): void {
    auth.login.and.returnValue(throwError(() => error));
  }

  it('sends a visitor who is already signed in to the dashboard', () => {
    const component = create();
    auth.isAuthenticated.and.returnValue(true);
    component.ngOnInit();
    expect(navigateByUrl).toHaveBeenCalledWith('/dashboard');
  });

  it('stays on the page for a visitor who is not signed in', () => {
    const component = create();
    auth.isAuthenticated.and.returnValue(false);
    component.ngOnInit();
    expect(navigateByUrl).not.toHaveBeenCalled();
  });

  it('signs in with the email and password only and returns to the requested page', () => {
    const component = create('/projects?project=42');
    auth.login.and.returnValue(of({ token: 'jwt' } as LoginResponse));
    fill(component);
    component.onSubmit();
    expect(auth.login).toHaveBeenCalledWith({ email: 'jean.dupont@example.test', password: 'Password123!' });
    expect(notification.success).toHaveBeenCalledWith('auth.loginSuccess');
    expect(navigateByUrl).toHaveBeenCalledWith('/projects?project=42');
    expect(component.isLoading).toBeFalse();
  });

  it('signs in with an address pasted with stray spaces, sent without them', () => {
    const component = create();
    auth.login.and.returnValue(of({ token: 'jwt' } as LoginResponse));
    fill(component, '  jean.dupont@example.test ');
    expect(component.loginForm.valid).toBeTrue();
    component.onSubmit();
    expect(auth.login).toHaveBeenCalledWith({ email: 'jean.dupont@example.test', password: 'Password123!' });
  });

  it('does not send an incomplete form', () => {
    const component = create();
    fill(component, 'not-an-email');
    component.onSubmit();
    expect(auth.login).not.toHaveBeenCalled();
  });

  it('asks for the authenticator code when the account requires it, then sends it with the password', () => {
    const component = create();
    failWith(new HttpErrorResponse({ status: 401, error: { twoFactorRequired: true } }));
    fill(component);
    component.onSubmit();
    expect(component.needsTotpCode).toBeTrue();
    expect(notification.info).toHaveBeenCalledWith('auth.totpRequired');
    expect(notification.errorText).not.toHaveBeenCalled();
    expect(component.loginForm.valid).toBeFalse();

    component.loginForm.patchValue({ totpCode: '12345' });
    expect(component.loginForm.valid).toBeFalse();
    component.loginForm.patchValue({ totpCode: '123456' });
    expect(component.loginForm.valid).toBeTrue();
    auth.login.and.returnValue(of({ token: 'jwt' } as LoginResponse));
    component.onSubmit();
    expect(auth.login).toHaveBeenCalledWith({ email: 'jean.dupont@example.test', password: 'Password123!', totpCode: '123456' });
    expect(navigateByUrl).toHaveBeenCalledWith('/dashboard');
  });

  it('explains a failed sign-in by its cause', () => {
    const component = create();
    fill(component);
    const messageFor = (status: number): string => {
      failWith(new HttpErrorResponse({ status }));
      component.onSubmit();
      expect(notification.errorText.calls.mostRecent().args[1]).toBe(5000);
      return notification.errorText.calls.mostRecent().args[0];
    };
    expect(messageFor(401)).toBe('auth.invalidCredentials');
    // Signing in right after a session ended: its hold on errors ends, the refusal shows.
    expect(notification.release).toHaveBeenCalled();
    expect(messageFor(429)).toBe('auth.tooManyAttempts');
    expect(messageFor(0)).toBe('auth.serverUnavailable');
    expect(messageFor(500)).toBe('auth.loginError');
    expect(component.needsTotpCode).toBeFalse();
    expect(component.isLoading).toBeFalse();
  });

  it('explains the field errors', () => {
    const component = create();
    fill(component, '', '');
    expect(component.getErrorMessage('email')).toBe('auth.emailRequired');
    expect(component.getErrorMessage('password')).toBe('auth.passwordRequired');
    fill(component, 'not-an-email', 'abc');
    expect(component.getErrorMessage('email')).toBe('common.invalidEmail');
    expect(component.getErrorMessage('password')).toBe('');
    fill(component);
    expect(component.getErrorMessage('email')).toBe('');
  });

  it('hands the Keycloak sign-in over to the auth service', () => {
    create().onSsoLogin();
    expect(auth.startSsoLogin).toHaveBeenCalled();
  });

  it('asks an account to confirm its email first, and sends the link again', () => {
    const component = create();
    fill(component);
    failWith(new HttpErrorResponse({ status: 403, error: { emailVerificationRequired: true } }));
    component.onSubmit();
    expect(component.unverifiedEmail).toBe('jean.dupont@example.test');
    auth.resendVerification.and.returnValue(of(undefined));
    component.resendVerification();
    expect(auth.resendVerification).toHaveBeenCalledWith('jean.dupont@example.test');
    expect(notification.success).toHaveBeenCalledWith('auth.verification.resent');
  });

  it('says an account is on hold and restores it with the password given', () => {
    const component = create();
    fill(component);
    failWith(new HttpErrorResponse({ status: 409, error: { accountOnHold: true, purgeOn: '2026-12-17' } }));
    component.onSubmit();
    expect(component.onHold).toBe('2026-12-17');
    expect(component.heldThroughSso).toBeFalse();
    auth.login.and.returnValue(of({ token: 'jwt' } as LoginResponse));
    component.restore();
    expect(auth.login).toHaveBeenCalledWith(jasmine.objectContaining({ email: 'jean.dupont@example.test', restore: true }));
    expect(notification.success).toHaveBeenCalledWith('auth.restored');
    expect(navigateByUrl).toHaveBeenCalledWith('/dashboard');
    expect(component.onHold).toBeNull();
  });

  it('restores an account on hold through Keycloak, or says it could not', () => {
    const component = create(undefined, { onHold: '2026-12-17', sso: '1' });
    auth.isAuthenticated.and.returnValue(true);
    component.ngOnInit();
    expect(navigateByUrl).not.toHaveBeenCalled();
    expect(component.heldThroughSso).toBeTrue();
    auth.restoreSso.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    component.restore();
    expect(notification.error).toHaveBeenCalledWith('auth.restoreError');
    auth.restoreSso.and.returnValue(of({ token: 'jwt' } as LoginResponse));
    component.restore();
    expect(notification.success).toHaveBeenCalledWith('auth.restored');
    expect(navigateByUrl).toHaveBeenCalledWith('/dashboard');
  });

  it('shows the hold and its restore button, in French too', () => {
    create(undefined, { onHold: '2026-12-17' });
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('fr', fr);
    translate.use('fr');
    const fixture = TestBed.createComponent(LoginComponent);
    auth.isAuthenticated.and.returnValue(false);
    fixture.detectChanges();
    const element: HTMLElement = fixture.nativeElement;
    expect(element.querySelector('[data-account-on-hold]')?.textContent).toContain('Ce compte est suspendu');
    expect((element.querySelector('[data-restore-account]') as HTMLButtonElement).disabled).toBeTrue();
  });

  it('clears TOTP state on email change, notifies on ssoTwoFactor, guards resend/restore, and formats minlength error', () => {
    const component = create(undefined, { ssoTwoFactor: '1' });
    auth.isAuthenticated.and.returnValue(false);
    component.ngOnInit();
    expect(notification.info).toHaveBeenCalledWith('auth.ssoTwoFactorRequired');

    // Trigger TOTP requirement then change email -> resets TOTP state and validators
    fill(component);
    failWith(new HttpErrorResponse({ status: 401, error: { twoFactorRequired: true } }));
    component.onSubmit();
    expect(component.needsTotpCode).toBeTrue();
    component.loginForm.patchValue({ totpCode: '123456' });
    component.loginForm.get('email')!.setValue('other@example.test');
    expect(component.needsTotpCode).toBeFalse();
    expect(component.loginForm.get('totpCode')!.value).toBe('');

    // resendVerification guards and error path
    component.resendVerification();
    expect(auth.resendVerification).not.toHaveBeenCalled();
    component.unverifiedEmail = 'u@example.test';
    component.resending = true;
    component.resendVerification();
    expect(auth.resendVerification).not.toHaveBeenCalled();
    component.resending = false;
    auth.resendVerification.and.returnValue(throwError(() => new Error('smtp')));
    component.resendVerification();
    expect(component.resending).toBeFalse();
    expect(notification.error).toHaveBeenCalledWith('auth.verification.resendError');

    // restore() guard while isLoading
    component.isLoading = true;
    component.restore();
    expect(auth.restoreSso).not.toHaveBeenCalled();
    component.isLoading = false;

    // minlength error message and unknown field
    component.loginForm.get('password')!.setErrors({ minlength: { requiredLength: 8 } });
    expect(component.getErrorMessage('password')).toBe('auth.passwordMinLength');
    expect(component.getErrorMessage('unknown')).toBe('');
  });
});

describe('LoginComponent template', () => {
  it('shows the email placeholder in the current language', async () => {
    await TestBed.configureTestingModule({
      imports: [LoginComponent, TranslateModule.forRoot()],
      providers: [
        provideRouter([]),
        { provide: AuthService, useValue: jasmine.createSpyObj('AuthService', ['login', 'isAuthenticated']) },
        { provide: NotificationService, useValue: jasmine.createSpyObj('NotificationService', ['success', 'info', 'errorText', 'release']) }
      ]
    }).compileComponents();
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('fr', fr);
    translate.setTranslation('en', en);
    translate.use('fr');
    const fixture = TestBed.createComponent(LoginComponent);
    fixture.detectChanges();
    const email = (): HTMLInputElement => fixture.nativeElement.querySelector('input[formControlName="email"]');

    expect(email().placeholder).toBe('votre@email.com');

    translate.use('en');
    fixture.detectChanges();
    expect(email().placeholder).toBe('your@email.com');
  });

});
