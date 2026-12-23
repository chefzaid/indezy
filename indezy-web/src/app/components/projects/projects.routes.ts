import { Routes } from '@angular/router';
import { projectLinkGuard } from '../../guards/project-link.guard';
import { unsavedChangesGuard } from '../../shared/guards/unsaved-changes.guard';

export const projectRoutes: Routes = [
  {
    path: '',
    canActivate: [projectLinkGuard],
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
