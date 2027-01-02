import { CdkDragDrop, moveItemInArray, transferArrayItem } from '@angular/cdk/drag-drop';
import { MatDialog } from '@angular/material/dialog';
import { Subject, takeUntil } from 'rxjs';
import { KanbanProjectCardDto, ProjectStatus, Refusal } from '../../models/project.models';
import { NotificationService } from '../../services/notification/notification.service';
import { ProjectService } from '../../services/project/project.service';
import { KanbanRefusalDialogComponent, KanbanRefusalDialogData } from '../kanban-refusal-dialog/kanban-refusal-dialog.component';
import { sortKanbanColumnCards, statusFromContainerId } from './kanban-board-meta.helper';

/** Host contract for {@link KanbanStatusAndOrderHelper}. */
export interface KanbanStatusAndOrderHost {
  readonly projectService: ProjectService;
  readonly notificationService: NotificationService;
  readonly dialog: MatDialog;
  readonly destroy$: Subject<void>;
  readonly currentUserId: number | null;
  readonly favoritingIds: Set<number>;
  getCardsForColumn(status: string): KanbanProjectCardDto[];
  getColumnLabel(status: string): string;
  loadKanbanBoard(): void;
  loadClauses(): void;
  rebuildCardMeta(): void;
}

/**
 * Coordinates Kanban drag-and-drop moves, refusal-reason dialogs, status/order persistence,
 * and optimistic-locked favorite toggles extracted from {@link KanbanBoardComponent}.
 */
export class KanbanStatusAndOrderHelper {
  private readonly movingIds = new Set<number>();

  constructor(private readonly host: KanbanStatusAndOrderHost) {}

  onCardDrop(event: CdkDragDrop<KanbanProjectCardDto[]>): void {
    if (event.previousContainer === event.container) {
      if (event.previousIndex === event.currentIndex) {
        return;
      }
      moveItemInArray(event.container.data, event.previousIndex, event.currentIndex);
      this.persistColumnOrder(event.container.data);
      return;
    }
    const card = event.previousContainer.data[event.previousIndex];
    const newStatus = statusFromContainerId(event.container.id);
    if (!newStatus) {
      return;
    }
    const previousStatus = card.status;
    transferArrayItem(event.previousContainer.data, event.container.data, event.previousIndex, event.currentIndex);
    if (newStatus === ProjectStatus.LOST || newStatus === ProjectStatus.WITHDRAWN) {
      this.promptRefusalAndPersist(card, newStatus, previousStatus, event.container.data);
    } else {
      this.persistStatusChange(card, newStatus as ProjectStatus, undefined, previousStatus, event.container.data);
    }
  }

  moveCardTo(card: KanbanProjectCardDto, targetStatus: string): void {
    if (card.status === targetStatus) {
      return;
    }
    const previousStatus = card.status;
    const fromCards = this.host.getCardsForColumn(previousStatus);
    const toCards = this.host.getCardsForColumn(targetStatus);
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

  toggleFavorite(card: KanbanProjectCardDto, event: Event): void {
    event.stopPropagation();
    event.preventDefault();
    if (this.host.favoritingIds.has(card.projectId) || this.movingIds.has(card.projectId)) {
      return;
    }
    this.host.favoritingIds.add(card.projectId);

    const fav$ = card.version !== undefined
      ? this.host.projectService.toggleFavorite(card.projectId, card.version)
      : this.host.projectService.toggleFavorite(card.projectId);
    fav$
      .pipe(takeUntil(this.host.destroy$))
      .subscribe({
        next: (updated) => {
          this.host.favoritingIds.delete(card.projectId);
          card.isFavorite = updated.isFavorite;
          if (updated.version !== undefined) {
            card.version = updated.version;
          }
          sortKanbanColumnCards(this.host.getCardsForColumn(card.status));
        },
        error: (error: { status?: number }) => {
          this.host.favoritingIds.delete(card.projectId);
          if (error?.status === 409) {
            this.host.notificationService.error('errors.recordChangedMeanwhile');
            this.host.loadKanbanBoard();
            return;
          }
          this.host.notificationService.error('errors.updatingFavorite');
        }
      });
  }

  private promptRefusalAndPersist(card: KanbanProjectCardDto, status: ProjectStatus.LOST | ProjectStatus.WITHDRAWN,
                                  previousStatus?: string, targetCards?: KanbanProjectCardDto[]): void {
    const dialogData: KanbanRefusalDialogData = { role: card.role, status };
    KanbanRefusalDialogComponent.open(this.host.dialog, dialogData)
      .afterClosed()
      .pipe(takeUntil(this.host.destroy$))
      .subscribe((refusal?: Refusal) => {
        if (refusal) {
          this.persistStatusChange(card, status, refusal, previousStatus, targetCards);
        } else {
          this.host.loadKanbanBoard();
        }
      });
  }

  persistStatusChange(card: KanbanProjectCardDto, newStatus: ProjectStatus, refusal?: Refusal,
                      previousStatus?: string, targetCards?: KanbanProjectCardDto[]): void {
    if (this.movingIds.has(card.projectId) || this.host.favoritingIds.has(card.projectId)) {
      this.host.loadKanbanBoard();
      return;
    }
    this.movingIds.add(card.projectId);
    const prev = previousStatus ?? card.status;
    const req$ = card.version !== undefined
      ? this.host.projectService.updateStatus(card.projectId, newStatus, refusal, card.version)
      : this.host.projectService.updateStatus(card.projectId, newStatus, refusal);
    req$
      .pipe(takeUntil(this.host.destroy$))
      .subscribe({
        next: (updated) => {
          this.movingIds.delete(card.projectId);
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
          this.host.rebuildCardMeta();
          if (targetCards && targetCards.length > 0) {
            this.persistColumnOrder(targetCards);
          }
          if (prev === ProjectStatus.WON || newStatus === ProjectStatus.WON) {
            this.host.loadClauses();
          }
          this.host.notificationService.successText(
            `"${card.role}" → ${this.host.getColumnLabel(newStatus)}`,
            2000
          );
        },
        error: (error: { status?: number }) => {
          this.movingIds.delete(card.projectId);
          this.host.notificationService.error(error?.status === 409 ? 'errors.recordChangedMeanwhile' : 'errors.movingCard');
          this.host.loadKanbanBoard();
        }
      });
  }

  private persistColumnOrder(cards: KanbanProjectCardDto[]): void {
    if (!this.host.currentUserId) {
      return;
    }
    const orderedIds = cards.map(card => card.projectId);
    this.host.projectService.reorderKanbanColumn(this.host.currentUserId, orderedIds)
      ?.pipe(takeUntil(this.host.destroy$))
      .subscribe({
        error: () => {
          this.host.notificationService.error('errors.movingCard');
          this.host.loadKanbanBoard();
        }
      });
  }
}
