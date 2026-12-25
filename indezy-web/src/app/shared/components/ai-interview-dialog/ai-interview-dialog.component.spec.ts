import { TestBed } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { Clipboard } from '@angular/cdk/clipboard';
import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { MAT_DIALOG_DATA, MatDialogRef } from '@angular/material/dialog';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { Subject, of, throwError } from 'rxjs';
import { InterviewStepDto, ProjectNote, StepStatus } from '../../../models';
import { AiService } from '../../../services/ai/ai.service';
import { InterviewStepService } from '../../../services/interview-step/interview-step.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ProjectService } from '../../../services/project/project.service';
import { AiInterviewDialogComponent } from './ai-interview-dialog.component';

describe('AiInterviewDialogComponent', () => {
  let ai: jasmine.SpyObj<AiService>;
  let projects: jasmine.SpyObj<ProjectService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  let stepsService: jasmine.SpyObj<InterviewStepService>;
  let dialogRef: jasmine.SpyObj<MatDialogRef<AiInterviewDialogComponent, boolean>>;
  const preparation = { technical: [{ question: 'Kafka exactly-once ?', hint: 'Idempotence.' }], behavioural: [{ question: 'Un conflit ?', hint: '' }],
    pitch: 'Bonjour, je suis Alice.', toAsk: ["Taille de l'équipe ?"] };

  function create(setup: () => void, options: { withSteps?: boolean; lang?: string } = {}) {
    ai = jasmine.createSpyObj('AiService', ['interview']);
    projects = jasmine.createSpyObj('ProjectService', ['addProjectNote']);
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    stepsService = jasmine.createSpyObj('InterviewStepService', ['getByProjectIdOrderByDate', 'update']);
    dialogRef = jasmine.createSpyObj('MatDialogRef', ['close']);
    const clipboard = jasmine.createSpyObj('Clipboard', ['copy']);
    clipboard.copy.and.returnValue(true);
    setup();
    const providers: unknown[] = [
      { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
      { provide: AiService, useValue: ai },
      { provide: ProjectService, useValue: projects },
      { provide: NotificationService, useValue: notifications },
      { provide: Clipboard, useValue: clipboard },
      { provide: MatDialogRef, useValue: dialogRef },
      { provide: MAT_DIALOG_DATA, useValue: { projectId: 9 } }
    ];
    if (options.withSteps) {
      providers.push({ provide: InterviewStepService, useValue: stepsService });
    }
    TestBed.configureTestingModule({
      imports: [AiInterviewDialogComponent, TranslateModule.forRoot()],
      providers
    });
    if (options.lang) {
      TestBed.inject(TranslateService).use(options.lang);
    }
    const fixture = TestBed.createComponent(AiInterviewDialogComponent);
    fixture.detectChanges();
    return fixture;
  }

  it('prepares the interview as it opens, copies the pitch and keeps it all as a note', () => {
    const fixture = create(() => ai.interview.and.returnValue(of(preparation)));
    const element: HTMLElement = fixture.nativeElement;
    expect(ai.interview).toHaveBeenCalledWith(9, 'FR');
    expect(element.querySelector('[data-ai-interview-pitch]')?.textContent).toContain('Bonjour, je suis Alice.');
    expect(element.textContent).toContain('Idempotence.');
    fixture.componentInstance.copyPitch();
    expect(notifications.success).toHaveBeenCalledWith('ai.interview.copied');

    projects.addProjectNote.and.returnValue(of({ id: 1 } as ProjectNote));
    fixture.componentInstance.keepAsNote();
    const note = projects.addProjectNote.calls.mostRecent().args[1];
    expect(projects.addProjectNote.calls.mostRecent().args[0]).toBe(9);
    expect(note).toContain('- **Kafka exactly-once ?** Idempotence.');
    expect(note).toContain('- **Un conflit ?**');
    expect(note).toContain("- Taille de l'équipe ?");
    expect(notifications.success).toHaveBeenCalledWith('ai.interview.kept');
  });

  it('says why it could not, and why a note was not kept', () => {
    const fixture = create(() => ai.interview.and.returnValue(throwError(() =>
      new HttpErrorResponse({ status: 409, error: { message: 'AI is not available yet' } }))));
    expect(fixture.componentInstance.errorKey).toBe('ai.errors.unavailable');
    fixture.componentInstance.copyPitch();
    expect(notifications.success).not.toHaveBeenCalled();
    fixture.componentInstance.keepAsNote();
    expect(projects.addProjectNote).not.toHaveBeenCalled();
    ai.interview.and.returnValue(of({ ...preparation, toAsk: [] }));
    fixture.componentInstance.prepare();
    const pendingNote = new Subject<ProjectNote>();
    projects.addProjectNote.and.returnValue(pendingNote);
    fixture.componentInstance.keepAsNote();
    fixture.componentInstance.keepAsNote();
    expect(projects.addProjectNote).toHaveBeenCalledTimes(1);
    pendingNote.error(new Error('down'));
    expect(notifications.error).toHaveBeenCalledWith('ai.interview.keepError');
    expect(projects.addProjectNote.calls.mostRecent().args[1]).not.toContain('ai.interview.toAsk');
  });

  it('loads open steps, appends deduplicated questions to the selected checklist and closes with the flag', () => {
    const existingChecklist = Array.from({ length: 18 }, (_, i) => ({ label: `Item ${i}`, done: false }));
    existingChecklist[0] = { label: '  kafka exactly-once ? ', done: true };
    const openStep: InterviewStepDto = {
      id: 41, title: 'Tech round', date: '2026-06-01', status: StepStatus.PLANNED,
      notes: 'Prepare', projectId: 9, checklist: existingChecklist, version: 3
    };
    const secondOpen: InterviewStepDto = {
      id: 42, title: 'CTO round', date: '2026-06-05', status: StepStatus.TO_PLAN,
      projectId: 9, version: 1
    };
    const closedStep: InterviewStepDto = {
      id: 43, title: 'Intro', date: '2026-05-20', status: StepStatus.VALIDATED, projectId: 9
    };
    const longQuestion = 'Q'.repeat(240);
    const fixture = create(() => {
      ai.interview.and.returnValue(of({
        technical: [
          { question: 'Kafka exactly-once ?', hint: 'dup' },
          { question: `  ${longQuestion}  `, hint: '' },
          { question: '   ', hint: '' }
        ],
        behavioural: [{ question: 'Un conflit ?', hint: '' }, { question: 'Extra ?', hint: '' }],
        pitch: 'Hello',
        toAsk: ["Taille de l'équipe ?"]
      }));
      stepsService.getByProjectIdOrderByDate.and.returnValue(of([closedStep, openStep, secondOpen]));
    }, { withSteps: true, lang: 'en' });

    const component = fixture.componentInstance;
    expect(ai.interview).toHaveBeenCalledWith(9, 'EN');
    expect(component.openSteps.map(s => s.id)).toEqual([41, 42]);
    expect(component.selectedStepId).toBe(41);

    const pendingUpdate = new Subject<InterviewStepDto>();
    stepsService.update.and.returnValue(pendingUpdate);
    component.addToChecklist();
    component.addToChecklist();
    expect(stepsService.update).toHaveBeenCalledTimes(1);
    const sent = stepsService.update.calls.mostRecent().args[1];
    // 18 existing + capped at 20 total; duplicate Kafka question skipped; long question trimmed to 200 chars
    expect(sent.checklist?.length).toBe(20);
    expect(sent.checklist?.[18]).toEqual({ label: "Taille de l'équipe ?", done: false });
    expect(sent.checklist?.[19]).toEqual({ label: 'Q'.repeat(200), done: false });

    pendingUpdate.next({ ...openStep, checklist: sent.checklist, version: 4 });
    pendingUpdate.complete();
    expect(component.checklistAdded).toBeTrue();
    expect(component.openSteps[0].version).toBe(4);
    expect(notifications.success).toHaveBeenCalledWith('ai.interview.checklistAddedToast');

    // Already added: second click is ignored
    component.addToChecklist();
    expect(stepsService.update).toHaveBeenCalledTimes(1);

    component.close();
    expect(dialogRef.close).toHaveBeenCalledWith(true);
  });

  it('handles step loading failure, checklist update error and missing step guard', () => {
    const fixture = create(() => {
      ai.interview.and.returnValue(of(preparation));
      stepsService.getByProjectIdOrderByDate.and.returnValue(throwError(() => new Error('offline')));
    }, { withSteps: true });
    const component = fixture.componentInstance;
    expect(component.openSteps).toEqual([]);
    expect(component.selectedStepId).toBeNull();
    component.addToChecklist();
    expect(stepsService.update).not.toHaveBeenCalled();

    component.openSteps = [{ id: 50, title: 'Call', status: StepStatus.TO_PLAN, projectId: 9 }];
    component.selectedStepId = 50;
    stepsService.update.and.returnValue(throwError(() => new Error('500')));
    component.addToChecklist();
    expect(component.addingChecklist).toBeFalse();
    expect(component.checklistAdded).toBeFalse();
    expect(notifications.error).toHaveBeenCalledWith('ai.interview.checklistError');

    component.close();
    expect(dialogRef.close).toHaveBeenCalledWith(false);
  });
});
