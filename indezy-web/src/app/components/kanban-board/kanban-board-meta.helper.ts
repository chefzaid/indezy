import { ProjectCommuteDto } from '../../models/commute.models';
import { KanbanBoardDto, KanbanProjectCardDto } from '../../models/project.models';
import { commuteDistance, commuteRange } from '../../shared/utils/trip-time';

export interface KanbanCardMeta {
  formattedRate: string | null;
  formattedBudget: string | null;
  ratingStars: string[];
  daysSinceActivity: number | null;
  stale: boolean;
}

export interface KanbanCommuteInfo {
  time: string;
  distance: string | null;
  beyond: boolean;
}

export function statusFromContainerId(id: string): string | null {
  const prefix = 'kanban-col-';
  return id.startsWith(prefix) ? id.substring(prefix.length) : null;
}

export function buildRatingStars(rating?: number): string[] {
  if (!rating) {
    return [];
  }
  return new Array(rating).fill('star');
}

export function computeDaysSinceActivity(card: KanbanProjectCardDto): number | null {
  if (!card.updatedAt) {
    return null;
  }
  const updated = new Date(card.updatedAt).getTime();
  if (Number.isNaN(updated)) {
    return null;
  }
  const diffMs = Date.now() - updated;
  return Math.max(0, Math.floor(diffMs / (1000 * 60 * 60 * 24)));
}

export function buildKanbanCardMetaMap(
  board: KanbanBoardDto | null,
  formatCurrency: (amount: number) => string
): Map<number, KanbanCardMeta> {
  const meta = new Map<number, KanbanCardMeta>();
  if (!board) {
    return meta;
  }
  const threshold = board.inactivityDays;
  for (const cards of Object.values(board.columns)) {
    for (const card of cards) {
      const days = computeDaysSinceActivity(card);
      meta.set(card.projectId, {
        formattedRate: card.dailyRate ? formatCurrency(card.dailyRate) : null,
        formattedBudget: card.fixedBudget ? formatCurrency(card.fixedBudget) : null,
        ratingStars: buildRatingStars(card.personalRating),
        daysSinceActivity: days,
        stale: days !== null && threshold !== undefined && days >= threshold
      });
    }
  }
  return meta;
}

export function buildCommutesMap(results: ProjectCommuteDto[]): Map<number, KanbanCommuteInfo> {
  return new Map(results
    .filter(result => result.project.id !== undefined)
    .flatMap(result => {
      const time = commuteRange(result.commute);
      return time === null ? [] : [[result.project.id!, {
        time,
        distance: commuteDistance(result.commute),
        beyond: result.commute?.beyondMaximum === true
      }] as const];
    }));
}

export function sortKanbanColumnCards(cards: KanbanProjectCardDto[]): void {
  cards.sort((a, b) => {
    const favDiff = Number(b.isFavorite ?? false) - Number(a.isFavorite ?? false);
    if (favDiff !== 0) {
      return favDiff;
    }
    return (a.boardPosition ?? Number.MAX_SAFE_INTEGER) - (b.boardPosition ?? Number.MAX_SAFE_INTEGER);
  });
}
