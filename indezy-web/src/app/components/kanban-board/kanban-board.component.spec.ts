import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { ActivatedRoute } from '@angular/router';
import { CdkDragDrop } from '@angular/cdk/drag-drop';
import { MatDialog, MatDialogRef } from '@angular/material/dialog';
// MatDialog is used to obtain the component's dialog instance for spying.
import { of, throwError, BehaviorSubject } from 'rxjs';
import { TranslateModule } from '@ngx-translate/core';

import { KanbanBoardComponent } from './kanban-board.component';
import { ProjectService } from '../../services/project/project.service';
import { AuthService } from '../../services/auth/auth.service';
import { NotificationService } from '../../services/notification/notification.service';
import { KanbanBoardDto, KanbanProjectCardDto, ProjectDto, ProjectStatus } from '../../models/project.models';
import { User } from '../../models';
import { CommuteService } from '../../services/commute/commute.service';

describe('KanbanBoardComponent', () => {
  let component: KanbanBoardComponent;
  let fixture: ComponentFixture<KanbanBoardComponent>;
  let mockProjectService: jasmine.SpyObj<ProjectService>;
  let mockNotificationService: jasmine.SpyObj<NotificationService>;
  let currentUser$: BehaviorSubject<User | null>;

  const mockUser = { id: 1, email: 'test@example.com', firstName: 'Test', lastName: 'User' } as User;

  const mockCard: KanbanProjectCardDto = {
    projectId: 42,
    role: 'Full Stack Developer',
    status: ProjectStatus.CONTACT,
    clientName: 'Acme',
    dailyRate: 600,
    totalSteps: 5,
    completedSteps: 2,
    failedSteps: 0,
    personalRating: 4
  };

  const mockBoard: KanbanBoardDto = {
    columns: {
      [ProjectStatus.CONTACT]: [mockCard],
      [ProjectStatus.INTERVIEW]: [],
      [ProjectStatus.OFFER]: []
    },
    inactivityDays: 14,
    columnOrder: [ProjectStatus.CONTACT, ProjectStatus.INTERVIEW, ProjectStatus.OFFER]
  };

  beforeEach(async () => {
    mockProjectService = jasmine.createSpyObj('ProjectService', ['getKanbanBoard', 'updateStatus', 'toggleFavorite', 'reorderKanbanColumn',
      'getNonSolicitations']);
    mockProjectService.getNonSolicitations.and.returnValue(of([]));
    mockProjectService.reorderKanbanColumn.and.returnValue(of(void 0));
    mockNotificationService = jasmine.createSpyObj('NotificationService', ['success', 'error', 'successText', 'errorText']);
    currentUser$ = new BehaviorSubject<User | null>(mockUser);
    const mockAuthService = jasmine.createSpyObj('AuthService', ['getUser'], { currentUser$ });

    await TestBed.configureTestingModule({
      imports: [KanbanBoardComponent, TranslateModule.forRoot()],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: ProjectService, useValue: mockProjectService },
        { provide: AuthService, useValue: mockAuthService },
        { provide: NotificationService, useValue: mockNotificationService },
        { provide: ActivatedRoute, useValue: { snapshot: { params: {} } } }
      ]
    }).compileComponents();

    fixture = TestBed.createComponent(KanbanBoardComponent);
    component = fixture.componentInstance;
  });

  it('should create', () => {
    expect(component).toBeTruthy();
  });

  describe('Initialization', () => {
    it('should load the board for the current user', () => {
      mockProjectService.getKanbanBoard.and.returnValue(of(mockBoard));

      fixture.detectChanges();

      expect(mockProjectService.getKanbanBoard).toHaveBeenCalledWith(1, null);
      expect(component.kanbanBoard).toEqual(mockBoard);
      expect(component.isLoading).toBeFalse();
    });

    it('should load the bound season and reload when it changes', () => {
      mockProjectService.getKanbanBoard.and.returnValue(of(mockBoard));
      fixture.componentRef.setInput('seasonId', 3);
      fixture.detectChanges();
      expect(mockProjectService.getKanbanBoard).toHaveBeenCalledWith(1, 3);

      fixture.componentRef.setInput('seasonId', 5);
      fixture.detectChanges();

      expect(mockProjectService.getKanbanBoard).toHaveBeenCalledWith(1, 5);
      expect(mockProjectService.getKanbanBoard).toHaveBeenCalledTimes(2);
    });

    it('should not load the board when there is no user', () => {
      currentUser$.next(null);

      fixture.detectChanges();

      expect(mockProjectService.getKanbanBoard).not.toHaveBeenCalled();
    });

    it('chips each card with its drive off-peak then at rush hour, remote ones too, leaving out unknown ones', () => {
      mockProjectService.getKanbanBoard.and.returnValue(of({ ...mockBoard, columns: { ...mockBoard.columns,
        [mockCard.status]: [{ ...mockCard, place: 'Montrouge' }] } }));
      const commute = TestBed.inject(CommuteService);
      const trip = { projectRole: 'Lead', origin: 'Issou', destination: 'Montrouge', travelMode: 'DRIVING' as const,
        onsiteDaysPerMonth: 20 };
      spyOn(commute, 'getProjectsSortedByCommute').and.returnValue(of([
        { project: { id: mockCard.projectId } as ProjectDto, commute: { ...trip, projectId: mockCard.projectId, remote: false,
          durationInSeconds: 3000, rushDurationInSeconds: 6300, distanceInMeters: 56_000, estimated: true, beyondMaximum: true } },
        { project: { id: 7 } as ProjectDto, commute: { ...trip, projectId: 7, remote: false, durationInSeconds: 600 } },
        { project: { id: 8 } as ProjectDto, commute: { ...trip, projectId: 8, remote: true, durationInSeconds: 1200,
          rushDurationInSeconds: 1500, estimated: true } },
        { project: { id: 9 } as ProjectDto, commute: { ...trip, projectId: 9, remote: false, unavailable: 'NOT_FOUND' as const } }]));

      fixture.detectChanges();

      expect(commute.getProjectsSortedByCommute).toHaveBeenCalledWith(1, 'DRIVING');
      expect([...component.commutes.entries()]).toEqual([
        [mockCard.projectId, { time: '≈ 50 min – 1 h 45', distance: '≈ 56 km', beyond: true }],
        [7, { time: '10 min', distance: null, beyond: false }],
        [8, { time: '≈ 20 min – 25 min', distance: null, beyond: false }]]);
      const chip = (fixture.nativeElement as HTMLElement).querySelector('[data-card-commute]');
      expect(chip?.textContent).toContain('≈ 50 min – 1 h 45');
      expect(chip?.classList).toContain('beyond');
      expect((fixture.nativeElement as HTMLElement).querySelector('[data-card-place]')?.textContent?.replace(/\s+/g, ' '))
        .toContain('Montrouge · ≈ 56 km');
    });

    it('shows no chip when the commutes cannot be read', () => {
      mockProjectService.getKanbanBoard.and.returnValue(of(mockBoard));
      spyOn(TestBed.inject(CommuteService), 'getProjectsSortedByCommute').and.returnValue(throwError(() => new Error('down')));

      fixture.detectChanges();

      expect(component.commutes.size).toBe(0);
    });

    it('should notify on load error', () => {
      mockProjectService.getKanbanBoard.and.returnValue(throwError(() => new Error('boom')));

      fixture.detectChanges();

      expect(mockNotificationService.error).toHaveBeenCalledWith('errors.loadingBoard');
      expect(component.isLoading).toBeFalse();
    });
  });

  describe('Board data accessors', () => {
    beforeEach(() => {
      mockProjectService.getKanbanBoard.and.returnValue(of(mockBoard));
      fixture.detectChanges();
    });

    it('should return columns in order', () => {
      expect(component.getColumns()).toEqual(mockBoard.columnOrder);
    });

    it('should return cards for a column', () => {
      expect(component.getCardsForColumn(ProjectStatus.CONTACT)).toEqual([mockCard]);
      expect(component.getCardsForColumn(ProjectStatus.INTERVIEW)).toEqual([]);
    });

    it('should build column ids and connected drop lists', () => {
      expect(component.getColumnId(ProjectStatus.CONTACT)).toBe(`kanban-col-${ProjectStatus.CONTACT}`);
      expect(component.getConnectedDropLists()).toEqual(
        mockBoard.columnOrder.map(s => `kanban-col-${s}`)
      );
    });

    it('should count cards per column', () => {
      expect(component.getColumnCount(ProjectStatus.CONTACT)).toBe(1);
      expect(component.getColumnCount(ProjectStatus.INTERVIEW)).toBe(0);
    });

    it('should detect a non-empty board', () => {
      expect(component.isBoardEmpty()).toBeFalse();
    });

    it('should detect an empty board', () => {
      component.kanbanBoard = {
        columns: { [ProjectStatus.CONTACT]: [] },
        inactivityDays: 14,
        columnOrder: [ProjectStatus.CONTACT]
      };
      expect(component.isBoardEmpty()).toBeTrue();
    });
  });

  function dropEvent(previousId: string, containerId: string, card = mockCard): CdkDragDrop<KanbanProjectCardDto[]> {
    return {
      previousContainer: { data: [card], id: previousId },
      container: { data: [], id: containerId },
      previousIndex: 0,
      currentIndex: 0
    } as unknown as CdkDragDrop<KanbanProjectCardDto[]>;
  }

  it('says a card\'s rating to a screen reader, its stars hidden', () => {
    mockProjectService.getKanbanBoard.and.returnValue(of(mockBoard));
    fixture.detectChanges();
    const rating = fixture.nativeElement.querySelector('[data-project-id="42"] [data-card-rating]') as HTMLElement;
    expect(rating.querySelectorAll('mat-icon[aria-hidden="true"]').length).toBe(4);
    expect(rating.querySelector('.cdk-visually-hidden')?.textContent?.trim()).toBe('projects.form.personalRating: 4/5');
  });

  it('shows why a card was refused, with no badge, and tells on hover who refuses in each refused column', () => {
    mockProjectService.getKanbanBoard.and.returnValue(of({
      ...mockBoard,
      columns: { ...mockBoard.columns,
        [ProjectStatus.LOST]: [{ ...mockCard, projectId: 7, status: ProjectStatus.LOST, refusedBy: 'RECRUITER', lostReason: 'NO_RESPONSE' }],
        [ProjectStatus.WITHDRAWN]: [{ ...mockCard, projectId: 8, status: ProjectStatus.WITHDRAWN, refusedBy: 'FREELANCE' }] },
      columnOrder: [...mockBoard.columnOrder, ProjectStatus.LOST, ProjectStatus.WITHDRAWN]
    }));
    fixture.detectChanges();

    const card = (id: number) => fixture.nativeElement.querySelector(`[data-project-id="${id}"]`) as HTMLElement;
    expect(fixture.nativeElement.querySelector('[data-refused-by]')).toBeNull();
    expect(card(7).textContent).toContain('projects.lostReason.NO_RESPONSE');
    expect(card(8).querySelector('.card-lost-reason')).toBeNull();
    const title = (status: string) => fixture.nativeElement.querySelector(`[data-column-title="${status}"]`) as HTMLElement;
    expect(title(ProjectStatus.LOST).textContent?.trim()).toBe('projects.statuses.LOST');
    expect(title(ProjectStatus.WITHDRAWN).textContent?.trim()).toBe('projects.statuses.WITHDRAWN');
  });

  describe('Card drag and drop', () => {
    beforeEach(() => {
      mockProjectService.getKanbanBoard.and.returnValue(of(mockBoard));
      fixture.detectChanges();
    });

    it('should update status and notify on cross-column drop', () => {
      mockProjectService.updateStatus.and.returnValue(of({} as ProjectDto));

      component.onCardDrop(dropEvent(
        `kanban-col-${ProjectStatus.CONTACT}`,
        `kanban-col-${ProjectStatus.INTERVIEW}`
      ));

      expect(mockProjectService.updateStatus).toHaveBeenCalledWith(42, ProjectStatus.INTERVIEW, undefined);
      expect(mockNotificationService.successText).toHaveBeenCalled();
    });

    it('should reload the board when the status update fails', () => {
      mockProjectService.updateStatus.and.returnValue(throwError(() => new Error('boom')));

      component.onCardDrop(dropEvent(
        `kanban-col-${ProjectStatus.CONTACT}`,
        `kanban-col-${ProjectStatus.INTERVIEW}`
      ));

      expect(mockNotificationService.error).toHaveBeenCalledWith('errors.movingCard');
      expect(mockProjectService.getKanbanBoard).toHaveBeenCalledTimes(2);
    });

    for (const status of [ProjectStatus.LOST, ProjectStatus.WITHDRAWN] as const) {
      it(`should ask why the card was refused, and persist it when dropping into the ${status} column`, () => {
        const open = spyOn(fixture.debugElement.injector.get(MatDialog), 'open')
          .and.returnValue({ afterClosed: () => of({ lostReason: 'RATE_TOO_LOW' }) } as MatDialogRef<unknown>);
        mockProjectService.updateStatus.and.returnValue(of({} as ProjectDto));
        const card: KanbanProjectCardDto = { ...mockCard };

        component.onCardDrop(dropEvent(
          `kanban-col-${ProjectStatus.CONTACT}`,
          `kanban-col-${status}`,
          card
        ));

        expect(open.calls.mostRecent().args[1]?.data).toEqual({ role: mockCard.role, status });
        expect(mockProjectService.updateStatus).toHaveBeenCalledWith(42, status, { lostReason: 'RATE_TOO_LOW' });
        expect(card).toEqual(jasmine.objectContaining({ status, lostReason: 'RATE_TOO_LOW' }));
      });
    }

    it('should revert the move when the refusal prompt is cancelled', () => {
      spyOn(fixture.debugElement.injector.get(MatDialog), 'open')
        .and.returnValue({ afterClosed: () => of(undefined) } as MatDialogRef<unknown>);

      component.onCardDrop(dropEvent(
        `kanban-col-${ProjectStatus.CONTACT}`,
        `kanban-col-${ProjectStatus.LOST}`
      ));

      expect(mockProjectService.updateStatus).not.toHaveBeenCalled();
      // Board reloaded to undo the optimistic move (once on init, once on cancel).
      expect(mockProjectService.getKanbanBoard).toHaveBeenCalledTimes(2);
    });

    it('should persist the new order on an in-column reorder', () => {
      mockProjectService.reorderKanbanColumn.and.returnValue(of(undefined));
      const cardA: KanbanProjectCardDto = { ...mockCard, projectId: 1 };
      const cardB: KanbanProjectCardDto = { ...mockCard, projectId: 2 };
      const container = { data: [cardA, cardB], id: `kanban-col-${ProjectStatus.CONTACT}` };

      component.onCardDrop({
        previousContainer: container,
        container,
        previousIndex: 0,
        currentIndex: 1
      } as unknown as CdkDragDrop<KanbanProjectCardDto[]>);

      // Cards swapped, and the new id order is persisted for the current user.
      expect(mockProjectService.reorderKanbanColumn).toHaveBeenCalledWith(1, [2, 1]);
      expect(mockProjectService.updateStatus).not.toHaveBeenCalled();
    });

    it('should not persist when a card is dropped back in place', () => {
      const container = { data: [mockCard], id: `kanban-col-${ProjectStatus.CONTACT}` };

      component.onCardDrop({
        previousContainer: container,
        container,
        previousIndex: 0,
        currentIndex: 0
      } as unknown as CdkDragDrop<KanbanProjectCardDto[]>);

      expect(mockProjectService.reorderKanbanColumn).not.toHaveBeenCalled();
    });
  });

  describe('Favorites', () => {
    let event: jasmine.SpyObj<Event>;
    let target: KanbanProjectCardDto;

    beforeEach(() => {
      // Use a fresh board so toggling does not mutate the shared fixtures.
      // Cards must carry the status of the column they sit in, since toggleFavorite
      // re-sorts the column identified by card.status.
      target = { ...mockCard, status: ProjectStatus.CONTACT, isFavorite: false };
      const other: KanbanProjectCardDto = { ...mockCard, projectId: 99, status: ProjectStatus.CONTACT, isFavorite: false };
      mockProjectService.getKanbanBoard.and.returnValue(of({
        columns: { [ProjectStatus.CONTACT]: [other, target] },
        inactivityDays: 14,
        columnOrder: [ProjectStatus.CONTACT]
      }));
      fixture.detectChanges();
      event = jasmine.createSpyObj('Event', ['stopPropagation', 'preventDefault']);
    });

    it('should toggle the favorite flag and pin the card to the top', () => {
      mockProjectService.toggleFavorite.and.returnValue(of({ isFavorite: true } as ProjectDto));

      component.toggleFavorite(target, event);

      expect(event.stopPropagation).toHaveBeenCalled();
      expect(event.preventDefault).toHaveBeenCalled();
      expect(mockProjectService.toggleFavorite).toHaveBeenCalledWith(42);
      expect(target.isFavorite).toBeTrue();
      // Favorite is pinned to the top of its column.
      expect(component.getCardsForColumn(ProjectStatus.CONTACT)[0]).toBe(target);
    });

    it('should notify on toggle failure', () => {
      mockProjectService.toggleFavorite.and.returnValue(throwError(() => new Error('boom')));

      component.toggleFavorite(target, event);

      expect(mockNotificationService.error).toHaveBeenCalledWith('errors.updatingFavorite');
    });
  });

  describe('Selection', () => {
    beforeEach(() => {
      mockProjectService.getKanbanBoard.and.returnValue(of({
        columns: { [ProjectStatus.CONTACT]: [{ ...mockCard }, { ...mockCard, projectId: 99, role: 'Data engineer' }] },
        inactivityDays: 14,
        columnOrder: [ProjectStatus.CONTACT]
      }));
      fixture.detectChanges();
    });

    function checkboxes(): HTMLInputElement[] {
      return Array.from((fixture.nativeElement as HTMLElement).querySelectorAll('.select-card input[type="checkbox"]'));
    }

    it('picks cards with their checkbox and shows the selection bar', () => {
      expect(fixture.nativeElement.querySelector('app-project-selection-bar')).toBeNull();

      checkboxes()[1].click();
      checkboxes()[0].click();
      fixture.detectChanges();

      expect(component.selectedIds).toEqual([99, 42]);
      expect(fixture.nativeElement.querySelector('app-project-selection-bar')).not.toBeNull();
      expect(fixture.nativeElement.querySelectorAll('.project-card.selected').length).toBe(2);

      checkboxes()[1].click();
      expect(component.selectedIds).toEqual([42]);
    });

    it('clears the selection on request and when the board reloads', () => {
      component.toggleSelected(mockCard);
      component.clearSelection();
      expect(component.selectedIds).toEqual([]);

      component.toggleSelected(mockCard);
      component.loadKanbanBoard();
      expect(component.selectedIds).toEqual([]);
    });
  });

  describe('Quick add', () => {
    let dialogOpenSpy: jasmine.Spy;

    beforeEach(() => {
      mockProjectService.getKanbanBoard.and.returnValue(of(mockBoard));
      fixture.detectChanges();
      // The component imports MatDialogModule, which re-provides MatDialog in its own
      // injector, so spy on the instance the component actually uses.
      dialogOpenSpy = spyOn(fixture.debugElement.injector.get(MatDialog), 'open');
    });

    it('should open the quick-add dialog with the column status and reload on create', () => {
      dialogOpenSpy.and.returnValue({ afterClosed: () => of(true) } as MatDialogRef<unknown>);

      component.openQuickAdd(ProjectStatus.CONTACT);

      const config = dialogOpenSpy.calls.mostRecent().args[1];
      expect(config?.data).toEqual(jasmine.objectContaining({
        status: ProjectStatus.CONTACT,
        freelanceId: 1
      }));
      // Board is reloaded: once on init, once after the dialog returns a created project.
      expect(mockProjectService.getKanbanBoard).toHaveBeenCalledTimes(2);
    });

    it('should not reload when the dialog is dismissed', () => {
      dialogOpenSpy.and.returnValue({ afterClosed: () => of(undefined) } as MatDialogRef<unknown>);

      component.openQuickAdd(ProjectStatus.CONTACT);

      expect(mockProjectService.getKanbanBoard).toHaveBeenCalledTimes(1);
    });
  });

  describe('Display helpers', () => {
    it('should format currency in euros', () => {
      const formatted = component.formatCurrency(600);
      expect(formatted).toContain('600');
      expect(formatted).toContain('€');
    });

    it('should build rating stars', () => {
      expect(component.getRatingStars(3)).toEqual(['star', 'star', 'star']);
      expect(component.getRatingStars()).toEqual([]);
    });
  });

  describe('Card aging', () => {
    function cardUpdatedDaysAgo(days: number): KanbanProjectCardDto {
      const date = new Date();
      date.setDate(date.getDate() - days);
      return { ...mockCard, updatedAt: date.toISOString() };
    }

    it('should compute whole days since last activity', () => {
      expect(component.getDaysSinceActivity(cardUpdatedDaysAgo(5))).toBe(5);
    });

    it('should return null when the timestamp is missing or invalid', () => {
      expect(component.getDaysSinceActivity({ ...mockCard, updatedAt: undefined })).toBeNull();
      expect(component.getDaysSinceActivity({ ...mockCard, updatedAt: 'not-a-date' })).toBeNull();
    });

    it('should flag cards as stale past the threshold', () => {
      component.kanbanBoard = mockBoard;
      expect(component.isStale(cardUpdatedDaysAgo(1))).toBeFalse();
      expect(component.isStale(cardUpdatedDaysAgo(20))).toBeTrue();
    });

    it('should not flag cards without a timestamp as stale', () => {
      expect(component.isStale({ ...mockCard, updatedAt: undefined })).toBeFalse();
    });

    it('uses the threshold returned for the workspace, including its boundary', () => {
      component.kanbanBoard = { ...mockBoard, inactivityDays: 7 };
      expect(component.isStale(cardUpdatedDaysAgo(6))).toBeFalse();
      expect(component.isStale(cardUpdatedDaysAgo(7))).toBeTrue();
      component.kanbanBoard = { ...mockBoard, inactivityDays: 30 };
      expect(component.isStale(cardUpdatedDaysAgo(20))).toBeFalse();
      expect(component.isStale(cardUpdatedDaysAgo(30))).toBeTrue();
    });

    it('waits for the board preference before flagging a card', () => {
      component.kanbanBoard = null;
      expect(component.isStale(cardUpdatedDaysAgo(20))).toBeFalse();
    });
  });

  describe('Cleanup', () => {
    it('should complete destroy subject on destroy', () => {
      spyOn(component['destroy$'], 'next');
      spyOn(component['destroy$'], 'complete');

      component.ngOnDestroy();

      expect(component['destroy$'].next).toHaveBeenCalled();
      expect(component['destroy$'].complete).toHaveBeenCalled();
    });
  });

  describe('Menu moves, keyboard shortcut, clauses, and reorder error', () => {
    beforeEach(() => {
      mockProjectService.getKanbanBoard.and.returnValue(of({
        columns: {
          [ProjectStatus.CONTACT]: [{ ...mockCard, status: ProjectStatus.CONTACT, fixedBudget: 15000 }],
          [ProjectStatus.INTERVIEW]: [],
          [ProjectStatus.WON]: [],
          [ProjectStatus.LOST]: []
        },
        inactivityDays: 14,
        columnOrder: [ProjectStatus.CONTACT, ProjectStatus.INTERVIEW, ProjectStatus.WON, ProjectStatus.LOST]
      }));
      mockProjectService.getNonSolicitations.and.returnValue(of([{ projectId: 42, clientName: 'Acme', endsOn: '2027-01-01' } as never]));
      fixture.detectChanges();
    });

    it('loads non-solicitation clauses, formats fixedBudget metadata, and clears clauses on error', () => {
      expect(component.clauses.has(42)).toBeTrue();
      expect(component.cardMeta.get(42)?.formattedBudget).toContain('15');
      mockProjectService.getNonSolicitations.and.returnValue(throwError(() => new Error('down')));
      component.loadClauses();
      expect(component.clauses.size).toBe(0);
    });

    it('moves cards via menu (including WON clause reload and LOST refusal dialog) and ignores no-op moves', () => {
      const card = component.getCardsForColumn(ProjectStatus.CONTACT)[0];
      mockProjectService.updateStatus.and.returnValue(of({} as ProjectDto));

      // Same-status move is a no-op
      component.moveCardTo(card, ProjectStatus.CONTACT);
      expect(mockProjectService.updateStatus).not.toHaveBeenCalled();

      // Missing card is a no-op (same previousStatus as an existing column, unknown projectId -> hits index === -1)
      component.moveCardTo({ ...mockCard, projectId: 999, status: ProjectStatus.CONTACT }, ProjectStatus.INTERVIEW);
      expect(mockProjectService.updateStatus).not.toHaveBeenCalled();

      // persistStatusChange without explicit previousStatus or targetCards falls back to card.status
      (component as unknown as {
        statusAndOrder: { persistStatusChange(c: KanbanProjectCardDto, s: ProjectStatus): void };
      }).statusAndOrder.persistStatusChange({ ...card, status: ProjectStatus.CONTACT }, ProjectStatus.INTERVIEW);
      expect(mockProjectService.updateStatus).toHaveBeenCalledWith(42, ProjectStatus.INTERVIEW, undefined);

      // Move to WON triggers clause reload
      mockProjectService.getNonSolicitations.calls.reset();
      component.moveCardTo(card, ProjectStatus.WON);
      expect(mockProjectService.updateStatus).toHaveBeenCalledWith(42, ProjectStatus.WON, undefined);
      expect(mockProjectService.getNonSolicitations).toHaveBeenCalledTimes(1);

      // Move to LOST prompts refusal dialog
      spyOn(fixture.debugElement.injector.get(MatDialog), 'open')
        .and.returnValue({ afterClosed: () => of({ lostReason: 'RATE_TOO_LOW' }) } as MatDialogRef<unknown>);
      component.moveCardTo(card, ProjectStatus.LOST);
      expect(mockProjectService.updateStatus).toHaveBeenCalledWith(42, ProjectStatus.LOST, { lostReason: 'RATE_TOO_LOW' });
    });

    it('opens card move menu on Alt+Shift+M and reloads board when column reorder fails', () => {
      const trigger = jasmine.createSpyObj('MatMenuTrigger', ['openMenu']);
      const evt = new KeyboardEvent('keydown', { key: 'm', altKey: true, shiftKey: true, cancelable: true });
      component.onCardKeydown(evt, trigger);
      expect(evt.defaultPrevented).toBeTrue();
      expect(trigger.openMenu).toHaveBeenCalled();

      mockProjectService.reorderKanbanColumn.and.returnValue(throwError(() => new Error('down')));
      mockProjectService.getKanbanBoard.calls.reset();
      const cardA: KanbanProjectCardDto = { ...mockCard, projectId: 1 };
      const cardB: KanbanProjectCardDto = { ...mockCard, projectId: 2 };
      const container = { data: [cardA, cardB], id: `kanban-col-${ProjectStatus.CONTACT}` };
      component.onCardDrop({ previousContainer: container, container, previousIndex: 0, currentIndex: 1 } as unknown as CdkDragDrop<KanbanProjectCardDto[]>);
      expect(mockNotificationService.error).toHaveBeenCalledWith('errors.movingCard');
      expect(mockProjectService.getKanbanBoard).toHaveBeenCalledTimes(1);
    });

    it('handles null user, unknown column metadata, invalid drop container, non-shortcut key, and undefined favorites', () => {
      // Non-matching keydown does not open menu
      const trigger = jasmine.createSpyObj('MatMenuTrigger', ['openMenu']);
      component.onCardKeydown(new KeyboardEvent('keydown', { key: 'x' }), trigger);
      expect(trigger.openMenu).not.toHaveBeenCalled();

      // Drop into a container without the kanban-col- prefix is ignored
      mockProjectService.updateStatus.calls.reset();
      component.onCardDrop(dropEvent(`kanban-col-${ProjectStatus.CONTACT}`, 'other-container'));
      expect(mockProjectService.updateStatus).not.toHaveBeenCalled();

      // Unknown status falls back to default color and icon; null board accessors return empty
      expect(component.getColumnColor('UNKNOWN')).toBe('#bdbdbd');
      expect(component.getColumnIcon('UNKNOWN')).toBe('folder');
      component.kanbanBoard = null;
      expect(component.getColumns()).toEqual([]);
      expect(component.getCardsForColumn(ProjectStatus.CONTACT)).toEqual([]);
      component.rebuildCardMeta();
      expect(component.cardMeta.size).toBe(0);

      // Card with dailyRate=0 and stale updatedAt; sortColumn handles undefined isFavorite on both sides
      const oldDate = new Date();
      oldDate.setDate(oldDate.getDate() - 30);
      const cardNoFav: KanbanProjectCardDto = { ...mockCard, projectId: 50, status: ProjectStatus.CONTACT, dailyRate: 0, isFavorite: undefined, updatedAt: oldDate.toISOString() };
      const cardNoFav2: KanbanProjectCardDto = { ...mockCard, projectId: 52, status: ProjectStatus.CONTACT, dailyRate: 500, isFavorite: undefined };
      const cardFav: KanbanProjectCardDto = { ...mockCard, projectId: 51, status: ProjectStatus.CONTACT, isFavorite: true };
      component.kanbanBoard = {
        columns: { [ProjectStatus.CONTACT]: [cardNoFav, cardNoFav2, cardFav] },
        inactivityDays: 14,
        columnOrder: [ProjectStatus.CONTACT]
      };
      component.rebuildCardMeta();
      expect(component.cardMeta.get(50)?.formattedRate).toBeNull();
      expect(component.cardMeta.get(50)?.stale).toBeTrue();
      mockProjectService.toggleFavorite.and.returnValue(of({ isFavorite: false } as ProjectDto));
      component.toggleFavorite(cardFav, jasmine.createSpyObj('Event', ['stopPropagation', 'preventDefault']));

      // Guards when currentUserId is null
      component.currentUserId = null;
      mockProjectService.getKanbanBoard.calls.reset();
      mockProjectService.reorderKanbanColumn.calls.reset();
      component.loadKanbanBoard();
      component.openQuickAdd(ProjectStatus.CONTACT);
      const container = { data: [cardNoFav, cardFav], id: `kanban-col-${ProjectStatus.CONTACT}` };
      component.onCardDrop({ previousContainer: container, container, previousIndex: 0, currentIndex: 1 } as unknown as CdkDragDrop<KanbanProjectCardDto[]>);
      expect(mockProjectService.getKanbanBoard).not.toHaveBeenCalled();
      expect(mockProjectService.reorderKanbanColumn).not.toHaveBeenCalled();
    });

    it('handles null board in moveCardTo/isBoardEmpty, moving from WON or to WITHDRAWN, and commutes without project id', () => {
      // Null board guards
      const savedBoard = component.kanbanBoard;
      component.kanbanBoard = null;
      expect(component.isBoardEmpty()).toBeFalse();
      mockProjectService.updateStatus.calls.reset();
      component.moveCardTo(mockCard, ProjectStatus.INTERVIEW);
      expect(mockProjectService.updateStatus).not.toHaveBeenCalled();
      component.kanbanBoard = savedBoard;

      // Loading guard on isBoardEmpty
      component.isLoading = true;
      expect(component.isBoardEmpty()).toBeFalse();
      component.isLoading = false;

      // Moving a card out of WON reloads non-solicitation clauses
      const wonCard: KanbanProjectCardDto = { ...mockCard, projectId: 77, status: ProjectStatus.WON };
      component.kanbanBoard!.columns[ProjectStatus.WON] = [wonCard];
      mockProjectService.updateStatus.and.returnValue(of({} as ProjectDto));
      mockProjectService.getNonSolicitations.calls.reset();
      component.moveCardTo(wonCard, ProjectStatus.INTERVIEW);
      expect(mockProjectService.getNonSolicitations).toHaveBeenCalledTimes(1);

      // Moving a card to WITHDRAWN opens the refusal dialog
      spyOn(fixture.debugElement.injector.get(MatDialog), 'open')
        .and.returnValue({ afterClosed: () => of({ lostReason: 'RATE_TOO_LOW' }) } as MatDialogRef<unknown>);
      component.kanbanBoard!.columns[ProjectStatus.WITHDRAWN] = [];
      component.moveCardTo(wonCard, ProjectStatus.WITHDRAWN);
      expect(mockProjectService.updateStatus).toHaveBeenCalledWith(77, ProjectStatus.WITHDRAWN, { lostReason: 'RATE_TOO_LOW' });

      // Commute result missing project.id is ignored
      spyOn(TestBed.inject(CommuteService), 'getProjectsSortedByCommute').and.returnValue(of([
        { project: {} as ProjectDto, commute: { projectId: 0, projectRole: 'X', origin: 'A', destination: 'B', travelMode: 'DRIVING', onsiteDaysPerMonth: 20, remote: false, durationInSeconds: 600 } }
      ]));
      component.loadCommutes();
      expect(component.commutes.size).toBe(0);

      // ngOnChanges without seasonId does not reload
      mockProjectService.getKanbanBoard.calls.reset();
      component.ngOnChanges({});
      expect(mockProjectService.getKanbanBoard).not.toHaveBeenCalled();
    });
  });
});
