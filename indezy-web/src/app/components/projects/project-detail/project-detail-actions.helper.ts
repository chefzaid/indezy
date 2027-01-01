import { ProjectDto } from '../../../models/project.models';
import { missionLastDay } from '../../../services/project/project-filter.util';

/** Resolves the i18n key for a project's work mode label. */
export function resolveProjectWorkModeKey(workMode?: string): string {
  switch (workMode) {
    case 'REMOTE': return 'projects.workModes.remote';
    case 'ONSITE': return 'projects.workModes.onsite';
    case 'HYBRID': return 'projects.workModes.hybrid';
    default: return 'common.notSpecified';
  }
}

/** Builds the 5-star Material icon list for a project rating (0..5). */
export function buildProjectRatingStars(rating?: number): string[] {
  const stars: string[] = [];
  for (let i = 1; i <= 5; i++) {
    stars.push(i <= (rating ?? 0) ? 'star' : 'star_border');
  }
  return stars;
}

/** Merges server-updated status/refusal/version fields onto the currently displayed project. */
export function mergeProjectStatusUpdate(current: ProjectDto, updated: ProjectDto): ProjectDto {
  return {
    ...current,
    status: updated.status,
    refusedBy: updated.refusedBy,
    lostReason: updated.lostReason,
    ...(updated.version !== undefined ? { version: updated.version } : {})
  };
}

/** Merges updated contract checklist fields and version onto the displayed project. */
export function mergeProjectContractChecks(current: ProjectDto, updated: ProjectDto): ProjectDto {
  return {
    ...current,
    ...updated,
    contractChecks: updated.contractChecks ?? current.contractChecks,
    version: updated.version ?? current.version
  };
}

/** Computes the ISO expiry date (yyyy-MM-dd) of a mission's non-solicitation clause when its last day is known. */
export function computeNonSolicitationEndDate(project?: ProjectDto): string | null {
  const months = project?.nonSolicitationMonths;
  const last = project ? missionLastDay(project) : undefined;
  if (!months || !last) {
    return null;
  }
  const [y, m, d] = last.split('-').map(Number);
  const target = new Date(Date.UTC(y, m - 1 + months, 1));
  const maxDay = new Date(Date.UTC(target.getUTCFullYear(), target.getUTCMonth() + 1, 0)).getUTCDate();
  target.setUTCDate(Math.min(d, maxDay));
  return target.toISOString().slice(0, 10);
}

/** Computes the estimated total revenue (EUR HT) of a REGIE or FORFAIT opportunity. */
export function computeProjectTotalRevenue(project: ProjectDto | undefined, defaultDaysPerYear: number): number {
  if (project?.pricingKind === 'FORFAIT' && project?.fixedBudget !== null && project?.fixedBudget !== undefined) {
    return project.fixedBudget;
  }
  if (!project?.dailyRate || !project?.durationInMonths) {
    return 0;
  }
  const daysPerMonth = (project.daysPerYear ?? defaultDaysPerYear) / 12;
  return project.dailyRate * daysPerMonth * project.durationInMonths;
}
