import { Routes } from '@angular/router';
import { unsavedChangesGuard } from '../../shared/guards/unsaved-changes.guard';

export const sourceRoutes: Routes = [
  {
    path: '',
    loadComponent: () => import('./source-list/source-list.component').then(m => m.SourceListComponent)
  },
  {
    path: 'new',
    canDeactivate: [unsavedChangesGuard],
    loadComponent: () => import('./source-form/source-form.component').then(m => m.SourceFormComponent)
  },
  {
    path: ':id/edit',
    canDeactivate: [unsavedChangesGuard],
    loadComponent: () => import('./source-form/source-form.component').then(m => m.SourceFormComponent)
  }
];
