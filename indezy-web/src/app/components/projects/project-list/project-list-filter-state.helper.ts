import { FormBuilder, FormGroup } from '@angular/forms';
import { ProjectDto, ProjectStatus } from '../../../models';
import { CommuteInfoDto } from '../../../models/commute.models';
import {
  ProjectFilterValues,
  countActiveFilters,
  filterProjects,
  getProjectStatus,
  sortProjects
} from '../../../services/project/project-filter.util';
import { SkillNames } from '../../../shared/utils/skill-names';

export const PROJECT_WORK_MODE_OPTIONS = [
  { value: 'REMOTE', labelKey: 'projects.workModes.REMOTE' },
  { value: 'ONSITE', labelKey: 'projects.workModes.ONSITE' },
  { value: 'HYBRID', labelKey: 'projects.workModes.HYBRID' }
];

export const PROJECT_STATUS_OPTIONS = Object.values(ProjectStatus).map(status => ({
  value: status,
  labelKey: 'projects.statuses.' + status
}));

export const PROJECT_DURATION_OPTIONS = [
  { value: '1-3', labelKey: 'projects.durations.1-3' },
  { value: '3-6', labelKey: 'projects.durations.3-6' },
  { value: '6-12', labelKey: 'projects.durations.6-12' },
  { value: '12+', labelKey: 'projects.durations.12+' }
];

export const PROJECT_SORT_OPTIONS = [
  { value: 'startDate', labelKey: 'projects.startDate' },
  { value: 'dailyRate', labelKey: 'projects.dailyRate' },
  { value: 'fixedBudget', labelKey: 'projects.sortFixedBudget' },
  { value: 'totalRevenue', labelKey: 'projects.sortTotalRevenue' },
  { value: 'role', labelKey: 'projects.projectName' },
  { value: 'clientName', labelKey: 'projects.client' },
  { value: 'commuteTime', labelKey: 'projects.commuteTime' }
];

/** Pure filter, pagination, and mission-phase state helper extracted from {@link ProjectListComponent}. */
export class ProjectListFilterState {
  static buildFilterForm(fb: FormBuilder): FormGroup {
    return fb.group({
      searchQuery: [''],
      minRate: [''],
      maxRate: [''],
      workMode: [''],
      techStack: [''],
      status: [''],
      season: [''],
      source: [''],
      pricingKind: [''],
      middleman: [''],
      lostReason: [''],
      isFavorite: [false],
      startDateFrom: [''],
      startDateTo: [''],
      endDateFrom: [''],
      endDateTo: [''],
      duration: [''],
      client: [''],
      selectedTechStack: [[]],
      archived: [''],
      sortBy: ['startDate'],
      sortOrder: ['desc']
    });
  }

  static computeFiltered(
    projects: ProjectDto[],
    filters: ProjectFilterValues,
    skillNames: SkillNames,
    commuteData: Map<number, CommuteInfoDto>
  ): ProjectDto[] {
    let filtered = filterProjects(projects, filters, skillNames);
    if (filters.sortBy) {
      filtered = sortProjects(filtered, filters.sortBy, filters.sortOrder ?? 'desc', commuteData);
    }
    return filtered;
  }

  static slicePage(filtered: ProjectDto[], pageIndex: number, pageSize: number): { pageIndex: number; paged: ProjectDto[] } {
    const lastPage = Math.max(0, Math.ceil(filtered.length / pageSize) - 1);
    const clampedIndex = Math.min(pageIndex, lastPage);
    const start = clampedIndex * pageSize;
    return { pageIndex: clampedIndex, paged: filtered.slice(start, start + pageSize) };
  }

  static countActive(values: ProjectFilterValues): number {
    return countActiveFilters(values);
  }

  static missionPhaseKey(project: ProjectDto): string | null {
    if (project.status !== ProjectStatus.WON) {
      return null;
    }
    switch (getProjectStatus(project)) {
      case 'upcoming':
        return 'projects.upcoming';
      case 'inProgress':
        return 'projects.inProgress';
      case 'completed':
        return 'projects.completed';
      default:
        return null;
    }
  }
}
