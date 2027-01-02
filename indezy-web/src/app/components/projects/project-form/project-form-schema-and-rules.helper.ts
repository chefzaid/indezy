import { HttpErrorResponse } from '@angular/common/http';
import { FormGroup } from '@angular/forms';
import { Router } from '@angular/router';
import { Subject, Subscription, switchMap, takeUntil } from 'rxjs';
import { OfferLink, ProjectDto } from '../../../models';
import { ContactService } from '../../../services/contact/contact.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { OfferService } from '../../../services/offer/offer.service';
import { ProjectService } from '../../../services/project/project.service';
import { BackNavigationService } from '../../../shared/services/back-navigation.service';
import { blankToNull } from '../../../shared/utils/form-payload';
import { countFrenchBusinessDays } from '../../../shared/utils/french-holidays';
import { buildProjectFormPatch } from './project-posting-prefill.helper';
import { handleProjectSaveError } from './project-form-lifecycle.helper';
import { attachOptionalRecruiterContact, resolveProjectSaveOperation } from './project-form-submission.helper';

/** Host contract for {@link ProjectFormSchemaAndRulesHelper}. */
export interface ProjectFormLoadAndSaveHost {
  readonly projectService: ProjectService;
  readonly offerService: OfferService;
  readonly contactService: ContactService | null;
  readonly notificationService: NotificationService;
  readonly router: Router;
  readonly backNavigation: BackNavigationService;
  readonly destroy$: Subject<void>;
  readonly projectForm: FormGroup;
  readonly contactForm: FormGroup;
  readonly currentUserId?: number;
  readonly isEditMode: boolean;
  readonly projectId?: number;
  readonly showContactSection: boolean;
  readonly offerLink?: OfferLink;
  readonly newClientIsFinal?: boolean;
  readonly newMiddlemanName?: string;
  readonly newRecordSentinel: number;
  loadedProject?: ProjectDto;
  isLoading: boolean;
  isSubmitting: boolean;
  saved: boolean;
  loadProjectSub?: Subscription;
  applyPricingKind(kind: 'REGIE' | 'FORFAIT' | null): void;
  reloadProject(): void;
}

/** Loads an existing opportunity into the form and redirects gracefully on 404/error. */
export function loadProjectForEdit(host: ProjectFormLoadAndSaveHost): void {
  if (!host.projectId) {
    return;
  }
  host.isLoading = true;
  host.loadProjectSub?.unsubscribe();
  host.loadProjectSub = host.projectService.getById(host.projectId)
    .pipe(takeUntil(host.destroy$))
    .subscribe({
      next: (project) => {
        if (project) {
          host.loadedProject = project;
          host.projectForm.patchValue(buildProjectFormPatch(project));
          host.applyPricingKind(project.pricingKind ?? 'REGIE');
        } else {
          host.notificationService.error('errors.projectNotFound');
          void host.router.navigate(['/projects']);
        }
        host.isLoading = false;
      },
      error: (error) => {
        if (error?.status === 401) {
          host.isLoading = false;
          return;
        }
        console.error('Error loading project:', error);
        host.notificationService.error(error?.status === 404 ? 'errors.projectNotFound' : 'errors.loadingProject');
        host.isLoading = false;
        void host.router.navigate(['/projects']);
      }
    });
}

/** Validates and submits the opportunity form (create/update/offer-import + optional recruiter contact). */
export function submitProjectForm(host: ProjectFormLoadAndSaveHost): void {
  if (host.showContactSection && host.contactForm.invalid) {
    host.contactForm.markAllAsTouched();
    return;
  }
  if (!host.projectForm.valid || host.isSubmitting) {
    if (!host.projectForm.valid) {
      host.projectForm.markAllAsTouched();
    }
    return;
  }
  host.isSubmitting = true;
  const { operation, projectData, fromOfferOrPosting } = resolveProjectSaveOperation({
    isEditMode: host.isEditMode,
    projectId: host.projectId,
    freelanceId: host.currentUserId,
    loadedProject: host.loadedProject,
    offerLink: host.offerLink,
    newClientIsFinal: host.newClientIsFinal,
    newMiddlemanName: host.newMiddlemanName,
    newRecordSentinel: host.newRecordSentinel,
    formValue: blankToNull(host.projectForm.value)
  }, host.projectService, host.offerService);

  operation.pipe(
    switchMap(saved => attachOptionalRecruiterContact(
      saved, projectData, host.isEditMode, host.showContactSection,
      host.contactForm, host.contactService, host.notificationService
    )),
    takeUntil(host.destroy$)
  ).subscribe({
    next: (saved) => {
      host.notificationService.success(host.isEditMode ? 'projects.updateSuccess' : 'projects.createSuccess');
      const savedId = saved?.id ?? host.projectId;
      host.saved = true;
      host.backNavigation.leaveForm(savedId ? ['/projects', savedId] : ['/projects'], savedId ? `/projects/${savedId}` : '/projects');
    },
    error: (error: HttpErrorResponse) => {
      handleProjectSaveError(error, { isEditMode: host.isEditMode, fromOfferOrPosting }, host.notificationService, host.destroy$, () => {
        host.projectForm.markAsPristine();
        host.reloadProject();
      });
      host.isSubmitting = false;
    }
  });
}

/** Sets `daysPerYear` to the full French business-day count for the current or upcoming year. */
export function applyMaxWorkableDays(projectForm: FormGroup, now = new Date()): void {
  const year = now.getMonth() >= 10 ? now.getFullYear() + 1 : now.getFullYear();
  projectForm.get('daysPerYear')?.setValue(countFrenchBusinessDays(year));
}
