import { HttpErrorResponse } from '@angular/common/http';
import { By } from '@angular/platform-browser';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MatDialog } from '@angular/material/dialog';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';
import { InterviewStepDto, ProjectDto, ProjectStatus, StepStatus } from '../../../models';
import { AuthService } from '../../../services/auth/auth.service';
import { InterviewStepService } from '../../../services/interview-step/interview-step.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ProjectService } from '../../../services/project/project.service';
import { ProjectAttachmentService } from '../../../services/project/project-attachment.service';
import { UserManagementService } from '../../../services/user-management/user-management.service';
import { UserProfile } from '../../../models/user-management.models';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { ContactService } from '../../../services/contact/contact.service';
import { InterviewStepDialogComponent } from '../interview-step-dialog/interview-step-dialog.component';
import { ProjectDetailComponent } from './project-detail.component';
import { ProjectStepsCardComponent } from './project-steps-card/project-steps-card.component';

describe('ProjectDetailComponent steps', () => {
  const mission = { id: 12, role: 'Développeur Java', status: ProjectStatus.INTERVIEW, dailyRate: 650, clientName: 'Acme',
    totalSteps: 2, completedSteps: 1 } as ProjectDto;
  const call: InterviewStepDto = { id: 1, title: 'Appel RH', date: '2026-10-20T10:00:00', status: StepStatus.VALIDATED,
    notes: 'Très positif', projectId: 12 };
  const interview: InterviewStepDto = { id: 2, title: 'Entretien technique', status: StepStatus.TO_PLAN, projectId: 12 };

  let projectService: jasmine.SpyObj<ProjectService>;
  let stepService: jasmine.SpyObj<InterviewStepService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  let confirmDialog: jasmine.SpyObj<ConfirmDialogService>;
  let dialog: jasmine.SpyObj<MatDialog>;

  function create(before: () => void = () => undefined): ComponentFixture<ProjectDetailComponent> {
    projectService = jasmine.createSpyObj('ProjectService', ['getById', 'getProjectNotes', 'addProjectNote', 'deleteProjectNote', 'getNonSolicitations']);
    projectService.getNonSolicitations.and.returnValue(of([]));
    projectService.getById.and.returnValue(of(mission));
    projectService.getProjectNotes.and.returnValue(of([]));
    stepService = jasmine.createSpyObj('InterviewStepService', ['getByProjectIdOrderByDate', 'updateStatus', 'delete', 'reorder', 'downloadIcs']);
    stepService.getByProjectIdOrderByDate.and.returnValue(of([call, interview]));
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    confirmDialog = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    confirmDialog.confirm.and.returnValue(of(true));
    dialog = jasmine.createSpyObj('MatDialog', ['open']);
    TestBed.configureTestingModule({
      imports: [ProjectDetailComponent, TranslateModule.forRoot()],
      providers: [
        provideRouter([]),
        { provide: ActivatedRoute, useValue: { params: of({ id: '12' }), snapshot: { queryParamMap: convertToParamMap({}) } } },
        { provide: ProjectService, useValue: projectService },
        { provide: ProjectAttachmentService, useValue: { list: () => of([]) } },
        { provide: InterviewStepService, useValue: stepService },
        { provide: NotificationService, useValue: notifications },
        { provide: ConfirmDialogService, useValue: confirmDialog },
        { provide: UserManagementService, useValue: { getUserProfile: () => of({} as UserProfile) } },
        { provide: AuthService, useValue: { getUser: () => ({ id: 7 }) } },
        { provide: ContactService, useValue: { getByClientId: () => of([]), getProjectInteractions: () => of([]) } }
      ]
    });
    TestBed.overrideProvider(MatDialog, { useValue: dialog });
    before();
    const fixture = TestBed.createComponent(ProjectDetailComponent);
    fixture.detectChanges();
    return fixture;
  }

  function closingWith(result: unknown): ReturnType<MatDialog['open']> {
    return { afterClosed: () => of(result) } as ReturnType<MatDialog['open']>;
  }

  function stepsCard(fixture: ComponentFixture<ProjectDetailComponent>): ProjectStepsCardComponent {
    return fixture.debugElement.query(By.directive(ProjectStepsCardComponent)).componentInstance;
  }

  describe('interview steps', () => {
    it('lists the steps in a timeline, the validated ones done', () => {
      const fixture = create();
      const items: HTMLElement[] = Array.from(fixture.nativeElement.querySelectorAll('.step-item'));

      expect(stepService.getByProjectIdOrderByDate).toHaveBeenCalledWith(12);
      expect(items.length).toBe(2);
      expect(items[0].classList).toContain('done');
      expect(items[1].classList).not.toContain('done');
      expect(items[0].textContent).toContain('Appel RH');
      expect(items[0].textContent).toContain('Très positif');
      expect(items[0].textContent).toContain('20 October 2026, 10:00');
      expect(items[1].textContent).toContain('steps.noDate');
      expect(stepsCard(fixture).isStepDone(interview)).toBeFalse();
    });

    it('reports steps that could not be loaded', () => {
      create(() => stepService.getByProjectIdOrderByDate.and.returnValue(throwError(() => new Error('down'))));

      expect(notifications.error).toHaveBeenCalledWith('steps.loadError');
    });

    it('adds a step, then reloads the steps and their counters', () => {
      const fixture = create();
      dialog.open.and.returnValue(closingWith(true));

      (fixture.nativeElement.querySelector('.add-step-btn') as HTMLButtonElement).click();

      expect(dialog.open).toHaveBeenCalledWith(InterviewStepDialogComponent, {
        data: { projectId: 12, step: undefined }, width: '520px', maxWidth: '95vw', autoFocus: 'first-tabbable'
      });
      expect(stepService.getByProjectIdOrderByDate).toHaveBeenCalledTimes(2);
      expect(projectService.getById).toHaveBeenCalledTimes(2);
    });

    it('edits a step and reloads nothing when the dialog is dismissed', () => {
      const fixture = create();
      dialog.open.and.returnValue(closingWith(undefined));

      stepsCard(fixture).openStepDialog(call);

      expect(dialog.open).toHaveBeenCalledWith(InterviewStepDialogComponent, jasmine.objectContaining({
        data: { projectId: 12, step: call }
      }));
      expect(stepService.getByProjectIdOrderByDate).toHaveBeenCalledTimes(1);
    });

    it('changes the status of a step', () => {
      const fixture = create();
      stepService.updateStatus.and.returnValue(of({ ...interview, status: StepStatus.PLANNED }));
      projectService.getById.and.returnValue(of({ ...mission, totalSteps: 3 }));

      stepsCard(fixture).setStepStatus(interview, StepStatus.PLANNED);

      expect(stepService.updateStatus).toHaveBeenCalledWith(2, StepStatus.PLANNED, undefined);
      expect(notifications.success).toHaveBeenCalledWith('steps.statusUpdated', 2000);
      expect(fixture.componentInstance.project?.totalSteps).toBe(3);
    });

    it('keeps the project shown and says so when its reload fails after a step change', () => {
      const fixture = create();
      stepService.updateStatus.and.returnValue(of({ ...interview, status: StepStatus.PLANNED }));
      projectService.getById.and.returnValue(throwError(() => new Error('down')));

      stepsCard(fixture).setStepStatus(interview, StepStatus.PLANNED);

      expect(fixture.componentInstance.project).toEqual(mission);
      expect(notifications.error).toHaveBeenCalledWith('errors.loadingProject');
    });

    it('keeps the project shown when its reload answers nothing', () => {
      const fixture = create();
      stepService.updateStatus.and.returnValue(of({ ...interview, status: StepStatus.PLANNED }));
      projectService.getById.and.returnValue(of(null as unknown as ProjectDto));

      stepsCard(fixture).setStepStatus(interview, StepStatus.PLANNED);

      expect(fixture.componentInstance.project).toEqual(mission);
    });

    it('keeps a step saved from its checklist for its next edit', () => {
      const component = stepsCard(create());
      const ticked = { ...interview, checklist: [{ label: 'Test the call', done: true }] };

      component.replaceStep(ticked);

      expect(component.steps.find(step => step.id === interview.id)).toBe(ticked);
      expect(component.steps.length).toBe(2);
    });

    it('keeps a step without id or already in that status', () => {
      const component = stepsCard(create());

      component.setStepStatus(call, StepStatus.VALIDATED);
      component.setStepStatus({ ...interview, id: undefined }, StepStatus.PLANNED);
      component.deleteStep({ ...interview, id: undefined });

      expect(stepService.updateStatus).not.toHaveBeenCalled();
      expect(confirmDialog.confirm).not.toHaveBeenCalled();
    });

    it('reports a step status that could not be saved and handles 409 optimistic lock conflict', () => {
      const component = stepsCard(create());
      stepService.updateStatus.and.returnValue(throwError(() => new Error('down')));

      component.setStepStatus(interview, StepStatus.CANCELED);
      expect(notifications.error).toHaveBeenCalledWith('errors.updatingStep');

      stepService.updateStatus.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
      component.setStepStatus(interview, StepStatus.WAITING_FEEDBACK);
      expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile', 8000);
    });

    it('reorders steps and downloads step ICS with error handling', () => {
      const component = stepsCard(create());

      component.moveStep(0, -1);
      expect(stepService.reorder).not.toHaveBeenCalled();
      stepService.reorder.and.returnValue(of([interview, call]));
      component.moveStep(0, 1);
      expect(stepService.reorder).toHaveBeenCalledWith(12, [2, 1]);
      expect(component.steps[0].id).toBe(2);

      stepService.reorder.and.returnValue(throwError(() => new Error('down')));
      component.moveStep(0, 1);
      expect(notifications.error).toHaveBeenCalledWith('errors.updatingStep');

      component.downloadStepIcs(interview);
      expect(stepService.downloadIcs).not.toHaveBeenCalled();
      stepService.downloadIcs.and.returnValue(of(new Blob(['BEGIN:VCALENDAR'], { type: 'text/calendar' })));
      component.downloadStepIcs(call);
      expect(stepService.downloadIcs).toHaveBeenCalledWith(1);
      stepService.downloadIcs.and.returnValue(throwError(() => new Error('down')));
      component.downloadStepIcs(call);
      expect(notifications.error).toHaveBeenCalledWith('calendar.exportError');
    });

    it('deletes a step once confirmed', () => {
      const fixture = create();
      stepService.delete.and.returnValue(of(undefined));
      stepService.getByProjectIdOrderByDate.and.returnValue(of([call]));

      const deleteButton = fixture.nativeElement.querySelectorAll('.step-item')[1]
        .querySelector('button[aria-label="common.delete"]') as HTMLButtonElement;
      deleteButton.click();

      expect(confirmDialog.confirm).toHaveBeenCalledWith({
        messageKey: 'steps.deleteConfirm', messageParams: { title: 'Entretien technique' }, danger: true
      });
      expect(stepService.delete).toHaveBeenCalledWith(2);
      expect(notifications.success).toHaveBeenCalledWith('steps.deletedSuccess', 2000);
      fixture.detectChanges();
      expect(fixture.nativeElement.querySelectorAll('.step-item').length).toBe(1);
    });

    it('keeps a step when its deletion is not confirmed, and reports a failed one', () => {
      const component = stepsCard(create());
      confirmDialog.confirm.and.returnValue(of(false));
      component.deleteStep(call);
      expect(stepService.delete).not.toHaveBeenCalled();

      confirmDialog.confirm.and.returnValue(of(true));
      stepService.delete.and.returnValue(throwError(() => new Error('down')));
      component.deleteStep(call);
      expect(notifications.error).toHaveBeenCalledWith('errors.updatingStep');
    });
  });
});
