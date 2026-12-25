import { HttpErrorResponse } from '@angular/common/http';
import { TestBed } from '@angular/core/testing';
import { FormBuilder, FormGroup } from '@angular/forms';
import { Router, RouterModule } from '@angular/router';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';
import en from '../../../../assets/i18n/en.json';
import fr from '../../../../assets/i18n/fr.json';
import { LoginResponse } from '../../../models/auth.models';
import { AuthService } from '../../../services/auth/auth.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { RegisterComponent } from './register.component';

describe('RegisterComponent', () => {
  let auth: jasmine.SpyObj<AuthService>;
  let router: jasmine.SpyObj<Router>;
  let notification: jasmine.SpyObj<NotificationService>;
  let component: RegisterComponent;
  const translate = {
    instant: (key: string, params?: Record<string, unknown>) => params ? `${key} ${JSON.stringify(params)}` : key
  } as unknown as TranslateService;

  beforeEach(() => {
    auth = jasmine.createSpyObj('AuthService', ['register', 'isAuthenticated', 'resendVerification']);
    router = jasmine.createSpyObj('Router', ['navigate']);
    notification = jasmine.createSpyObj('NotificationService', ['success', 'error', 'errorText']);
    component = new RegisterComponent(new FormBuilder(), auth, router, notification, translate);
  });

  function fill(password: string, confirmPassword = password): void {
    component.registerForm.setValue({
      firstName: 'Jean', lastName: 'Dupont', email: 'jean.dupont@example.test', password, confirmPassword
    });
    component.registerForm.markAllAsTouched();
  }

  it('redirects visitors who are already signed in to the dashboard', () => {
    auth.isAuthenticated.and.returnValue(true);
    component.ngOnInit();
    expect(router.navigate).toHaveBeenCalledWith(['/dashboard']);
  });

  it('limits the password to the 72 bytes the server can hash, counting accented letters as 2', () => {
    fill('é'.repeat(36));
    expect(component.registerForm.valid).toBeTrue();
    expect(component.getErrorMessage('password')).toBe('');

    fill('é'.repeat(37));
    expect(component.registerForm.valid).toBeFalse();
    expect(component.getErrorMessage('password')).toBe('common.passwordMaxBytes {"max":72}');
    component.onSubmit();
    expect(auth.register).not.toHaveBeenCalled();
  });

  it('explains the other field errors', () => {
    fill('abc', 'abd');
    expect(component.getErrorMessage('password')).toBe('common.minChars {"count":8}');
    expect(component.getErrorMessage('confirmPassword')).toBe('common.passwordMismatch');
    component.registerForm.patchValue({ firstName: '', email: 'not-an-email', password: '', confirmPassword: '' });
    expect(component.getErrorMessage('firstName')).toBe('auth.firstNameRequired');
    expect(component.getErrorMessage('password')).toBe('auth.passwordRequired');
    expect(component.getErrorMessage('confirmPassword')).toBe('auth.confirmPasswordRequired');
    expect(component.getErrorMessage('email')).toBe('common.invalidEmail');
    expect(component.getErrorMessage('lastName')).toBe('');
  });

  it('registers an address pasted with stray spaces, sent without them', () => {
    auth.register.and.returnValue(of({ token: 'jwt' } as LoginResponse));
    fill('Password123!');
    component.registerForm.patchValue({ email: ' jean.dupont@example.test  ' });
    expect(component.registerForm.valid).toBeTrue();
    component.onSubmit();
    expect(auth.register).toHaveBeenCalledWith({
      firstName: 'Jean', lastName: 'Dupont', email: 'jean.dupont@example.test', password: 'Password123!'
    });
  });

  it('registers the account without the confirmation and opens the dashboard', () => {
    auth.register.and.returnValue(of({ token: 'jwt' } as LoginResponse));
    fill('Password123!');
    component.onSubmit();
    expect(auth.register).toHaveBeenCalledWith({
      firstName: 'Jean', lastName: 'Dupont', email: 'jean.dupont@example.test', password: 'Password123!'
    });
    expect(notification.success).toHaveBeenCalledWith('auth.registerSuccess');
    expect(router.navigate).toHaveBeenCalledWith(['/dashboard']);
    expect(component.isLoading).toBeFalse();
  });

  it('says to open the link sent when the email is confirmed first, and sends it again', () => {
    auth.register.and.returnValue(of({ emailVerificationRequired: true } as LoginResponse));
    fill('Password123!');
    component.onSubmit();
    expect(component.awaitingEmail).toBe('jean.dupont@example.test');
    expect(router.navigate).not.toHaveBeenCalled();
    auth.resendVerification.and.returnValue(of(undefined));
    component.resend();
    expect(auth.resendVerification).toHaveBeenCalledWith('jean.dupont@example.test');
  });

  it('reports an existing account only for a conflict', () => {
    const failWith = (status: number): string => {
      auth.register.and.returnValue(throwError(() => new HttpErrorResponse({ status })));
      component.onSubmit();
      return notification.errorText.calls.mostRecent().args[0];
    };
    fill('Password123!');
    expect(failWith(409)).toBe('auth.emailExists');
    expect(failWith(429)).toBe('auth.tooManyAttempts');
    expect(failWith(400)).toBe('auth.registerError');
    expect(failWith(0)).toBe('auth.serverUnavailable');
    expect(component.isLoading).toBeFalse();
  });

  it('guards resend/submit concurrency, reports resend errors, and keeps non-authenticated visitors', () => {
    auth.isAuthenticated.and.returnValue(false);
    component.ngOnInit();
    expect(router.navigate).not.toHaveBeenCalled();

    // Resend ignored before awaitingEmail or while resending
    component.resend();
    expect(auth.resendVerification).not.toHaveBeenCalled();
    component.awaitingEmail = 'jean.dupont@example.test';
    component.resending = true;
    component.resend();
    expect(auth.resendVerification).not.toHaveBeenCalled();

    // Resend error resets resending and reports error
    component.resending = false;
    auth.resendVerification.and.returnValue(throwError(() => new Error('smtp')));
    component.resend();
    expect(component.resending).toBeFalse();
    expect(notification.error).toHaveBeenCalledWith('auth.verification.resendError');

    // Duplicate submit ignored while loading
    fill('Password123!');
    component.isLoading = true;
    component.onSubmit();
    expect(auth.register).not.toHaveBeenCalled();

    // Clearing passwordMismatch keeps other errors on confirmPassword and clears errors when it was the only one
    const confirmCtrl = component.registerForm.get('confirmPassword')!;
    component.registerForm.get('password')!.setValue('SamePass123!');
    confirmCtrl.setValue('SamePass123!');
    confirmCtrl.setErrors({ required: true, passwordMismatch: true });
    component.passwordMatchValidator(component.registerForm);
    expect(confirmCtrl.hasError('required')).toBeTrue();
    expect(confirmCtrl.hasError('passwordMismatch')).toBeFalse();

    confirmCtrl.setErrors({ passwordMismatch: true });
    component.passwordMatchValidator(component.registerForm);
    expect(confirmCtrl.errors).toBeNull();
    expect(component.getErrorMessage('nonexistent')).toBe('');

    // Empty form group without controls does not throw in passwordMatchValidator
    expect(() => component.passwordMatchValidator(new FormGroup({}))).not.toThrow();
    // Handles nullish form values safely when form is manually valid
    component.isLoading = false;
    component.registerForm = new FormGroup({});
    auth.register.and.returnValue(of({ token: 'jwt' } as LoginResponse));
    component.onSubmit();
    expect(auth.register).toHaveBeenCalled();
  });
});

describe('RegisterComponent template', () => {
  it('names the password visibility buttons in the current language and reports their state', async () => {
    await TestBed.configureTestingModule({
      imports: [RegisterComponent, RouterModule.forRoot([]), TranslateModule.forRoot()],
      providers: [
        { provide: AuthService, useValue: jasmine.createSpyObj('AuthService', ['register', 'isAuthenticated']) },
        { provide: NotificationService, useValue: jasmine.createSpyObj('NotificationService', ['success', 'errorText']) }
      ]
    }).compileComponents();
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('fr', fr);
    translate.setTranslation('en', en);
    translate.use('fr');
    const fixture = TestBed.createComponent(RegisterComponent);
    fixture.detectChanges();
    const toggles = (): HTMLButtonElement[] => Array.from(fixture.nativeElement.querySelectorAll('form button[aria-pressed]'));
    const labels = (): (string | null)[] => toggles().map(button => button.getAttribute('aria-label'));

    expect(labels()).toEqual(['Masquer le mot de passe', 'Masquer la confirmation du mot de passe']);

    translate.use('en');
    fixture.detectChanges();
    expect(labels()).toEqual(['Hide password', 'Hide password confirmation']);

    // The name stays the same while aria-pressed reports whether the password is hidden, as on the login page.
    toggles()[0].click();
    fixture.detectChanges();
    expect(toggles().map(button => button.getAttribute('aria-pressed'))).toEqual(['false', 'true']);
    expect(fixture.nativeElement.querySelector('input[formControlName="password"]').type).toBe('text');
  });
});
