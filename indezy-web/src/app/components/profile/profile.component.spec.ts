import { HttpErrorResponse } from '@angular/common/http';
import { Subject, of, throwError } from 'rxjs';
import { UserPreferences, UserProfile } from '../../models/user-management.models';
import { ProfileComponent } from './profile.component';
import { TestBed, fakeAsync, tick } from '@angular/core/testing';
import { Router } from '@angular/router';
import { profileTestBed, profile } from './profile-test-bed.spec';
import { LANGUAGE_STORAGE_KEY } from '../../shared/locale/app-locale';
import { CopyService } from '../../shared/services/copy.service';
import { BIO_MAX } from '../../shared/utils/text-limits';

describe('ProfileComponent', () => {
  const bed = profileTestBed();

  describe('loading', () => {
    it('fills every form from the profile and its preferences', () => {
      const component = bed.create().componentInstance;

      expect(component.userProfile).toEqual(profile);
      expect(component.profileForm.value).toEqual(jasmine.objectContaining({
        firstName: 'Ada', lastName: 'Lovelace', email: 'ada@example.com', city: 'Paris', position: 'Tech lead',
        skills: ['Java', 'Angular'], languages: ['Anglais'], targetDailyRate: 650
      }));
      expect(component.profileForm.value.birthDate).toEqual(new Date(1990, 4, 12));
      expect(component.profileForm.value.availabilityDate).toEqual(new Date(2026, 10, 2));
      expect(component.preferencesForm.value).toEqual(jasmine.objectContaining({
        theme: 'dark', language: 'fr', inactivityDays: 30
      }));
      expect(component.isLoading).toBeFalse();
    });

    it('defaults missing preferences and profile lists', () => {
      const component = bed.create(of({ id: 1, firstName: 'Ada', lastName: 'Lovelace', email: 'ada@example.com' }),
        { theme: 'light', language: 'fr' } as UserPreferences).componentInstance;

      expect(component.profileForm.value).toEqual(jasmine.objectContaining({
        birthDate: null, availabilityDate: null, targetDailyRate: null, skills: [], languages: []
      }));
      expect(component.preferencesForm.value).toEqual(jasmine.objectContaining({ followUpDays: 5, autoArchive: false,
        contactRetentionYears: 0 }));
    });

    it('shows a spinner until the profile arrives, then the personal information tab', () => {
      const loaded = new Subject<UserProfile>();
      const fixture = bed.create(loaded);

      expect(bed.text(fixture)).toContain('profile.loading');
      expect(fixture.nativeElement.querySelector('app-profile-personal-info')).toBeNull();

      loaded.next(profile);

      expect(bed.text(fixture)).not.toContain('profile.loading');
      expect(bed.text(fixture)).toContain('Ada Lovelace');
      expect(bed.text(fixture)).toContain('profile.tabs.personalInfo');
    });

    it('reports a profile that cannot be loaded', () => {
      const fixture = bed.create(throwError(() => new Error('offline')));

      expect(bed.notifications.error).toHaveBeenCalledWith('profile.errors.loadingProfile');
      expect(bed.consoleError).toHaveBeenCalled();
      expect(fixture.componentInstance.isLoading).toBeFalse();
      expect(fixture.nativeElement.querySelector('.profile-content')).toBeNull();
    });

    it('reads whether two-factor authentication is on, and keeps it off when that fails', () => {
      const component = bed.create().componentInstance;
      expect(component.twoFactorEnabled).toBeFalse();

      bed.users.getSecuritySettings.and.returnValue(of({ twoFactorEnabled: true, lastPasswordChange: new Date() }));
      component.ngOnInit();
      expect(component.twoFactorEnabled).toBeTrue();

      component.twoFactorEnabled = false;
      bed.users.getSecuritySettings.and.returnValue(throwError(() => new Error('offline')));
      component.ngOnInit();
      expect(component.twoFactorEnabled).toBeFalse();
    });
  });

  describe('tabs', () => {
    it('opens the tab a link names, the public page and the network counting only while on', async () => {
      const fixture = bed.create();
      const component = fixture.componentInstance;
      const router = TestBed.inject(Router);
      const opened = async (tab: string): Promise<number> => {
        await router.navigateByUrl(`/?tab=${tab}`);
        component.selectedTabIndex = 0;
        component.ngOnInit();
        return component.selectedTabIndex;
      };
      // With every feature on: 7 tabs before the public page, then the network, the privacy tab and the account's.
      expect(await opened('billing')).toBe(6);
      expect(await opened('personal')).toBe(0);
      expect(await opened('security')).toBe(1);
      // The car of the kilometre scale, as the expense dialog links it.
      expect(await opened('preferences')).toBe(2);
      expect(await opened('notifications')).toBe(3);
      expect(await opened('offers')).toBe(4);
      expect(await opened('emails')).toBe(5);
      expect(await opened('public')).toBe(7);
      expect(await opened('network')).toBe(8);
      expect(await opened('privacy')).toBe(9);
      expect(await opened('account')).toBe(10);
      expect(await opened('unknown')).toBe(0);

      component.openTab('preferences');
      expect(component.selectedTabIndex).toBe(2);
      component.openTab('notifications');
      expect(component.selectedTabIndex).toBe(3);
      component.openTab('offers');
      expect(component.selectedTabIndex).toBe(4);
      component.openTab('publicPage');
      expect(component.selectedTabIndex).toBe(7);
      component.openTab('network');
      expect(component.selectedTabIndex).toBe(8);
      component.openTab('account');
      expect(component.selectedTabIndex).toBe(10);
    });
  });

  it('asks before leaving a tab changed and not saved, once it was opened', () => {
    const component = bed.create().componentInstance;
    expect(component.hasUnsavedChanges()).toBeFalse();
    const tab = (unsaved: boolean) => ({ hasUnsavedChanges: () => unsaved });
    // The billing, public page and network tabs, found by the token they provide as they load with their tab.
    const parts = [tab(false), tab(false), tab(false)];
    component['unsavedParts'] = parts as never;
    component['emailTemplates'] = tab(false) as unknown as typeof component['emailTemplates'];
    component['aiSettings'] = tab(false) as unknown as typeof component['aiSettings'];
    expect(component.hasUnsavedChanges()).toBeFalse();
    for (const index of [0, 1, 2]) {
      parts[index] = tab(true);
      expect(component.hasUnsavedChanges()).withContext(`part ${index}`).toBeTrue();
      parts[index] = tab(false);
    }
    for (const name of ['emailTemplates', 'aiSettings'] as const) {
      component[name] = tab(true) as never;
      expect(component.hasUnsavedChanges()).withContext(name).toBeTrue();
      component[name] = tab(false) as never;
    }
  });

  describe('personal information', () => {
    it('saves the profile with ISO dates and confirms when the suggestion inputs did not change', () => {
      const component = bed.create().componentInstance;
      bed.users.updateUserProfile.and.returnValue(of({ ...profile, skills: ['Angular', 'Java'], phone: '0700000000' }));
      // The datepicker gives local midnight, whatever the time zone.
      component.profileForm.patchValue({ phone: '0700000000', birthDate: new Date(1990, 4, 12), availabilityDate: new Date(2026, 11, 1) });
      component.profileForm.markAsDirty();
      // Changed and not saved, leaving would lose it; saved, the page is left without a question.
      expect(component.hasUnsavedChanges()).toBeTrue();

      component.onUpdateProfile();
      expect(component.hasUnsavedChanges()).toBeFalse();

      expect(bed.users.updateUserProfile).toHaveBeenCalledWith(jasmine.objectContaining({
        phone: '0700000000', birthDate: '1990-05-12', availabilityDate: '2026-12-01'
      }));
      expect(bed.notifications.success).toHaveBeenCalledWith('profile.updateSuccess');
      expect(bed.notifications.successWithAction).not.toHaveBeenCalled();
      expect(component.isUpdating).toBeFalse();
      expect(component.userProfile!.phone).toBe('0700000000');
    });

    it('sends empty dates as null', () => {
      const component = bed.create().componentInstance;
      bed.users.updateUserProfile.and.returnValue(of(profile));
      component.profileForm.patchValue({ birthDate: null, availabilityDate: null });

      component.onUpdateProfile();

      expect(bed.users.updateUserProfile).toHaveBeenCalledWith(jasmine.objectContaining({ birthDate: null, availabilityDate: null }));
    });

    it('offers to see the new search suggestions when the job title changed', () => {
      const component = bed.create().componentInstance;
      const action = new Subject<void>();
      bed.notifications.successWithAction.and.returnValue(action);
      bed.users.updateUserProfile.and.returnValue(of({ ...profile, position: 'Architect' }));

      component.onUpdateProfile();

      expect(bed.notifications.successWithAction).toHaveBeenCalledWith('profile.updateSuccessSuggestions', 'profile.seeSuggestions', 8000);
      expect(bed.notifications.success).not.toHaveBeenCalled();
      expect(bed.navigate).not.toHaveBeenCalled();

      action.next();
      expect(bed.navigate).toHaveBeenCalledWith(['/offers'], { state: { openSuggestions: true } });
    });

    it('treats a changed city or daily rate as new suggestion inputs', () => {
      const component = bed.create().componentInstance;
      bed.notifications.successWithAction.and.returnValue(new Subject<void>());

      bed.users.updateUserProfile.and.returnValue(of({ ...profile, city: 'Lyon' }));
      component.onUpdateProfile();
      bed.users.updateUserProfile.and.returnValue(of({ ...profile, city: 'Lyon', targetDailyRate: 700 }));
      component.onUpdateProfile();

      expect(bed.notifications.successWithAction).toHaveBeenCalledTimes(2);
    });

    it('shows the profile again as saved once the AI rewrite of the CV is approved', () => {
      const component = bed.create().componentInstance;
      const rewritten = { ...profile, position: 'Architecte Java', bio: 'b'.repeat(BIO_MAX) };
      bed.users.getUserProfile.and.returnValue(of(rewritten));

      component.cvRewritten();

      expect(component.userProfile).toEqual(rewritten);
      expect(component.profileForm.value.position).toBe('Architecte Java');
      expect(component.profileForm.valid).toBeTrue();
    });

    it('keeps a bio as long as the AI rewrite writes it savable, not a longer one', () => {
      const component = bed.create().componentInstance;
      // The rewrite of the CV writes its summary, up to BIO_MAX, as the bio.
      component.profileForm.patchValue({ bio: 'b'.repeat(BIO_MAX) });
      expect(component.profileForm.get('bio')!.valid).toBeTrue();
      component.profileForm.patchValue({ bio: 'b'.repeat(BIO_MAX + 1) });
      expect(component.profileForm.get('bio')!.hasError('maxlength')).toBeTrue();
    });

    it('does not save an invalid profile', () => {
      const component = bed.create().componentInstance;
      component.profileForm.patchValue({ email: 'not-an-email' });

      component.onUpdateProfile();

      expect(bed.users.updateUserProfile).not.toHaveBeenCalled();
    });

    it('reports a profile that cannot be saved', () => {
      const component = bed.create().componentInstance;
      bed.users.updateUserProfile.and.returnValue(throwError(() => new Error('offline')));

      component.onUpdateProfile();

      expect(bed.notifications.error).toHaveBeenCalledWith('profile.errors.updatingProfile');
      expect(component.isUpdating).toBeFalse();
    });

    it('saves when the personal information form is submitted', () => {
      const fixture = bed.create();
      bed.users.updateUserProfile.and.returnValue(of(profile));

      (fixture.nativeElement as HTMLElement).querySelector<HTMLButtonElement>('app-profile-personal-info button[type="submit"]')!.click();

      expect(bed.users.updateUserProfile).toHaveBeenCalled();
    });
  });

  describe('avatar', () => {
    function upload(component: ProfileComponent, file?: File): HTMLInputElement {
      const input = document.createElement('input');
      input.type = 'file';
      if (file) {
        const transfer = new DataTransfer();
        transfer.items.add(file);
        input.files = transfer.files;
      }
      component.onAvatarUpload({ target: input } as unknown as Event);
      return input;
    }

    it('ignores an empty selection', () => {
      const component = bed.create().componentInstance;
      const downscale = spyOn(ProfileComponent, 'downscaleImage');

      upload(component);

      expect(downscale).not.toHaveBeenCalled();
      expect(bed.notifications.error).not.toHaveBeenCalled();
    });

    it('refuses files that are not images or are too large', () => {
      const component = bed.create().componentInstance;
      const downscale = spyOn(ProfileComponent, 'downscaleImage');

      const input = upload(component, new File(['x'], 'cv.pdf', { type: 'application/pdf' }));
      expect(input.value).toBe('');
      expect(bed.notifications.error).toHaveBeenCalledWith('profile.errors.selectImage');

      const large = new File(['x'], 'photo.png', { type: 'image/png' });
      Object.defineProperty(large, 'size', { value: 10 * 1024 * 1024 + 1 });
      upload(component, large);
      expect(bed.notifications.error).toHaveBeenCalledWith('profile.errors.imageTooLarge');
      expect(downscale).not.toHaveBeenCalled();
      expect(component.isUpdating).toBeFalse();
    });

    it('uploads the downscaled image and shows it', async () => {
      const component = bed.create().componentInstance;
      const scaled = new Blob(['jpeg'], { type: 'image/jpeg' });
      const downscale = spyOn(ProfileComponent, 'downscaleImage').and.resolveTo(scaled);
      bed.users.uploadAvatar.and.returnValue(of('data:image/jpeg;base64,AAAA'));
      const file = new File(['png'], 'photo.png', { type: 'image/png' });

      upload(component, file);
      expect(component.isUpdating).toBeTrue();
      await downscale.calls.mostRecent().returnValue;

      expect(downscale).toHaveBeenCalledWith(file, ProfileComponent.AVATAR_SIZE);
      expect(bed.users.uploadAvatar).toHaveBeenCalledWith(scaled);
      expect(component.userProfile!.avatar).toBe('data:image/jpeg;base64,AAAA');
      expect(component.isUpdating).toBeFalse();
      expect(bed.notifications.success).toHaveBeenCalledWith('profile.avatarUpdated');
    });

    it('confirms the upload even before a profile was loaded', async () => {
      const component = bed.create(throwError(() => new Error('offline'))).componentInstance;
      const downscale = spyOn(ProfileComponent, 'downscaleImage').and.resolveTo(new Blob(['jpeg']));
      bed.users.uploadAvatar.and.returnValue(of('data:image/jpeg;base64,AAAA'));

      upload(component, new File(['png'], 'photo.png', { type: 'image/png' }));
      await downscale.calls.mostRecent().returnValue;

      expect(component.userProfile).toBeNull();
      expect(bed.notifications.success).toHaveBeenCalledWith('profile.avatarUpdated');
    });

    it('reports an upload that fails', async () => {
      const component = bed.create().componentInstance;
      const downscale = spyOn(ProfileComponent, 'downscaleImage').and.resolveTo(new Blob(['jpeg']));
      bed.users.uploadAvatar.and.returnValue(throwError(() => new Error('too large')));

      upload(component, new File(['png'], 'photo.png', { type: 'image/png' }));
      await downscale.calls.mostRecent().returnValue;

      expect(bed.notifications.error).toHaveBeenCalledWith('profile.errors.uploadingAvatar');
      expect(component.isUpdating).toBeFalse();
      expect(component.userProfile!.avatar).toBeUndefined();
    });

    it('reports an image that cannot be read', async () => {
      const component = bed.create().componentInstance;
      spyOn(ProfileComponent, 'downscaleImage').and.rejectWith(new Error('Unreadable image'));

      upload(component, new File(['png'], 'photo.png', { type: 'image/png' }));
      await new Promise(resolve => setTimeout(resolve));

      expect(bed.users.uploadAvatar).not.toHaveBeenCalled();
      expect(bed.notifications.error).toHaveBeenCalledWith('profile.errors.selectImage');
      expect(component.isUpdating).toBeFalse();
    });

    it('center-crops an image to a small JPEG square', async () => {
      const canvas = document.createElement('canvas');
      canvas.width = 40;
      canvas.height = 20;
      canvas.getContext('2d')!.fillRect(0, 0, 40, 20);
      const png = await new Promise<Blob>(resolve => canvas.toBlob(blob => resolve(blob!), 'image/png'));

      const scaled = await ProfileComponent.downscaleImage(png, 16);

      expect(scaled.type).toBe('image/jpeg');
      const bitmap = await createImageBitmap(scaled);
      expect([bitmap.width, bitmap.height]).toEqual([16, 16]);
    });

    it('rejects data that is not an image', async () => {
      await expectAsync(ProfileComponent.downscaleImage(new Blob(['not an image'], { type: 'image/png' }), 16))
        .toBeRejectedWithError('Unreadable image');
    });
  });

  describe('conflicts, language reload, and upload/export guards', () => {
    it('reloads profile when update hits a 409 optimistic lock conflict', () => {
      const component = bed.create().componentInstance;
      bed.notifications.errorWithAction.and.returnValue(of(undefined));
      bed.users.updateUserProfile.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
      bed.users.getUserProfile.calls.reset();

      component.onUpdateProfile();

      expect(bed.notifications.errorWithAction).toHaveBeenCalledWith('errors.recordChangedMeanwhile', 'common.reload', 8000);
      expect(bed.users.getUserProfile).toHaveBeenCalledTimes(1);
    });

    it('reloads the page when preferred language changes and guards avatar/export actions', fakeAsync(() => {
      localStorage.setItem(LANGUAGE_STORAGE_KEY, 'fr');
      const component = bed.create().componentInstance;
      const reloadSpy = spyOn(component, 'reloadPage');
      bed.users.updateUserPreferences.and.returnValue(of({ language: 'en' } as UserPreferences));
      component.preferencesForm.patchValue({ language: 'en' });

      component.onUpdatePreferences();
      tick(850);
      expect(localStorage.getItem(LANGUAGE_STORAGE_KEY)).toBe('en');
      expect(reloadSpy).toHaveBeenCalled();
      localStorage.removeItem(LANGUAGE_STORAGE_KEY);

      // Avatar upload guards: no file, non-image, oversized, already updating
      const makeEvt = (file?: File): Event => {
        const input = document.createElement('input');
        input.type = 'file';
        if (file) {
          const dt = new DataTransfer();
          dt.items.add(file);
          input.files = dt.files;
        }
        return { target: input } as unknown as Event;
      };
      component.onAvatarUpload(makeEvt());
      expect(bed.users.uploadAvatar).not.toHaveBeenCalled();

      component.onAvatarUpload(makeEvt(new File(['txt'], 'a.txt', { type: 'text/plain' })));
      expect(bed.notifications.error).toHaveBeenCalledWith('profile.errors.selectImage');

      const huge = new File(['x'], 'big.png', { type: 'image/png' });
      Object.defineProperty(huge, 'size', { value: 11 * 1024 * 1024 });
      component.onAvatarUpload(makeEvt(huge));
      expect(bed.notifications.error).toHaveBeenCalledWith('profile.errors.imageTooLarge');

      component.isUpdating = true;
      component.onAvatarUpload(makeEvt(new File(['x'], 'ok.png', { type: 'image/png' })));
      expect(bed.users.uploadAvatar).not.toHaveBeenCalled();

      component.isExporting = true;
      component.onExportData();
      expect(bed.users.exportUserData).not.toHaveBeenCalled();
    }));

    it('handles 2FA guards, empty copy calls, update/password/preferences busy guards, and null vehicleType fallback', () => {
      const component = bed.create().componentInstance;

      // 2FA busy/empty guards
      component.isProcessingTwoFactor = true;
      component.startTwoFactorSetup();
      component.verifyTwoFactorSetup();
      expect(bed.users.enableTwoFactor).not.toHaveBeenCalled();
      expect(bed.users.verifyTwoFactor).not.toHaveBeenCalled();
      component.isProcessingTwoFactor = false;

      // copyTwoFactorSecret / copyRecoveryCodes no-op when setup is null
      component.twoFactorSetup = null;
      component.copyTwoFactorSecret();
      component.copyRecoveryCodes();

      // verifyTwoFactorSetup no-op when code is blank
      component.twoFactorCode = '   ';
      component.verifyTwoFactorSetup();
      expect(bed.users.verifyTwoFactor).not.toHaveBeenCalled();

      // vehicleType defaults to CAR when control value is null
      component.preferencesForm.patchValue({ vehicleType: null, vehicleHorsepower: 99 });
      expect(component.vehicleType).toBe('CAR');
      component.applyVehicleType();
      expect(component.preferencesForm.get('vehicleHorsepower')?.value).toBeNull();

      // Busy/invalid guards on updateProfile, changePassword, updatePreferences
      component.isUpdating = true;
      component.onUpdateProfile();
      component.onChangePassword();
      component.onUpdatePreferences();
      expect(bed.users.updateUserProfile).not.toHaveBeenCalled();
      expect(bed.users.changePassword).not.toHaveBeenCalled();
      expect(bed.users.updateUserPreferences).not.toHaveBeenCalled();
      component.isUpdating = false;

      // Password form reset fallback when passwordFormDirective is absent
      component.passwordForm.setValue({
        currentPassword: 'OldPassword1!',
        newPassword: 'NewPassword1!',
        confirmPassword: 'NewPassword1!'
      });
      component['passwordFormDirective'] = undefined;
      bed.users.changePassword.and.returnValue(of(true));
      component.onChangePassword();
      expect(bed.notifications.success).toHaveBeenCalledWith('profile.passwordChanged');

      // suggestionInputsChanged with null before profile
      component.userProfile = null;
      component.profileForm.patchValue({ firstName: 'Jane', lastName: 'Doe', email: 'jane@test.fr' });
      bed.users.updateUserProfile.and.returnValue(of({
        id: 1, firstName: 'Jane', lastName: 'Doe', email: 'jane@test.fr', position: 'Architect', skills: ['Java'], city: 'Paris'
      } as UserProfile));
      bed.notifications.successWithAction.and.returnValue(of(undefined));
      component.onUpdateProfile();
      expect(bed.notifications.successWithAction).toHaveBeenCalled();
    });

    it('opens tabs via openTab, handles 2FA disable/cancel/invalid paths, and tracks unsaved changes', () => {
      const component = bed.create().componentInstance;
      component.openTab('preferences');
      expect(component.selectedTabIndex).toBe(2);
      component.openTab('notifications');
      expect(component.selectedTabIndex).toBe(3);
      component.openTab('offers');
      expect(component.selectedTabIndex).toBe(4);
      component.openTab('publicPage');
      component.openTab('network');
      component.openTab('account');
      expect(component.selectedTabIndex).toBeGreaterThanOrEqual(7);

      // 2FA verify returning false + error + disableTwoFactor guards/success/error + cancelTwoFactorSetup
      component.twoFactorCode = '123456';
      bed.users.verifyTwoFactor.and.returnValue(of(false));
      component.verifyTwoFactorSetup();
      expect(bed.notifications.error).toHaveBeenCalledWith('profile.twoFactor.invalidCode');

      bed.users.verifyTwoFactor.and.returnValue(throwError(() => new Error('500')));
      component.verifyTwoFactorSetup();
      expect(bed.notifications.error).toHaveBeenCalledWith('profile.twoFactor.error');

      component.twoFactorCode = '   ';
      component.disableTwoFactor();
      expect(bed.users.disableTwoFactor).not.toHaveBeenCalled();

      component.twoFactorCode = '654321';
      bed.users.disableTwoFactor.and.returnValue(throwError(() => new Error('bad')));
      component.disableTwoFactor();
      expect(bed.notifications.error).toHaveBeenCalledWith('profile.twoFactor.invalidCode');

      bed.users.disableTwoFactor.and.returnValue(of(true));
      component.disableTwoFactor();
      expect(component.twoFactorEnabled).toBeFalse();
      expect(bed.notifications.success).toHaveBeenCalledWith('profile.twoFactor.disabled');

      component.twoFactorSetup = { secret: 'ABC', otpauthUri: 'otpauth://totp/x', recoveryCodes: ['111'] };
      component.cancelTwoFactorSetup();
      expect(component.twoFactorSetup).toBeNull();

      // hasUnsavedChanges & cvRewritten
      expect(component.hasUnsavedChanges()).toBeFalse();
      component.profileForm.markAsDirty();
      expect(component.hasUnsavedChanges()).toBeTrue();
      bed.users.getUserProfile.calls.reset();
      component.cvRewritten();
      expect(bed.users.getUserProfile).toHaveBeenCalledTimes(1);
    });

    it('covers beforeunload warning, 2FA copy actions, password error preservation, feature-off tab indices, and downscaleImage failure branches', async () => {
      const component = bed.create().componentInstance;

      // warnBeforeUnload when dirty vs clean
      const evt = new Event('beforeunload', { cancelable: true }) as BeforeUnloadEvent;
      component.profileForm.markAsDirty();
      component.warnBeforeUnload(evt);
      expect(evt.defaultPrevented).toBeTrue();

      // hasUnsavedChanges when unsavedParts is undefined
      (component as unknown as { unsavedParts?: unknown }).unsavedParts = undefined;
      component.profileForm.markAsPristine();
      expect(component.hasUnsavedChanges()).toBeFalse();

      // copyTwoFactorSecret and copyRecoveryCodes when populated
      const copier = TestBed.inject(CopyService);
      spyOn(copier, 'copy');
      component.twoFactorSetup = { secret: 'SECRET123', otpauthUri: 'otpauth://totp/x', recoveryCodes: ['CODE-1', 'CODE-2'] };
      component.copyTwoFactorSecret();
      expect(copier.copy).toHaveBeenCalledWith('SECRET123', 'profile.twoFactor.secretCopied');
      component.copyRecoveryCodes();
      expect(copier.copy).toHaveBeenCalledWith('CODE-1\nCODE-2', 'profile.twoFactor.recoveryCopied');

      // passwordMatchValidator preserves other errors on confirmPassword when mismatch clears, and clears to null when none remain
      const confirm = component.passwordForm.get('confirmPassword')!;
      component.passwordForm.patchValue({ newPassword: 'Password1!', confirmPassword: 'Password1!' });
      confirm.setErrors({ customErr: true, passwordMismatch: true });
      component.passwordForm.updateValueAndValidity({ onlySelf: true });
      expect(confirm.errors).toEqual({ customErr: true });
      confirm.setErrors({ passwordMismatch: true });
      component.passwordForm.updateValueAndValidity({ onlySelf: true });
      expect(confirm.errors).toBeNull();

      // onUpdateProfile omits version when userProfile.version is undefined and includes it when defined
      component.userProfile = { ...component.userProfile!, version: undefined };
      bed.users.updateUserProfile.calls.reset();
      bed.users.updateUserProfile.and.returnValue(of(component.userProfile));
      component.onUpdateProfile();
      expect(bed.users.updateUserProfile).toHaveBeenCalled();
      expect('version' in bed.users.updateUserProfile.calls.mostRecent().args[0]).toBeFalse();

      component.userProfile = { ...component.userProfile!, version: 4 };
      bed.users.updateUserProfile.calls.reset();
      bed.users.updateUserProfile.and.returnValue(of(component.userProfile));
      component.onUpdateProfile();
      expect(bed.users.updateUserProfile.calls.mostRecent().args[0].version).toBe(4);

      // tabIndex when PUBLIC_PROFILES and SOCIAL_NETWORK are false, and queryParam tab=network when PUBLIC_PROFILES is false
      const capSpy = spyOn(component.capabilities, 'snapshot').and.returnValue({
        features: { PUBLIC_PROFILES: false, SOCIAL_NETWORK: false }
      } as unknown as ReturnType<typeof component.capabilities.snapshot>);
      component.openTab('account');
      expect(component.selectedTabIndex).toBe(8);
      capSpy.and.returnValue({
        features: { PUBLIC_PROFILES: false, SOCIAL_NETWORK: true }
      } as unknown as ReturnType<typeof component.capabilities.snapshot>);
      await TestBed.inject(Router).navigateByUrl('/?tab=network');
      component.ngOnInit();
      expect(component.selectedTabIndex).toBe(7);

      // downscaleImage: null 2d context rejects 'Unreadable image'
      const pngBytes = Uint8Array.from(atob(
        'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg=='
      ), c => c.charCodeAt(0));
      const pngBlob = new Blob([pngBytes], { type: 'image/png' });
      const origCreate = document.createElement.bind(document);
      let canvasMode: 'nullCtx' | 'nullBlob' = 'nullCtx';
      spyOn(document, 'createElement').and.callFake(((tag: string) => {
        if (tag === 'canvas') {
          if (canvasMode === 'nullCtx') {
            return { width: 0, height: 0, getContext: () => null } as unknown as HTMLCanvasElement;
          }
          return {
            width: 0, height: 0,
            getContext: () => ({ fillStyle: '', fillRect: () => undefined, drawImage: () => undefined }),
            toBlob: (cb: (b: Blob | null) => void) => cb(null)
          } as unknown as HTMLCanvasElement;
        }
        return origCreate(tag);
      }) as typeof document.createElement);

      await expectAsync(ProfileComponent.downscaleImage(pngBlob, 64)).toBeRejectedWithError('Unreadable image');
      canvasMode = 'nullBlob';
      await expectAsync(ProfileComponent.downscaleImage(pngBlob, 64)).toBeRejectedWithError('Encoding failed');
    });
  });
});
