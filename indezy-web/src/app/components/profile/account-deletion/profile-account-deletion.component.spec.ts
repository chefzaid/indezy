import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { Router, provideRouter } from '@angular/router';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';

import { AccountDeletionService } from '../../../services/account/account-deletion.service';
import { AuthService } from '../../../services/auth/auth.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ProfileAccountDeletionComponent } from './profile-account-deletion.component';
import en from '../../../../assets/i18n/en.json';

describe('ProfileAccountDeletionComponent', () => {
  let api: jasmine.SpyObj<AccountDeletionService>;
  let auth: jasmine.SpyObj<AuthService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  let fixture: ComponentFixture<ProfileAccountDeletionComponent>;
  let navigate: jasmine.Spy;

  function create(email = 'camille@example.test', sso = false): HTMLElement {
    api = jasmine.createSpyObj('AccountDeletionService', ['request']);
    auth = jasmine.createSpyObj('AuthService', ['getUser', 'forgetSession', 'isSsoSession']);
    auth.getUser.and.returnValue(email ? { id: 1, email, firstName: 'Camille', lastName: 'Durand' } as never : null);
    auth.isSsoSession.and.returnValue(sso);
    notifications = jasmine.createSpyObj('NotificationService', ['error']);
    TestBed.configureTestingModule({
      imports: [ProfileAccountDeletionComponent, TranslateModule.forRoot()],
      providers: [provideRouter([]), { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: AccountDeletionService, useValue: api }, { provide: AuthService, useValue: auth },
        { provide: NotificationService, useValue: notifications }]
    });
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('en', en);
    translate.use('en');
    navigate = spyOn(TestBed.inject(Router), 'navigate').and.returnValue(Promise.resolve(true));
    fixture = TestBed.createComponent(ProfileAccountDeletionComponent);
    fixture.detectChanges();
    return fixture.nativeElement;
  }

  it("asks for the account's email and password, then puts it on hold and signs out", () => {
    const element = create();
    (element.querySelector('[data-account-delete]') as HTMLButtonElement).click();
    fixture.detectChanges();
    const confirm = element.querySelector('[data-account-delete-confirm]')!;
    expect(confirm.textContent).toContain('Messages you sent stay with the members you wrote to');
    const submit = element.querySelector('[data-account-delete-submit]') as HTMLButtonElement;
    expect(submit.disabled).toBeTrue();
    fixture.componentInstance.confirmation.setValue('someone@example.test');
    fixture.detectChanges();
    expect(submit.disabled).toBeTrue();
    fixture.componentInstance.delete();
    expect(api.request).not.toHaveBeenCalled();
    fixture.componentInstance.confirmation.setValue(' Camille@Example.test ');
    fixture.detectChanges();
    // Still disabled until current password is entered on password sessions.
    expect(submit.disabled).toBeTrue();
    fixture.componentInstance.currentPassword.setValue('Password123!');
    fixture.detectChanges();
    expect(submit.disabled).toBeFalse();
    api.request.and.returnValue(of({ purgeOn: '2026-12-17' }));
    submit.click();
    expect(api.request).toHaveBeenCalledWith('Camille@Example.test', 'Password123!', undefined);
    expect(auth.forgetSession).toHaveBeenCalled();
    expect(navigate).toHaveBeenCalledWith(['/login'], { queryParams: { onHold: '2026-12-17' } });
  });

  it('says when the account could not be put on hold, and closes without deleting', () => {
    const element = create();
    fixture.componentInstance.ask(true);
    fixture.componentInstance.confirmation.setValue('camille@example.test');
    fixture.componentInstance.currentPassword.setValue('Password123!');
    api.request.and.returnValue(throwError(() => new Error('down')));
    fixture.componentInstance.delete();
    expect(notifications.error).toHaveBeenCalledWith('profile.deletion.error');
    expect(fixture.componentInstance.sending).toBeFalse();
    fixture.detectChanges();
    (element.querySelector('[data-account-delete-cancel]') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(element.querySelector('[data-account-delete-confirm]')).toBeNull();
    expect(auth.forgetSession).not.toHaveBeenCalled();
  });

  it('confirms nothing without a signed-in account', () => {
    create('');
    fixture.componentInstance.confirmation.setValue('');
    expect(fixture.componentInstance.confirmed).toBeFalse();
  });

  it('allows SSO sessions without password, passes trimmed TOTP, and ignores concurrent delete calls', () => {
    create('camille@example.test', true);
    const comp = fixture.componentInstance;
    expect(comp.requiresPassword).toBeFalse();
    comp.confirmation.setValue('camille@example.test');
    comp.totpCode.setValue(' 123456 ');
    expect(comp.confirmed).toBeTrue();

    comp.sending = true;
    comp.delete();
    expect(api.request).not.toHaveBeenCalled();

    comp.sending = false;
    api.request.and.returnValue(of({ purgeOn: '2026-12-20' }));
    comp.delete();
    expect(api.request).toHaveBeenCalledWith('camille@example.test', undefined, '123456');
  });

  it('defaults requiresPassword to true when AuthService omits isSsoSession', () => {
    TestBed.resetTestingModule();
    TestBed.configureTestingModule({
      imports: [ProfileAccountDeletionComponent, TranslateModule.forRoot()],
      providers: [
        provideRouter([]),
        { provide: AccountDeletionService, useValue: jasmine.createSpyObj('AccountDeletionService', ['request']) },
        { provide: AuthService, useValue: { getUser: () => ({ email: 'a@b.test' }), forgetSession: () => undefined } },
        { provide: NotificationService, useValue: jasmine.createSpyObj('NotificationService', ['success', 'error']) }
      ]
    });
    const f = TestBed.createComponent(ProfileAccountDeletionComponent);
    expect(f.componentInstance.requiresPassword).toBeTrue();
  });
});
