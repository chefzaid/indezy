import { ComponentFixture, TestBed, fakeAsync, tick } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { TranslateModule } from '@ngx-translate/core';
import { NEVER, Observable, Subject, isObservable, of, throwError } from 'rxjs';
import { AiService } from '../../services/ai/ai.service';
import { NotificationService } from '../../services/notification/notification.service';
import { UserManagementService } from '../../services/user-management/user-management.service';
import { LANGUAGE_STORAGE_KEY } from '../../shared/locale/app-locale';
import { ThemeService } from '../../shared/theme/theme.service';
import { ProfilePreferencesComponent } from './preferences/profile-preferences.component';
import { profileTestBed, preferences } from './profile-test-bed.spec';
import { UserPreferences } from '../../models/user-management.models';

describe('ProfileComponent settings', () => {
  const bed = profileTestBed();

  function createPreferences(prefs: UserPreferences | Observable<UserPreferences> = preferences): ComponentFixture<ProfilePreferencesComponent> {
    bed.users = jasmine.createSpyObj('UserManagementService', ['getUserPreferences', 'updateUserPreferences']);
    bed.users.getUserPreferences.and.returnValue(isObservable(prefs) ? prefs : of(prefs));
    bed.notifications = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    bed.theme = jasmine.createSpyObj('ThemeService', ['apply']);
    TestBed.configureTestingModule({
      imports: [ProfilePreferencesComponent, TranslateModule.forRoot()],
      providers: [
        { provide: UserManagementService, useValue: bed.users },
        { provide: NotificationService, useValue: bed.notifications },
        { provide: ThemeService, useValue: bed.theme },
        { provide: AiService, useValue: { status: () => NEVER, inboxWatcher: () => of({ available: false, address: null, recent: [] }) } }
      ]
    });
    const fixture = TestBed.createComponent(ProfilePreferencesComponent);
    fixture.detectChanges();
    return fixture;
  }

  describe('preferences', () => {
    beforeEach(() => localStorage.setItem(LANGUAGE_STORAGE_KEY, 'fr'));
    afterEach(() => localStorage.removeItem(LANGUAGE_STORAGE_KEY));

    it('keeps the preferences from being changed until they are read, saying when they cannot be', () => {
      const read = new Subject<UserPreferences>();
      const fixture = createPreferences(read);
      const component = fixture.componentInstance;
      expect(component.preferencesForm.disabled).toBeTrue();
      component.onUpdatePreferences();
      expect(bed.users.updateUserPreferences).not.toHaveBeenCalled();

      read.error(new Error('down'));
      fixture.detectChanges();

      expect(bed.notifications.error).toHaveBeenCalledWith('profile.errors.loadingPreferences');
      expect(component.preferencesForm.disabled).toBeTrue();
      expect(component.preferencesUnread).toBeTrue();
    });

    it('does not render the preferences tab when the profile cannot be read', () => {
      const fixture = bed.create(throwError(() => new Error('down')));
      expect(bed.users.getUserPreferences).not.toHaveBeenCalled();
      expect(fixture.debugElement.query(By.directive(ProfilePreferencesComponent))).toBeNull();
    });

    it('lets the preferences be changed once read', () => {
      const component = createPreferences().componentInstance;
      expect(component.preferencesForm.enabled).toBeTrue();
      expect(component.preferencesUnread).toBeFalse();
      expect(component.hasUnsavedChanges()).toBeFalse();
      component.preferencesForm.markAsDirty();
      expect(component.hasUnsavedChanges()).toBeTrue();
    });

    it('saves the preferences and applies the theme', () => {
      localStorage.setItem(LANGUAGE_STORAGE_KEY, 'fr');
      const component = createPreferences().componentInstance;
      const reload = spyOn(component, 'reloadPage');
      bed.users.updateUserPreferences.and.returnValue(of(preferences));

      component.preferencesForm.patchValue({ autoArchive: true, contactRetentionYears: 3 });
      component.onUpdatePreferences();

      expect(bed.users.updateUserPreferences).toHaveBeenCalledWith(jasmine.objectContaining({ theme: 'dark', inactivityDays: 30,
        autoArchive: true, contactRetentionYears: 3 }));
      expect(component.retentionYears).toEqual([0, 1, 2, 3, 5]);
      expect(bed.notifications.success).toHaveBeenCalledWith('profile.preferencesUpdated');
      expect(bed.theme.apply).toHaveBeenCalledWith('dark');
      expect(component.isUpdating).toBeFalse();
      expect(reload).not.toHaveBeenCalled();
    });

    it('switches to a newly preferred language with a page reload', fakeAsync(() => {
      localStorage.setItem(LANGUAGE_STORAGE_KEY, 'fr');
      const component = createPreferences().componentInstance;
      const reload = spyOn(component, 'reloadPage');
      bed.users.updateUserPreferences.and.returnValue(of(preferences));
      component.preferencesForm.patchValue({ language: 'en' });

      component.onUpdatePreferences();

      expect(localStorage.getItem(LANGUAGE_STORAGE_KEY)).toBe('en');
      tick(799);
      expect(reload).not.toHaveBeenCalled();
      tick(1);
      expect(reload).toHaveBeenCalledTimes(1);
    }));

    it('ignores a language the application does not offer', () => {
      localStorage.setItem(LANGUAGE_STORAGE_KEY, 'fr');
      const component = createPreferences().componentInstance;
      bed.users.updateUserPreferences.and.returnValue(of(preferences));
      component.preferencesForm.patchValue({ language: 'de' });

      component.onUpdatePreferences();

      expect(localStorage.getItem(LANGUAGE_STORAGE_KEY)).toBe('fr');
    });

    it('does not save without a valid inactivity delay', () => {
      const component = createPreferences().componentInstance;
      component.preferencesForm.patchValue({ inactivityDays: 0 });

      component.onUpdatePreferences();

      expect(bed.users.updateUserPreferences).not.toHaveBeenCalled();
    });

    it('keeps the follow-up delay read, and does not save one out of range', () => {
      const component = createPreferences().componentInstance;
      expect(component.preferencesForm.value.followUpDays).toBe(5);

      for (const days of [0, 61, 2.5]) {
        component.preferencesForm.patchValue({ followUpDays: days });
        component.onUpdatePreferences();
      }

      expect(bed.users.updateUserPreferences).not.toHaveBeenCalled();
    });

    it('saves the car driven to missions, for the kilometre scale', () => {
      const component = createPreferences().componentInstance;
      bed.users.updateUserPreferences.and.returnValue(of({ theme: 'light', language: 'fr', inactivityDays: 14, vehicleHorsepower: 5, vehicleElectric: true }));
      component.preferencesForm.patchValue({ inactivityDays: 14, vehicleHorsepower: 5, vehicleElectric: true });

      component.onUpdatePreferences();

      expect(bed.users.updateUserPreferences).toHaveBeenCalledWith(jasmine.objectContaining({ vehicleType: 'CAR', vehicleHorsepower: 5, vehicleElectric: true }));
    });

    it('offers a motorcycle\'s horsepower bands, none for a moped, and asks for a motorcycle\'s band', () => {
      const component = createPreferences().componentInstance;
      component.preferencesForm.enable();
      component.preferencesForm.patchValue({ inactivityDays: 14, vehicleHorsepower: 4 });
      expect(component.vehicleHorsepowers).toEqual([3, 4, 5, 6, 7]);
      // Null vehicleType defaults to CAR and drops unsupported horsepower
      component.preferencesForm.patchValue({ vehicleType: null, vehicleHorsepower: 99 });
      expect(component.vehicleType).toBe('CAR');
      component.applyVehicleType();
      expect(component.preferencesForm.get('vehicleHorsepower')?.value).toBeNull();
      // A car's 4 CV is no motorcycle band: picked again, and asked for before saving.
      component.preferencesForm.patchValue({ vehicleType: 'MOTORCYCLE', vehicleHorsepower: 4 });
      component.applyVehicleType();
      expect(component.vehicleHorsepowers).toEqual([2, 5, 6]);
      expect(component.preferencesForm.value.vehicleHorsepower).toBeNull();
      expect(component.preferencesForm.valid).toBeFalse();
      component.preferencesForm.patchValue({ vehicleHorsepower: 5 });
      expect(component.preferencesForm.valid).toBeTrue();
      // A moped needs none.
      component.preferencesForm.patchValue({ vehicleType: 'MOPED' });
      component.applyVehicleType();
      expect(component.vehicleHorsepowers).toEqual([]);
      expect(component.preferencesForm.valid).toBeTrue();
      bed.users.updateUserPreferences.and.returnValue(of({ theme: 'light', language: 'fr', inactivityDays: 14, vehicleType: 'MOPED' }));
      component.onUpdatePreferences();
      expect(bed.users.updateUserPreferences).toHaveBeenCalledWith(jasmine.objectContaining({ vehicleType: 'MOPED', vehicleHorsepower: null }));

      // Busy guard skips duplicate submission
      bed.users.updateUserPreferences.calls.reset();
      component.isUpdating = true;
      component.onUpdatePreferences();
      expect(bed.users.updateUserPreferences).not.toHaveBeenCalled();
    });

    it('reports preferences that cannot be saved', () => {
      const component = createPreferences().componentInstance;
      bed.users.updateUserPreferences.and.returnValue(throwError(() => new Error('offline')));

      component.onUpdatePreferences();

      expect(bed.notifications.error).toHaveBeenCalledWith('profile.errors.updatingPreferences');
      expect(bed.theme.apply).not.toHaveBeenCalled();
      expect(component.isUpdating).toBeFalse();
    });
  });

  describe('data export', () => {
    it('downloads the exported data as JSON', () => {
      const component = bed.create().componentInstance;
      const blob = new Blob(['{}'], { type: 'application/json' });
      bed.users.exportUserData.and.returnValue(of(blob));
      const createUrl = spyOn(URL, 'createObjectURL').and.returnValue('blob:export');
      spyOn(URL, 'revokeObjectURL');
      const click = spyOn(HTMLAnchorElement.prototype, 'click');

      component.onExportData();

      expect(createUrl).toHaveBeenCalledWith(blob);
      expect(click).toHaveBeenCalled();
      expect((click.calls.mostRecent().object as HTMLAnchorElement).download).toBe('indezy-user-data.json');
      expect(bed.notifications.success).toHaveBeenCalledWith('profile.dataExported');
    });

    it('reports an export that fails', () => {
      const component = bed.create().componentInstance;
      bed.users.exportUserData.and.returnValue(throwError(() => new Error('offline')));

      component.onExportData();

      expect(bed.notifications.error).toHaveBeenCalledWith('profile.errors.exportingData');
    });

    it('exports from the account tab', async () => {
      const fixture = bed.create();
      bed.users.exportUserData.and.returnValue(throwError(() => new Error('offline')));
      const element = fixture.nativeElement as HTMLElement;
      Array.from(element.querySelectorAll<HTMLElement>('[role="tab"]'))
        .find(tab => tab.textContent!.includes('profile.tabs.account'))!.click();
      for (let attempt = 0; attempt < 50 && !element.querySelector('mat-tab-body.mat-mdc-tab-body-active')?.textContent!
        .includes('common.export'); attempt++) {
        fixture.detectChanges();
        await fixture.whenStable();
        await new Promise(resolve => setTimeout(resolve, 10));
      }

      const button = Array.from(element.querySelectorAll<HTMLButtonElement>('mat-tab-body.mat-mdc-tab-body-active button'))
        .find(candidate => candidate.textContent!.includes('common.export'))!;
      button.click();

      expect(bed.users.exportUserData).toHaveBeenCalled();
    });
  });
});
