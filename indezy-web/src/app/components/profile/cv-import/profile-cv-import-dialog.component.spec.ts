import { TestBed } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { MAT_DIALOG_DATA, MatDialogRef } from '@angular/material/dialog';
import { TranslateModule } from '@ngx-translate/core';
import { Subject, of, throwError } from 'rxjs';
import { AiProfileImport, Experience, Testimonial, Training, UserProfile } from '../../../models';
import { AiService } from '../../../services/ai/ai.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { CareerService } from '../../../services/career/career.service';
import { ProfileCvService } from '../../../services/profile-cv/profile-cv.service';
import { SkillNamesService } from '../../../services/skill/skill-names.service';
import { TrainingService } from '../../../services/training/training.service';
import { SkillNames } from '../../../shared/utils/skill-names';
import { TestimonialService } from '../../../services/testimonial/testimonial.service';
import { UserManagementService } from '../../../services/user-management/user-management.service';
import { CV_IMPORT_SKILLS_MAX, CvImportData, ProfileCvImportDialogComponent } from './profile-cv-import-dialog.component';
import { BIO_MAX } from '../../../shared/utils/text-limits';

describe('ProfileCvImportDialogComponent', () => {
  let ai: jasmine.SpyObj<AiService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  let dialogRef: jasmine.SpyObj<MatDialogRef<ProfileCvImportDialogComponent>>;
  let users: jasmine.SpyObj<UserManagementService>;
  let trainings: jasmine.SpyObj<TrainingService>;
  let career: jasmine.SpyObj<CareerService> & { changed: Subject<void> };
  let cvs: jasmine.SpyObj<ProfileCvService> & { changed: Subject<void> };

  const reading: AiProfileImport = {
    firstName: 'Alice', lastName: 'Martin', phone: null, city: 'Lyon', position: 'Lead Java', company: null, bio: 'b'.repeat(BIO_MAX + 100),
    website: null, linkedin: null, github: null, languages: ['Anglais', 'Klingon', 'Français'],
    skills: [{ name: 'Java', years: 10 }, { name: 'Kafka', years: 4 }, { name: 'Scrum', years: 0, level: 'ADVANCED' }]
  };

  function create(current: Partial<UserProfile>, kept: string | null = null): ProfileCvImportDialogComponent {
    ai = jasmine.createSpyObj('AiService', ['profileImport']);
    notifications = jasmine.createSpyObj('NotificationService', ['error', 'success', 'info']);
    trainings = jasmine.createSpyObj('TrainingService', ['list', 'create']);
    trainings.list.and.returnValue(of([]));
    career = Object.assign(jasmine.createSpyObj('CareerService', ['experiences', 'educations', 'createExperience', 'createEducation']),
      { changed: new Subject<void>() });
    career.experiences.and.returnValue(of([]));
    cvs = Object.assign(jasmine.createSpyObj('ProfileCvService', ['keep', 'info', 'download']), { changed: new Subject<void>() });
    cvs.info.and.returnValue(of(kept ? { fileName: kept, contentType: 'application/pdf', sizeBytes: 4, keptAt: '2026-11-23T10:00:00' } : null));
    career.educations.and.returnValue(of([]));
    dialogRef = jasmine.createSpyObj('MatDialogRef', ['close']);
    users = jasmine.createSpyObj('UserManagementService', ['linkedInImport', 'cvImport']);
    const data: CvImportData = { current, languages: ['Français', 'Anglais'] };
    TestBed.configureTestingModule({
      imports: [ProfileCvImportDialogComponent, TranslateModule.forRoot()],
      providers: [{ provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } }, { provide: AiService, useValue: ai },
        { provide: NotificationService, useValue: notifications }, { provide: MatDialogRef, useValue: dialogRef },
        { provide: MAT_DIALOG_DATA, useValue: data }, { provide: UserManagementService, useValue: users },
        { provide: TrainingService, useValue: trainings }, { provide: CareerService, useValue: career }, { provide: ProfileCvService, useValue: cvs },
        { provide: SkillNamesService, useValue: { names$: of(new SkillNames({ JavaScript: ['JS'], Java: [] })) } }]
    });
    const fixture = TestBed.createComponent(ProfileCvImportDialogComponent);
    fixture.detectChanges();
    return fixture.componentInstance;
  }

  function pick(component: ProfileCvImportDialogComponent, linkedIn = false): void {
    const input = document.createElement('input');
    input.type = 'file';
    const files = new DataTransfer();
    files.items.add(new File(['%PDF'], 'cv.pdf'));
    input.files = files.files;
    component.read({ target: input } as unknown as Event, linkedIn);
  }

  it('shows what the CV says beside the profile, ticked where the profile is empty, and fills in only what is ticked', () => {
    const component = create({ firstName: 'Alice', lastName: 'Dupont', city: '', skills: ['java'], skillDetails: { java: { level: 'EXPERT' } },
      languages: ['Français'] });
    ai.profileImport.and.returnValue(of(reading));
    pick(component);

    expect(ai.profileImport).toHaveBeenCalled();
    // The same first name is left out; a different last name is offered, unticked.
    expect(component.rows.map(row => [row.field, row.chosen])).toEqual([['lastName', false], ['city', true], ['position', true], ['bio', true]]);
    expect(component.rows[0].current).toBe('Dupont');
    expect(component.rows[3].found.length).toBe(BIO_MAX);
    // Skills already listed and languages the profile does not offer are left out.
    expect(component.skills.map(skill => skill.name)).toEqual(['Kafka', 'Scrum']);
    expect(component.skillsHere).toEqual(['java']);
    expect(component.overLimit).toBeFalse();
    expect(component.languages).toEqual(['Anglais']);
    expect(component.languagesLeftOut).toEqual(['Klingon']);

    component.rows[2].chosen = false;
    component.apply();
    expect(dialogRef.close).toHaveBeenCalledWith({
      city: 'Lyon', bio: 'b'.repeat(BIO_MAX), skills: ['java', 'Kafka', 'Scrum'],
      skillDetails: { java: { level: 'EXPERT' }, Kafka: { years: 4 }, Scrum: { level: 'ADVANCED' } }, languages: ['Français', 'Anglais']
    });
  });

  it('adds skills only up to the profile limit and says when there is nothing new', () => {
    const full = Array.from({ length: CV_IMPORT_SKILLS_MAX - 1 }, (_, index) => `Skill ${index}`);
    const component = create({ firstName: 'Alice', lastName: 'Martin', city: 'Lyon', position: 'Lead Java', bio: 'b'.repeat(600), skills: full,
      languages: ['Anglais', 'Français'] });
    component.show(reading);
    expect(component.rows.map(row => row.field)).toEqual(['bio']);
    // One place left for three skills: the first is chosen, the member picks which.
    expect(component.overLimit).toBeTrue();
    expect(component.room).toBe(1);
    expect(component.skills.map(skill => [skill.name, skill.chosen])).toEqual([['Java', true], ['Kafka', false], ['Scrum', false]]);
    component.skills[0].chosen = false;
    component.skills[1].chosen = true;
    expect(component.chosenSkills).toBe(1);
    component.apply();
    expect(dialogRef.close).toHaveBeenCalledWith(jasmine.objectContaining({ skills: [...full, 'Kafka'] }));


    component.show({ ...reading, skills: [] });
    component.takeLanguages = false;
    component.rows[0].chosen = false;
    expect(component.anyChosen).toBeFalse();
  });

  it('handles a Date instance in current.birthDate without crashing', () => {
    const component = create({ firstName: 'Alice', lastName: 'Martin', birthDate: new Date(1990, 4, 15) as unknown as string });
    component.show({ ...reading, birthDate: '1990-05-15' });
    expect(component.rows.find(row => row.field === 'birthDate')).toBeUndefined();
    component.show({ ...reading, birthDate: '1991-06-20' });
    const row = component.rows.find(entry => entry.field === 'birthDate');
    expect(row?.current).toBe('1990-05-15');
    expect(row?.found).toBe('1991-06-20');
    expect(row?.chosen).toBeFalse();
  });

  it('says why a CV could not be read', () => {
    const component = create({});
    ai.profileImport.and.returnValue(throwError(() => new HttpErrorResponse({ status: 400, error: { message: 'Not a CV' } })));
    pick(component);
    expect(notifications.error).toHaveBeenCalledWith('profile.cvImport.unreadable');
    expect(users.cvImport).not.toHaveBeenCalled();
    // Without AI, the CV is read by its headings, which says so; when that fails too, the error is told.
    ai.profileImport.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409, error: { message: 'AI is not available yet' } })));
    users.cvImport.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    pick(component);
    expect(notifications.error).toHaveBeenCalledWith('profile.cvImport.readError');
    expect(component.loading).toBeFalse();
    expect(component.reading).toBeNull();
    users.cvImport.and.returnValue(of(reading));
    pick(component);
    expect(notifications.info).toHaveBeenCalledWith('profile.cvImport.readWithoutAi');
    expect(component.reading).toEqual(reading);
    // No file chosen: nothing is read.
    component.read({ target: document.createElement('input') } as unknown as Event);
    expect(ai.profileImport).toHaveBeenCalledTimes(3);
  });

  it('reads LinkedIn\'s archive without AI, saying when the file is not one', () => {
    const component = create({ firstName: 'Alice' });
    users.linkedInImport.and.returnValue(of({ ...reading, bio: null }));
    pick(component, true);
    expect(users.linkedInImport).toHaveBeenCalled();
    expect(ai.profileImport).not.toHaveBeenCalled();
    expect(component.rows.map(row => row.field)).toContain('city');

    users.linkedInImport.and.returnValue(throwError(() => new HttpErrorResponse({ status: 400 })));
    pick(component, true);
    expect(notifications.error).toHaveBeenCalledWith('profile.cvImport.notLinkedIn');
    users.linkedInImport.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    pick(component, true);
    expect(notifications.error).toHaveBeenCalledWith('profile.cvImport.readError');
  });

  it('adds the certifications ticked to the training record, marking those it already names', () => {
    const component = create({ firstName: 'Alice' });
    trainings.list.and.returnValue(of([{ id: 1, title: 'AWS course', certification: 'aws solutions architect', fundingDue: false } as Training]));
    trainings.create.and.returnValue(of({ id: 2, title: 'PSM I', fundingDue: false } as Training));
    users.linkedInImport.and.returnValue(of({ ...reading, certifications: [
      { name: 'AWS Solutions Architect', authority: 'Amazon', obtainedOn: '2024-03-01', expiresOn: null },
      { name: ' PSM I ', authority: 'Scrum.org', obtainedOn: '2019-01-01', expiresOn: '2029-01-01' }, { name: ' ', authority: null, obtainedOn: null, expiresOn: null }
    ] }));
    pick(component, true);
    expect(component.certifications.map(certification => [certification.name, certification.here, certification.chosen]))
      .toEqual([['AWS Solutions Architect', true, false], ['PSM I', false, true]]);
    expect(component.newCertifications).toBe(1);

    component.rows.forEach(row => row.chosen = false);
    component.takeSkills = false;
    component.takeLanguages = false;
    expect(component.anyChosen).toBeTrue();
    component.apply();
    expect(trainings.create).toHaveBeenCalledOnceWith({ title: 'PSM I', provider: 'Scrum.org', certification: 'PSM I',
      certifiedOn: '2019-01-01', certificationExpiresOn: '2029-01-01' });
    expect(notifications.success).toHaveBeenCalledWith('profile.cvImport.recordsAddedOne', undefined, { count: 1 });
    expect(dialogRef.close).toHaveBeenCalledWith({});
  });

  it('keeps the dialog open when the certifications cannot be added, and reads on when the trainings cannot be listed', () => {
    const component = create({});
    trainings.list.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    trainings.create.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    ai.profileImport.and.returnValue(of({ ...reading, certifications: [{ name: 'PSM I', authority: null, obtainedOn: null, expiresOn: null }] }));
    pick(component);
    expect(component.certifications[0].chosen).toBeTrue();
    component.apply();
    expect(notifications.error).toHaveBeenCalledWith('profile.cvImport.recordsError');
    expect(component.saving).toBeFalse();
    expect(dialogRef.close).not.toHaveBeenCalled();
  });

  it('adds only what is still missing when trying again after a record failed, and says when the profile holds as many positions as it keeps', () => {
    const component = create({});
    trainings.create.and.returnValue(of({ id: 2, title: 'PSM I', fundingDue: false } as Training));
    career.createExperience.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    ai.profileImport.and.returnValue(of({ ...reading, certifications: [{ name: 'PSM I', authority: null, obtainedOn: null, expiresOn: null }],
      positions: [{ employer: 'Acme', title: 'Lead Java', startsOn: '2020-01-01', endsOn: null, description: null }] }));
    pick(component);
    component.rows.forEach(row => row.chosen = false);
    component.takeSkills = false;
    component.takeLanguages = false;
    component.apply();
    expect(notifications.error).toHaveBeenCalledWith('career.limit');
    expect(component.certifications[0]).toEqual(jasmine.objectContaining({ here: true, chosen: false }));
    expect(component.positions[0]).toEqual(jasmine.objectContaining({ here: false, chosen: true }));

    career.createExperience.and.returnValue(of({ id: 5 } as Experience));
    component.apply();
    expect(trainings.create).toHaveBeenCalledTimes(1);
    expect(career.createExperience).toHaveBeenCalledTimes(2);
    expect(dialogRef.close).toHaveBeenCalled();
  });

  it('takes no more skills into a full profile', () => {
    const component = create({ skills: Array.from({ length: CV_IMPORT_SKILLS_MAX }, (_, index) => `Skill ${index}`) });
    component.show(reading);
    expect(component.room).toBe(0);
    expect(component.skills).toEqual([]);
    expect(component.overLimit).toBeFalse();
  });

  it('folds the skills\' spellings and aliases into the profile\'s', () => {
    const component = create({ skills: ['JavaScript', 'spring-boot'] });
    component.show({ ...reading, skills: [{ name: 'JS', years: 3 }, { name: 'Spring Boot', years: 2 }, { name: 'java', years: 5 },
      { name: 'Java', years: 1 }] }, [], new SkillNames({ JavaScript: ['JS'], Java: [] }));
    expect(component.skillsHere).toEqual(['JavaScript', 'spring-boot']);
    expect(component.skills.map(skill => [skill.name, skill.years])).toEqual([['Java', 5]]);
  });

  it('adds the positions and schools ticked to the profile, marking those it holds', () => {
    const component = create({ firstName: 'Alice' });
    career.experiences.and.returnValue(of([{ id: 1, employer: 'banque exemple', title: 'Développeuse Java', shownPublicly: false }]));
    career.educations.and.returnValue(of([{ id: 2, school: 'INSA Lyon', degree: null, shownPublicly: false }]));
    career.createExperience.and.returnValue(of({ id: 3, employer: 'Alice Conseil', title: 'Lead Java', shownPublicly: false }));
    career.createEducation.and.returnValue(of({ id: 4, school: 'Lycée du Parc', shownPublicly: false }));
    const changed = jasmine.createSpy('changed');
    career.changed.subscribe(changed);
    users.linkedInImport.and.returnValue(of({ ...reading, positions: [
      { employer: 'Alice Conseil', title: 'Lead Java', startsOn: '2024-01-01', endsOn: null, description: 'Kafka.' },
      { employer: 'Banque Exemple', title: 'Développeuse Java', startsOn: '2018-03-01', endsOn: '2023-12-01', description: null },
      { employer: ' ', title: 'Sans employeur', startsOn: null, endsOn: null, description: null }
    ], education: [{ school: 'INSA Lyon', degree: 'Ingénieure', startYear: 2010, endYear: 2015 },
      { school: 'Lycée du Parc', degree: null, startYear: 0, endYear: 2010 }] }));
    pick(component, true);
    expect(component.positions.map(position => [position.title, position.here])).toEqual([['Lead Java', false], ['Développeuse Java', true]]);
    expect(component.schools.map(school => [school.school, school.here])).toEqual([['INSA Lyon', true], ['Lycée du Parc', false]]);
    expect(component.newPositions).toBe(1);
    expect(component.newSchools).toBe(1);

    component.rows.forEach(row => row.chosen = false);
    component.takeSkills = false;
    component.takeLanguages = false;
    component.apply();
    expect(career.createExperience).toHaveBeenCalledOnceWith({ employer: 'Alice Conseil', title: 'Lead Java', startsOn: '2024-01-01',
      endsOn: null, description: 'Kafka.', stack: null, shownPublicly: false });
    expect(career.createEducation).toHaveBeenCalledOnceWith({ school: 'Lycée du Parc', degree: null, startYear: null, endYear: 2010,
      shownPublicly: false });
    expect(notifications.success).toHaveBeenCalledWith('profile.cvImport.recordsAdded', undefined, { count: 2 });
    expect(changed).toHaveBeenCalled();
    expect(dialogRef.close).toHaveBeenCalledWith({});
  });

  it('keeps the CV read in the profile when asked, never LinkedIn\'s files', () => {
    const component = create({ firstName: 'Alice', lastName: 'Martin', city: 'Lyon', position: 'Lead Java', bio: 'b'.repeat(BIO_MAX),
      skills: ['Java', 'Kafka', 'Scrum'], languages: ['Anglais', 'Français'] });
    ai.profileImport.and.returnValue(of(reading));
    pick(component);
    expect(component.cvFile?.name).toBe('cv.pdf');
    expect(component.anyChosen).toBeFalse();
    component.keepCv = true;
    expect(component.anyChosen).toBeTrue();
    cvs.keep.and.returnValue(of({ fileName: 'cv.pdf', contentType: 'application/pdf', sizeBytes: 4, keptAt: '2026-11-23T10:00:00' }));
    const changed = jasmine.createSpy('changed');
    cvs.changed.subscribe(changed);
    component.apply();
    expect(cvs.keep).toHaveBeenCalledOnceWith(component.cvFile as File);
    expect(notifications.success).toHaveBeenCalledWith('profile.cvImport.cvKept', undefined, { count: 0 });
    expect(changed).toHaveBeenCalled();

    users.linkedInImport.and.returnValue(of(reading));
    pick(component, true);
    expect(component.cvFile).toBeNull();
  });

  it('reads the CV kept in the profile again, without offering to keep it', () => {
    expect(create({}).keptName).toBeNull();
    TestBed.resetTestingModule();
    const component = create({ city: '' }, 'cv-alice.pdf');
    expect(component.keptName).toBe('cv-alice.pdf');
    cvs.download.and.returnValue(of(new Blob(['%PDF'], { type: 'application/pdf' })));
    ai.profileImport.and.returnValue(of(reading));
    component.readKept();
    expect((ai.profileImport.calls.mostRecent().args[0] as File).name).toBe('cv-alice.pdf');
    expect(component.reading).not.toBeNull();
    expect(component.cvFile).toBeNull();
    // The kept file could not be fetched.
    component.reading = null;
    cvs.download.and.returnValue(throwError(() => new Error('gone')));
    component.readKept();
    expect(notifications.error).toHaveBeenCalledWith('profile.cvImport.readError');
    expect(component.loading).toBeFalse();
  });

  it('toggles all skills, backfills existing skill metadata, imports LinkedIn recommendations, and handles readKept/error guards', () => {
    const testimonials = jasmine.createSpyObj<TestimonialService>('TestimonialService', ['importRecommendation']);
    testimonials.importRecommendation.and.returnValue(of({ id: 1 } as Testimonial));
    ai = jasmine.createSpyObj('AiService', ['profileImport']);
    notifications = jasmine.createSpyObj('NotificationService', ['error', 'success', 'info']);
    trainings = jasmine.createSpyObj('TrainingService', ['list', 'create']);
    trainings.list.and.returnValue(of([]));
    career = Object.assign(jasmine.createSpyObj('CareerService', ['experiences', 'educations', 'createExperience', 'createEducation']),
      { changed: new Subject<void>() });
    career.experiences.and.returnValue(throwError(() => new Error('down')));
    career.educations.and.returnValue(throwError(() => new Error('down')));
    cvs = Object.assign(jasmine.createSpyObj('ProfileCvService', ['keep', 'info', 'download']), { changed: new Subject<void>() });
    cvs.info.and.returnValue(throwError(() => new Error('down')));
    dialogRef = jasmine.createSpyObj('MatDialogRef', ['close']);
    users = jasmine.createSpyObj('UserManagementService', ['linkedInImport', 'cvImport']);
    const data: CvImportData = {
      current: { firstName: 'Alice', skills: ['Java'], skillDetails: { Java: {} } },
      languages: ['Français', 'Anglais']
    };
    TestBed.configureTestingModule({
      imports: [ProfileCvImportDialogComponent, TranslateModule.forRoot()],
      providers: [
        { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: AiService, useValue: ai },
        { provide: NotificationService, useValue: notifications },
        { provide: MatDialogRef, useValue: dialogRef },
        { provide: MAT_DIALOG_DATA, useValue: data },
        { provide: UserManagementService, useValue: users },
        { provide: TrainingService, useValue: trainings },
        { provide: CareerService, useValue: career },
        { provide: ProfileCvService, useValue: cvs },
        { provide: TestimonialService, useValue: testimonials },
        { provide: SkillNamesService, useValue: { names$: throwError(() => new Error('down')) } }
      ]
    });
    const fixture = TestBed.createComponent(ProfileCvImportDialogComponent);
    fixture.detectChanges();
    const component = fixture.componentInstance;

    // cvs.info() error -> keptName is null; readKept() is a no-op
    expect(component.keptName).toBeNull();
    component.readKept();
    expect(cvs.download).not.toHaveBeenCalled();

    users.linkedInImport.and.returnValue(of({
      ...reading,
      skills: [{ name: 'Java', years: 10, level: 'EXPERT' }, { name: 'Kafka', years: 4 }, { name: '   ', years: 1 }],
      recommendations: [
        { authorName: 'Bob Manager', authorTitle: 'CTO', text: 'Great senior Java engineer who delivered on time.' },
        { authorName: 'Short', authorTitle: null, text: 'Too short.' }
      ]
    }));
    pick(component, true);

    expect(component.skillNames).toBe('Kafka');
    expect(component.skillsBackfill).toEqual([{ name: 'Java', years: 10, level: 'EXPERT', chosen: false }]);
    expect(component.newRecommendations).toBe(1);

    component.toggleAllSkills(false);
    expect(component.takeSkills).toBeFalse();
    expect(component.skillsTaken).toEqual([]);
    component.skills[0].chosen = true;
    component.syncTakeSkills();
    expect(component.takeSkills).toBeTrue();
    component.toggleAllSkills(false);

    // Choose backfill + recommendation, untick text/languages
    component.rows.forEach(row => row.chosen = false);
    component.takeLanguages = false;
    component.skillsBackfill[0].chosen = true;
    expect(component.anyChosen).toBeTrue();

    component.apply();
    expect(testimonials.importRecommendation).toHaveBeenCalledOnceWith({
      authorName: 'Bob Manager',
      authorTitle: 'CTO',
      text: 'Great senior Java engineer who delivered on time.'
    });
    expect(dialogRef.close).toHaveBeenCalledWith({
      skillDetails: { Java: { years: 10, level: 'EXPERT' } }
    });
  });

  it('covers keepCv with records, skill-detail merge without overwriting existing metadata, and education degree matching', () => {
    const component = create({
      skills: ['Java'],
      skillDetails: { Java: { years: 8, level: 'EXPERT' } },
      languages: ['Français']
    });
    trainings.create.and.returnValue(of({ id: 9, title: 'CKA', fundingDue: false } as Training));
    cvs.keep.and.returnValue(of({ fileName: 'cv.pdf', contentType: 'application/pdf', sizeBytes: 4, keptAt: '2026-11-23T10:00:00' }));
    career.educations.and.returnValue(of([{ id: 1, school: 'EPITA', degree: 'MSc', shownPublicly: false }]));
    ai.profileImport.and.returnValue(of({
      ...reading,
      skills: [{ name: 'Java', years: 10, level: 'INTERMEDIATE' }, { name: 'Go', years: 0, level: null }],
      certifications: [{ name: 'CKA', authority: 'CNCF', obtainedOn: null, expiresOn: null }],
      education: [
        { school: 'EPITA', degree: 'BSc', startYear: 2010, endYear: 2013 },
        { school: 'EPITA', degree: 'MSc', startYear: 2013, endYear: 2015 }
      ]
    }));
    pick(component);

    // Java already has both years & level -> no backfill; Go has 0 years & null level; EPITA BSc is new while MSc is already here
    expect(component.skillsBackfill).toEqual([]);
    expect(component.schools.map(s => [s.degree, s.here])).toEqual([['BSc', false], ['MSc', true]]);

    // Keep CV together with certification record triggers recordsAddedOne (subtracting keepCv from count)
    component.schools.forEach(s => s.chosen = false);
    component.keepCv = true;
    component.apply();
    expect(notifications.success).toHaveBeenCalledWith('profile.cvImport.recordsAddedOne', undefined, { count: 1 });
    expect(cvs.keep).toHaveBeenCalled();

    // Busy readKept() is ignored; empty reading with all optional arrays omitted leaves everything empty cleanly
    component.keptName = 'cv.pdf';
    component.loading = true;
    cvs.download.calls.reset();
    component.readKept();
    expect(cvs.download).not.toHaveBeenCalled();
    component.loading = false;
    component.show({
      firstName: null, lastName: null, phone: null, city: null, position: null, company: null, bio: null,
      website: null, linkedin: null, github: null, languages: undefined as unknown as string[],
      skills: undefined as unknown as []
    });
    expect(component.rows).toEqual([]);
    expect(component.skills).toEqual([]);
    expect(component.languages).toEqual([]);
    expect(component.certifications).toEqual([]);

    // apply() while already saving is a no-op; read() while already loading is a no-op
    component.saving = true;
    dialogRef.close.calls.reset();
    component.apply();
    expect(dialogRef.close).not.toHaveBeenCalled();

    component.loading = true;
    ai.profileImport.calls.reset();
    pick(component);
    expect(ai.profileImport).not.toHaveBeenCalled();

    // Skill backfill with years-only and level-only partial metadata + null authorTitle recommendation applied
    component.loading = false;
    component.saving = false;
    const importRecSpy = spyOn(TestBed.inject(TestimonialService), 'importRecommendation')
      .and.returnValue(of({ id: 1 } as Testimonial));
    component.show({
      ...reading,
      skills: [{ name: 'Java', years: 0, level: 'EXPERT' }],
      recommendations: [{ authorName: 'Eve', authorTitle: null, text: 'Long enough recommendation text over twenty chars.' }]
    });
    expect(component.newRecommendations).toBe(1);
    component.apply();
    expect(importRecSpy).toHaveBeenCalledWith(jasmine.objectContaining({
      authorName: 'Eve', authorTitle: null
    }));
    // Single-line optionalService failure returns null gracefully
    expect(component['optionalService'](class MissingToken {})).toBeNull();
  });

  it('covers askBeforeClosing predicate, invalid Date birthDate, partial skill backfills, nullable position/school fields, and undefined same() comparison', () => {
    const backdrop = new Subject<MouseEvent>();
    const keydown = new Subject<KeyboardEvent>();
    const afterClosed = new Subject<unknown>();
    const realClose = jasmine.createSpy('close');
    const realDialogRef = Object.assign(Object.create(MatDialogRef.prototype), {
      close: realClose,
      backdropClick: () => backdrop.asObservable(),
      keydownEvents: () => keydown.asObservable(),
      afterClosed: () => afterClosed.asObservable(),
      disableClose: false
    });
    ai = jasmine.createSpyObj('AiService', ['profileImport']);
    notifications = jasmine.createSpyObj('NotificationService', ['error', 'success', 'info']);
    trainings = jasmine.createSpyObj('TrainingService', ['list', 'create']);
    trainings.list.and.returnValue(of([]));
    career = Object.assign(jasmine.createSpyObj('CareerService', ['experiences', 'educations', 'createExperience', 'createEducation']),
      { changed: new Subject<void>() });
    career.experiences.and.returnValue(of([{ id: 1, employer: undefined as unknown as string, title: undefined as unknown as string, shownPublicly: false } as Experience]));
    career.educations.and.returnValue(of([]));
    career.createExperience.and.returnValue(of({ id: 2, employer: 'Acme', title: 'Dev', shownPublicly: false } as Experience));
    career.createEducation.and.returnValue(of({ id: 3, school: 'MIT', degree: null, shownPublicly: false }));
    cvs = Object.assign(jasmine.createSpyObj('ProfileCvService', ['keep', 'info', 'download']), { changed: new Subject<void>() });
    cvs.info.and.returnValue(of(null));
    users = jasmine.createSpyObj('UserManagementService', ['linkedInImport', 'cvImport']);

    const data: CvImportData = {
      current: {
        birthDate: new Date('invalid') as unknown as string,
        skills: ['Java', 'Rust', 'Go'],
        skillDetails: { Java: {}, Rust: { years: 3 } }
      },
      languages: ['Français']
    };
    TestBed.configureTestingModule({
      imports: [ProfileCvImportDialogComponent, TranslateModule.forRoot()],
      providers: [
        { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: AiService, useValue: ai },
        { provide: NotificationService, useValue: notifications },
        { provide: MatDialogRef, useValue: realDialogRef },
        { provide: MAT_DIALOG_DATA, useValue: data },
        { provide: UserManagementService, useValue: users },
        { provide: TrainingService, useValue: trainings },
        { provide: CareerService, useValue: career },
        { provide: ProfileCvService, useValue: cvs },
        { provide: SkillNamesService, useValue: { names$: of(SkillNames.NONE) } },
        { provide: TestimonialService, useValue: null }
      ]
    });
    const fixture = TestBed.createComponent(ProfileCvImportDialogComponent);
    fixture.detectChanges();
    const component = fixture.componentInstance;

    // askBeforeClosing when reading is null -> closes directly
    keydown.next(new KeyboardEvent('keydown', { key: 'Escape' }));
    expect(realClose).toHaveBeenCalledTimes(1);
    realClose.calls.reset();

    ai.profileImport.and.returnValue(of({
      firstName: null, lastName: null, phone: null, city: null, position: null, company: null, bio: null,
      website: null, linkedin: null, github: null, birthDate: '1992-05-01',
      skills: [
        { name: 'Java', years: 5, level: null },
        { name: 'Rust', years: 0, level: 'EXPERT' },
        { name: 'Go', years: 2, level: null }
      ],
      languages: [],
      positions: [{ employer: 'Acme', title: 'Dev', startsOn: null, endsOn: null, description: null, stack: null }],
      education: [{ school: 'MIT', degree: null, startYear: 0, endYear: 0 }]
    }));
    pick(component);

    // Trigger askBeforeClosing with reading set, saving=false, anyChosen=true
    backdrop.next(new MouseEvent('click'));
    // Trigger askBeforeClosing with saving=true
    component.saving = true;
    keydown.next(new KeyboardEvent('keydown', { key: 'Escape' }));
    component.saving = false;

    // Backfill all three (years-only, level-only, missing skillDetails entry) + create experience & education with null/0 fields
    component.skillsBackfill.forEach(s => s.chosen = true);
    component.apply();

    expect(career.createExperience).toHaveBeenCalledWith(jasmine.objectContaining({
      employer: 'Acme', title: 'Dev', description: null, stack: null
    }));
    expect(career.createEducation).toHaveBeenCalledWith(jasmine.objectContaining({
      school: 'MIT', startYear: null, endYear: null
    }));
    expect(realClose).toHaveBeenCalledWith(jasmine.objectContaining({
      birthDate: '1992-05-01',
      skillDetails: jasmine.objectContaining({
        Java: { years: 5 },
        Rust: { years: 3, level: 'EXPERT' },
        Go: { years: 2 }
      })
    }));

    afterClosed.next(undefined);
    afterClosed.complete();
  });
});
