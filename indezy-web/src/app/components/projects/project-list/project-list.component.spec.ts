import { HttpErrorResponse } from '@angular/common/http';
import { InvoiceService } from '../../../services/invoice/invoice.service';
import { By } from '@angular/platform-browser';
import { ComponentFixture, TestBed, fakeAsync, tick } from '@angular/core/testing';
import { provideNativeDateAdapter } from '@angular/material/core';
import { ActivatedRoute, Router, convertToParamMap, provideRouter } from '@angular/router';
import { MatDialog, MatDialogRef } from '@angular/material/dialog';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { Subject, of, throwError } from 'rxjs';
import { CommuteInfoDto, FreelanceDto, PROJECT_STATUS_COLORS, ProjectDto, ProjectStatus } from '../../../models';
import { Season } from '../../../models/season.models';
import { AuthService } from '../../../services/auth/auth.service';
import { CommuteService } from '../../../services/commute/commute.service';
import { FreelanceService } from '../../../services/freelance/freelance.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ProjectService } from '../../../services/project/project.service';
import { SeasonService } from '../../../services/season/season.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { KeyboardShortcutsService } from '../../../shared/shortcuts/keyboard-shortcuts.service';
import { ProjectListComponent } from './project-list.component';
import { SourceService } from '../../../services/source/source.service';

/** An ISO date (yyyy-MM-dd) the given number of months away from today. */
function monthsFromNow(months: number): string {
  const date = new Date();
  date.setMonth(date.getMonth() + months);
  return date.toISOString().slice(0, 10);
}

describe('ProjectListComponent', () => {
  const missions: ProjectDto[] = [
    { id: 1, role: 'Développeur Angular', clientName: 'Airbus', dailyRate: 600, workMode: 'REMOTE', startDate: '2026-01-05',
      durationInMonths: 6, techStack: 'Angular, TypeScript', status: ProjectStatus.CONTACT, description: 'Refonte du portail' },
    { id: 2, role: 'Architecte Java', clientName: 'Société Générale', dailyRate: 750, workMode: 'ONSITE', startDate: '2026-03-01',
      durationInMonths: 12, techStack: 'Java, Spring', status: ProjectStatus.WON },
    { id: 3, role: 'Lead Python', clientName: 'Thales', dailyRate: 500, workMode: 'HYBRID', startDate: '2025-06-01',
      techStack: 'Python, Docker' }
  ] as ProjectDto[];

  let projectService: jasmine.SpyObj<ProjectService>;
  let freelanceService: jasmine.SpyObj<FreelanceService>;
  let seasonService: jasmine.SpyObj<SeasonService>;
  let commuteService: jasmine.SpyObj<CommuteService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  let confirmDialog: jasmine.SpyObj<ConfirmDialogService>;
  let shortcuts: { focusProjectSearch$: Subject<boolean>; acknowledgeSearchFocus: jasmine.Spy };
  /** The URSSAF rate the contributions estimate gives; null for none known. */
  let chargesRate: number | null = null;

  afterEach(() => chargesRate = null);

  function create(projects: ProjectDto[] = missions, user: { id: number } | null = { id: 7 },
                  seasons: Season[] = [], before: () => void = () => undefined): ComponentFixture<ProjectListComponent> {
    projectService = jasmine.createSpyObj('ProjectService', ['getByFreelanceId', 'delete', 'downloadYearlySummary', 'renameTag']);
    projectService.getByFreelanceId.and.returnValue(of(projects.map(project => ({ ...project }))));
    freelanceService = jasmine.createSpyObj('FreelanceService', ['getById', 'update']);
    freelanceService.getById.and.returnValue(of({ id: 7 } as FreelanceDto));
    seasonService = jasmine.createSpyObj('SeasonService', ['getByFreelanceId']);
    seasonService.getByFreelanceId.and.returnValue(of(seasons));
    commuteService = jasmine.createSpyObj('CommuteService', ['getProjectsSortedByCommute']);
    commuteService.getProjectsSortedByCommute.and.returnValue(of([]));
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error', 'errorWithAction']);
    confirmDialog = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    confirmDialog.confirm.and.returnValue(of(true));
    shortcuts = { focusProjectSearch$: new Subject<boolean>(), acknowledgeSearchFocus: jasmine.createSpy('acknowledgeSearchFocus') };
    TestBed.configureTestingModule({
      imports: [ProjectListComponent, TranslateModule.forRoot()],
      providers: [
        provideRouter([]),
        provideNativeDateAdapter(),
        { provide: ProjectService, useValue: projectService },
        { provide: FreelanceService, useValue: freelanceService },
        { provide: SeasonService, useValue: seasonService },
        { provide: CommuteService, useValue: commuteService },
        { provide: AuthService, useValue: { getUser: () => user } },
        { provide: NotificationService, useValue: notifications },
        { provide: ConfirmDialogService, useValue: confirmDialog },
        { provide: KeyboardShortcutsService, useValue: shortcuts },
        { provide: SourceService, useValue: { getByFreelanceId: () => of([]) } },
        { provide: InvoiceService, useValue: { contributions: () => of({ rate: chargesRate }) } }
      ]
    });
    before();
    const fixture = TestBed.createComponent(ProjectListComponent);
    fixture.componentInstance.filtersExpanded = true;
    fixture.detectChanges();
    return fixture;
  }

  function text(fixture: ComponentFixture<ProjectListComponent>): string {
    fixture.detectChanges();
    return (fixture.nativeElement as HTMLElement).textContent!.replace(/\s+/g, ' ');
  }

  function titles(fixture: ComponentFixture<ProjectListComponent>): string[] {
    fixture.detectChanges();
    return Array.from<HTMLElement>(fixture.nativeElement.querySelectorAll('.project-title')).map(el => el.textContent!.trim());
  }

  function many(count: number): ProjectDto[] {
    return Array.from({ length: count }, (_, i) => ({
      id: i + 1, role: `Mission ${i + 1}`, dailyRate: 500, startDate: `2026-01-${String(i + 1).padStart(2, '0')}`
    }) as ProjectDto);
  }

  it('lists the freelance\'s projects, latest start first, with their net revenue', () => {
    const fixture = create();

    expect(projectService.getByFreelanceId).toHaveBeenCalledWith(7);
    expect(seasonService.getByFreelanceId).toHaveBeenCalledWith(7, true);
    expect(freelanceService.getById).toHaveBeenCalledWith(7);
    expect(titles(fixture)).toEqual(['Architecte Java', 'Développeur Angular', 'Lead Python']);
    const page = text(fixture);
    expect(page).toContain('projects.resultsCount');
    expect(page).toContain('Airbus');
    expect(page).toContain('projects.workModes.REMOTE');
    expect(page).toContain('Angular, TypeScript');
    expect(page).toContain('Refonte du portail');
    // 600 €/day at the default 55 % reversion rate: 330 €/day, 5,995 €/month and 71,940 €/year over 218 days.
    expect(page).toContain('330 €');
    expect(page).toContain('5,995 €');
    expect(page).toContain('71,940 €');
    expect(fixture.componentInstance.isLoading).toBeFalse();
    expect(fixture.nativeElement.querySelector('mat-paginator')).toBeNull();
  });

  it('marks an archived opportunity, keeping its pipeline stage', () => {
    const fixture = create([{ ...missions[0], archivedAt: '2026-10-26T03:30:00' }, missions[1]]);

    const pills = (fixture.nativeElement as HTMLElement).querySelectorAll('.archived-pill');
    expect(pills.length).toBe(1);
    expect(pills[0].textContent!.trim()).toBe('archive.title');
    expect(text(fixture)).toContain('projects.statuses.CONTACT');
  });

  it('shows each project\'s pipeline stage, a project without one as a first contact', () => {
    const fixture = create();
    const component = fixture.componentInstance;

    expect(text(fixture)).toContain('projects.statuses.CONTACT');
    expect(text(fixture)).toContain('projects.statuses.WON');
    expect(component.getStatusColor(missions[2])).toBe(PROJECT_STATUS_COLORS[ProjectStatus.CONTACT]);
    expect(component.getStatusColor(missions[1])).toBe(PROJECT_STATUS_COLORS[ProjectStatus.WON]);
    expect(component.getWorkModeLabel('HYBRID')).toBe('projects.workModes.HYBRID');
  });

  it('tells where a signed mission stands, and nothing for an opportunity', () => {
    const fixture = create([]);
    const component = fixture.componentInstance;
    const won = (startDate?: string, durationInMonths?: number): ProjectDto =>
      ({ id: 9, role: 'Mission', dailyRate: 500, status: ProjectStatus.WON, startDate, durationInMonths }) as ProjectDto;

    expect(component.getMissionPhaseKey(won(monthsFromNow(2), 6))).toBe('projects.upcoming');
    expect(component.getMissionPhaseKey(won(monthsFromNow(-2), 6))).toBe('projects.inProgress');
    expect(component.getMissionPhaseKey(won(monthsFromNow(-12), 6))).toBe('projects.completed');
    expect(component.getMissionPhaseKey(won(monthsFromNow(-2)))).toBeNull();
    expect(component.getMissionPhaseKey(won())).toBeNull();
    expect(component.getMissionPhaseKey({ ...won(monthsFromNow(-2), 6), status: ProjectStatus.OFFER })).toBeNull();
  });

  it('shows the delivery phase next to the start date of a signed mission', () => {
    const fixture = create([{ id: 1, role: 'Mission en cours', dailyRate: 500, status: ProjectStatus.WON,
      startDate: monthsFromNow(-1), durationInMonths: 6 } as ProjectDto]);

    expect(fixture.nativeElement.querySelector('.mission-phase').textContent).toContain('projects.inProgress');
  });

  it('invites to add a first project when there is none', () => {
    const fixture = create([]);

    const page = text(fixture);
    expect(page).toContain('projects.noProjects');
    expect(page).toContain('projects.startFirstProject');
    expect(page).toContain('projects.addProject');
    expect(page).not.toContain('projects.reversion.title');
  });

  it('offers to clear filters that match no project', fakeAsync(() => {
    const fixture = create();
    const component = fixture.componentInstance;
    component.filterForm.patchValue({ searchQuery: 'Cobol' });
    tick(150);

    const page = text(fixture);
    expect(page).toContain('projects.noMatchingProjects');
    expect(page).toContain('projects.tryDifferentFilters');
    const clear = Array.from<HTMLButtonElement>(fixture.nativeElement.querySelectorAll('.empty-state button'))
      .find(button => button.textContent!.includes('common.clearAllFilters'))!;
    clear.click();

    expect(component.filterForm.value.searchQuery).toBeNull();
    expect(titles(fixture).length).toBe(3);
  }));

  it('reports projects that could not be loaded', () => {
    const consoleError = spyOn(console, 'error');
    const fixture = create(missions, { id: 7 }, [],
      () => projectService.getByFreelanceId.and.returnValue(throwError(() => new Error('down'))));

    expect(notifications.error).toHaveBeenCalledWith('projects.loadError');
    expect(fixture.componentInstance.isLoading).toBeFalse();
    expect(consoleError).toHaveBeenCalled();
    expect(text(fixture)).not.toContain('projects.loading');
  });

  it('loads nothing without a signed-in user', () => {
    const fixture = create(missions, null);
    const component = fixture.componentInstance;

    component.exportSummary();
    component.loadCommuteData();
    component.saveReversionRate();

    expect(projectService.getByFreelanceId).not.toHaveBeenCalled();
    expect(seasonService.getByFreelanceId).not.toHaveBeenCalled();
    expect(freelanceService.getById).not.toHaveBeenCalled();
    expect(projectService.downloadYearlySummary).not.toHaveBeenCalled();
    expect(freelanceService.update).not.toHaveBeenCalled();
    expect(text(fixture)).toContain('projects.noProjects');
  });

  describe('seasons', () => {
    it('offers to filter by season once the freelance has some', () => {
      const fixture = create(missions, { id: 7 }, [{ id: 4, name: 'Automne', startDate: '2026-09-01', active: true }]);

      expect(fixture.componentInstance.seasons.length).toBe(1);
      expect(fixture.nativeElement.querySelector('mat-select[formControlName="season"]')).not.toBeNull();
    });

    it('hides the season filter when seasons cannot be loaded', () => {
      const fixture = create(missions, { id: 7 }, [],
        () => seasonService.getByFreelanceId.and.returnValue(throwError(() => new Error('down'))));

      expect(fixture.componentInstance.seasons).toEqual([]);
      expect(fixture.nativeElement.querySelector('mat-select[formControlName="season"]')).toBeNull();
      expect(titles(fixture).length).toBe(3);
    });
  });

  describe('deleting a project', () => {
    it('removes it from the list once confirmed', () => {
      const fixture = create();
      projectService.delete.and.returnValue(of(undefined));

      const deleteButton = Array.from<HTMLButtonElement>(fixture.nativeElement.querySelectorAll('.project-actions button'))
        .find(button => button.textContent!.includes('common.delete'))!;
      deleteButton.click();

      expect(confirmDialog.confirm).toHaveBeenCalledWith({ messageKey: 'projects.deleteConfirm', danger: true });
      expect(projectService.delete).toHaveBeenCalledWith(2);
      expect(titles(fixture)).toEqual(['Développeur Angular', 'Lead Python']);
      expect(notifications.success).toHaveBeenCalledWith('projects.deleteSuccess');
    });

    it('keeps the page shown, or the last one left', () => {
      const fixture = create(many(25));
      const component = fixture.componentInstance;
      projectService.delete.and.returnValue(of(undefined));
      component.onPageChange({ pageIndex: 1, pageSize: 12, length: 25 });

      component.deleteProject(1);
      expect(component.pageIndex).toBe(1);
      expect(component.pagedProjects.length).toBe(12);

      component.onPageChange({ pageIndex: 2, pageSize: 12, length: 24 });
      expect(component.pageIndex).toBe(1);
      component.deleteProject(2);
      expect(component.pageIndex).toBe(1);
      expect(component.pagedProjects.length).toBe(11);
    });

    it('keeps it when not confirmed', () => {
      const fixture = create();
      confirmDialog.confirm.and.returnValue(of(false));

      fixture.componentInstance.deleteProject(1);

      expect(projectService.delete).not.toHaveBeenCalled();
      expect(titles(fixture).length).toBe(3);
    });

    it('reports a failed deletion', () => {
      const consoleError = spyOn(console, 'error');
      const fixture = create();
      projectService.delete.and.returnValue(throwError(() => new Error('down')));

      fixture.componentInstance.deleteProject(1);

      expect(notifications.error).toHaveBeenCalledWith('projects.deleteError');
      expect(notifications.success).not.toHaveBeenCalled();
      expect(titles(fixture).length).toBe(3);
      expect(consoleError).toHaveBeenCalled();
    });
  });

  describe('yearly summary', () => {
    it('downloads this year\'s summary as a CSV file', () => {
      const fixture = create();
      const year = new Date().getFullYear();
      const blob = new Blob(['role;rate'], { type: 'text/csv' });
      projectService.downloadYearlySummary.and.returnValue(of(blob));
      const createUrl = spyOn(URL, 'createObjectURL').and.returnValue('blob:summary');
      spyOn(URL, 'revokeObjectURL');
      let downloaded = '';
      spyOn(HTMLAnchorElement.prototype, 'click').and.callFake(function (this: HTMLAnchorElement) {
        downloaded = this.download;
      });

      const exportButton = Array.from<HTMLButtonElement>(fixture.nativeElement.querySelectorAll('.page-actions button'))
        .find(button => button.textContent!.includes('projects.exportSummary'))!;
      exportButton.click();
      fixture.detectChanges();
      const yearItem = Array.from(document.querySelectorAll<HTMLButtonElement>('[mat-menu-item]'))
        .find(item => item.textContent!.trim() === String(year))!;
      yearItem.click();

      // In the interface's language: French unless it is English.
      expect(projectService.downloadYearlySummary).toHaveBeenCalledWith(7, year, 'FR');
      expect(createUrl).toHaveBeenCalledWith(blob);
      expect(downloaded).toBe(`indezy-summary-${year}.csv`);
      spyOn(TestBed.inject(TranslateService), 'getCurrentLang').and.returnValue('en');
      fixture.componentInstance.exportSummary(year);
      expect(projectService.downloadYearlySummary).toHaveBeenCalledWith(7, year, 'EN');
      fixture.componentInstance.exportSummary(null);
      expect(projectService.downloadYearlySummary).toHaveBeenCalledWith(7, null, 'EN');
    });

    it('reports a summary that could not be exported', () => {
      const fixture = create();
      projectService.downloadYearlySummary.and.returnValue(throwError(() => new Error('down')));

      fixture.componentInstance.exportSummary();

      expect(notifications.error).toHaveBeenCalledWith('projects.exportError');
    });
  });

  describe('pagination', () => {
    it('shows twelve projects a page and pages through the rest', () => {
      const fixture = create(many(30));
      const component = fixture.componentInstance;

      expect(titles(fixture).length).toBe(12);
      expect(fixture.nativeElement.querySelector('mat-paginator')).not.toBeNull();

      component.onPageChange({ pageIndex: 2, pageSize: 12, length: 30 });
      expect(titles(fixture).length).toBe(6);
      expect(component.pagedProjects[0].role).toBe('Mission 6');
    });

    it('stays within the pages left when the page size grows', () => {
      const fixture = create(many(30));
      const component = fixture.componentInstance;

      component.onPageChange({ pageIndex: 5, pageSize: 24, length: 30 });

      expect(component.pageIndex).toBe(1);
      expect(component.pagedProjects.length).toBe(6);
    });

    it('goes back to the first page when the filters change', fakeAsync(() => {
      const fixture = create(many(30));
      const component = fixture.componentInstance;
      component.onPageChange({ pageIndex: 2, pageSize: 12, length: 30 });

      component.filterForm.patchValue({ searchQuery: 'Mission' });
      tick(150);

      expect(component.pageIndex).toBe(0);
    }));
  });

  it('opens the filters and focuses the search on the keyboard shortcut', async () => {
    const fixture = create();
    const component = fixture.componentInstance;
    component.filtersExpanded = false;
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('input[formControlName="searchQuery"]')).toBeNull();

    shortcuts.focusProjectSearch$.next(true);
    fixture.detectChanges();
    await fixture.whenStable();

    expect(component.filtersExpanded).toBeTrue();
    expect(shortcuts.acknowledgeSearchFocus).toHaveBeenCalled();
    const search = fixture.nativeElement.querySelector('input[formControlName="searchQuery"]');
    expect(document.activeElement).toBe(search);
  });

  it('picks opportunities one by one or a page at a time, and reloads once the selection was changed', () => {
    const fixture = create(many(3));
    const component = fixture.componentInstance;
    const element = fixture.nativeElement as HTMLElement;
    expect(element.querySelector('app-project-selection-bar')).toBeNull();

    element.querySelector<HTMLInputElement>('.select-project input')!.click();
    fixture.detectChanges();
    expect(component.selection.size).toBe(1);
    expect(element.querySelector('app-project-selection-bar')).not.toBeNull();

    element.querySelector<HTMLInputElement>('.select-page input')!.click();
    expect(component.selection.ids.sort()).toEqual([1, 2, 3]);

    const reload = new Subject<ProjectDto[]>();
    projectService.getByFreelanceId.and.returnValue(reload);
    fixture.debugElement.query(By.css('app-project-selection-bar')).triggerEventHandler('done');
    fixture.detectChanges();
    expect(component.isLoading).toBeFalse();
    expect(element.querySelector('app-project-selection-bar')).not.toBeNull();
    reload.next(many(2));
    expect(component.selection.ids.sort()).toEqual([1, 2]);
    fixture.debugElement.query(By.css('app-project-selection-bar')).triggerEventHandler('clear');
    fixture.detectChanges();
    expect(element.querySelector('app-project-selection-bar')).toBeNull();
  });

  it('starts from the filters in the address and keeps the address in step', fakeAsync(() => {
    const fixture = create([
      { id: 1, role: 'Java', dailyRate: 600, techStack: 'Java' },
      { id: 2, role: 'Kafka', dailyRate: 700, techStack: 'Kafka', archivedAt: '2026-10-01T03:30:00' },
      { id: 3, role: 'Go', dailyRate: 400, techStack: 'Go' }
    ] as ProjectDto[], { id: 7 }, [], () => TestBed.overrideProvider(ActivatedRoute, {
      useValue: { snapshot: { queryParamMap: convertToParamMap({ min: '500', archived: 'active' }) } }
    }));
    const component = fixture.componentInstance;
    const navigate = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);

    expect(titles(fixture)).toEqual(['Java']);
    expect(component.filterForm.value.archived).toBe('active');

    component.filterForm.patchValue({ archived: '', searchQuery: 'kafka' });
    tick(150);

    expect(titles(fixture)).toEqual(['Kafka']);
    expect(navigate).toHaveBeenCalledWith([], jasmine.objectContaining({
      queryParams: { q: 'kafka', min: '500' }, replaceUrl: true
    }));

    // Null searchQuery, missing sortOrder/sortBy, setupFilters with null query, and loadSources error fallback
    component.filterForm.patchValue({ searchQuery: null, sortBy: 'dailyRate', sortOrder: null });
    tick(150);
    component.filterForm.patchValue({ searchQuery: null }, { emitEvent: false });
    const patchSpy = spyOn(component.filterForm, 'patchValue');
    (component as unknown as { setupFilters(): void }).setupFilters();
    patchSpy.and.callThrough();
    component.filterForm.patchValue({ sortBy: '' });
    component.applyFilters();
    const sourcesSvc = TestBed.inject(SourceService);
    spyOn(sourcesSvc, 'getByFreelanceId').and.returnValue(throwError(() => new Error('down')));
    (component as unknown as { loadSources(): void }).loadSources();
    expect(component.sources).toEqual([]);
  }));

  it('derives the reversion rate from the official URSSAF rate when one is known, else from 40 %', () => {
    const estimated = create().componentInstance;
    estimated.onIncomeTaxRateChange(5);
    expect(estimated.reversionRate).toBe(55);
    TestBed.resetTestingModule();
    chargesRate = 25.6;
    const fixture = create();
    // Never set by the member: it follows the official rate at once.
    expect(fixture.componentInstance.reversionRate).toBeCloseTo(69.4, 5);
    fixture.componentInstance.onIncomeTaxRateChange(10);
    expect(fixture.componentInstance.reversionRate).toBeCloseTo(64.4, 5);
    expect(fixture.componentInstance.knownChargesRate).toBeTrue();
  });

  it('covers mission phase keys, net forfait/zero rates, invalid percent inputs, 409 reversion reload, and commute error', () => {
    spyOn(console, 'error');
    const fixture = create([
      { id: 1, role: 'Won Future', status: ProjectStatus.WON, startDate: '2099-01-01', dailyRate: 0, fixedBudget: 12000 },
      { id: 2, role: 'Won Past', status: ProjectStatus.WON, startDate: '2020-01-01', durationInMonths: 3, dailyRate: 600 },
      { id: 3, role: 'Contact', status: ProjectStatus.CONTACT, dailyRate: 500, techStack: 'Java, java, , Go' }
    ] as ProjectDto[]);
    const component = fixture.componentInstance;

    expect(component.getMissionPhaseKey(component.projects[0])).toBe('projects.upcoming');
    expect(component.getMissionPhaseKey(component.projects[1])).toBe('projects.completed');
    expect(component.getMissionPhaseKey(component.projects[2])).toBeNull();
    expect(component.getNetDailyRate(component.projects[0])).toBe(0);
    expect(component.getNetForfait(component.projects[0])).toBeGreaterThan(0);
    expect(component.getNetForfait(component.projects[1])).toBe(0);
    expect(component.allProjectTags).toEqual(['Go', 'Java']);
    expect(component.getCommuteInfo(undefined)).toBeUndefined();
    expect(component.monthlyHours({ monthlySeconds: 7200 } as CommuteInfoDto)).toBe(2);

    // Invalid percentages are ignored; custom reversionRate persists across incomeTax change
    component.onReversionRateChange('abc');
    component.onReversionRateChange(150);
    component.onIncomeTaxRateChange(-5);
    component.onReversionRateChange('62,5');
    expect(component.reversionRate).toBe(62.5);
    expect(component.reversionDirty).toBeTrue();
    component.onIncomeTaxRateChange(15);
    expect(component.reversionRate).toBe(62.5);

    // 409 conflict on saveReversionRate triggers reload action; 500 shows saveError
    notifications.errorWithAction.and.returnValue(of(undefined));
    freelanceService.update.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    component.saveReversionRate();
    expect(notifications.errorWithAction).toHaveBeenCalledWith('errors.recordChangedMeanwhile', 'common.reload', 8000);

    freelanceService.update.and.returnValue(throwError(() => new Error('down')));
    component.saveReversionRate();
    expect(notifications.error).toHaveBeenCalledWith('projects.reversion.saveError');

    // Commute error reports only when sortBy === commuteTime
    commuteService.getProjectsSortedByCommute.and.returnValue(throwError(() => new Error('down')));
    component.commutesLoaded = false;
    component.filterForm.patchValue({ sortBy: 'commuteTime' });
    component.onSortByChange('commuteTime');
    expect(notifications.error).toHaveBeenCalledWith('projects.commuteLoadError');
  });

  it('prunes deleted project from bulk selection, saves reversion rate, switches travel mode, and renames tags', () => {
    const fixture = create();
    const component = fixture.componentInstance;

    // Deleting a selected project prunes it from bulk selection
    component.selection.toggle(1);
    component.selection.toggle(2);
    projectService.delete.and.returnValue(of(undefined));
    component.deleteProject(1);
    expect(component.selection.ids).toEqual([2]);

    // Successful saveReversionRate clears dirty state
    component.onReversionRateChange(60);
    expect(component.reversionDirty).toBeTrue();
    freelanceService.update.and.returnValue(of({ id: 7, reversionRate: 60, incomeTaxRate: 5 } as FreelanceDto));
    component.saveReversionRate();
    expect(component.reversionDirty).toBeFalse();
    expect(notifications.success).toHaveBeenCalledWith('projects.reversion.saved', 2000);

    // Travel mode switching updates commuteTravelMode
    component.onTravelModeChange('TRANSIT');
    expect(component.commuteTravelMode).toBe('TRANSIT');

    // openRenameTag: cancel, success, 400 refused, 500 error
    const dialog = TestBed.inject(MatDialog);
    const openSpy = spyOn(dialog, 'open');
    openSpy.and.returnValue({ afterClosed: () => of(undefined) } as MatDialogRef<unknown>);
    component.openRenameTag();
    expect(projectService.renameTag).not.toHaveBeenCalled();

    openSpy.and.returnValue({ afterClosed: () => of({ from: 'Java', to: 'Java 25' }) } as MatDialogRef<unknown>);
    projectService.renameTag.and.returnValues(
      of(2),
      throwError(() => new HttpErrorResponse({ status: 400 })),
      throwError(() => new HttpErrorResponse({ status: 500 }))
    );
    component.openRenameTag();
    expect(notifications.success).toHaveBeenCalledWith('projects.skills.renameSuccess', 3000, { count: 2 });
    component.openRenameTag();
    expect(notifications.error).toHaveBeenCalledWith('projects.skills.renameRefused');
    component.openRenameTag();
    expect(notifications.error).toHaveBeenCalledWith('projects.skills.renameError');

    // Fallback to authService.getUser()?.id when currentUser is null
    component.currentUser = null;
    projectService.renameTag.and.returnValue(of(1));
    component.openRenameTag();
    expect(projectService.renameTag).toHaveBeenCalledWith(7, 'Java', 'Java 25');

    // Empty tags list does not open dialog
    component.projects = [];
    openSpy.calls.reset();
    component.openRenameTag();
    expect(openSpy).not.toHaveBeenCalled();

    // Embedded mode syncs externalSeasonId and preserves view=list in URL query params
    component.embedded = true;
    component.externalSeasonId = 42;
    expect(component.externalSeasonId).toBe(42);
    expect(component.filterForm.get('season')?.value).toBe(42);
    component.setupFilters();
    component.filterForm.patchValue({ minDailyRate: 600 });
    component.externalSeasonId = null;
    expect(component.filterForm.get('season')?.value).toBe('');
    component.setupFilters();
  });
});
