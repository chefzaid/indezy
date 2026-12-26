import { InjectionToken } from '@angular/core';
import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { TestimonialService } from '../../../services/testimonial/testimonial.service';
import { ContactService } from '../../../services/contact/contact.service';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { Clipboard } from '@angular/cdk/clipboard';
import { TranslateModule } from '@ngx-translate/core';
import { NEVER, Subject, of, throwError } from 'rxjs';

import { ProfilePublicPageComponent } from './profile-public-page.component';
import { CvProfileService } from '../../../services/cv-profile/cv-profile.service';
import { ProfileCvService } from '../../../services/profile-cv/profile-cv.service';
import { PublicProfileService } from '../../../services/public-profile/public-profile.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { CvProfile, slugFrom } from '../../../models';

describe('ProfilePublicPageComponent', () => {
  let fixture: ComponentFixture<ProfilePublicPageComponent>;
  let component: ProfilePublicPageComponent;
  let profiles: jasmine.SpyObj<PublicProfileService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  let clipboard: jasmine.SpyObj<Clipboard>;

  const create = (): void => {
    fixture = TestBed.createComponent(ProfilePublicPageComponent);
    component = fixture.componentInstance;
    component.name = 'Hélène Dupont-Martin';
    fixture.detectChanges();
  };

  beforeEach(async () => {
    profiles = jasmine.createSpyObj<PublicProfileService>('PublicProfileService', ['settings', 'save']);
    notifications = jasmine.createSpyObj<NotificationService>('NotificationService', ['success', 'error']);
    clipboard = jasmine.createSpyObj<Clipboard>('Clipboard', ['copy']);
    profiles.settings.and.returnValue(of({ enabled: false, slug: null }));
    profiles.save.and.callFake(settings => of(settings));
    clipboard.copy.and.returnValue(true);
    await TestBed.configureTestingModule({
      imports: [ProfilePublicPageComponent, TranslateModule.forRoot()],
      providers: [
        { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: PublicProfileService, useValue: profiles },
        { provide: NotificationService, useValue: notifications },
        { provide: Clipboard, useValue: clipboard },
        { provide: TestimonialService, useValue: { list: () => of([]) } },
        { provide: ContactService, useValue: { getForCurrentFreelance: () => of([]) } },
        { provide: CvProfileService, useValue: { list: () => of([]) } }
      ]
    }).compileComponents();
  });

  it('offers an address from the name the first time and shows the profile with it', () => {
    create();
    expect(component.form.getRawValue()).toEqual({ enabled: false, slug: 'helene-dupont-martin', cvProfileId: null });
    expect(component.link).toBeNull();

    component.form.controls.enabled.setValue(true);
    component.form.markAsDirty();
    component.save();

    expect(profiles.save).toHaveBeenCalledWith({ enabled: true, slug: 'helene-dupont-martin', cvProfileId: null });
    // Saved, leaving the profile asks nothing.
    expect(component.hasUnsavedChanges()).toBeFalse();
    expect(component.link).toBe(`${location.origin}/p/helene-dupont-martin`);
    expect(notifications.success).toHaveBeenCalledWith('profile.publicPage.shown');
    fixture.detectChanges();
    expect((fixture.nativeElement as HTMLElement).querySelector('[data-public-link] a')?.getAttribute('href'))
      .toBe(`${location.origin}/p/helene-dupont-martin`);

    component.copyLink();
    expect(clipboard.copy).toHaveBeenCalledWith(`${location.origin}/p/helene-dupont-martin`);
    expect(notifications.success).toHaveBeenCalledWith('profile.publicPage.copied');
  });

  it('keeps a saved address, notes a hidden one and hides it on request', () => {
    profiles.settings.and.returnValue(of({ enabled: true, slug: 'alice' }));
    create();
    expect(component.form.getRawValue()).toEqual({ enabled: true, slug: 'alice', cvProfileId: null });

    component.form.controls.enabled.setValue(false);
    component.save();
    fixture.detectChanges();
    expect(notifications.success).toHaveBeenCalledWith('profile.publicPage.hidden');
    expect((fixture.nativeElement as HTMLElement).textContent).toContain('profile.publicPage.hiddenNote');
  });

  it('refuses showing without an address, a malformed or taken address, and reports failures', () => {
    create();
    component.form.setValue({ enabled: true, slug: '  ', cvProfileId: null });
    component.save();
    expect(component.form.controls.slug.hasError('required')).toBeTrue();

    component.form.setValue({ enabled: true, slug: 'Bad_Name', cvProfileId: null });
    component.save();
    expect(profiles.save).not.toHaveBeenCalled();

    profiles.save.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    component.form.setValue({ enabled: true, slug: 'taken', cvProfileId: null });
    component.save();
    expect(component.form.controls.slug.hasError('taken')).toBeTrue();

    profiles.save.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    component.form.setValue({ enabled: false, slug: 'alice', cvProfileId: null });
    component.save();
    expect(notifications.error).toHaveBeenCalledWith('profile.publicPage.saveError');

    profiles.save.and.returnValue(NEVER);
    component.save();
    component.save();
    expect(profiles.save).toHaveBeenCalledTimes(3);
  });

  it('reports settings that cannot be loaded, and copies nothing without a link', () => {
    profiles.settings.and.returnValue(throwError(() => new Error('down')));
    create();
    expect(notifications.error).toHaveBeenCalledWith('profile.publicPage.loadError');
    // Saved from its defaults, the page would be turned off: the form stays locked.
    expect(component.form.disabled).toBeTrue();
    expect(fixture.nativeElement.querySelector('[data-public-unread]')).not.toBeNull();
    expect((fixture.nativeElement.querySelector('[data-public-save]') as HTMLButtonElement).disabled).toBeTrue();
    component.save();
    expect(profiles.save).not.toHaveBeenCalled();
    component.copyLink();
    expect(clipboard.copy).not.toHaveBeenCalled();
  });

  it('builds addresses from names', () => {
    expect(slugFrom('  Élodie  O\'Brien -- Java ')).toBe('elodie-o-brien-java');
    expect(slugFrom('a'.repeat(39) + ' b')).toBe('a'.repeat(39));
    expect(slugFrom('')).toBe('');
  });

  it('supports kept CV selection, reloads active CV profiles on change, and clears unavailable CV on 404', async () => {
    TestBed.resetTestingModule();
    const changed$ = new Subject<void>();
    const activeCv = { id: 7, name: 'Backend', isDefault: true, language: 'FR', archived: false } as CvProfile;
    const archivedCv = { id: 8, name: 'Old', isDefault: false, language: 'FR', archived: true } as CvProfile;
    const cvList = jasmine.createSpy('list').and.returnValue(of([activeCv, archivedCv]));
    profiles = jasmine.createSpyObj<PublicProfileService>('PublicProfileService', ['settings', 'save']);
    notifications = jasmine.createSpyObj<NotificationService>('NotificationService', ['success', 'error']);
    clipboard = jasmine.createSpyObj<Clipboard>('Clipboard', ['copy']);
    profiles.settings.and.returnValue(of({ enabled: true, slug: 'alice', cvProfileId: null, useKeptCv: true }));
    profiles.save.and.callFake(settings => of(settings));

    await TestBed.configureTestingModule({
      imports: [ProfilePublicPageComponent, TranslateModule.forRoot()],
      providers: [
        { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: PublicProfileService, useValue: profiles },
        { provide: NotificationService, useValue: notifications },
        { provide: Clipboard, useValue: clipboard },
        { provide: TestimonialService, useValue: { list: () => of([]) } },
        { provide: ContactService, useValue: { getForCurrentFreelance: () => of([]) } },
        { provide: CvProfileService, useValue: { list: cvList, changed: changed$ } },
        { provide: ProfileCvService, useValue: { info: () => of({ fileName: 'my-cv.pdf', sizeBytes: 1024, uploadedAt: '2026-01-01T00:00:00Z' }) } }
      ]
    }).compileComponents();

    create();
    expect(component.keptCv?.fileName).toBe('my-cv.pdf');
    expect(component.availableCvs.map(c => c.id)).toEqual([7]);
    expect(component.form.controls.cvProfileId.value).toBe(component.keptCvSentinel);

    // Saving with keptCvSentinel sends useKeptCv: true and cvProfileId: null
    component.save();
    expect(profiles.save).toHaveBeenCalledWith({ enabled: true, slug: 'alice', cvProfileId: null, useKeptCv: true });

    // Selecting CV 7 then saving with 404 clears selection, reloads list, and notifies cvUnavailable
    component.form.controls.cvProfileId.setValue(7);
    profiles.save.and.returnValue(throwError(() => new HttpErrorResponse({ status: 404 })));
    cvList.and.returnValue(of([]));
    component.save();
    expect(component.form.controls.cvProfileId.value).toBeNull();
    expect(notifications.error).toHaveBeenCalledWith('profile.publicPage.cvUnavailable');

    // Emitting cvProfiles.changed clears a selected CV that disappeared
    component.form.controls.cvProfileId.setValue(99);
    changed$.next();
    expect(component.form.controls.cvProfileId.value).toBeNull();

    // Missing optionalService token returns null; saving disabled with empty slug sets slug: null & cvProfileId: null
    const priv = component as unknown as { optionalService<T>(t: InjectionToken<T>): T | null };
    expect(priv.optionalService(new InjectionToken('missing'))).toBeNull();

    profiles.save.and.returnValue(of({ enabled: false, slug: null, cvProfileId: undefined as unknown as null, useKeptCv: false }));
    component.form.setValue({ enabled: false, slug: '', cvProfileId: null });
    component.save();
    expect(profiles.save).toHaveBeenCalledWith({ enabled: false, slug: null, cvProfileId: null });
    expect(component.form.controls.slug.value).toBe('');

    profiles.save.and.returnValue(of({ enabled: false, slug: null, cvProfileId: null, useKeptCv: true }));
    component.form.setValue({ enabled: false, slug: '', cvProfileId: component.keptCvSentinel });
    component.save();
    expect(profiles.save).toHaveBeenCalledWith({ enabled: false, slug: null, cvProfileId: null, useKeptCv: true });
  });
});
