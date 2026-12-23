import { ProjectDto } from '../../models';
import { CommuteInfoDto } from '../../models/commute.models';
import { fromIsoDate, toIsoDate } from '../../shared/locale/app-locale';
import { SkillNames, skillKey } from '../../shared/utils/skill-names';

export type RateFilterValue = number | string | null;

export type DateFilterValue = string | Date | null;

export interface ProjectFilterValues {
  searchQuery?: string;
  minRate?: RateFilterValue;
  maxRate?: RateFilterValue;
  workMode?: string;
  techStack?: string;
  status?: string;
  /** '' for every season, 'none' for opportunities outside any season, or a season id. */
  season?: string | number;
  /** '' for every source, or a source id. */
  source?: string | number;
  pricingKind?: '' | 'REGIE' | 'FORFAIT';
  middleman?: string;
  isFavorite?: boolean | '';
  lostReason?: string;
  startDateFrom?: DateFilterValue;
  startDateTo?: DateFilterValue;
  endDateFrom?: DateFilterValue;
  endDateTo?: DateFilterValue;
  duration?: string;
  client?: string;
  selectedTechStack?: string[];
  /** '' for every opportunity, 'active' for those in the pipeline, 'archived' for the archived ones. */
  archived?: '' | 'active' | 'archived';
  sortBy?: string;
  sortOrder?: string;
}

export type ProjectStatus = 'upcoming' | 'inProgress' | 'completed' | 'unknown';

const DURATION_RANGES: Record<string, [number, number]> = {
  '1-3': [1, 3],
  '3-6': [3, 6],
  '6-12': [6, 12],
  '12+': [12, Infinity]
};

export function filterProjects(projects: ProjectDto[], filters: ProjectFilterValues, skills: SkillNames = SkillNames.NONE): ProjectDto[] {
  return projects.filter(project =>
    matchesSearchQuery(project, filters) &&
    matchesRate(project, filters) &&
    matchesWorkMode(project, filters) &&
    matchesStatus(project, filters) &&
    matchesSeason(project, filters) &&
    matchesSource(project, filters) &&
    matchesPricingKind(project, filters) &&
    matchesMiddleman(project, filters) &&
    matchesFavorite(project, filters) &&
    matchesLostReason(project, filters) &&
    matchesTechStack(project, filters, skills) &&
    matchesSelectedTechStack(project, filters, skills) &&
    matchesDateRange(project, filters) &&
    matchesDuration(project, filters) &&
    matchesClient(project, filters) &&
    matchesArchive(project, filters)
  );
}

export function sortProjects(
  projects: ProjectDto[],
  sortBy: string,
  sortOrder: string,
  commuteData?: Map<number, CommuteInfoDto>
): ProjectDto[] {
  if (sortBy === 'commuteTime') {
    return sortByCommuteTime(projects, sortOrder, commuteData ?? new Map());
  }

  return projects.sort((a, b) => {
    const aValue = sortValue(a, sortBy);
    const bValue = sortValue(b, sortBy);
    if (aValue === null && bValue === null) {
      return 0;
    }
    // Missing dates or rates always sort last, never ahead of real values on ascending sorts.
    if (aValue === null) {
      return 1;
    }
    if (bValue === null) {
      return -1;
    }
    return compare(aValue, bValue, sortOrder);
  });
}

/**
 * A mission's last day (yyyy-MM-dd), as the server's `Project.lastDay()` gives it: the day it was ended, else its start
 * plus its duration less a day (a start on the 31st ending at a shorter month's end), else none.
 */
export function missionLastDay(project: Pick<ProjectDto, 'startDate' | 'durationInMonths' | 'endedOn'>): string | undefined {
  if (project.endedOn) {
    return toIsoDate(project.endedOn);
  }
  const start = fromIsoDate(project.startDate);
  if (!start || !project.durationInMonths) {
    return undefined;
  }
  const month = new Date(start.getFullYear(), start.getMonth() + project.durationInMonths, 1);
  const monthEnd = new Date(month.getFullYear(), month.getMonth() + 1, 0).getDate();
  return toIsoDate(new Date(month.getFullYear(), month.getMonth(), Math.min(start.getDate(), monthEnd) - 1));
}

/** Derives the lifecycle status of a project from its start date and its last day. */
export function getProjectStatus(project: ProjectDto, now: Date = new Date()): ProjectStatus {
  if (!project.startDate) {
    return 'unknown';
  }
  const today = toIsoDate(now);
  if (project.startDate.substring(0, 10) > today) {
    return 'upcoming';
  }
  const last = missionLastDay(project);
  if (!last) {
    return 'unknown';
  }
  return last >= today ? 'inProgress' : 'completed';
}

export function countActiveFilters(filters: ProjectFilterValues): number {
  const active: unknown[] = [
    filters.searchQuery?.trim(),
    filters.minRate,
    filters.maxRate,
    filters.workMode,
    filters.status,
    filters.techStack?.trim(),
    filters.selectedTechStack?.length ? filters.selectedTechStack : undefined,
    filters.startDateFrom,
    filters.startDateTo,
    filters.endDateFrom,
    filters.endDateTo,
    filters.duration,
    filters.client?.trim(),
    filters.season,
    filters.source,
    filters.pricingKind,
    filters.middleman?.trim(),
    filters.isFavorite ? true : undefined,
    filters.lostReason,
    filters.archived
  ];
  return active.filter(Boolean).length;
}

function matchesSearchQuery(project: ProjectDto, filters: ProjectFilterValues): boolean {
  if (!filters.searchQuery?.trim()) {
    return true;
  }
  const query = filters.searchQuery.toLowerCase();
  const searchableText = [
    project.role, project.clientName, project.middlemanName, project.sourceName,
    project.workAddress, project.description, project.techStack, project.notes
  ].filter(Boolean).join(' ').toLowerCase();
  return searchableText.includes(query);
}

function matchesRate(project: ProjectDto, filters: ProjectFilterValues): boolean {
  const min = filters.minRate !== null && filters.minRate !== undefined && filters.minRate !== '' ? Number(filters.minRate) : null;
  const max = filters.maxRate !== null && filters.maxRate !== undefined && filters.maxRate !== '' ? Number(filters.maxRate) : null;
  if (min === null && max === null) {
    return true;
  }
  if (project.dailyRate === null || project.dailyRate === undefined) {
    return false;
  }
  if (min !== null && project.dailyRate < min) {
    return false;
  }
  if (max !== null && project.dailyRate > max) {
    return false;
  }
  return true;
}

function matchesArchive(project: ProjectDto, filters: ProjectFilterValues): boolean {
  return !filters.archived || (filters.archived === 'archived') === !!project.archivedAt;
}

function matchesWorkMode(project: ProjectDto, filters: ProjectFilterValues): boolean {
  return !filters.workMode || project.workMode === filters.workMode;
}

function matchesStatus(project: ProjectDto, filters: ProjectFilterValues): boolean {
  return !filters.status || project.status === filters.status;
}

function matchesSeason(project: ProjectDto, filters: ProjectFilterValues): boolean {
  if (filters.season === undefined || filters.season === null || filters.season === '') {
    return true;
  }
  if (filters.season === 'none') {
    return project.seasonId === undefined || project.seasonId === null;
  }
  return project.seasonId === Number(filters.season);
}

function matchesSource(project: ProjectDto, filters: ProjectFilterValues): boolean {
  if (filters.source === undefined || filters.source === null || filters.source === '') {
    return true;
  }
  return project.sourceId === Number(filters.source);
}

function matchesPricingKind(project: ProjectDto, filters: ProjectFilterValues): boolean {
  if (!filters.pricingKind) {
    return true;
  }
  const kind = project.pricingKind ?? 'REGIE';
  return kind === filters.pricingKind;
}

function matchesMiddleman(project: ProjectDto, filters: ProjectFilterValues): boolean {
  if (!filters.middleman?.trim()) {
    return true;
  }
  return project.middlemanName?.toLowerCase().includes(filters.middleman.trim().toLowerCase()) ?? false;
}

function matchesFavorite(project: ProjectDto, filters: ProjectFilterValues): boolean {
  if (!filters.isFavorite) {
    return true;
  }
  return project.isFavorite === true;
}

function matchesLostReason(project: ProjectDto, filters: ProjectFilterValues): boolean {
  if (!filters.lostReason) {
    return true;
  }
  return project.lostReason === filters.lostReason;
}

function projectSkills(project: ProjectDto): string[] {
  return (project.techStack ?? '').split(',').map(part => part.trim()).filter(Boolean);
}

function matchesTechStack(project: ProjectDto, filters: ProjectFilterValues, skills: SkillNames): boolean {
  const query = filters.techStack?.trim();
  if (!query) {
    return true;
  }
  if (!project.techStack) {
    return false;
  }
  const normalizedQuery = skillKey(skills.canonical(query));
  if (project.techStack.toLowerCase().includes(query.toLowerCase())) {
    return true;
  }
  return projectSkills(project).some(tag =>
    skills.same(tag, query) || (normalizedQuery.length > 0 && skillKey(skills.canonical(tag)).includes(normalizedQuery))
  );
}

function matchesSelectedTechStack(project: ProjectDto, filters: ProjectFilterValues, skills: SkillNames): boolean {
  if (!filters.selectedTechStack || filters.selectedTechStack.length === 0) {
    return true;
  }
  const tags = projectSkills(project);
  if (tags.length === 0) {
    return false;
  }
  return filters.selectedTechStack.some(wanted =>
    tags.some(tag => skills.same(tag, wanted) || tag.toLowerCase().includes(wanted.toLowerCase()))
  );
}

/** Compares calendar days (yyyy-MM-dd): a day typed as text is not read as UTC midnight against a picked local one. */
function matchesDateRange(project: ProjectDto, filters: ProjectFilterValues): boolean {
  if (filters.startDateFrom || filters.startDateTo) {
    const start = toIsoDate(project.startDate);
    if (!start || !within(start, filters.startDateFrom, filters.startDateTo)) {
      return false;
    }
  }
  if (filters.endDateFrom || filters.endDateTo) {
    const last = missionLastDay(project);
    return !!last && within(last, filters.endDateFrom, filters.endDateTo);
  }
  return true;
}

function within(day: string, from: DateFilterValue | undefined, to: DateFilterValue | undefined): boolean {
  const first = toIsoDate(from || undefined);
  const last = toIsoDate(to || undefined);
  return (!first || day >= first) && (!last || day <= last);
}


function matchesDuration(project: ProjectDto, filters: ProjectFilterValues): boolean {
  if (!filters.duration) {
    return true;
  }
  const range = DURATION_RANGES[filters.duration];
  if (!range) {
    return true;
  }
  if (!project.durationInMonths) {
    return false;
  }
  return project.durationInMonths >= range[0] && project.durationInMonths <= range[1];
}

function matchesClient(project: ProjectDto, filters: ProjectFilterValues): boolean {
  if (!filters.client?.trim()) {
    return true;
  }
  return project.clientName?.toLowerCase().includes(filters.client.toLowerCase()) ?? false;
}

function sortValue(project: ProjectDto, sortBy: string): string | number | null {
  switch (sortBy) {
    case 'startDate':
      return project.startDate ? new Date(project.startDate).getTime() : null;
    case 'dailyRate':
      return project.pricingKind !== 'FORFAIT' && project.dailyRate !== null && project.dailyRate !== undefined && project.dailyRate > 0
        ? project.dailyRate : null;
    case 'fixedBudget':
      return project.pricingKind === 'FORFAIT' && project.fixedBudget !== null && project.fixedBudget !== undefined && project.fixedBudget > 0
        ? project.fixedBudget : null;
    case 'totalRevenue':
      return project.totalRevenue !== null && project.totalRevenue !== undefined && project.totalRevenue > 0
        ? project.totalRevenue : null;
    case 'role':
      return project.role?.toLowerCase() || '';
    case 'clientName':
      return project.clientName?.toLowerCase() || '';
    default:
      return null;
  }
}

function compare(a: string | number, b: string | number, sortOrder: string): number {
  if (a < b) {
    return sortOrder === 'asc' ? -1 : 1;
  }
  if (a > b) {
    return sortOrder === 'asc' ? 1 : -1;
  }
  return 0;
}

function sortByCommuteTime(
  projects: ProjectDto[],
  sortOrder: string,
  commuteData: Map<number, CommuteInfoDto>
): ProjectDto[] {
  return projects.sort((a, b) => {
    // What the commute costs a month: a remote mission nothing, one without a time sorted as the dearest.
    const durationA = (a.id ? commuteData.get(a.id)?.monthlySeconds : undefined) ?? Number.MAX_SAFE_INTEGER;
    const durationB = (b.id ? commuteData.get(b.id)?.monthlySeconds : undefined) ?? Number.MAX_SAFE_INTEGER;
    return compare(durationA, durationB, sortOrder);
  });
}
