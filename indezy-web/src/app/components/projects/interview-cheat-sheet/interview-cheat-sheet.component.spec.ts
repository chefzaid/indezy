import { ComponentFixture, TestBed } from '@angular/core/testing';
import { ActivatedRoute, provideRouter } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';
import { of } from 'rxjs';
import { InterviewCheatSheetComponent } from './interview-cheat-sheet.component';
import { InterviewBriefService } from '../../../services/interview-brief/interview-brief.service';
import { InterviewBrief } from '../../../models/interview-brief.models';
import { ProjectStatus } from '../../../models/project.models';
import { StepStatus } from '../../../models/interview-step.models';

describe('InterviewCheatSheetComponent', () => {
  let fixture: ComponentFixture<InterviewCheatSheetComponent>;
  let service: jasmine.SpyObj<InterviewBriefService>;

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
    advantages: null,
    projectNotes: null,
    link: null,
    client: { id: 1, name: 'FinTech Corp', city: 'Paris', domain: 'Finance', isFinal: true, notes: null },
    middleman: null,
    contacts: [{ id: 2, firstName: 'Claire', lastName: 'Dupont', jobTitle: 'EM', email: null, phone: null, companyName: 'FinTech Corp' }],
    recentInteractions: [{ id: 3, occurredOn: '2026-12-20', channel: 'PHONE', contactName: 'Claire Dupont', summary: 'Scoping call' }],
    step: {
      id: 9,
      title: 'System Design',
      date: '2026-12-24T10:00:00',
      status: StepStatus.PLANNED,
      notes: 'Initial note',
      checklist: [{ text: 'Review architecture', done: false }],
      version: 0
    }
  };

  beforeEach(async () => {
    service = jasmine.createSpyObj('InterviewBriefService', ['getBrief', 'patchNotes']);
    service.getBrief.and.returnValue(of(sample));
    service.patchNotes.and.returnValue(of({ ...sample.step, notes: 'Updated note', version: 1 }));

    await TestBed.configureTestingModule({
      imports: [InterviewCheatSheetComponent, TranslateModule.forRoot()],
      providers: [
        provideRouter([]),
        { provide: InterviewBriefService, useValue: service },
        { provide: ActivatedRoute, useValue: { snapshot: { paramMap: new Map([['id', '5'], ['stepId', '9']]) } } }
      ]
    }).compileComponents();

    fixture = TestBed.createComponent(InterviewCheatSheetComponent);
    fixture.detectChanges();
  });

  it('loads composite brief and saves live notes', () => {
    expect(service.getBrief).toHaveBeenCalledWith(5, 9);
    expect(fixture.nativeElement.textContent).toContain('Staff Backend Engineer');
    fixture.componentInstance.onNotesChange('Updated note');
    expect(fixture.componentInstance.hasUnsavedChanges()).toBeTrue();
    fixture.componentInstance.saveNow();
    expect(service.patchNotes).toHaveBeenCalledWith(9, 'Updated note', 0);
    expect(fixture.componentInstance.hasUnsavedChanges()).toBeFalse();
  });
});
