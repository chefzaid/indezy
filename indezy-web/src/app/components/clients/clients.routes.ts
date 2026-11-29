import { Routes } from '@angular/router';
import { unsavedChangesGuard } from '../../shared/guards/unsaved-changes.guard';

export const clientRoutes: Routes = [
  {
    path: '',
    loadComponent: () => import('./client-list/client-list.component').then(m => m.ClientListComponent)
  },
  {
    path: 'new',
    canDeactivate: [unsavedChangesGuard],
    loadComponent: () => import('./client-form/client-form.component').then(m => m.ClientFormComponent)
  },
  {
    path: ':id',
    loadComponent: () => import('./client-detail/client-detail.component').then(m => m.ClientDetailComponent)
  },
  {
    path: ':id/edit',
    canDeactivate: [unsavedChangesGuard],
    loadComponent: () => import('./client-form/client-form.component').then(m => m.ClientFormComponent)
  },
  {
    path: ':id/contacts/new',
    canDeactivate: [unsavedChangesGuard],
    loadComponent: () => import('../contacts/contact-form/contact-form.component').then(m => m.ContactFormComponent)
  },
  {
    path: ':id/contacts/:contactId/edit',
    canDeactivate: [unsavedChangesGuard],
    loadComponent: () => import('../contacts/contact-form/contact-form.component').then(m => m.ContactFormComponent)
  }
];
