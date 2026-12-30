import { CompanyReviewDraft, MyCompanyReview, ReviewProcessTag, ReviewTrack } from '../../../models';

export interface ReviewFormRawValue {
  paymentRating: number | null;
  processRating: number | null;
  rateRating: number | null;
  wouldWorkAgain: boolean | null;
  communicationRating: number | null;
  technicalRelevanceRating: number | null;
  engineeringCultureRating: number | null;
  techStackAutonomyRating: number | null;
  remoteRealityRating: number | null;
  renewalFriendlinessRating: number | null;
  marginTransparencyRating: number | null;
  adminSmoothnessRating: number | null;
  accountManagerRating: number | null;
  contractFairnessRating: number | null;
  text: string | null;
  pros: string | null;
  cons: string | null;
  advice: string | null;
  missionYear: number | null;
  missionQuarter: number | null;
  pricingKind: string | null;
  workMode: string | null;
  tjmBracket: string | null;
}

/** Whether a saved review uses any of the optional Client/ESN extra mission axes. */
export function hasExtraReviewAxes(mine: MyCompanyReview | null | undefined): boolean {
  return Boolean(
    mine && (mine.engineeringCultureRating || mine.techStackAutonomyRating || mine.remoteRealityRating ||
      mine.renewalFriendlinessRating || mine.marginTransparencyRating || mine.adminSmoothnessRating ||
      mine.accountManagerRating || mine.contractFairnessRating)
  );
}

/** Maps an existing saved review (or null for a new one) to reactive form reset values. */
export function reviewToFormValues(mine: MyCompanyReview | null | undefined): ReviewFormRawValue {
  return {
    paymentRating: mine?.paymentRating ?? null,
    processRating: mine?.processRating ?? null,
    rateRating: mine?.rateRating ?? null,
    wouldWorkAgain: mine?.wouldWorkAgain ?? null,
    communicationRating: mine?.communicationRating ?? null,
    technicalRelevanceRating: mine?.technicalRelevanceRating ?? null,
    engineeringCultureRating: mine?.engineeringCultureRating ?? null,
    techStackAutonomyRating: mine?.techStackAutonomyRating ?? null,
    remoteRealityRating: mine?.remoteRealityRating ?? null,
    renewalFriendlinessRating: mine?.renewalFriendlinessRating ?? null,
    marginTransparencyRating: mine?.marginTransparencyRating ?? null,
    adminSmoothnessRating: mine?.adminSmoothnessRating ?? null,
    accountManagerRating: mine?.accountManagerRating ?? null,
    contractFairnessRating: mine?.contractFairnessRating ?? null,
    text: mine?.text ?? '',
    pros: mine?.pros ?? '',
    cons: mine?.cons ?? '',
    advice: mine?.advice ?? '',
    missionYear: mine?.missionYear ?? null,
    missionQuarter: mine?.missionQuarter ?? null,
    pricingKind: mine?.pricingKind ?? '',
    workMode: mine?.workMode ?? '',
    tjmBracket: mine?.tjmBracket ?? ''
  };
}

/** Builds the `CompanyReviewDraft` payload from the review form values and track. */
export function buildCompanyReviewDraft(
  value: ReviewFormRawValue,
  writingTrack: ReviewTrack,
  selectedTags: ReadonlySet<ReviewProcessTag>,
  version?: number
): CompanyReviewDraft {
  const clean = (s: string | null | undefined): string | null => {
    const trimmed = s?.trim() ?? '';
    return trimmed.length ? trimmed : null;
  };
  const isSimpleMission = writingTrack === 'MISSION'
    && value.wouldWorkAgain === null
    && value.engineeringCultureRating === null && value.techStackAutonomyRating === null
    && value.remoteRealityRating === null && value.renewalFriendlinessRating === null
    && value.marginTransparencyRating === null && value.adminSmoothnessRating === null
    && value.accountManagerRating === null && value.contractFairnessRating === null
    && !clean(value.pros) && !clean(value.cons) && !clean(value.advice)
    && value.missionYear === null && value.missionQuarter === null
    && !clean(value.pricingKind) && !clean(value.workMode) && !clean(value.tjmBracket);

  if (isSimpleMission) {
    return {
      paymentRating: value.paymentRating!,
      processRating: value.processRating!,
      rateRating: value.rateRating!,
      text: value.text!.trim(),
      ...(version !== undefined ? { version } : {})
    };
  }

  const base: CompanyReviewDraft = {
    track: writingTrack,
    paymentRating: writingTrack === 'MISSION' ? value.paymentRating : null,
    processRating: value.processRating!,
    rateRating: value.rateRating!,
    text: value.text!.trim(),
    pros: clean(value.pros),
    cons: clean(value.cons),
    advice: clean(value.advice),
    missionYear: value.missionYear,
    missionQuarter: value.missionQuarter,
    pricingKind: clean(value.pricingKind),
    workMode: clean(value.workMode),
    ...(version !== undefined ? { version } : {})
  };
  if (writingTrack === 'MISSION') {
    base.wouldWorkAgain = value.wouldWorkAgain;
    base.engineeringCultureRating = value.engineeringCultureRating;
    base.techStackAutonomyRating = value.techStackAutonomyRating;
    base.remoteRealityRating = value.remoteRealityRating;
    base.renewalFriendlinessRating = value.renewalFriendlinessRating;
    base.marginTransparencyRating = value.marginTransparencyRating;
    base.adminSmoothnessRating = value.adminSmoothnessRating;
    base.accountManagerRating = value.accountManagerRating;
    base.contractFairnessRating = value.contractFairnessRating;
    base.tjmBracket = clean(value.tjmBracket);
  } else {
    base.communicationRating = value.communicationRating;
    base.technicalRelevanceRating = value.technicalRelevanceRating;
    base.processTags = Array.from(selectedTags);
  }
  return base;
}
