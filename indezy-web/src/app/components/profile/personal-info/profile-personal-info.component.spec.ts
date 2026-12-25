import { SkillNamesService } from '../../../services/skill/skill-names.service';
import { SkillNames } from '../../../shared/utils/skill-names';
import { of } from 'rxjs';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { FormBuilder, FormGroup, Validators } from '@angular/forms';
import { provideNativeDateAdapter } from '@angular/material/core';
import { TranslateModule } from '@ngx-translate/core';
import { UserProfile } from '../../../models/user-management.models';
import { MatDialog, MatDialogRef } from '@angular/material/dialog';
import { NotificationService } from '../../../services/notification/notification.service';
import { ProfilePersonalInfoComponent } from './profile-personal-info.component';

describe('ProfilePersonalInfoComponent', () => {
  let fixture: ComponentFixture<ProfilePersonalInfoComponent>;
  let component: ProfilePersonalInfoComponent;
  let form: FormGroup;

  const profile: UserProfile = { id: 1, firstName: 'Ada', lastName: 'Lovelace', email: 'ada@example.com' };

  function create(overrides: Partial<UserProfile> = {}, values: Record<string, unknown> = {}): void {
    TestBed.configureTestingModule({
      imports: [ProfilePersonalInfoComponent, TranslateModule.forRoot()],
      providers: [provideNativeDateAdapter(), { provide: SkillNamesService, useValue: { names$: of(SkillNames.NONE) } }]
    });
    form = new FormBuilder().group({
      firstName: ['Ada', [Validators.required]],
      lastName: ['Lovelace', [Validators.required]],
      email: ['ada@example.com', [Validators.required, Validators.email]],
      phone: [''],
      birthDate: [null],
      address: [''],
      city: [''],
      bio: [''],
      company: [''],
      position: [''],
      targetDailyRate: [null],
      billedDaysTarget: [null],
      reversionRate: [null],
      incomeTaxRate: [null],
      maxDriveMinutes: [null],
      maxTransitMinutes: [null],
      matchWeightSkills: [1],
      matchWeightRate: [1],
      matchWeightPlace: [1],
      matchWeightStart: [1],
      kmRate: [null],
      transitPassMonthly: [null],
      availabilityDate: [null],
      website: [''],
      linkedin: [''],
      github: [''],
      skills: [[]],
      skillDetails: [{}],
      languages: [[]]
    });
    form.patchValue(values);
    fixture = TestBed.createComponent(ProfilePersonalInfoComponent);
    component = fixture.componentInstance;
    fixture.componentRef.setInput('form', form);
    fixture.componentRef.setInput('userProfile', { ...profile, ...overrides });
    fixture.detectChanges();
  }

  function element(): HTMLElement {
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  }

  function text(): string {
    return element().textContent!.replace(/\s+/g, ' ');
  }

  function submitButton(): HTMLButtonElement {
    return element().querySelector('button[type="submit"]')!;
  }

  it('shows the user name, the job title and the default avatar', () => {
    create();

    expect(element().querySelector('.avatar-info h2')!.textContent!.trim()).toBe('Ada Lovelace');
    expect(element().querySelector('.avatar-info p')!.textContent!.trim()).toBe('Freelance');
    const avatar = element().querySelector<HTMLImageElement>('img.user-avatar')!;
    expect(avatar.getAttribute('src')).toBe('assets/images/default-avatar.svg');
    expect(avatar.alt).toBe('Ada Lovelace');
  });

  it('shows the stored avatar and position when the profile has them', () => {
    create({ avatar: 'data:image/jpeg;base64,AAAA', position: 'Tech lead' });

    expect(element().querySelector('img.user-avatar')!.getAttribute('src')).toBe('data:image/jpeg;base64,AAAA');
    expect(element().querySelector('.avatar-info p')!.textContent!.trim()).toBe('Tech lead');
  });

  it('falls back to the default avatar once when the image cannot be loaded', () => {
    create({ avatar: 'https://example.com/missing.png' });
    const image = document.createElement('img');
    image.src = 'https://example.com/missing.png';

    component.onAvatarError({ target: image } as unknown as Event);
    expect(image.src).toContain('assets/images/default-avatar.svg');

    const setter = spyOnProperty(image, 'src', 'set').and.callThrough();
    component.onAvatarError({ target: image } as unknown as Event);
    expect(setter).not.toHaveBeenCalled();
  });

  it('adds a language once, removes it, and marks the form dirty', () => {
    create({}, { languages: ['Français'] });
    expect(form.dirty).toBeFalse();

    component.addLanguage('Anglais');
    component.addLanguage('Anglais');
    expect(form.value.languages).toEqual(['Français', 'Anglais']);
    expect(form.dirty).toBeTrue();

    form.markAsPristine();
    component.removeLanguage('Français');
    component.removeLanguage('Japonais');
    expect(form.value.languages).toEqual(['Anglais']);
    expect(form.dirty).toBeTrue();
  });

  it('treats missing languages as an empty list', () => {
    create({}, { languages: null });

    component.removeLanguage('Anglais');
    expect(form.value.languages).toBeNull();

    component.addLanguage('Anglais');
    expect(form.value.languages).toEqual(['Anglais']);
  });

  it('renders the chosen languages as removable chips and the skills in their editor', () => {
    create({}, { skills: ['Angular', 'Docker'], languages: ['Anglais'] });

    const chips = Array.from(element().querySelectorAll('mat-chip')).map(chip => chip.textContent!.replace('cancel', '').trim());
    expect(chips).toEqual(['Anglais']);
    const skills = Array.from(element().querySelectorAll('.skills-section .skill-name')).map(name => name.textContent!.trim());
    expect(skills).toEqual(['Angular', 'Docker']);

    element().querySelector<HTMLButtonElement>('.languages-section mat-chip button')!.click();
    expect(form.value.languages).toEqual([]);
  });

  it('weighs the parts of the match score, the skills always counting', () => {
    create();
    const weights = element().querySelector('[data-match-weights]')!;
    expect(weights.querySelectorAll('mat-select').length).toBe(4);
    expect(component.matchParts.filter(part => part.optional).map(part => part.label)).toEqual(['rate', 'place', 'start']);
    form.patchValue({ matchWeightRate: 2, matchWeightPlace: 0 });
    expect(form.value).toEqual(jasmine.objectContaining({ matchWeightSkills: 1, matchWeightRate: 2, matchWeightPlace: 0, matchWeightStart: 1 }));
  });

  it('names the purpose of the fields about the freelancer, for autofill and assistive tools (WCAG 1.3.5)', () => {
    create();
    const purposes = Object.fromEntries([...element().querySelectorAll('input[formControlName]')]
      .map(input => [input.getAttribute('formControlName'), input.getAttribute('autocomplete')]));
    expect(purposes).toEqual(jasmine.objectContaining({ firstName: 'given-name', lastName: 'family-name', email: 'email', phone: 'tel',
      city: 'address-level2', address: 'address-line1', position: 'organization-title', website: 'url' }));
  });

  it('counts the characters of the bio', () => {
    create({}, { bio: 'Hello' });

    expect(text()).toContain('5/900');
    form.patchValue({ bio: null });
    expect(text()).toContain('0/900');
  });

  it('emits save when the form is submitted', () => {
    create();
    const save = jasmine.createSpy('save');
    component.save.subscribe(save);

    submitButton().click();

    expect(save).toHaveBeenCalledTimes(1);
  });

  it('fills the form from a CV once reviewed, leaving the saving to the member', () => {
    create({}, { skills: ['Java'] });
    const info = spyOn(TestBed.inject(NotificationService), 'info');
    const open = spyOn(TestBed.inject(MatDialog), 'open').and.returnValues(
      { afterClosed: () => of({ city: 'Lyon', birthDate: '1991-06-20', skills: ['Java', 'Kafka'] }) } as MatDialogRef<unknown>,
      { afterClosed: () => of(undefined) } as MatDialogRef<unknown>);
    element().querySelector<HTMLButtonElement>('[data-cv-import]')!.click();

    expect(open.calls.mostRecent().args[1]!.data).toEqual(jasmine.objectContaining({
      current: jasmine.objectContaining({ firstName: 'Ada', skills: ['Java'] }), languages: component.availableLanguages }));
    expect(form.value.city).toBe('Lyon');
    expect(form.value.birthDate).toEqual(jasmine.any(Date));
    expect(form.value.skills).toEqual(['Java', 'Kafka']);
    expect(form.dirty).toBeTrue();
    expect(info).toHaveBeenCalledWith('profile.cvImport.filled');
    // Cancelled: nothing changes.
    component.importCv();
    expect(info).toHaveBeenCalledTimes(1);
  });

  it('forwards the selected avatar file', () => {
    create();
    const upload = jasmine.createSpy('avatarUpload');
    component.avatarUpload.subscribe(upload);
    const input = element().querySelector<HTMLInputElement>('input[type="file"]')!;
    const click = spyOn(input, 'click');

    element().querySelector<HTMLButtonElement>('.avatar-edit-btn')!.click();
    expect(click).toHaveBeenCalled();

    input.dispatchEvent(new Event('change'));
    expect(upload).toHaveBeenCalledWith(jasmine.any(Event));
  });

  it('disables saving while the form is invalid and explains the missing fields', () => {
    create({}, { firstName: '', lastName: '', email: '' });
    form.markAllAsTouched();

    expect(submitButton().disabled).toBeTrue();
    expect(text()).toContain('profile.errors.firstNameRequired');
    expect(text()).toContain('profile.errors.lastNameRequired');
    expect(text()).toContain('profile.errors.emailRequired');

    form.patchValue({ email: 'not-an-email' });
    expect(text()).toContain('errors.invalidEmail');
  });

  it('shows the saving state while an update is in flight', () => {
    create();
    expect(submitButton().textContent).toContain('common.save');

    fixture.componentRef.setInput('isUpdating', true);

    expect(submitButton().disabled).toBeTrue();
    expect(submitButton().textContent).toContain('common.saving');
    expect(submitButton().querySelector('mat-spinner')).not.toBeNull();
  });
});
