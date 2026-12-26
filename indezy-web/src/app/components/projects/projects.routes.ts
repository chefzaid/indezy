import { inject } from '@angular/core';
import { CanActivateFn, Router, Routes } from '@angular/router';
import { projectLinkGuard } from '../../guards/project-link.guard';
import { unsavedChangesGuard } from '../../shared/guards/unsaved-changes.guard';

/** Redirects the legacy /projects list URL to the unified Dashboard opportunities view, preserving filters. */
const redirectToDashboardList: CanActivateFn = route =>
  inject(Router).createUrlTree(['/dashboard'], { queryParams: { ...route.queryParams, view: 'list' } });

export const projectRoutes: Routes = [
  {
    path: '',
    canActivate: [projectLinkGuard, redirectToDashboardList],
    runGuardsAndResolvers: 'paramsOrQueryParamsChange',
    loadComponent: () => import('./project-list/project-list.component').then(m => m.ProjectListComponent)
  },
  {
    path: 'new',
    canDeactivate: [unsavedChangesGuard],
    loadComponent: () => import('./project-form/project-form.component').then(m => m.ProjectFormComponent)
  },
  {
    // Before ':id', which would take it for an id.
    path: 'map',
    loadComponent: () => import('./opportunity-map/opportunity-map.component').then(m => m.OpportunityMapComponent)
  },
  {
    path: ':id',
    canDeactivate: [unsavedChangesGuard],
    loadComponent: () => import('./project-detail/project-detail.component').then(m => m.ProjectDetailComponent)
  },
  {
    path: ':id/edit',
    canDeactivate: [unsavedChangesGuard],
    loadComponent: () => import('./project-form/project-form.component').then(m => m.ProjectFormComponent)
  },
  {
    path: ':id/interview-prep/:stepId',
    title: 'interviewBrief.pageTitle',
    canDeactivate: [unsavedChangesGuard],
    loadComponent: () => import('./interview-cheat-sheet/interview-cheat-sheet.component').then(m => m.InterviewCheatSheetComponent)
  }
];
