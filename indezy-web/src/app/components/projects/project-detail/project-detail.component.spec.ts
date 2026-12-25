import { ComponentFixture, TestBed } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { MatDialog } from '@angular/material/dialog';
import { AiMessageDialogComponent, AiMessageDialogData } from '../../../shared/components/ai-message-dialog/ai-message-dialog.component';
import { AiFitDialogComponent } from '../../../shared/components/ai-fit-dialog/ai-fit-dialog.component';
import { AiInterviewDialogComponent } from '../../../shared/components/ai-interview-dialog/ai-interview-dialog.component';
import { AiDebriefDialogComponent } from '../../../shared/components/ai-debrief-dialog/ai-debrief-dialog.component';
import { AiNegotiationDialogComponent } from '../../../shared/components/ai-negotiation-dialog/ai-negotiation-dialog.component';
import { AiAvailabilityDialogComponent } from '../../../shared/components/ai-availability-dialog/ai-availability-dialog.component';
import { ActivatedRoute, Router, convertToParamMap, provideRouter } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';
import { BehaviorSubject, EMPTY, Subject, of, throwError } from 'rxjs';
import { InterviewStepDto, OfferMatch, PROJECT_STATUS_COLORS, ProjectDto, ProjectStatus, StepStatus } from '../../../models';
import { UserProfile } from '../../../models/user-management.models';
import { ActivityReportService } from '../../../services/activity-report/activity-report.service';
import { AuthService } from '../../../services/auth/auth.service';
import { InterviewStepService } from '../../../services/interview-step/interview-step.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ProjectService } from '../../../services/project/project.service';
import { ProjectAttachmentService } from '../../../services/project/project-attachment.service';
import { UserManagementService } from '../../../services/user-management/user-management.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { KanbanRefusalDialogComponent } from '../../kanban-refusal-dialog/kanban-refusal-dialog.component';
import { RenameTagDialogComponent } from '../rename-tag-dialog/rename-tag-dialog.component';
import { ProjectDetailComponent } from './project-detail.component';
import { ProjectEmailDialogComponent } from '../project-email/project-email-dialog.component';
import { ContactService } from '../../../services/contact/contact.service';

describe('ProjectDetailComponent', () => {
  const mission: ProjectDto = {
    id: 12, role: 'Développeur Java', status: ProjectStatus.INTERVIEW, dailyRate: 650, clientDailyRate: 800, margin: 150,
    marginPercentage: 18.75, askedDailyRate: 700, offeredDailyRate: 620, workMode: 'HYBRID', remoteDaysPerMonth: 8,
    onsiteDaysPerMonth: 12, startDate: '2026-11-02', durationInMonths: 6, orderRenewalInMonths: 3, daysPerYear: 216,
    techStack: 'Java, Spring, Kafka', description: 'Plateforme de paiement', advantages: 'Tickets restaurant',
    clientId: 3, clientName: 'Société Générale', place: 'La Défense', middlemanName: 'Capgemini', sourceName: 'Free-Work', seasonName: 'Automne',
    personalRating: 4, documents: ['contrat.pdf'], link: 'https://www.free-work.com/mission/12', notes: 'Rappeler jeudi',
    totalSteps: 3, completedSteps: 1
  } as ProjectDto;

  let projectService: jasmine.SpyObj<ProjectService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  let confirmDialog: jasmine.SpyObj<ConfirmDialogService>;
  let dialog: jasmine.SpyObj<MatDialog>;
  let userManagement: jasmine.SpyObj<UserManagementService>;
  let params: BehaviorSubject<Record<string, string>>;
  let navigate: jasmine.Spy;
  let user: { id: number } | null;

  function create(project: ProjectDto | null = mission, query: Record<string, string> = {},
                  before: () => void = () => undefined): ComponentFixture<ProjectDetailComponent> {
    projectService = jasmine.createSpyObj('ProjectService',
      ['getById', 'getMatch', 'getProjectNotes', 'updateStatus', 'renameTag', 'addProjectNote', 'deleteProjectNote', 'delete', 'getNonSolicitations']);
    projectService.getNonSolicitations.and.returnValue(of([]));
    projectService.getById.and.returnValue(of(project as ProjectDto));
    projectService.getMatch.and.returnValue(of(null as unknown as OfferMatch));
    projectService.getProjectNotes.and.returnValue(of([]));
    const steps = jasmine.createSpyObj('InterviewStepService',
      ['getByProjectIdOrderByDate', 'updateStatus', 'reorder', 'downloadIcs', 'delete']);
    steps.getByProjectIdOrderByDate.and.returnValue(of([]));
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    confirmDialog = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    confirmDialog.confirm.and.returnValue(of(true));
    dialog = jasmine.createSpyObj('MatDialog', ['open']);
    userManagement = jasmine.createSpyObj('UserManagementService', ['getUserProfile']);
    userManagement.getUserProfile.and.returnValue(of({ skills: ['java', 'Angular'] } as UserProfile));
    const reports = jasmine.createSpyObj('ActivityReportService', ['getReports', 'getReport']);
    reports.getReports.and.returnValue(of([]));
    reports.getReport.and.returnValue(EMPTY);
    params = new BehaviorSubject<Record<string, string>>({ id: '12' });
    user = { id: 7 };
    TestBed.configureTestingModule({
      imports: [ProjectDetailComponent, TranslateModule.forRoot()],
      providers: [
        provideRouter([]),
        { provide: ActivatedRoute, useValue: { params, snapshot: { queryParamMap: convertToParamMap(query) } } },
        { provide: ProjectService, useValue: projectService },
        { provide: ProjectAttachmentService, useValue: { list: () => of([]) } },
        { provide: InterviewStepService, useValue: steps },
        { provide: ActivityReportService, useValue: reports },
        { provide: NotificationService, useValue: notifications },
        { provide: ConfirmDialogService, useValue: confirmDialog },
        { provide: UserManagementService, useValue: userManagement },
        { provide: AuthService, useValue: { getUser: () => user } },
        { provide: ContactService, useValue: { getByClientId: () => of([]), getProjectInteractions: () => of([]) } }
      ]
    });
    TestBed.overrideProvider(MatDialog, { useValue: dialog });
    navigate = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
    before();
    const fixture = TestBed.createComponent(ProjectDetailComponent);
    fixture.detectChanges();
    return fixture;
  }

  function text(fixture: ComponentFixture<ProjectDetailComponent>): string {
    fixture.detectChanges();
    return (fixture.nativeElement as HTMLElement).textContent!.replace(/\s+/g, ' ');
  }

  function closingWith(result: unknown): ReturnType<MatDialog['open']> {
    return { afterClosed: () => of(result) } as ReturnType<MatDialog['open']>;
  }

  function button(fixture: ComponentFixture<ProjectDetailComponent>, label: string): HTMLButtonElement {
    return Array.from<HTMLButtonElement>(fixture.nativeElement.querySelectorAll('button'))
      .find(candidate => candidate.textContent!.includes(label))!;
  }

  it('shows the opportunity asked last when the one before answers after it', () => {
    const fixture = create();
    const before = new Subject<ProjectDto>();
    const now = new Subject<ProjectDto>();
    projectService.getById.and.returnValues(before, now);

    params.next({ id: '13' });
    params.next({ id: '14' });
    now.next({ ...mission, id: 14, role: 'Architecte' });
    before.next({ ...mission, id: 13, role: 'Développeur' });

    expect(fixture.componentInstance.project?.role).toBe('Architecte');
  });

  it('shows everything known about the opportunity', () => {
    const fixture = create();
    const page = text(fixture);

    expect(projectService.getById).toHaveBeenCalledWith(12);
    expect(projectService.getProjectNotes).toHaveBeenCalledWith(12);
    for (const shown of ['Développeur Java', 'projects.statuses.INTERVIEW', 'projects.workModes.hybrid', 'Société Générale',
      'Free-Work', 'Automne', '650 €', 'Plateforme de paiement', 'Tickets restaurant', '800 €', '150 €', '(18.75%)', '700 €',
      '620 €', '216 common.days', 'Nov 2, 2026', '6 common.months', '3 common.months', '8 projects.detail.daysPerMonth',
      '12 projects.detail.daysPerMonth', '4/5', 'contrat.pdf', 'Rappeler jeudi', 'steps.summary', 'steps.empty',
      'projects.notes.empty']) {
      expect(page).withContext(shown).toContain(shown);
    }
    expect(fixture.nativeElement.querySelector('.client-link').getAttribute('href')).toBe('/clients/3');
    expect(fixture.nativeElement.querySelector('[data-place]').textContent).toContain('La Défense');
    expect(fixture.nativeElement.querySelectorAll('.rating-display mat-icon.filled').length).toBe(4);
    expect(fixture.nativeElement.querySelector('app-activity-report-card')).toBeNull();
    // 650 €/day over 216 days a year for 6 months.
    expect(page).toContain('70,200 €');
  });

  it('shows the opportunity\'s skills and how well they match the freelance\'s', () => {
    const fixture = create();
    const component = fixture.componentInstance;

    expect(component.getTechTags()).toEqual(['Java', 'Spring', 'Kafka']);
    expect(component.getMatchScore()).toBe(33);
    expect(fixture.nativeElement.querySelectorAll('.skill-tags mat-chip').length).toBe(3);
    expect(fixture.nativeElement.querySelector('.skill-match-value').textContent).toContain('33%');
  });

  it('keeps a match score of 0 when the freelance\'s skills cannot be loaded', () => {
    const fixture = create(mission, {}, () => userManagement.getUserProfile.and.returnValue(throwError(() => new Error('down'))));

    expect(fixture.componentInstance.getMatchScore()).toBe(0);
  });

  it('shows a won mission\'s activity report and says less about a sparse opportunity', () => {
    const fixture = create({
      id: 12, role: 'Mission', status: ProjectStatus.WON, dailyRate: 500, clientName: 'Acme', workMode: 'REMOTE'
    } as ProjectDto);
    const page = text(fixture);

    expect(fixture.nativeElement.querySelector('app-activity-report-card')).not.toBeNull();
    expect(fixture.nativeElement.querySelector('.client-link')).toBeNull();
    // The files card is always there, without documents or link to show.
    expect(fixture.nativeElement.querySelector('app-project-resources .document')).toBeNull();
    expect(fixture.nativeElement.querySelector('app-project-resources .link-row')).toBeNull();
    expect(page).toContain('common.notSpecifiedFeminine');
    expect(page).toContain('common.notSpecifiedPlural');
    expect(page).toContain('common.notSpecified');
    expect(page).toContain('projects.workModes.remote');
    expect(fixture.componentInstance.calculateTotalRevenue()).toBe(0);
  });

  it('shows why an opportunity was withdrawn, with no badge, its status saying who refused', () => {
    const fixture = create({ ...mission, status: ProjectStatus.WITHDRAWN, refusedBy: 'FREELANCE', lostReason: 'RATE_TOO_LOW' });

    expect(text(fixture)).toContain('projects.lostReason.RATE_TOO_LOW');
    expect(fixture.nativeElement.querySelector('[data-refused-by]')).toBeNull();
    expect(fixture.nativeElement.querySelector('app-share-to-network')).not.toBeNull();
    // Turned down: prospecting for the next mission opens the emails to the ESN contacts at once.
    (fixture.nativeElement.querySelector('[data-project-prospect]') as HTMLButtonElement).click();
    expect(dialog.open).toHaveBeenCalledWith(AiAvailabilityDialogComponent, jasmine.objectContaining({ data: { prospect: true } }));
  });

  it('offers no prospecting on an opportunity still open', () => {
    expect(create().nativeElement.querySelector('[data-project-prospect]')).toBeNull();
  });

  it('goes back to the list of a project that does not exist', () => {
    create(null);

    expect(notifications.error).toHaveBeenCalledWith('errors.projectNotFound');
    expect(navigate).toHaveBeenCalledWith(['/projects']);
  });

  it('goes back to the list when the project cannot be loaded', () => {
    const consoleError = spyOn(console, 'error');
    const fixture = create(mission, {},
      () => projectService.getById.and.returnValue(throwError(() => new HttpErrorResponse({ status: 404 }))));

    expect(notifications.error).toHaveBeenCalledWith('errors.projectNotFound');
    expect(navigate).toHaveBeenCalledWith(['/projects']);
    expect(fixture.componentInstance.isLoading).toBeFalse();

    projectService.getById.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    params.next({ id: '13' });
    expect(notifications.error).toHaveBeenCalledWith('errors.loadingProject');
    expect(consoleError).toHaveBeenCalled();
  });

  it('leaves an ended session to the login page, which comes back to the opportunity', () => {
    const fixture = create(mission, {},
      () => projectService.getById.and.returnValue(throwError(() => new HttpErrorResponse({ status: 401 }))));

    expect(navigate).not.toHaveBeenCalled();
    expect(notifications.error).not.toHaveBeenCalled();
    expect(fixture.componentInstance.isLoading).toBeFalse();
  });

  it('loads nothing without a project id', () => {
    const fixture = create(mission, {}, () => params.next({}));

    expect(projectService.getById).not.toHaveBeenCalled();
    expect(fixture.componentInstance.project).toBeUndefined();
    fixture.componentInstance.openStepDialog();
    fixture.componentInstance.onEdit();
    fixture.componentInstance.onDelete();
    expect(dialog.open).not.toHaveBeenCalled();
    expect(confirmDialog.confirm).not.toHaveBeenCalled();
    expect(navigate).not.toHaveBeenCalled();
  });

  it('opens the email on the template a reminder asks for', () => {
    const fixture = create(mission, { email: 'rateReview' });
    fixture.detectChanges();
    expect(dialog.open).toHaveBeenCalledWith(ProjectEmailDialogComponent, jasmine.objectContaining({
      data: jasmine.objectContaining({ id: mission.id, emailTemplate: 'rateReview' }) }));
  });

  it('opens the status menu when asked to change the status', async () => {
    const fixture = create(mission, { focus: 'status' });
    await fixture.whenStable();
    fixture.detectChanges();

    const items = document.querySelectorAll('.mat-mdc-menu-panel button[mat-menu-item]');
    expect(items.length).toBe(6);
  });

  describe('status', () => {
    it('moves the opportunity to another stage', () => {
      const fixture = create();
      const component = fixture.componentInstance;
      projectService.updateStatus.and.returnValue(of({ ...mission, status: ProjectStatus.OFFER }));

      component.changeStatus(ProjectStatus.OFFER);

      expect(projectService.updateStatus).toHaveBeenCalledWith(12, ProjectStatus.OFFER, undefined);
      expect(component.project?.status).toBe(ProjectStatus.OFFER);
      expect(component.isUpdatingStatus).toBeFalse();
      expect(notifications.success).toHaveBeenCalledWith('projects.detail.statusUpdated', 2500,
        { status: 'projects.statuses.OFFER' });
      expect(text(fixture)).toContain('projects.statuses.OFFER');
    });

    it('asks why the opportunity was abandoned', () => {
      const fixture = create();
      const component = fixture.componentInstance;
      dialog.open.and.returnValue(closingWith({ lostReason: 'POSITION_FILLED' }));
      projectService.updateStatus.and.returnValue(of({ ...mission, status: ProjectStatus.LOST,
        refusedBy: 'RECRUITER', lostReason: 'POSITION_FILLED' }));

      component.changeStatus(ProjectStatus.LOST);

      expect(dialog.open).toHaveBeenCalledWith(KanbanRefusalDialogComponent, jasmine.objectContaining({
        data: { role: 'Développeur Java', status: ProjectStatus.LOST }
      }));
      expect(projectService.updateStatus).toHaveBeenCalledWith(12, ProjectStatus.LOST, { lostReason: 'POSITION_FILLED' });
      expect(component.project?.refusedBy).toBe('RECRUITER');
      expect(component.project?.lostReason).toBe('POSITION_FILLED');
    });

    it('asks why the freelance withdraws too, and keeps the stage when the dialog is cancelled', () => {
      const component = create().componentInstance;
      dialog.open.and.returnValue(closingWith(undefined));

      component.changeStatus(ProjectStatus.WITHDRAWN);

      expect(dialog.open).toHaveBeenCalledWith(KanbanRefusalDialogComponent, jasmine.objectContaining({
        data: { role: 'Développeur Java', status: ProjectStatus.WITHDRAWN }
      }));

      expect(projectService.updateStatus).not.toHaveBeenCalled();
    });

    it('ignores the current stage, or a change while one is saved', () => {
      const component = create().componentInstance;

      component.changeStatus(ProjectStatus.INTERVIEW);
      component.isUpdatingStatus = true;
      component.changeStatus(ProjectStatus.WON);

      expect(projectService.updateStatus).not.toHaveBeenCalled();
    });

    it('reports a stage that could not be saved', () => {
      const component = create().componentInstance;
      projectService.updateStatus.and.returnValue(throwError(() => new Error('down')));

      component.changeStatus(ProjectStatus.WON);

      expect(notifications.error).toHaveBeenCalledWith('errors.movingCard');
      expect(component.isUpdatingStatus).toBeFalse();
      expect(component.project?.status).toBe(ProjectStatus.INTERVIEW);
    });
  });

  describe('renaming a skill', () => {
    it('renames the tag across projects and reloads the opportunity', () => {
      const fixture = create();
      dialog.open.and.returnValue(closingWith({ from: 'Kafka', to: 'Apache Kafka' }));
      projectService.renameTag.and.returnValue(of(4));

      (fixture.nativeElement.querySelector('.skill-rename-btn') as HTMLButtonElement).click();

      expect(dialog.open).toHaveBeenCalledWith(RenameTagDialogComponent, { data: { tags: ['Java', 'Spring', 'Kafka'] }, width: '440px', maxWidth: '95vw', autoFocus: false });
      expect(projectService.renameTag).toHaveBeenCalledWith(7, 'Kafka', 'Apache Kafka');
      expect(notifications.success).toHaveBeenCalledWith('projects.skills.renameSuccess', 3000, { count: 4 });
      expect(projectService.getById).toHaveBeenCalledTimes(2);
    });

    it('renames nothing when cancelled', () => {
      const component = create().componentInstance;
      dialog.open.and.returnValue(closingWith(undefined));

      component.openRenameTag();

      expect(projectService.renameTag).not.toHaveBeenCalled();
    });

    it('reports a tag that could not be renamed', () => {
      const component = create().componentInstance;
      dialog.open.and.returnValue(closingWith({ from: 'Kafka', to: 'Apache Kafka' }));
      projectService.renameTag.and.returnValue(throwError(() => new Error('down')));

      component.openRenameTag();

      expect(notifications.error).toHaveBeenCalledWith('projects.skills.renameError');

      // Refused: the new name too long for a project's skills.
      projectService.renameTag.and.returnValue(throwError(() => new HttpErrorResponse({ status: 400 })));
      component.openRenameTag();
      expect(notifications.error).toHaveBeenCalledWith('projects.skills.renameRefused');
    });

    it('offers nothing to rename without tags or a signed-in user', () => {
      const fixture = create({ ...mission, techStack: '' });
      const component = fixture.componentInstance;

      component.openRenameTag();
      expect(fixture.nativeElement.querySelector('.skill-rename-btn')).toBeNull();
      component.project = mission;
      user = null;
      component.openRenameTag();

      expect(dialog.open).not.toHaveBeenCalled();
    });
  });

  describe('the AI', () => {
    it('weighs the fit, prepares the interview and the negotiation of this opportunity', () => {
      const component = create().componentInstance;
      component.weighFit();
      component.prepareInterview();
      component.prepareNegotiation();
      expect(dialog.open.calls.allArgs().map(([opened, config]) => [opened, config?.data])).toEqual([
        [AiFitDialogComponent, { projectId: 12 }], [AiInterviewDialogComponent, { projectId: 12 }],
        [AiNegotiationDialogComponent, { projectId: 12 }]]);
    });

    it('debriefs an interview, reading the opportunity and its steps again once the next round was added', () => {
      const fixture = create();
      const component = fixture.componentInstance;
      const steps = TestBed.inject(InterviewStepService) as jasmine.SpyObj<InterviewStepService>;
      dialog.open.and.returnValue(closingWith(false));
      projectService.getById.calls.reset();
      component.debriefInterview();
      expect(dialog.open).toHaveBeenCalledWith(AiDebriefDialogComponent, jasmine.objectContaining({
        data: { projectId: 12, status: ProjectStatus.INTERVIEW, project: jasmine.objectContaining({ id: 12 }) } }));
      expect(projectService.getById).not.toHaveBeenCalled();
      steps.getByProjectIdOrderByDate.calls.reset();
      dialog.open.and.returnValue(closingWith(true));
      component.debriefInterview();
      expect(projectService.getById).toHaveBeenCalledWith(12);
      expect(steps.getByProjectIdOrderByDate).toHaveBeenCalledWith(12);
    });

    it('drafts the message the stage calls for: an application, a follow-up or a decline', () => {
      const component = create().componentInstance;
      const kinds: string[] = [];
      dialog.open.and.callFake(((_: unknown, config: { data: AiMessageDialogData }) => {
        kinds.push(config.data.kind ?? '');
        return closingWith(undefined);
      }) as never);
      for (const status of [ProjectStatus.CONTACT, ProjectStatus.INTERVIEW, ProjectStatus.LOST, ProjectStatus.WITHDRAWN]) {
        component.project = { ...mission, status };
        component.draftMessage();
      }
      expect(kinds).toEqual(['APPLICATION', 'FOLLOW_UP', 'DECLINE', 'DECLINE']);
      expect(dialog.open).toHaveBeenCalledWith(AiMessageDialogComponent, jasmine.anything());
    });

    it('opens nothing before the opportunity is read', () => {
      const component = create().componentInstance;
      component.project = undefined;
      component.weighFit();
      component.prepareInterview();
      component.debriefInterview();
      component.prepareNegotiation();
      component.draftMessage();
      expect(dialog.open).not.toHaveBeenCalled();
    });
  });

  describe('navigation', () => {
    it('goes back to the list and to the edit form', () => {
      const fixture = create();

      button(fixture, 'common.back').click();
      expect(navigate).toHaveBeenCalledWith(['/projects']);
      button(fixture, 'common.edit').click();
      expect(navigate).toHaveBeenCalledWith(['/projects', 12, 'edit']);
    });

    it('deletes the opportunity once confirmed and goes back to the list', () => {
      const fixture = create();
      projectService.delete.and.returnValue(of(undefined));

      button(fixture, 'common.delete').click();

      expect(confirmDialog.confirm).toHaveBeenCalledWith({
        messageKey: 'projects.confirmDelete', messageParams: { name: 'Développeur Java' }, danger: true
      });
      expect(projectService.delete).toHaveBeenCalledWith(12);
      expect(notifications.success).toHaveBeenCalledWith('projects.deleteSuccess');
      expect(navigate).toHaveBeenCalledWith(['/projects']);
    });

    it('keeps the opportunity when the deletion is not confirmed', () => {
      const component = create().componentInstance;
      confirmDialog.confirm.and.returnValue(of(false));

      component.onDelete();

      expect(projectService.delete).not.toHaveBeenCalled();
    });

    it('reports an opportunity that could not be deleted', () => {
      const consoleError = spyOn(console, 'error');
      const component = create().componentInstance;
      projectService.delete.and.returnValue(throwError(() => new Error('down')));

      component.onDelete();

      expect(notifications.error).toHaveBeenCalledWith('errors.deletingProject');
      expect(navigate).not.toHaveBeenCalled();
      expect(consoleError).toHaveBeenCalled();
    });
  });

  it('formats its values', () => {
    const component = create().componentInstance;

    expect(component.getWorkModeLabel('ONSITE')).toBe('projects.workModes.onsite');
    expect(component.getWorkModeLabel(undefined)).toBe('common.notSpecified');
    expect(component.getRatingStars(2)).toEqual(['star', 'star', 'star_border', 'star_border', 'star_border']);
    expect(component.getRatingStars()).toEqual(Array(5).fill('star_border'));
    expect(component.getStatusColor()).toBe(PROJECT_STATUS_COLORS[ProjectStatus.CONTACT]);
    expect(component.getStatusColor(ProjectStatus.LOST)).toBe(PROJECT_STATUS_COLORS[ProjectStatus.LOST]);
    expect(component.formatDate('2026-03-15')).toBe('Mar 15, 2026');
    expect(component.formatDate(undefined)).toBe('common.notSpecified');
    component.project = { ...mission, daysPerYear: undefined, durationInMonths: 12 };
    expect(component.calculateTotalRevenue()).toBe(650 * 218);
    component.project = { ...mission, pricingKind: 'FORFAIT', fixedBudget: 45000 };
    expect(component.calculateTotalRevenue()).toBe(45000);
  });

  describe('steps, match, shares, pack, contract checks and non-solicitation', () => {
    it('prefers 4-axis backend project match when returned and falls back on error', () => {
      const fixture = create(mission, {}, () => projectService.getMatch.and.returnValue(
        of({ score: 88, skills: ['Java'], missingSkills: [], rateFit: 'GOOD' } as unknown as OfferMatch)));
      expect(fixture.componentInstance.getMatchScore()).toBe(88);

      TestBed.resetTestingModule();
      const errFixture = create(mission, {}, () => projectService.getMatch.and.returnValue(throwError(() => new Error('down'))));
      expect(errFixture.componentInstance.projectMatch).toBeNull();
      expect(errFixture.componentInstance.getMatchScore()).toBe(33);
    });

    it('toggles application pack, shares, unsaved guard, contract checks and non-solicitation expiry', () => {
      const fixture = create();
      const component = fixture.componentInstance;

      expect(component.hasUnsavedChanges()).toBeFalse();
      component.warnBeforeUnload({ preventDefault: jasmine.createSpy(), returnValue: '' } as unknown as BeforeUnloadEvent);

      component.toggleApplicationPack();
      expect(component.showApplicationPack).toBeTrue();
      projectService.getById.calls.reset();
      component.onPackSaved();
      expect(component.showApplicationPack).toBeFalse();
      expect(projectService.getById).toHaveBeenCalledWith(12);

      expect(component.networkShare().details?.role).toBe('Développeur Java');
      expect(component.signedShare().text).toContain('network.share.signed');

      component.onContractChecksChanged({ ...mission, contractChecks: [], version: 9 });
      expect(component.project?.version).toBe(9);
      component.onContractChecksChanged({ ...mission, contractChecks: [], version: undefined });
      expect(component.project?.version).toBe(9);

      expect(component.nonSolicitationEndsOn()).toBeNull();
      component.project = { ...mission, startDate: '2026-01-01', endedOn: '2026-01-31', nonSolicitationMonths: 1 };
      expect(component.nonSolicitationEndsOn()).toBe('2026-02-28');

      // Defensive guards when project or projectId is unset
      component.project = undefined;
      component.onContractChecksChanged({ ...mission, contractChecks: [] });
      expect(component.nonSolicitationEndsOn()).toBeNull();

      const priv = component as unknown as {
        projectId: number | null;
        loadProject(): void;
        loadProjectMatch(): void;
        loadSteps(): void;
      };
      priv.projectId = null;
      projectService.getById.calls.reset();
      priv.loadProject();
      priv.loadProjectMatch();
      priv.loadSteps();
      component.refreshAfterStepChange();
      expect(projectService.getById).not.toHaveBeenCalled();
    });

    it('reloads after AI fit, interview and negotiation dialogs close with changes', () => {
      const fixture = create();
      const component = fixture.componentInstance;
      const steps = TestBed.inject(InterviewStepService) as jasmine.SpyObj<InterviewStepService>;
      dialog.open.and.returnValue(closingWith(true));
      projectService.getById.calls.reset();
      steps.getByProjectIdOrderByDate.calls.reset();

      component.weighFit();
      component.prepareInterview();
      component.prepareNegotiation();

      expect(projectService.getById).toHaveBeenCalledTimes(2);
      expect(steps.getByProjectIdOrderByDate).toHaveBeenCalled();
    });

    it('creates, updates, reorders, downloads ICS, replaces and deletes interview steps', () => {
      const fixture = create();
      const component = fixture.componentInstance;
      const steps = TestBed.inject(InterviewStepService) as jasmine.SpyObj<InterviewStepService>;
      const step1: InterviewStepDto = { id: 1, projectId: 12, title: 'Intro', status: StepStatus.PLANNED, date: '2026-11-10T10:00:00', version: 2 };
      const step2: InterviewStepDto = { id: 2, projectId: 12, title: 'Tech', status: StepStatus.VALIDATED, version: 1 };
      component.steps = [step1, step2];

      expect(component.isStepDone(step1)).toBeFalse();
      expect(component.isStepDone(step2)).toBeTrue();

      // openStepDialog saved vs cancelled
      dialog.open.and.returnValue(closingWith(true));
      projectService.getById.calls.reset();
      component.openStepDialog(step1);
      expect(projectService.getById).toHaveBeenCalledWith(12);

      // setStepStatus: no-op, success, 409 conflict, generic error
      component.setStepStatus(step1, StepStatus.PLANNED);
      expect(steps.updateStatus).not.toHaveBeenCalled();

      steps.updateStatus.and.returnValue(of({ ...step1, status: StepStatus.VALIDATED }));
      component.setStepStatus(step1, StepStatus.VALIDATED);
      expect(notifications.success).toHaveBeenCalledWith('steps.statusUpdated', 2000);

      steps.updateStatus.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
      component.setStepStatus(step1, StepStatus.WAITING_FEEDBACK);
      expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile', 8000);

      steps.updateStatus.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
      component.setStepStatus(step1, StepStatus.FAILED);
      expect(notifications.error).toHaveBeenCalledWith('errors.updatingStep');

      // moveStep: out of bounds, success, error
      component.steps = [step1, step2];
      component.moveStep(0, -1);
      expect(steps.reorder).not.toHaveBeenCalled();
      steps.reorder.and.returnValue(of([step2, step1]));
      component.moveStep(0, 1);
      expect(steps.reorder).toHaveBeenCalledWith(12, [2, 1]);
      expect(component.steps[0].id).toBe(2);

      steps.reorder.and.returnValue(throwError(() => new Error('down')));
      component.steps = [step1, step2];
      component.moveStep(0, 1);
      expect(notifications.error).toHaveBeenCalledWith('errors.updatingStep');

      // downloadStepIcs: no date no-op, success, error
      component.steps = [step1, step2];
      component.downloadStepIcs(step2);
      expect(steps.downloadIcs).not.toHaveBeenCalled();
      steps.downloadIcs.and.returnValue(of(new Blob(['BEGIN:VCALENDAR'], { type: 'text/calendar' })));
      component.downloadStepIcs(step1);
      expect(steps.downloadIcs).toHaveBeenCalledWith(1);
      steps.downloadIcs.and.returnValue(throwError(() => new Error('down')));
      component.downloadStepIcs(step1);
      expect(notifications.error).toHaveBeenCalledWith('calendar.exportError');

      // replaceStep
      component.replaceStep({ ...step1, title: 'Intro Updated' });
      expect(component.steps.find(s => s.id === 1)?.title).toBe('Intro Updated');

      // deleteStep: no id, cancelled, confirmed success, confirmed error
      component.deleteStep({ projectId: 12, title: 'NoId', status: StepStatus.PLANNED });
      confirmDialog.confirm.and.returnValue(of(false));
      component.deleteStep(step1);
      expect(steps.delete).not.toHaveBeenCalled();

      confirmDialog.confirm.and.returnValue(of(true));
      steps.delete.and.returnValue(of(undefined));
      projectService.getById.and.returnValue(throwError(() => new Error('stale')));
      component.deleteStep(step1);
      expect(notifications.success).toHaveBeenCalledWith('steps.deletedSuccess', 2000);
      expect(notifications.error).toHaveBeenCalledWith('errors.loadingProject');

      steps.delete.and.returnValue(throwError(() => new Error('down')));
      component.deleteStep(step1);
      expect(notifications.error).toHaveBeenCalledWith('errors.updatingStep');
    });
  });
});
