import { ComponentFixture, TestBed, fakeAsync, tick } from '@angular/core/testing';
import { ActivatedRoute, provideRouter } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';
import { InterviewCheatSheetComponent } from './interview-cheat-sheet.component';
import { InterviewBriefService } from '../../../services/interview-brief/interview-brief.service';
import { InterviewBrief } from '../../../models/interview-brief.models';
import { ProjectStatus } from '../../../models/project.models';
import { StepStatus } from '../../../models/interview-step.models';
import { CvProfileService } from '../../../services/cv-profile/cv-profile.service';
import { CvVersionService } from '../../../services/cv-profile/cv-version.service';
import { ProjectAttachmentService } from '../../../services/project/project-attachment.service';

describe('InterviewCheatSheetComponent', () => {
  let fixture: ComponentFixture<InterviewCheatSheetComponent>;
  let service: jasmine.SpyObj<InterviewBriefService>;
  let cvProfiles: jasmine.SpyObj<CvProfileService>;
  let cvVersions: jasmine.SpyObj<CvVersionService>;
  let attachments: jasmine.SpyObj<ProjectAttachmentService>;

  const sample: InterviewBrief = {
    projectId: 5,
    projectRole: 'Staff Backend Engineer',
    projectStatus: ProjectStatus.INTERVIEW,
    dailyRate: 800,
    askedDailyRate: 850,
    offeredDailyRate: null,
    fixedBudget: null,
    workMode: 'HYBRID',
    place: 'Paris',
    techStack: 'Java, Spring',
    description: 'Build core APIs',
    advantages: 'Flexible remote',
    projectNotes: null,
    link: null,
    client: { id: 1, name: 'FinTech Corp', city: 'Paris', domain: 'Finance', isFinal: true, notes: 'Fast growth' },
    middleman: { id: 4, name: 'ESN Alpha', city: 'Lyon', domain: null, isFinal: false, notes: 'Good partner' },
    contacts: [{ id: 2, firstName: 'Claire', lastName: 'Dupont', jobTitle: 'EM', email: null, phone: '+336', companyName: 'FinTech Corp' }],
    recentInteractions: [{ id: 3, occurredOn: '2026-12-20', channel: 'PHONE', contactName: 'Claire Dupont', summary: 'Scoping call' }],
    cvs: [
      { kind: 'VERSION', id: 11, name: 'Lead Java V1', language: 'FR' },
      { kind: 'PROFILE', id: 12, name: 'Backend Profile', language: 'EN' },
      { kind: 'ATTACHMENT', id: 13, name: 'resume.pdf', language: null }
    ],
    step: {
      id: 9,
      title: 'System Design',
      date: '2026-12-24T10:00:00',
      status: StepStatus.PLANNED,
      notes: 'Initial note',
      checklist: [{ text: 'Review architecture', done: false }, { text: 'Prepare questions', done: true }],
      version: 0
    }
  };

  beforeEach(async () => {
    service = jasmine.createSpyObj('InterviewBriefService', ['getBrief', 'patchNotes']);
    cvProfiles = jasmine.createSpyObj('CvProfileService', ['dossier']);
    cvVersions = jasmine.createSpyObj('CvVersionService', ['dossier']);
    attachments = jasmine.createSpyObj('ProjectAttachmentService', ['content']);
    service.getBrief.and.returnValue(of(sample));
    service.patchNotes.and.returnValue(of({ ...sample.step, notes: 'Updated note', version: 1 }));

    await TestBed.configureTestingModule({
      imports: [InterviewCheatSheetComponent, TranslateModule.forRoot()],
      providers: [
        provideRouter([]),
        { provide: InterviewBriefService, useValue: service },
        { provide: CvProfileService, useValue: cvProfiles },
        { provide: CvVersionService, useValue: cvVersions },
        { provide: ProjectAttachmentService, useValue: attachments },
        { provide: ActivatedRoute, useValue: { snapshot: { paramMap: new Map([['id', '5'], ['stepId', '9']]) } } }
      ]
    }).compileComponents();

    fixture = TestBed.createComponent(InterviewCheatSheetComponent);
    fixture.detectChanges();
  });

  it('loads composite brief and saves live notes', () => {
    expect(service.getBrief).toHaveBeenCalledWith(5, 9);
    expect(fixture.nativeElement.textContent).toContain('Staff Backend Engineer');
    // saveNow is a no-op when not dirty
    fixture.componentInstance.saveNow();
    expect(service.patchNotes).not.toHaveBeenCalled();

    fixture.componentInstance.onNotesChange('Updated note');
    expect(fixture.componentInstance.hasUnsavedChanges()).toBeTrue();
    fixture.componentInstance.saveNow();
    expect(service.patchNotes).toHaveBeenCalledWith(9, 'Updated note', 0);
    expect(fixture.componentInstance.hasUnsavedChanges()).toBeFalse();
  });

  it('debounces live notes autosave, handles load/save errors and downloads VERSION, PROFILE and ATTACHMENT CVs', fakeAsync(() => {
    const component = fixture.componentInstance;
    component.onNotesChange('Auto saved');
    tick(950);
    expect(service.patchNotes).toHaveBeenCalledWith(9, 'Auto saved', 0);

    // Error on patchNotes clears saving flag while keeping dirty true
    service.patchNotes.and.returnValue(throwError(() => new Error('conflict')));
    component.onNotesChange('Failing note');
    component.saveNow();
    expect(component.saving()).toBeFalse();
    expect(component.dirty()).toBeTrue();

    // Download VERSION, PROFILE (with non-alnum name fallback), and ATTACHMENT CVs
    spyOn(URL, 'createObjectURL').and.returnValue('blob:cv');
    spyOn(URL, 'revokeObjectURL');
    const downloads: string[] = [];
    spyOn(HTMLAnchorElement.prototype, 'click').and.callFake(function (this: HTMLAnchorElement) {
      downloads.push(this.download);
    });
    cvVersions.dossier.and.returnValue(of(new Blob(['%PDF'])));
    cvProfiles.dossier.and.returnValue(of(new Blob(['%PDF'])));
    attachments.content.and.returnValue(of(new Blob(['%PDF'])));

    component.downloadCv(5, { kind: 'VERSION', id: 11, name: 'Lead Java V1', language: 'FR' });
    component.downloadCv(5, { kind: 'PROFILE', id: 12, name: '!!!', language: 'EN' });
    component.downloadCv(5, { kind: 'ATTACHMENT', id: 13, name: 'resume.pdf', language: null });

    expect(cvVersions.dossier).toHaveBeenCalledWith(5, 11, 'NAMED', 'PDF');
    expect(cvProfiles.dossier).toHaveBeenCalledWith(12, 'NAMED', 'PDF');
    expect(attachments.content).toHaveBeenCalledWith(13);
    expect(downloads).toEqual(['lead-java-v1.pdf', 'cv.pdf', 'resume.pdf']);

    // Null step notes defaults to empty string
    service.getBrief.and.returnValue(of({ ...sample, step: { ...sample.step, notes: null } }));
    const nullNotesFix = TestBed.createComponent(InterviewCheatSheetComponent);
    nullNotesFix.detectChanges();
    expect(nullNotesFix.componentInstance.notes()).toBe('');

    // Load error stops loading cleanly
    service.getBrief.and.returnValue(throwError(() => new Error('404')));
    const errFixture = TestBed.createComponent(InterviewCheatSheetComponent);
    errFixture.detectChanges();
    expect(errFixture.componentInstance.loading()).toBeFalse();
    expect(errFixture.componentInstance.brief()).toBeNull();
  }));
});
