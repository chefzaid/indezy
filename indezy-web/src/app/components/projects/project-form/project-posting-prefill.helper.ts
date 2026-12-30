import { OfferLink, PostingImport, ProjectDto, ProjectStatus } from '../../../models';
import { fromIsoDate } from '../../../shared/locale/app-locale';

/** Pure helpers for prefilling {@link ProjectFormComponent} from loaded projects, offers, and extension-captured postings. */
export interface OfferLinkPrefill {
  newClientName?: string;
  newClientIsFinal?: boolean;
  newMiddlemanName?: string;
  newSourceName?: string;
  patch: Record<string, unknown>;
  pricingKind: 'REGIE' | 'FORFAIT';
}

/** Maps a loaded `ProjectDto` into the patch object expected by `ProjectFormComponent.projectForm`. */
export function buildProjectFormPatch(project: ProjectDto): Record<string, unknown> {
  return {
    role: project.role,
    description: project.description,
    techStack: project.techStack,
    pricingKind: project.pricingKind ?? 'REGIE',
    fixedBudget: project.fixedBudget ?? '',
    dailyRate: project.dailyRate,
    clientDailyRate: project.clientDailyRate,
    askedDailyRate: project.askedDailyRate,
    offeredDailyRate: project.offeredDailyRate,
    workMode: project.workMode,
    remoteDaysPerMonth: project.remoteDaysPerMonth,
    onsiteDaysPerMonth: project.onsiteDaysPerMonth,
    advantages: project.advantages,
    startDate: fromIsoDate(project.startDate),
    durationInMonths: project.durationInMonths,
    orderRenewalInMonths: project.orderRenewalInMonths,
    nonSolicitationMonths: project.nonSolicitationMonths ?? '',
    workAddress: project.workAddress ?? '',
    daysPerYear: project.daysPerYear,
    link: project.link,
    personalRating: project.personalRating,
    notes: project.notes,
    isFavorite: project.isFavorite ?? false,
    status: project.status ?? ProjectStatus.CONTACT,
    lostReason: project.lostReason ?? null,
    clientId: project.clientId ?? null,
    middlemanId: project.middlemanId ?? null,
    sourceId: project.sourceId ?? null,
    seasonId: project.seasonId ?? null
  };
}

/** Computes the form patch and pending-record names when prefilling from an offer link or AI-parsed posting. */
export function buildOfferLinkPrefill(
  link: OfferLink,
  opts: {
    existingDescription: string;
    existingLink: string;
    initialLink: string | null;
    capturedPosting: string | null;
    newRecordSentinel: number;
  }
): OfferLinkPrefill | null {
  const draft = link.draft;
  if (!draft || (!link.offer && link.status !== 'POSTING')) {
    return null;
  }
  const project = draft.project;
  const scrapedDescription = project.description?.trim() ?? '';
  const preservedDescription = scrapedDescription &&
    (scrapedDescription.length >= 120 || !opts.capturedPosting || opts.capturedPosting.length <= scrapedDescription.length)
    ? scrapedDescription
    : (opts.capturedPosting || scrapedDescription || opts.existingDescription);

  const pricingKind = (project.pricingKind ?? 'REGIE') as 'REGIE' | 'FORFAIT';
  return {
    newClientName: project.clientId ? undefined : draft.clientName,
    newClientIsFinal: project.clientId ? undefined : draft.clientIsFinal,
    newMiddlemanName: project.middlemanId ? undefined : draft.middlemanName,
    newSourceName: project.sourceId ? undefined : draft.sourceName,
    pricingKind,
    patch: {
      role: project.role,
      description: preservedDescription,
      techStack: project.techStack ?? '',
      pricingKind,
      fixedBudget: project.fixedBudget ?? '',
      dailyRate: project.dailyRate,
      workMode: project.workMode ?? '',
      remoteDaysPerMonth: project.remoteDaysPerMonth ?? '',
      workAddress: project.workAddress ?? '',
      startDate: fromIsoDate(project.startDate),
      durationInMonths: project.durationInMonths ?? '',
      link: project.link || opts.existingLink || opts.initialLink || '',
      clientId: project.clientId ?? opts.newRecordSentinel,
      ...(project.middlemanId || draft.middlemanName ? { middlemanId: project.middlemanId ?? opts.newRecordSentinel } : {}),
      sourceId: project.sourceId ?? opts.newRecordSentinel
    }
  };
}

/** Parses `#posting=...` from a URL fragment (with legacy `?posting=` fallback). */
export function parseCapturedPosting(fragment: string | null, queryPosting: string | null): { text: string | null; fromFragment: boolean } {
  let raw: string | null = null;
  let fromFragment = false;
  if (fragment) {
    const params = new URLSearchParams(fragment);
    raw = params.get('posting');
    if (raw !== null) {
      fromFragment = true;
    }
  }
  if (!raw) {
    raw = queryPosting;
  }
  const trimmedText = raw?.trim() ?? '';
  return { text: trimmedText || null, fromFragment };
}

/** Builds the `PostingImport` payload when importing an external job posting alongside new client/source names. */
export function buildPostingImportPayload(
  fromPosting: NonNullable<OfferLink['draft']>,
  projectData: ProjectDto,
  opts: { newClientIsFinal?: boolean; newMiddlemanName?: string }
): PostingImport {
  return {
    project: projectData,
    clientName: fromPosting.clientName,
    ...(opts.newClientIsFinal !== undefined ? { clientIsFinal: opts.newClientIsFinal } : {}),
    ...(opts.newMiddlemanName && !projectData.middlemanId ? { middlemanName: opts.newMiddlemanName } : {}),
    sourceName: fromPosting.sourceName,
    sourceLink: fromPosting.sourceLink
  };
}
