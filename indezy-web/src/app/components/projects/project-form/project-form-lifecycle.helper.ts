import { HttpErrorResponse } from '@angular/common/http';
import { FormGroup } from '@angular/forms';
import { ParamMap } from '@angular/router';
import { Observable, Subject, forkJoin, takeUntil } from 'rxjs';
import { ClientDto, ProjectStatus, SourceDto } from '../../../models';
import { Season } from '../../../models/season.models';
import { ClientService } from '../../../services/client/client.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { SeasonService } from '../../../services/season/season.service';
import { SourceService } from '../../../services/source/source.service';
import { parsePositiveIntParam, partitionReferenceEntities } from './project-form-submission.helper';

export function bindProjectFormReactivity(
  projectForm: FormGroup,
  destroy$: Observable<unknown>,
  handlers: {
    onStatus: (status: ProjectStatus) => void;
    onPricingKind: (kind: 'REGIE' | 'FORFAIT' | null) => void;
    onWorkMode: (mode: string | null) => void;
  }
): void {
  projectForm.get('status')?.valueChanges
    .pipe(takeUntil(destroy$))
    .subscribe(status => handlers.onStatus(status));
  projectForm.get('pricingKind')?.valueChanges
    .pipe(takeUntil(destroy$))
    .subscribe(kind => handlers.onPricingKind(kind));
  projectForm.get('workMode')?.valueChanges
    .pipe(takeUntil(destroy$))
    .subscribe(mode => handlers.onWorkMode(mode));
  projectForm.get('middlemanId')?.valueChanges
    .pipe(takeUntil(destroy$))
    .subscribe(middlemanId => {
      if (!middlemanId) {
        projectForm.get('nonSolicitationMonths')?.setValue('', { emitEvent: false });
      }
    });
}

export function applyInitialProjectQueryParams(
  queryParamMap: ParamMap,
  projectForm: FormGroup,
  statusOptions: readonly ProjectStatus[],
  isEditMode: boolean
): void {
  const requestedStatus = queryParamMap.get('status');
  if (requestedStatus && statusOptions.includes(requestedStatus as ProjectStatus)) {
    projectForm.patchValue({ status: requestedStatus });
  }
  if (!isEditMode) {
    const clientId = parsePositiveIntParam(queryParamMap.get('clientId'));
    if (clientId) {
      projectForm.patchValue({ clientId });
    }
    const middlemanId = parsePositiveIntParam(queryParamMap.get('middlemanId'));
    if (middlemanId) {
      projectForm.patchValue({ middlemanId });
    }
  }
}

export function loadProjectReferenceEntities(
  freelanceId: number | undefined,
  services: {
    clientService: ClientService;
    sourceService: SourceService;
    seasonService: SeasonService;
    notificationService: NotificationService;
  },
  destroy$: Subject<void>,
  onLoaded: (result: { clients: ClientDto[]; intermediaries: ClientDto[]; sources: SourceDto[]; seasons: Season[] }) => void
): void {
  if (!freelanceId) {
    return;
  }
  forkJoin({
    clients: services.clientService.getByFreelanceId(freelanceId),
    sources: services.sourceService.getByFreelanceId(freelanceId),
    seasons: services.seasonService.getByFreelanceId(freelanceId)
  })
    .pipe(takeUntil(destroy$))
    .subscribe({
      next: ({ clients, sources, seasons }) => {
        const partitioned = partitionReferenceEntities(clients, sources);
        onLoaded({ ...partitioned, seasons });
      },
      error: (error) => {
        console.error('Error loading clients and sources:', error);
        services.notificationService.error('errors.loadingClients');
      }
    });
}

export function handleProjectSaveError(
  error: HttpErrorResponse,
  options: { isEditMode: boolean; fromOfferOrPosting: boolean },
  notificationService: NotificationService,
  destroy$: Observable<unknown>,
  onReload: () => void
): void {
  console.error('Error saving project:', error);
  const inPipeline = options.fromOfferOrPosting && error?.status === 409;
  if (options.isEditMode && error?.status === 409) {
    notificationService.errorWithAction('errors.projectChangedMeanwhile', 'common.reload', 8000)
      .pipe(takeUntil(destroy$))
      .subscribe(() => onReload());
  } else {
    notificationService.error(inPipeline ? 'projects.offerLink.alreadyInPipeline'
      : options.isEditMode ? 'errors.updatingProject' : 'errors.creatingProject');
  }
}
