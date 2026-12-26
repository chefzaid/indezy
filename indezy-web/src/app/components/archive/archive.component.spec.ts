import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { of, throwError } from 'rxjs';
import { ActivatedRoute, Router, RouterModule, convertToParamMap } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';
import { ArchiveComponent } from './archive.component';
import { ProjectService } from '../../services/project/project.service';
import { AuthService } from '../../services/auth/auth.service';
import { ProjectDto, ProjectStatus } from '../../models';
import { User } from '../../models/auth.models';
import { NotificationService } from '../../services/notification/notification.service';
import { ConfirmDialogService } from '../../shared/services/confirm-dialog.service';

describe('ArchiveComponent', () => {
  let fixture: ComponentFixture<ArchiveComponent>;
  let component: ArchiveComponent;
  let projectServiceSpy: jasmine.SpyObj<ProjectService>;
  let authServiceSpy: jasmine.SpyObj<AuthService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  let confirm: jasmine.SpyObj<ConfirmDialogService>;

  const project = (over: Partial<ProjectDto>): ProjectDto =>
    ({ role: 'Dev', dailyRate: 500, ...over } as ProjectDto);

  const projects: ProjectDto[] = [
    project({ id: 1, status: ProjectStatus.WON, role: 'Angular Lead', startDate: '2025-01-01', techStack: 'Angular' }),
    project({ id: 2, status: ProjectStatus.LOST, role: 'Java Dev', startDate: '2025-06-01', clientName: 'Acme' }),
    project({ id: 3, status: ProjectStatus.CONTACT, role: 'Open Role', startDate: '2025-03-01' }),
    project({ id: 5, status: ProjectStatus.WITHDRAWN, role: 'Go Dev', startDate: '2024-09-01' })
  ];

  beforeEach(async () => {
    projectServiceSpy = jasmine.createSpyObj<ProjectService>('ProjectService', ['getByFreelanceId', 'restore', 'bulkUpdate', 'delete']);
    authServiceSpy = jasmine.createSpyObj<AuthService>('AuthService', ['getUser']);
    notifications = jasmine.createSpyObj<NotificationService>('NotificationService', ['success', 'error']);
    confirm = jasmine.createSpyObj<ConfirmDialogService>('ConfirmDialogService', ['confirm']);

    await TestBed.configureTestingModule({
      imports: [ArchiveComponent, RouterModule.forRoot([]), TranslateModule.forRoot()],
      providers: [
        { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: ProjectService, useValue: projectServiceSpy },
        { provide: AuthService, useValue: authServiceSpy },
        { provide: NotificationService, useValue: notifications },
        { provide: ConfirmDialogService, useValue: confirm }
      ]
    }).compileComponents();

    fixture = TestBed.createComponent(ArchiveComponent);
    component = fixture.componentInstance;
  });

  it('shows only closed opportunities, accepted, abandoned or withdrawn, most recent first', () => {
    authServiceSpy.getUser.and.returnValue({ id: 7 } as User);
    projectServiceSpy.getByFreelanceId.and.returnValue(of(projects));

    fixture.detectChanges();

    expect(projectServiceSpy.getByFreelanceId).toHaveBeenCalledWith(7);
    expect(component.filteredProjects.map(p => p.id)).toEqual([2, 1, 5]);
  });

  it('filters by a full-text query across fields', () => {
    const archived = component.toArchived(projects);

    expect(component.matchQuery(archived, 'acme').map(p => p.id)).toEqual([2]);
    expect(component.matchQuery(archived, 'angular').map(p => p.id)).toEqual([1]);
    expect(component.matchQuery(archived, '').map(p => p.id)).toEqual([2, 1, 5]);
  });

  it('does not query when no user is authenticated', () => {
    authServiceSpy.getUser.and.returnValue(null);

    fixture.detectChanges();

    expect(projectServiceSpy.getByFreelanceId).not.toHaveBeenCalled();
  });

  describe('archived opportunities', () => {
    const idle = project({ id: 4, status: ProjectStatus.OFFER, role: 'Idle offer', startDate: '2024-01-01', archivedAt: '2025-09-01T03:30:00' });

    function show(list: ProjectDto[]): void {
      authServiceSpy.getUser.and.returnValue({ id: 7 } as User);
      projectServiceSpy.getByFreelanceId.and.returnValue(of(list));
      fixture.detectChanges();
    }

    it('lists them with the closed ones, by when they were archived, with a way back', () => {
      show([...projects, idle]);

      expect(component.filteredProjects.map(p => p.id)).toEqual([4, 2, 1, 5]);
      const buttons = (fixture.nativeElement as HTMLElement).querySelectorAll('.archive-archived button');
      expect(buttons.length).toBe(1);
    });

    it('restores one to its pipeline column, off the list', () => {
      show([...projects, idle]);
      projectServiceSpy.restore.and.returnValue(of({ ...idle, archivedAt: undefined }));
      const event = new MouseEvent('click');
      const stop = spyOn(event, 'stopPropagation');

      component.restore(idle, event);

      expect(stop).toHaveBeenCalled();
      expect(projectServiceSpy.restore).toHaveBeenCalledWith(4);
      expect(component.filteredProjects.map(p => p.id)).toEqual([2, 1, 5]);
      expect(notifications.success).toHaveBeenCalledWith('archive.restoredSuccess');
    });

    it('keeps one that could not be restored and says so', () => {
      show([idle]);
      projectServiceSpy.restore.and.returnValue(throwError(() => new Error('down')));

      component.restore(idle, new MouseEvent('click'));

      expect(component.filteredProjects.map(p => p.id)).toEqual([4]);
      expect(notifications.error).toHaveBeenCalledWith('archive.restoreError');
    });

    it('filters by status and lost reason, clears filters, handles load failure, and restores/deletes in bulk', () => {
      const lostWithReason = project({ id: 6, status: ProjectStatus.LOST, role: 'React Dev', lostReason: 'RATE_TOO_LOW', startDate: '2025-07-01' });
      const navSpy = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
      show([...projects, idle, lostWithReason]);

      component.statusFilter = 'ARCHIVED';
      component.onSearch();
      expect(component.filteredProjects.map(p => p.id)).toEqual([4]);
      expect(component.hasActiveFilters()).toBeTrue();
      expect(navSpy).toHaveBeenCalled();

      component.statusFilter = ProjectStatus.LOST;
      component.lostReasonFilter = 'RATE_TOO_LOW';
      component.onSearch();
      expect(component.filteredProjects.map(p => p.id)).toEqual([6]);

      component.clearFilters();
      expect(component.hasActiveFilters()).toBeFalse();
      expect(component.filteredIds.length).toBe(5);

      // Guard missing id
      component.restore({ ...idle, id: undefined }, new MouseEvent('click'));
      expect(projectServiceSpy.restore).not.toHaveBeenCalled();

      // Bulk restore empty guard, success and error
      component.restoreSelected();
      expect(projectServiceSpy.bulkUpdate).not.toHaveBeenCalled();

      component.selection.toggle(4);
      expect(component.selectedRestorableIds).toEqual([4]);
      projectServiceSpy.bulkUpdate.and.returnValue(of({ updated: 1, skipped: 0 }));
      component.restoreSelected();
      expect(projectServiceSpy.bulkUpdate).toHaveBeenCalledWith({ projectIds: [4], action: 'RESTORE' });
      expect(notifications.success).toHaveBeenCalledWith('archive.restoredSuccess');

      // Re-add idle for bulk restore error
      projectServiceSpy.getByFreelanceId.and.returnValue(of([...projects, idle]));
      component.loadArchive();
      component.selection.toggle(4);
      projectServiceSpy.bulkUpdate.and.returnValue(throwError(() => new Error('down')));
      component.restoreSelected();
      expect(notifications.error).toHaveBeenCalledWith('archive.restoreError');

      // Bulk delete empty, cancel, success, error
      component.selection.clear();
      component.deleteSelected();
      expect(confirm.confirm).not.toHaveBeenCalled();

      component.selection.toggle(1);
      confirm.confirm.and.returnValue(of(false));
      component.deleteSelected();
      expect(projectServiceSpy.delete).not.toHaveBeenCalled();

      confirm.confirm.and.returnValue(of(true));
      projectServiceSpy.delete.and.returnValue(of(undefined));
      component.deleteSelected();
      expect(projectServiceSpy.delete).toHaveBeenCalledWith(1);
      expect(notifications.success).toHaveBeenCalledWith('archive.bulkDeletedOne', 3000, { count: 1 });

      component.selection.toggle(2);
      projectServiceSpy.delete.and.returnValue(throwError(() => new Error('down')));
      component.deleteSelected();
      expect(notifications.error).toHaveBeenCalledWith('errors.deletingProject');

      // Load failure
      projectServiceSpy.getByFreelanceId.and.returnValue(throwError(() => new Error('down')));
      component.loadArchive();
      expect(component.loadFailed).toBeTrue();
    });

    it('restores filters from URL query params on init', async () => {
      TestBed.resetTestingModule();
      await TestBed.configureTestingModule({
        imports: [ArchiveComponent, RouterModule.forRoot([]), TranslateModule.forRoot()],
        providers: [
          { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
          { provide: ProjectService, useValue: projectServiceSpy },
          { provide: AuthService, useValue: authServiceSpy },
          { provide: NotificationService, useValue: notifications },
          { provide: ConfirmDialogService, useValue: confirm },
          { provide: ActivatedRoute, useValue: { snapshot: { queryParamMap: convertToParamMap({ q: 'java', status: 'LOST', lostReason: 'RATE_TOO_LOW' }) } } }
        ]
      }).compileComponents();
      authServiceSpy.getUser.and.returnValue({ id: 7 } as User);
      projectServiceSpy.getByFreelanceId.and.returnValue(of(projects));
      const f = TestBed.createComponent(ArchiveComponent);
      f.detectChanges();
      expect(f.componentInstance.searchQuery).toBe('java');
      expect(f.componentInstance.statusFilter).toBe(ProjectStatus.LOST);
      expect(f.componentInstance.lostReasonFilter).toBe('RATE_TOO_LOW');
    });

    it('sorts closed projects without dates last and works when router/route are absent', () => {
      TestBed.resetTestingModule();
      TestBed.configureTestingModule({
        providers: [
          { provide: ConfirmDialogService, useValue: confirm }
        ]
      });
      const undated = project({ id: 9, status: ProjectStatus.LOST, role: 'Undated' });
      authServiceSpy.getUser.and.returnValue({ id: 7 } as User);
      projectServiceSpy.getByFreelanceId.and.returnValue(of([undated, projects[0]]));
      const standalone = TestBed.runInInjectionContext(
        () => new ArchiveComponent(projectServiceSpy, authServiceSpy, notifications)
      );
      standalone.ngOnInit();
      expect(standalone.filteredProjects.map(p => p.id)).toEqual([1, 9]);
      standalone.searchQuery = 'Undated';
      standalone.onSearch();
      expect(standalone.filteredProjects.map(p => p.id)).toEqual([9]);
    });
  });
});
