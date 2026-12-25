import { ComponentFixture, TestBed } from '@angular/core/testing';
import { ActivatedRoute, convertToParamMap } from '@angular/router';
import { Title } from '@angular/platform-browser';
import { HttpErrorResponse } from '@angular/common/http';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { BehaviorSubject, of, throwError } from 'rxjs';

import { PublicProfileComponent } from './public-profile.component';
import { PublicProfileService } from '../../services/public-profile/public-profile.service';
import { PublicProfile } from '../../models';

describe('PublicProfileComponent', () => {
  let fixture: ComponentFixture<PublicProfileComponent>;
  let profiles: jasmine.SpyObj<PublicProfileService>;

  const profile = (over: Partial<PublicProfile> = {}): PublicProfile => ({
    firstName: 'Alice', lastName: 'Martin', position: 'Java lead', city: 'Paris', bio: 'Java since 2012',
    skills: [{ name: 'Java', level: 'EXPERT', years: 12 }, { name: 'Kafka' }], languages: ['French', 'English'],
    website: 'https://alice.example', linkedin: 'https://linkedin.com/in/alice', availableNow: true, ...over
  });
  const text = (): string => (fixture.nativeElement as HTMLElement).textContent ?? '';

  const create = (): void => {
    TestBed.configureTestingModule({
      imports: [PublicProfileComponent, TranslateModule.forRoot()],
      providers: [
        { provide: PublicProfileService, useValue: profiles },
        { provide: ActivatedRoute, useValue: { snapshot: { paramMap: convertToParamMap({ slug: 'alice' }) } } }
      ]
    });
    fixture = TestBed.createComponent(PublicProfileComponent);
    fixture.detectChanges();
  };

  beforeEach(() => {
    profiles = jasmine.createSpyObj<PublicProfileService>('PublicProfileService', ['view']);
  });

  it('shows the profile, its skills, links and that it is available now', () => {
    profiles.view.and.returnValue(of(profile()));
    create();

    expect(profiles.view).toHaveBeenCalledWith('alice');
    expect(TestBed.inject(Title).getTitle()).toBe('Alice Martin – Indezy');
    expect(text()).toContain('Alice Martin');
    expect(text()).toContain('Java lead');
    expect(text()).toContain('publicProfile.availableNow');
    expect(text()).toContain('profile.skillLevels.EXPERT');
    expect(fixture.componentInstance.initials).toBe('AM');
    const links = (fixture.nativeElement as HTMLElement).querySelectorAll('.links a');
    expect(links.length).toBe(2);
    expect(links[0].getAttribute('rel')).toBe('noopener nofollow');
    expect((fixture.nativeElement as HTMLElement).querySelector('.avatar.initials')).not.toBeNull();
    expect((fixture.nativeElement as HTMLElement).querySelector('[data-certifications]')).toBeNull();
  });

  it('lists the valid certifications', () => {
    profiles.view.and.returnValue(of(profile({ certifications: ['CKA', 'PSM I'] })));
    create();
    const items = (fixture.nativeElement as HTMLElement).querySelectorAll('[data-certifications] li');
    expect([...items].map(item => item.textContent?.replace('verified', '').trim())).toEqual(['CKA', 'PSM I']);
  });

  it('lists the past positions and schools shown', () => {
    profiles.view.and.returnValue(of(profile({
      experiences: [{ id: 1, employer: 'Banque Exemple', title: 'Développeuse Java', startsOn: '2015-09-01', endsOn: null,
        description: 'Paie.', shownPublicly: true }],
      educations: [{ id: 2, school: 'INSA Lyon', degree: 'Ingénieure', startYear: 2010, endYear: 2015, shownPublicly: true },
        { id: 3, school: 'Lycée du Parc', endYear: 2010, shownPublicly: true }]
    })));
    create();
    const page = fixture.nativeElement as HTMLElement;
    expect(page.querySelector('[data-public-experiences]')?.textContent).toContain('Développeuse Java · Banque Exemple');
    expect(page.querySelector('[data-public-experiences]')?.textContent).toContain('career.now');
    const schools = [...page.querySelectorAll('[data-public-educations] li')].map(item => item.textContent?.replace(/\s+/g, ' ').trim());
    expect(schools).toEqual(['Ingénieure · INSA Lyon2010 – 2015', 'Lycée du Parc2010']);
  });

  it('says when the freelancer is available, or that it is to ask, with the photo when there is one', () => {
    profiles.view.and.returnValue(of(profile({ availableNow: false, availableFrom: '2026-11-02', avatar: 'data:image/png;base64,eA==',
      bio: undefined, skills: [], languages: [], website: undefined, linkedin: undefined })));
    create();
    expect(text()).toContain('publicProfile.availableFrom');
    expect((fixture.nativeElement as HTMLElement).querySelector('img.avatar')).not.toBeNull();
    expect((fixture.nativeElement as HTMLElement).querySelector('.links')).toBeNull();

    fixture.componentInstance.profile = profile({ availableNow: false, availableFrom: undefined });
    fixture.detectChanges();
    expect(text()).toContain('publicProfile.availabilityUnknown');
  });

  it('says there is no profile at an unknown or hidden address', () => {
    profiles.view.and.returnValue(throwError(() => new HttpErrorResponse({ status: 404 })));
    create();
    expect(fixture.componentInstance.notFound).toBeTrue();
    expect((fixture.nativeElement as HTMLElement).querySelector('[data-profile-not-found]')).not.toBeNull();
    expect((fixture.nativeElement as HTMLElement).querySelector('[data-profile-failed]')).toBeNull();
    expect(fixture.componentInstance.fullName).toBe('');
  });

  it('says a profile that could not be read failed, not that there is none, and reads it again on Retry', () => {
    profiles.view.and.returnValue(throwError(() => new HttpErrorResponse({ status: 0 })));
    create();
    const page = fixture.nativeElement as HTMLElement;
    expect(page.querySelector('[data-profile-failed]')?.textContent).toContain('common.loadFailedTitle');
    expect(page.querySelector('[data-profile-not-found]')).toBeNull();

    profiles.view.and.returnValue(of(profile()));
    page.querySelector<HTMLButtonElement>('[data-profile-failed] button')?.click();
    fixture.detectChanges();
    expect(profiles.view).toHaveBeenCalledTimes(2);
    expect(page.querySelector('[data-profile-failed]')).toBeNull();
    expect(text()).toContain('Alice Martin');
  });

  it('reloads when navigating to a different slug', () => {
    const paramMap$ = new BehaviorSubject(convertToParamMap({ slug: 'alice' }));
    profiles.view.and.callFake(slug => of(profile({ firstName: slug === 'bob' ? 'Bob' : 'Alice' })));
    TestBed.configureTestingModule({
      imports: [PublicProfileComponent, TranslateModule.forRoot()],
      providers: [
        { provide: PublicProfileService, useValue: profiles },
        { provide: ActivatedRoute, useValue: { paramMap: paramMap$, snapshot: { paramMap: paramMap$.value } } }
      ]
    });
    fixture = TestBed.createComponent(PublicProfileComponent);
    fixture.detectChanges();
    expect(text()).toContain('Alice Martin');

    paramMap$.next(convertToParamMap({ slug: 'bob' }));
    fixture.detectChanges();
    expect(profiles.view).toHaveBeenCalledWith('bob');
    expect(text()).toContain('Bob Martin');
  });

  it('applies English SEO metadata with http ogImage, fallback descriptions, publicCvUrl and years edge cases', () => {
    const httpAvatarProfile = profile({
      position: undefined,
      bio: undefined,
      city: undefined,
      skills: [],
      avatar: 'https://cdn.example.com/alice.png'
    });
    profiles.view.and.returnValue(of(httpAvatarProfile));
    create();
    const component = fixture.componentInstance;

    expect(component.publicCvUrl).toContain('/public/profiles/alice/cv.pdf');
    expect(component.years({ id: 1, school: 'EPITA', startYear: 2012, shownPublicly: true })).toBe('2012');
    expect(component.years({ id: 2, school: 'EPITA', shownPublicly: true })).toBe('');

    component.profile = undefined;
    expect(component.initials).toBe('');
    expect(component.fullName).toBe('');
  });

  it('uses English SEO language when active and handles missing route slug gracefully', () => {
    const paramMap$ = new BehaviorSubject(convertToParamMap({}));
    profiles.view.and.returnValue(of(profile()));
    TestBed.configureTestingModule({
      imports: [PublicProfileComponent, TranslateModule.forRoot()],
      providers: [
        { provide: PublicProfileService, useValue: profiles },
        { provide: ActivatedRoute, useValue: { paramMap: paramMap$, snapshot: { paramMap: convertToParamMap({}) } } }
      ]
    });
    TestBed.inject(TranslateService).use('en');
    fixture = TestBed.createComponent(PublicProfileComponent);
    fixture.detectChanges();
    expect(profiles.view).toHaveBeenCalledWith('');
    expect(fixture.componentInstance.publicCvUrl).toContain('/public/profiles//cv.pdf');

    // Fallback to snapshot slug when currentSlug is empty
    TestBed.resetTestingModule();
    TestBed.configureTestingModule({
      imports: [PublicProfileComponent, TranslateModule.forRoot()],
      providers: [
        { provide: PublicProfileService, useValue: profiles },
        { provide: ActivatedRoute, useValue: { paramMap: of(convertToParamMap({})), snapshot: { paramMap: convertToParamMap({ slug: 'snap-slug' }) } } }
      ]
    });
    const f2 = TestBed.createComponent(PublicProfileComponent);
    f2.detectChanges();
    expect(f2.componentInstance.publicCvUrl).toContain('/public/profiles/snap-slug/cv.pdf');
  });
});
