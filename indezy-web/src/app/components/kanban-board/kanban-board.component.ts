import { ProjectLinkComponent } from '../../shared/components/project-link/project-link.component';
import { Component, OnInit, OnChanges, OnDestroy, ChangeDetectionStrategy, LOCALE_ID, Input, SimpleChanges, inject } from '@angular/core';

import { DatePipe } from '@angular/common';
import { RouterModule } from '@angular/router';
import { MatCardModule } from '@angular/material/card';
import { MatIconModule } from '@angular/material/icon';
import { MatButtonModule } from '@angular/material/button';
import { MatMenuModule, MatMenuTrigger } from '@angular/material/menu';
import { MatProgressBarModule } from '@angular/material/progress-bar';
import { MatSnackBarModule } from '@angular/material/snack-bar';
import { MatTooltipModule } from '@angular/material/tooltip';
import { MatDialog } from '@angular/material/dialog';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { DragDropModule, CdkDragDrop, moveItemInArray, transferArrayItem } from '@angular/cdk/drag-drop';
import { Subject, Subscription, takeUntil } from 'rxjs';
import { TranslateModule, TranslateService } from '@ngx-translate/core';

import { ProjectService } from '../../services/project/project.service';
import { AuthService } from '../../services/auth/auth.service';
import { NotificationService } from '../../services/notification/notification.service';
import {
  KanbanQuickAddDialogComponent,
  KanbanQuickAddDialogData
} from '../kanban-quick-add-dialog/kanban-quick-add-dialog.component';
import {
  KanbanRefusalDialogComponent,
  KanbanRefusalDialogData
} from '../kanban-refusal-dialog/kanban-refusal-dialog.component';
import { ProjectSelectionBarComponent } from '../project-selection-bar/project-selection-bar.component';
import { LoadFailedComponent } from '../../shared/components/load-failed/load-failed.component';
import {
  KanbanBoardDto,
  KanbanProjectCardDto,
  NonSolicitation,
  ProjectStatus,
  Refusal,
  PROJECT_STATUS_COLORS,
  PROJECT_STATUS_ICONS
} from '../../models/project.models';
import { EnterOpensDirective } from '../../shared/directives/enter-opens.directive';
import { CommuteService } from '../../services/commute/commute.service';
import { commuteDistance, commuteRange } from '../../shared/utils/trip-time';
import { countKey } from '../../shared/utils/count-key';
import { resolvedLocale } from '../../shared/locale/app-locale';

@Component({
  selector: 'app-kanban-board',
  imports: [
    LoadFailedComponent,
        ProjectLinkComponent,
    DatePipe,
    EnterOpensDirective,
    RouterModule,
    MatCardModule,
    MatIconModule,
    MatButtonModule,
    MatMenuModule,
    MatProgressBarModule,
    MatSnackBarModule,
    MatTooltipModule,
    MatCheckboxModule,
    ProjectSelectionBarComponent,
    DragDropModule,
    TranslateModule
],
  templateUrl: './kanban-board.component.html',
  changeDetection: ChangeDetectionStrategy.Eager,
  styleUrls: ['./kanban-board.component.scss']
})
export class KanbanBoardComponent implements OnInit, OnChanges, OnDestroy {
  /** The translation key for a count: its singular for one ({@link countKey}). */
  readonly countKey = countKey;

  /** Season whose pipeline is shown; null or undefined shows every opportunity. */
  @Input() seasonId: number | null = null;

  kanbanBoard: KanbanBoardDto | null = null;
  isLoading = false;
  currentUserId: number | null = null;
  /** The cards picked for an action on several at once, in the order they were picked. */
  selectedIds: number[] = [];

  private readonly destroy$ = new Subject<void>();
  private commutesSub?: Subscription;
  private clausesSub?: Subscription;
  private readonly locale = inject(LOCALE_ID);
  private readonly translate = inject(TranslateService);
  private readonly commuteService = inject(CommuteService);
  private formatterLocale = '';
  private currencyFormatter?: Intl.NumberFormat;
  /** Precomputed card display metadata rebuilt when the board updates, avoiding repeated date/currency formatting during change detection. */
  cardMeta = new Map<number, {
    formattedRate: string | null;
    formattedBudget: string | null;
    ratingStars: string[];
    daysSinceActivity: number | null;
    stale: boolean;
  }>();
  /**
   * Each opportunity's one-way drive off-peak then at rush hour ("≈ 18 min – 26 min") and its distance, when known,
   * whatever its work mode, and whether it exceeds the profile's longest.
   */
  commutes = new Map<number, { time: string; distance: string | null; beyond: boolean }>();
  /** The opportunities a non-solicitation clause covers, with the clause. */
  clauses = new Map<number, NonSolicitation>();

  readonly STATUS_COLORS = PROJECT_STATUS_COLORS;
  readonly STATUS_ICONS = PROJECT_STATUS_ICONS;

  constructor(
    private readonly projectService: ProjectService,
    private readonly authService: AuthService,
    private readonly notificationService: NotificationService,
    private readonly dialog: MatDialog
  ) {}

  ngOnInit(): void {
    this.authService.currentUser$.pipe(
      takeUntil(this.destroy$)
    ).subscribe(user => {
      if (user?.id) {
        this.currentUserId = user.id;
        this.loadKanbanBoard();
        this.loadCommutes();
        this.loadClauses();
      }
    });
  }

  ngOnChanges(changes: SimpleChanges): void {
    if (changes['seasonId'] && !changes['seasonId'].firstChange) {
      this.loadKanbanBoard();
    }
  }

  private boardSub?: import('rxjs').Subscription;

  ngOnDestroy(): void {
    this.boardSub?.unsubscribe();
    this.destroy$.next();
    this.destroy$.complete();
  }

  loadKanbanBoard(): void {
    if (!this.currentUserId) {return;}

    this.boardSub?.unsubscribe();
    this.isLoading = true;
    this.selectedIds = [];
    this.boardSub = this.projectService.getKanbanBoard(this.currentUserId, this.seasonId)
      .pipe(takeUntil(this.destroy$))
      .subscribe({
        next: (board) => {
          this.kanbanBoard = board;
          this.rebuildCardMeta();
          this.isLoading = false;
        },
        error: () => {
          this.notificationService.error('errors.loadingBoard');
          this.isLoading = false;
        }
      });
  }

  /** The drive to each opportunity, for its card's chips; a failed lookup leaves the cards without it. */
  loadCommutes(): void {
    this.commutesSub?.unsubscribe();
    this.commutesSub = this.commuteService.getProjectsSortedByCommute(this.currentUserId!, 'DRIVING').pipe(takeUntil(this.destroy$)).subscribe({
      next: results => {
        this.commutes = new Map(results
          .filter(result => result.project.id !== undefined)
          .flatMap(result => {
            const time = commuteRange(result.commute);
            return time === null ? [] : [[result.project.id!, { time, distance: commuteDistance(result.commute),
              beyond: result.commute?.beyondMaximum === true }] as const];
          }));
      },
      error: () => {
        this.commutes = new Map();
      }
    });
  }

  /** The non-solicitation clauses covering cards; a failed read leaves the cards unmarked. */
  loadClauses(): void {
    this.clausesSub?.unsubscribe();
    this.clausesSub = this.projectService.getNonSolicitations(this.currentUserId!).pipe(takeUntil(this.destroy$)).subscribe({
      next: clauses => {
        this.clauses = new Map(clauses.map(clause => [clause.projectId, clause] as const));
      },
      error: () => {
        this.clauses = new Map();
      }
    });
  }

  openQuickAdd(status: string): void {
    if (!this.currentUserId) {return;}

    const dialogData: KanbanQuickAddDialogData = {
      status: status as ProjectStatus,
      statusLabel: this.getColumnLabel(status),
      freelanceId: this.currentUserId,
      seasonId: this.seasonId
    };

    this.dialog.open(KanbanQuickAddDialogComponent, { data: dialogData, width: '480px', maxWidth: '95vw' })
      .afterClosed()
      .pipe(takeUntil(this.destroy$))
      .subscribe(created => {
        if (created) {
          this.loadKanbanBoard();
          this.loadCommutes();
          this.loadClauses();
        }
      });
  }

  onCardDrop(event: CdkDragDrop<KanbanProjectCardDto[]>): void {
    if (event.previousContainer === event.container) {
      if (event.previousIndex === event.currentIndex) {return;}
      moveItemInArray(event.container.data, event.previousIndex, event.currentIndex);
      this.persistColumnOrder(event.container.data);
    } else {
      const card = event.previousContainer.data[event.previousIndex];
      const newStatus = this.getStatusFromContainerId(event.container.id);

      if (newStatus) {
        const previousStatus = card.status;
        // Optimistic UI update
        transferArrayItem(
          event.previousContainer.data,
          event.container.data,
          event.previousIndex,
          event.currentIndex
        );

        if (newStatus === ProjectStatus.LOST || newStatus === ProjectStatus.WITHDRAWN) {
          this.promptRefusalAndPersist(card, newStatus, previousStatus, event.container.data);
        } else {
          this.persistStatusChange(card, newStatus as ProjectStatus, undefined, previousStatus, event.container.data);
        }
      }
    }
  }

  /** Moves a card to another column via the per-card "Move to..." menu (touch/mobile and keyboard accessible). */
  moveCardTo(card: KanbanProjectCardDto, targetStatus: string): void {
    if (!this.kanbanBoard || card.status === targetStatus) {
      return;
    }
    const previousStatus = card.status;
    const fromCards = this.getCardsForColumn(previousStatus);
    const toCards = this.getCardsForColumn(targetStatus);
    const index = fromCards.findIndex(c => c.projectId === card.projectId);
    if (index === -1) {
      return;
    }
    transferArrayItem(fromCards, toCards, index, 0);
    if (targetStatus === ProjectStatus.LOST || targetStatus === ProjectStatus.WITHDRAWN) {
      this.promptRefusalAndPersist(card, targetStatus, previousStatus, toCards);
    } else {
      this.persistStatusChange(card, targetStatus as ProjectStatus, undefined, previousStatus, toCards);
    }
  }

  /** Opens the card's "Move to..." menu in-place on Alt+Shift+M for keyboard users. */
  onCardKeydown(event: KeyboardEvent, trigger: MatMenuTrigger): void {
    if (event.altKey && event.shiftKey && event.key.toLowerCase() === 'm') {
      event.preventDefault();
      event.stopPropagation();
      trigger.openMenu();
    }
  }

  /** Asks why the opportunity was abandoned or withdrawn before persisting; reverts the move if cancelled. */
  private promptRefusalAndPersist(card: KanbanProjectCardDto, status: ProjectStatus.LOST | ProjectStatus.WITHDRAWN,
                                  previousStatus?: string, targetCards?: KanbanProjectCardDto[]): void {
    const dialogData: KanbanRefusalDialogData = { role: card.role, status };
    KanbanRefusalDialogComponent.open(this.dialog, dialogData)
      .afterClosed()
      .pipe(takeUntil(this.destroy$))
      .subscribe((refusal?: Refusal) => {
        if (refusal) {
          this.persistStatusChange(card, status, refusal, previousStatus, targetCards);
        } else {
          this.loadKanbanBoard();
        }
      });
  }

  private persistStatusChange(card: KanbanProjectCardDto, newStatus: ProjectStatus, refusal?: Refusal,
                              previousStatus?: string, targetCards?: KanbanProjectCardDto[]): void {
    const prev = previousStatus ?? card.status;
    const req$ = card.version !== undefined
      ? this.projectService.updateStatus(card.projectId, newStatus, refusal, card.version)
      : this.projectService.updateStatus(card.projectId, newStatus, refusal);
    req$
      .pipe(takeUntil(this.destroy$))
      .subscribe({
        next: (updated) => {
          card.status = newStatus;
          if (updated?.version !== undefined) {
            card.version = updated.version;
          }
          card.lostReason = refusal?.lostReason;
          card.refusedBy = newStatus === ProjectStatus.LOST
            ? 'RECRUITER'
            : newStatus === ProjectStatus.WITHDRAWN
              ? 'FREELANCE'
              : undefined;
          card.updatedAt = new Date().toISOString();
          this.rebuildCardMeta();
          if (targetCards && targetCards.length > 0) {
            this.persistColumnOrder(targetCards);
          }
          if (prev === ProjectStatus.WON || newStatus === ProjectStatus.WON) {
            this.loadClauses();
          }
          this.notificationService.successText(
            `"${card.role}" → ${this.getColumnLabel(newStatus)}`,
            2000
          );
        },
        error: () => {
          this.notificationService.error('errors.movingCard');
          this.loadKanbanBoard();
        }
      });
  }

  /** Saves the manual card order of a column after an in-column drag; reloads on failure. */
  private persistColumnOrder(cards: KanbanProjectCardDto[]): void {
    if (!this.currentUserId) {return;}

    const orderedIds = cards.map(card => card.projectId);
    this.projectService.reorderKanbanColumn(this.currentUserId, orderedIds)
      ?.pipe(takeUntil(this.destroy$))
      .subscribe({
        error: () => {
          this.notificationService.error('errors.movingCard');
          this.loadKanbanBoard();
        }
      });
  }

  private getStatusFromContainerId(id: string): string | null {
    const prefix = 'kanban-col-';
    return id.startsWith(prefix) ? id.substring(prefix.length) : null;
  }

  getColumns(): string[] {
    return this.kanbanBoard?.columnOrder || [];
  }

  getCardsForColumn(status: string): KanbanProjectCardDto[] {
    return this.kanbanBoard?.columns[status] || [];
  }

  getColumnId(status: string): string {
    return `kanban-col-${status}`;
  }

  getConnectedDropLists(): string[] {
    return this.getColumns().map(s => this.getColumnId(s));
  }

  getColumnLabel(status: string): string {
    return this.translate.instant('projects.statuses.' + status);
  }

  getColumnColor(status: string): string {
    return this.STATUS_COLORS[status as ProjectStatus] || '#bdbdbd';
  }

  getColumnIcon(status: string): string {
    return this.STATUS_ICONS[status as ProjectStatus] || 'folder';
  }

  getColumnCount(status: string): number {
    return this.getCardsForColumn(status).length;
  }

  isBoardEmpty(): boolean {
    return !!this.kanbanBoard && !this.isLoading &&
      this.getColumns().every(s => this.getCardsForColumn(s).length === 0);
  }

  formatCurrency(amount: number): string {
    const loc = resolvedLocale(this.translate, this.locale);
    if (!this.currencyFormatter || this.formatterLocale !== loc) {
      this.formatterLocale = loc;
      this.currencyFormatter = new Intl.NumberFormat(loc, {
        style: 'currency', currency: 'EUR', minimumFractionDigits: 0, maximumFractionDigits: 0
      });
    }
    return this.currencyFormatter.format(amount);
  }

  getRatingStars(rating?: number): string[] {
    if (!rating) {return [];}
    return new Array(rating).fill('star');
  }

  /** Recomputes per-card formatted amounts, rating stars, and aging info once per board load. */
  rebuildCardMeta(): void {
    const meta = new Map<number, {
      formattedRate: string | null;
      formattedBudget: string | null;
      ratingStars: string[];
      daysSinceActivity: number | null;
      stale: boolean;
    }>();
    if (this.kanbanBoard) {
      const threshold = this.kanbanBoard.inactivityDays;
      for (const cards of Object.values(this.kanbanBoard.columns)) {
        for (const card of cards) {
          const days = this.getDaysSinceActivity(card);
          meta.set(card.projectId, {
            formattedRate: card.dailyRate ? this.formatCurrency(card.dailyRate) : null,
            formattedBudget: card.fixedBudget ? this.formatCurrency(card.fixedBudget) : null,
            ratingStars: this.getRatingStars(card.personalRating),
            daysSinceActivity: days,
            stale: days !== null && threshold !== undefined && days >= threshold
          });
        }
      }
    }
    this.cardMeta = meta;
  }

  /** Whole days elapsed since the card's last activity, or null when unknown. */
  getDaysSinceActivity(card: KanbanProjectCardDto): number | null {
    if (!card.updatedAt) {return null;}
    const updated = new Date(card.updatedAt).getTime();
    if (Number.isNaN(updated)) {return null;}
    const diffMs = Date.now() - updated;
    return Math.max(0, Math.floor(diffMs / (1000 * 60 * 60 * 24)));
  }

  /** True when the card has had no activity past the stale threshold. */
  isStale(card: KanbanProjectCardDto): boolean {
    const days = this.getDaysSinceActivity(card);
    const threshold = this.kanbanBoard?.inactivityDays;
    return days !== null && threshold !== undefined && days >= threshold;
  }

  /** Picks or unpicks a card for an action on several at once. */
  toggleSelected(card: KanbanProjectCardDto): void {
    this.selectedIds = this.selectedIds.includes(card.projectId) ?
      this.selectedIds.filter(id => id !== card.projectId) : [...this.selectedIds, card.projectId];
  }

  clearSelection(): void {
    this.selectedIds = [];
  }

  toggleFavorite(card: KanbanProjectCardDto, event: Event): void {
    // The card itself is a router link; don't navigate when toggling the star.
    event.stopPropagation();
    event.preventDefault();

    const fav$ = card.version !== undefined
      ? this.projectService.toggleFavorite(card.projectId, card.version)
      : this.projectService.toggleFavorite(card.projectId);
    fav$
      .pipe(takeUntil(this.destroy$))
      .subscribe({
        next: (updated) => {
          card.isFavorite = updated.isFavorite;
          if (updated.version !== undefined) {
            card.version = updated.version;
          }
          this.sortColumn(card.status);
        },
        error: (error: { status?: number }) => {
          if (error?.status === 409) {
            this.notificationService.error('errors.recordChangedMeanwhile');
            this.loadKanbanBoard();
            return;
          }
          this.notificationService.error('errors.updatingFavorite');
        }
      });
  }

  /** Re-pin favorites to the top of a column after a toggle while preserving manual boardPosition ordering. */
  private sortColumn(status: string): void {
    this.getCardsForColumn(status).sort((a, b) => {
      const favDiff = Number(b.isFavorite ?? false) - Number(a.isFavorite ?? false);
      if (favDiff !== 0) {
        return favDiff;
      }
      return (a.boardPosition ?? Number.MAX_SAFE_INTEGER) - (b.boardPosition ?? Number.MAX_SAFE_INTEGER);
    });
  }
}
