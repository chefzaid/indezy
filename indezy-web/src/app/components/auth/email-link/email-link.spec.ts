import { TestBed } from '@angular/core/testing';
import { ActivatedRoute, Router, convertToParamMap, provideRouter } from '@angular/router';
import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { TranslateModule } from '@ngx-translate/core';
import { Subject, of, throwError } from 'rxjs';

import { AuthService } from '../../../services/auth/auth.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ForgotPasswordComponent } from './forgot-password.component';
import { ResetPasswordComponent } from './reset-password.component';
import { VerifyEmailComponent } from './verify-email.component';

describe('Email link pages', () => {
  let auth: jasmine.SpyObj<AuthService>;
  let notifications: jasmine.SpyObj<NotificationService>;

  /** A link's token after `#` as emailed now, or in `?token=` as emailed before (`inQuery`). */
  function configure(token: string | null, inQuery = false): void {
    TestBed.resetTestingModule();
    auth = jasmine.createSpyObj('AuthService', ['forgotPassword', 'resetPassword', 'verifyEmail', 'resendVerification']);
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    TestBed.configureTestingModule({
      imports: [TranslateModule.forRoot()],
      providers: [provideRouter([]), { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } }, { provide: AuthService, useValue: auth },
        { provide: NotificationService, useValue: notifications },
        { provide: ActivatedRoute, useValue: { snapshot: { fragment: inQuery ? null : token,
          queryParamMap: convertToParamMap(token && inQuery ? { token } : {}) } } }]
    });
    spyOn(TestBed.inject(Router), 'navigateByUrl').and.resolveTo(true);
  }

  it('asks for a reset link and says it went, whether an account exists or not', () => {
    configure(null);
    auth.forgotPassword.and.returnValue(of(undefined));
    const fixture = TestBed.createComponent(ForgotPasswordComponent);
    fixture.detectChanges();
    fixture.componentInstance.form.setValue({ email: 'lea@example.com' });
    fixture.componentInstance.send();
    fixture.detectChanges();
    expect(auth.forgotPassword).toHaveBeenCalledWith('lea@example.com');
    expect((fixture.nativeElement as HTMLElement).querySelector('[data-forgot-sent]')).not.toBeNull();
  });

  it('asks nothing for an address that is not one, and says when the link could not be sent', () => {
    configure(null);
    const fixture = TestBed.createComponent(ForgotPasswordComponent);
    fixture.detectChanges();
    fixture.componentInstance.form.setValue({ email: 'lea' });
    fixture.componentInstance.send();
    expect(auth.forgotPassword).not.toHaveBeenCalled();

    auth.forgotPassword.and.returnValue(throwError(() => new Error('down')));
    fixture.componentInstance.form.setValue({ email: ' lea@example.com ' });
    fixture.componentInstance.send();
    fixture.detectChanges();
    expect(auth.forgotPassword).toHaveBeenCalledWith('lea@example.com');
    expect(notifications.error).toHaveBeenCalledWith('auth.reset.sendError');
    expect(fixture.componentInstance.sending).toBeFalse();
    expect(fixture.componentInstance.sent).toBeFalse();
  });

  it('sets the new password typed twice, and says when the link expired', () => {
    configure('abc');
    auth.resetPassword.and.returnValue(of({ token: 't', user: { id: 1, email: 'lea@example.com', firstName: 'Léa', lastName: 'M' } }));
    const fixture = TestBed.createComponent(ResetPasswordComponent);
    fixture.detectChanges();
    fixture.componentInstance.form.setValue({ password: 'NewPassword1', confirm: 'Different1' });
    expect(fixture.componentInstance.form.hasError('mismatch')).toBeTrue();
    fixture.componentInstance.form.setValue({ password: 'NewPassword1', confirm: 'NewPassword1' });
    fixture.componentInstance.save();
    expect(auth.resetPassword).toHaveBeenCalledWith('abc', 'NewPassword1');
    expect(TestBed.inject(Router).navigateByUrl).toHaveBeenCalledWith('/dashboard');

    auth.resetPassword.and.returnValue(of({ token: '', user: { id: 1, email: 'lea@example.com', firstName: 'Léa', lastName: 'M' } }));
    fixture.componentInstance.save();
    expect(TestBed.inject(Router).navigateByUrl).toHaveBeenCalledWith('/login');

    auth.resetPassword.and.returnValue(throwError(() => ({ status: 400, error: { field: 'password' } })));
    fixture.componentInstance.save();
    fixture.detectChanges();
    expect(fixture.componentInstance.expired).toBeFalse();
    expect(notifications.error).toHaveBeenCalledWith('auth.reset.saveError');

    auth.resetPassword.and.returnValue(throwError(() => ({ status: 400 })));
    fixture.componentInstance.save();
    fixture.detectChanges();
    expect((fixture.nativeElement as HTMLElement).querySelector('[data-reset-expired]')).not.toBeNull();
  });

  it('guards reset password against missing token, invalid/in-flight submits, fieldErrors, and non-400 errors', () => {
    // Missing token immediately shows expired state and save() is a no-op
    configure(null);
    const noToken = TestBed.createComponent(ResetPasswordComponent);
    noToken.detectChanges();
    expect((noToken.nativeElement as HTMLElement).querySelector('[data-reset-expired]')).not.toBeNull();
    noToken.componentInstance.save();
    expect(auth.resetPassword).not.toHaveBeenCalled();

    configure('tok');
    const fixture = TestBed.createComponent(ResetPasswordComponent);
    fixture.detectChanges();
    const component = fixture.componentInstance;

    // Invalid form save() returns early
    component.save();
    expect(auth.resetPassword).not.toHaveBeenCalled();

    // Mismatch validator preserves existing confirm errors and handles repeated mismatches
    component.form.setValue({ password: 'NewPassword1', confirm: 'Wrong1' });
    expect(component.form.controls.confirm.hasError('mismatch')).toBeTrue();
    component.form.controls.password.setValue('NewPassword2');
    expect(component.form.controls.confirm.hasError('mismatch')).toBeTrue();
    component.form.controls.confirm.setValue('NewPassword2');
    component.form.controls.confirm.setErrors({ custom: true, mismatch: true });
    component.form.updateValueAndValidity();
    expect(component.form.controls.confirm.errors).toEqual({ custom: true });
    component.form.controls.confirm.setErrors({ mismatch: true });
    component.form.updateValueAndValidity();
    expect(component.form.controls.confirm.errors).toBeNull();

    // Visibility toggles
    const toggleButtons = (fixture.nativeElement as HTMLElement).querySelectorAll<HTMLButtonElement>('button[matSuffix]');
    toggleButtons[0].click();
    toggleButtons[1].click();
    expect(component.hidePassword).toBeFalse();
    expect(component.hideConfirm).toBeFalse();

    // In-flight guard prevents duplicate resetPassword calls
    const pending = new Subject<{ token: string; user: { id: number; email: string; firstName: string; lastName: string } }>();
    auth.resetPassword.and.returnValue(pending.asObservable());
    component.save();
    component.save();
    expect(auth.resetPassword).toHaveBeenCalledTimes(1);
    pending.error({ status: 400, error: { fieldErrors: { password: 'too weak' } } });
    expect(component.expired).toBeFalse();
    expect(notifications.error).toHaveBeenCalledWith('auth.reset.saveError');

    auth.resetPassword.and.returnValue(throwError(() => ({ status: 500 })));
    component.save();
    expect(component.expired).toBeFalse();
  });

  it('confirms the email on explicit click and offers resend when the link fails', () => {
    configure('xyz');
    auth.verifyEmail.and.returnValue(of({ token: 't', user: { id: 1, email: 'lea@example.com', firstName: 'Léa', lastName: 'M' } }));
    const fixture = TestBed.createComponent(VerifyEmailComponent);
    fixture.detectChanges();
    // Never auto-consumes on page load (protects single-use links from mail scanners).
    expect(auth.verifyEmail).not.toHaveBeenCalled();
    fixture.componentInstance.confirm();
    expect(auth.verifyEmail).toHaveBeenCalledWith('xyz');
    expect(TestBed.inject(Router).navigateByUrl).toHaveBeenCalledWith('/dashboard');

    // A link emailed before, its token in the query, still works on click.
    configure('old', true);
    auth.verifyEmail.and.returnValue(of({ token: 't', user: { id: 1, email: 'lea@example.com', firstName: 'Léa', lastName: 'M' } }));
    const oldFixture = TestBed.createComponent(VerifyEmailComponent);
    oldFixture.detectChanges();
    oldFixture.componentInstance.confirm();
    expect(auth.verifyEmail).toHaveBeenCalledWith('old');

    configure('used');
    auth.verifyEmail.and.returnValue(throwError(() => ({ status: 400 })));
    auth.resendVerification.and.returnValue(of(undefined));
    const failed = TestBed.createComponent(VerifyEmailComponent);
    failed.detectChanges();
    failed.componentInstance.confirm();
    failed.detectChanges();
    expect((failed.nativeElement as HTMLElement).querySelector('[data-verify-failed]')).not.toBeNull();
    failed.componentInstance.resendEmail.setValue('lea@example.com');
    failed.componentInstance.resend();
    failed.detectChanges();
    expect(auth.resendVerification).toHaveBeenCalledWith('lea@example.com');
    expect((failed.nativeElement as HTMLElement).querySelector('[data-verify-resent]')).not.toBeNull();

    // Missing token sets failed immediately; confirm() is a no-op; invalid email & resend error paths handled
    configure(null);
    const missing = TestBed.createComponent(VerifyEmailComponent);
    missing.detectChanges();
    const mc = missing.componentInstance;
    expect(mc.failed).toBeTrue();
    mc.confirm();
    expect(auth.verifyEmail).not.toHaveBeenCalled();

    mc.resend(); // invalid blank email -> no-op
    expect(auth.resendVerification).not.toHaveBeenCalled();

    mc.resendEmail.setValue('lea@example.com');
    mc.resending = true;
    mc.resend(); // in-flight guard
    expect(auth.resendVerification).not.toHaveBeenCalled();

    mc.resending = false;
    auth.resendVerification.and.returnValue(throwError(() => new Error('500')));
    mc.resend();
    expect(mc.resending).toBeFalse();
    expect(notifications.error).toHaveBeenCalledWith('auth.verification.resendError');

    // In-flight confirm() guard
    configure('inflight');
    const pending = new Subject<{ token: string; user: { id: number; email: string; firstName: string; lastName: string } }>();
    auth.verifyEmail.and.returnValue(pending.asObservable());
    const inflight = TestBed.createComponent(VerifyEmailComponent);
    inflight.detectChanges();
    inflight.componentInstance.confirm();
    inflight.componentInstance.confirm();
    expect(auth.verifyEmail).toHaveBeenCalledTimes(1);
  });
});
