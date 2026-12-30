import { AiPosting, ClientDto, OfferLink, ProjectDto } from '../../../models';
import { isRefusedStatus } from '../../../models/project.models';
import { toIsoDate } from '../../../shared/locale/app-locale';

/** Builds the `ProjectDto` payload for create/update/import from the form's sanitized values. */
export function buildProjectPayload(
  // eslint-disable-next-line @typescript-eslint/no-explicit-any
  formValue: Record<string, any>,
  opts: {
    loadedProject?: ProjectDto;
    freelanceId?: number;
    isEditMode: boolean;
    fromOfferOrPosting: boolean;
    newRecordSentinel: number;
  }
): ProjectDto {
  const projectData: ProjectDto = {
    ...(opts.loadedProject ?? {}),
    ...formValue,
    pricingKind: formValue['pricingKind'] ?? 'REGIE',
    dailyRate: formValue['pricingKind'] === 'FORFAIT' ? (formValue['dailyRate'] ?? 0) : formValue['dailyRate'],
    fixedBudget: formValue['pricingKind'] === 'FORFAIT' ? formValue['fixedBudget'] : null,
    // Who refused is the status: abandoned by the recruiter, withdrawn by the freelance.
    refusedBy: undefined,
    lostReason: isRefusedStatus(formValue['status']) ? formValue['lostReason'] ?? undefined : undefined,
    freelanceId: opts.loadedProject?.freelanceId ?? opts.freelanceId,
    startDate: toIsoDate(formValue['startDate']),
    noSeason: !opts.isEditMode && (formValue['seasonId'] === null || formValue['seasonId'] === undefined) ? true : undefined
  } as ProjectDto;
  if (opts.fromOfferOrPosting) {
    // Unset, the server takes the offer's publisher and site, created when missing.
    projectData.clientId = projectData.clientId === opts.newRecordSentinel ? undefined : projectData.clientId;
    projectData.middlemanId = projectData.middlemanId === opts.newRecordSentinel ? undefined : projectData.middlemanId;
    projectData.sourceId = projectData.sourceId === opts.newRecordSentinel ? undefined : projectData.sourceId;
  }
  return projectData;
}

/** Projects an AI-parsed job posting into an `OfferLink` draft matched against workspace clients & ESNs. */
export function buildPostingOfferLink(
  posting: AiPosting,
  text: string,
  clients: ClientDto[],
  intermediaries: ClientDto[],
  labels: { unknownCompany: string; site: string; sourceName: string }
): OfferLink {
  const trimName = (v: string | null | undefined): string | undefined => {
    const cleaned = v?.trim();
    return cleaned ? cleaned.slice(0, 200) : undefined;
  };
  const matchClient = (list: ClientDto[], name: string | undefined): ClientDto | undefined => {
    if (!name) {
      return undefined;
    }
    const lower = name.toLowerCase();
    return list.find(c => c.companyName.trim().toLowerCase() === lower);
  };

  const company = trimName(posting.company);
  const endClient = trimName(posting.endClient);
  const hasBoth = Boolean(posting.companyIsIntermediary && endClient && company && endClient.toLowerCase() !== company.toLowerCase());

  const clientName = (posting.companyIsIntermediary ? endClient : undefined) ?? company ?? endClient ?? labels.unknownCompany;
  const clientIsFinal = hasBoth ? true : (posting.companyIsIntermediary ? false : (company ? true : undefined));
  const matchedClient = matchClient(clientIsFinal === false ? intermediaries : clients, clientName)
    ?? matchClient([...clients, ...intermediaries], clientName);

  const middlemanName = hasBoth ? company : undefined;
  const matchedMiddleman = matchClient(intermediaries, middlemanName);

  const summary = posting.summary?.trim();
  const description = summary && !text.includes(summary) ? `${summary}\n\n${text}` : text;

  const project = {
    role: posting.role ?? '', description, techStack: posting.techStack.join(', '), dailyRate: posting.dailyRate ?? undefined,
    pricingKind: posting.pricingKind ?? undefined, fixedBudget: posting.fixedBudget ?? undefined,
    workMode: posting.workMode ?? undefined, remoteDaysPerMonth: posting.remoteDaysPerMonth ?? undefined,
    workAddress: posting.place ?? undefined, startDate: posting.startDate ?? undefined, durationInMonths: posting.durationInMonths ?? undefined,
    clientId: matchedClient?.id,
    middlemanId: matchedMiddleman?.id
  } as ProjectDto;

  return {
    status: 'POSTING',
    siteName: labels.site,
    draft: {
      project,
      clientName,
      ...(clientIsFinal !== undefined ? { clientIsFinal } : {}),
      ...(middlemanName && !matchedMiddleman ? { middlemanName } : {}),
      sourceName: labels.sourceName
    }
  };
}
