import { ProjectDto } from '../../../models';
import { parseTechTags } from '../../../shared/utils/skill-match';

/** Parses a percentage typed in a number input, rejecting values outside [0, max]. */
export function parsePercent(value: string | number, max: number): number | null {
  const parsed = typeof value === 'number' ? value : Number.parseFloat(String(value).replace(',', '.'));
  if (!Number.isFinite(parsed) || parsed < 0 || parsed > max) {
    return null;
  }
  return parsed;
}

export function effectiveDaysPerYear(
  project: ProjectDto,
  billedDaysTarget: number | null | undefined,
  defaultDays: number
): number {
  return project.daysPerYear || billedDaysTarget || defaultDays;
}

export function computeNetDailyRate(project: ProjectDto, reversionRate: number): number {
  if (!project.dailyRate) {
    return 0;
  }
  return Math.round(project.dailyRate * reversionRate / 100);
}

export function computeNetForfait(project: ProjectDto, reversionRate: number): number {
  if (!project.fixedBudget) {
    return 0;
  }
  return Math.round(project.fixedBudget * reversionRate / 100);
}

export function computeNetMonthly(
  project: ProjectDto,
  reversionRate: number,
  billedDaysTarget: number | null | undefined,
  defaultDays: number
): number {
  const daysPerYear = effectiveDaysPerYear(project, billedDaysTarget, defaultDays);
  return Math.round(computeNetDailyRate(project, reversionRate) * daysPerYear / 12);
}

export function computeNetYearly(
  project: ProjectDto,
  reversionRate: number,
  billedDaysTarget: number | null | undefined,
  defaultDays: number
): number {
  const daysPerYear = effectiveDaysPerYear(project, billedDaysTarget, defaultDays);
  return Math.round(computeNetDailyRate(project, reversionRate) * daysPerYear);
}

/** Distinct skill tags used across all loaded opportunities, sorted alphabetically (case-insensitive dedupe). */
export function collectProjectTags(projects: readonly ProjectDto[]): string[] {
  const seen = new Map<string, string>();
  for (const project of projects) {
    for (const tag of parseTechTags(project.techStack)) {
      const lower = tag.toLowerCase();
      if (!seen.has(lower)) {
        seen.set(lower, tag);
      }
    }
  }
  return [...seen.values()].sort((a, b) => a.localeCompare(b));
}
