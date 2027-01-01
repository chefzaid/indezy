import { FormGroup } from '@angular/forms';
import { Observable, catchError, of, switchMap } from 'rxjs';
import { ClientDto, OfferLink, ProjectDto, SourceDto } from '../../../models';
import { ContactService } from '../../../services/contact/contact.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { OfferService } from '../../../services/offer/offer.service';
import { ProjectService } from '../../../services/project/project.service';
import { blankToNull } from '../../../shared/utils/form-payload';
import { buildProjectPayload } from './project-form.util';
import { buildPostingImportPayload } from './project-posting-prefill.helper';

export interface ProjectSubmitContext {
  readonly isEditMode: boolean;
  readonly projectId?: number;
  readonly freelanceId?: number;
  readonly loadedProject?: ProjectDto;
  readonly offerLink?: OfferLink;
  readonly newClientIsFinal?: boolean;
  readonly newMiddlemanName?: string;
  readonly newRecordSentinel: number;
  readonly formValue: Record<string, unknown>;
}

export function partitionReferenceEntities(
  clients: ClientDto[],
  sources: SourceDto[]
): { clients: ClientDto[]; intermediaries: ClientDto[]; sources: SourceDto[] } {
  const byName = (a: ClientDto, b: ClientDto): number => a.companyName.localeCompare(b.companyName);
  return {
    clients: clients.filter(client => client.isFinal !== false).sort(byName),
    intermediaries: clients.filter(client => client.isFinal === false).sort(byName),
    sources: [...sources].sort((a, b) => a.name.localeCompare(b.name))
  };
}

export function resolveProjectSaveOperation(
  ctx: ProjectSubmitContext,
  projectService: ProjectService,
  offerService: OfferService
): { operation: Observable<ProjectDto>; projectData: ProjectDto; fromOfferOrPosting: boolean } {
  const linked = ctx.isEditMode ? undefined : ctx.offerLink;
  const fromOffer = linked?.offer;
  const fromPosting = linked?.status === 'POSTING' ? linked.draft : undefined;
  const fromOfferOrPosting = Boolean(fromOffer || fromPosting);
  const projectData = buildProjectPayload(ctx.formValue, {
    loadedProject: ctx.loadedProject,
    freelanceId: ctx.freelanceId,
    isEditMode: ctx.isEditMode,
    fromOfferOrPosting,
    newRecordSentinel: ctx.newRecordSentinel
  });
  const postingPayload = fromPosting
    ? buildPostingImportPayload(fromPosting, projectData, {
      newClientIsFinal: ctx.newClientIsFinal,
      newMiddlemanName: ctx.newMiddlemanName
    })
    : undefined;
  const operation = ctx.isEditMode
    ? projectService.update(ctx.projectId!, projectData)
    : fromOffer
      ? offerService.importOffer(fromOffer.id, projectData)
      : postingPayload
        ? offerService.importPosting(postingPayload)
        : projectService.create(projectData);
  return { operation, projectData, fromOfferOrPosting };
}

export function attachOptionalRecruiterContact(
  saved: ProjectDto,
  projectData: ProjectDto,
  isEditMode: boolean,
  showContactSection: boolean,
  contactForm: FormGroup,
  contactService: ContactService | null,
  notificationService: NotificationService
): Observable<ProjectDto> {
  const contactFirstName = (contactForm.get('firstName')?.value as string | null | undefined)?.trim();
  const targetClientId = saved?.middlemanId ?? saved?.clientId ?? projectData.middlemanId ?? projectData.clientId;
  if (!isEditMode && showContactSection && contactService && contactFirstName && contactForm.valid && targetClientId && targetClientId > 0) {
    const c = blankToNull(contactForm.value);
    return contactService.create({
      firstName: contactFirstName,
      lastName: c.lastName ?? undefined,
      email: c.email ?? undefined,
      phone: c.phone ?? undefined,
      jobTitle: c.jobTitle ?? undefined,
      clientId: targetClientId
    }).pipe(
      catchError((err) => {
        console.error('Error creating recruiter contact:', err);
        notificationService.error('projects.form.contactCreateError');
        return of(null);
      }),
      switchMap(() => of(saved))
    );
  }
  return of(saved);
}

export function parsePositiveIntParam(raw: string | null): number | null {
  if (!raw) {
    return null;
  }
  const num = +raw;
  return Number.isInteger(num) && num > 0 ? num : null;
}
