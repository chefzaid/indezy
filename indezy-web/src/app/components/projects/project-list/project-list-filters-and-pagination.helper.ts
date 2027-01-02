import { DestroyRef } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormGroup } from '@angular/forms';
import { PageEvent } from '@angular/material/paginator';
import { ActivatedRoute, Router } from '@angular/router';
import { debounce, of, timer } from 'rxjs';
import { ProjectDto } from '../../../models';
import { CommuteInfoDto } from '../../../models/commute.models';
import { filtersFromParams, filtersToParams } from '../../../services/project/project-filter-url';
import { ProjectFilterValues } from '../../../services/project/project-filter.util';
import { SkillNames } from '../../../shared/utils/skill-names';
import { ProjectListFilterState } from './project-list-filter-state.helper';

export interface ProjectListFilterHost {
  readonly filterForm: FormGroup;
  readonly route: ActivatedRoute;
  readonly router: Router;
  readonly destroyRef: DestroyRef;
  embedded: boolean;
  externalSeasonId?: number | null;
  projects: ProjectDto[];
  filteredProjects: ProjectDto[];
  pagedProjects: ProjectDto[];
  pageIndex: number;
  pageSize: number;
  skillNames: SkillNames;
  commuteData: Map<number, CommuteInfoDto>;
  applyFilters(): void;
}

/** Wires initial URL query parameters, debounced filter valueChanges, and URL synchronization. */
export function setupProjectListFilters(host: ProjectListFilterHost, externalSeason: number | null | undefined): void {
  const initial = filtersFromParams(host.route.snapshot.queryParamMap);
  if (host.embedded && externalSeason !== undefined && initial.season === undefined) {
    initial.season = externalSeason ?? '';
  }
  host.filterForm.patchValue(initial, { emitEvent: false });
  let previousQuery = host.filterForm.value.searchQuery ?? '';
  host.filterForm.valueChanges
    .pipe(
      debounce(filters => {
        const query = filters?.searchQuery ?? '';
        const queryChanged = query !== previousQuery;
        previousQuery = query;
        return queryChanged && query !== '' ? timer(150) : of(null);
      }),
      takeUntilDestroyed(host.destroyRef)
    )
    .subscribe(filters => {
      host.applyFilters();
      const params = host.embedded ? { view: 'list', ...filtersToParams(filters) } : filtersToParams(filters);
      void host.router.navigate([], { relativeTo: host.route, queryParams: params, replaceUrl: true });
    });
}

/** Recomputes filtered projects, resets to the first page, and refreshes the current page slice. */
export function applyProjectListFilters(host: ProjectListFilterHost): void {
  const filters: ProjectFilterValues = host.filterForm.value;
  host.filteredProjects = ProjectListFilterState.computeFiltered(host.projects, filters, host.skillNames, host.commuteData);
  host.pageIndex = 0;
  updateProjectListPage(host);
}

/** Resets all filter controls to their default state (preserving embedded season when applicable). */
export function clearProjectListFilters(host: ProjectListFilterHost): void {
  host.filterForm.reset({
    sortBy: 'startDate',
    sortOrder: 'desc',
    selectedTechStack: [],
    isFavorite: false,
    season: host.embedded ? (host.externalSeasonId ?? null) : null
  });
}

/** Applies paginator index/size changes and updates the visible slice. */
export function handleProjectListPageChange(host: ProjectListFilterHost, event: PageEvent): void {
  host.pageIndex = event.pageIndex;
  host.pageSize = event.pageSize;
  updateProjectListPage(host);
}

/** Slices the filtered list for the current page, clamping out-of-range page indexes. */
export function updateProjectListPage(host: ProjectListFilterHost): void {
  const slice = ProjectListFilterState.slicePage(host.filteredProjects, host.pageIndex, host.pageSize);
  host.pageIndex = slice.pageIndex;
  host.pagedProjects = slice.paged;
}
