import { DestroyRef } from '@angular/core';
import { HttpErrorResponse } from '@angular/common/http';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormBuilder, FormControl, FormGroup, Validators } from '@angular/forms';
import {
  CompanyReview,
  CompanyReviewDraft,
  CompanyReviews,
  ReviewSort,
  ReviewTrack
} from '../../../models';
import { NetworkReviewService } from '../../../services/network-review/network-review.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';

const NUDGE_DISMISS_PREFIX = 'indezy.reviewNudge.dismissed.';

export type ClientReviewForm = FormGroup<{
  paymentRating: FormControl<number | null>;
  processRating: FormControl<number | null>;
  rateRating: FormControl<number | null>;
  wouldWorkAgain: FormControl<boolean | null>;
  communicationRating: FormControl<number | null>;
  technicalRelevanceRating: FormControl<number | null>;
  engineeringCultureRating: FormControl<number | null>;
  techStackAutonomyRating: FormControl<number | null>;
  remoteRealityRating: FormControl<number | null>;
  renewalFriendlinessRating: FormControl<number | null>;
  marginTransparencyRating: FormControl<number | null>;
  adminSmoothnessRating: FormControl<number | null>;
  accountManagerRating: FormControl<number | null>;
  contractFairnessRating: FormControl<number | null>;
  text: FormControl<string | null>;
  pros: FormControl<string | null>;
  cons: FormControl<string | null>;
  advice: FormControl<string | null>;
  missionYear: FormControl<number | null>;
  missionQuarter: FormControl<number | null>;
  pricingKind: FormControl<string | null>;
  workMode: FormControl<string | null>;
  tjmBracket: FormControl<string | null>;
}>;

export function createClientReviewForm(fb: FormBuilder): ClientReviewForm {
  return fb.group({
    paymentRating: [null as number | null],
    processRating: [null as number | null, Validators.required],
    rateRating: [null as number | null, Validators.required],
    wouldWorkAgain: [null as boolean | null],
    communicationRating: [null as number | null],
    technicalRelevanceRating: [null as number | null],
    engineeringCultureRating: [null as number | null],
    techStackAutonomyRating: [null as number | null],
    remoteRealityRating: [null as number | null],
    renewalFriendlinessRating: [null as number | null],
    marginTransparencyRating: [null as number | null],
    adminSmoothnessRating: [null as number | null],
    accountManagerRating: [null as number | null],
    contractFairnessRating: [null as number | null],
    text: ['', [Validators.required, Validators.minLength(20), Validators.maxLength(2000)]],
    pros: ['', [Validators.maxLength(1000)]],
    cons: ['', [Validators.maxLength(1000)]],
    advice: ['', [Validators.maxLength(1000)]],
    missionYear: [null as number | null],
    missionQuarter: [null as number | null],
    pricingKind: ['' as string | null],
    workMode: ['' as string | null],
    tjmBracket: ['' as string | null]
  });
}

export interface ClientReviewsActionHost {
  readonly clientId: number;
  readonly company?: CompanyReviews | null;
  readonly writingTrack: ReviewTrack;
  readonly trackFilter: ReviewTrack | null;
  readonly verifiedOnly: boolean;
  readonly sort: ReviewSort;
  readonly form: ClientReviewForm;
  readonly removingTracks: Set<ReviewTrack>;
  saving: boolean;
  writing: boolean;
  polishing: boolean;
  votingReviewId: number | null;
  show(company: CompanyReviews): void;
  loadCompany(): void;
  heldFor(reasons: string[]): string;
  buildDraft(value: ReturnType<ClientReviewForm['getRawValue']>): CompanyReviewDraft;
}

export function isReviewNudgeDismissed(clientId: number, track: ReviewTrack): boolean {
  try {
    return localStorage.getItem(`${NUDGE_DISMISS_PREFIX}${clientId}.${track}`) === '1';
  } catch {
    return false;
  }
}

export function dismissReviewNudge(clientId: number, track: ReviewTrack): void {
  try {
    localStorage.setItem(`${NUDGE_DISMISS_PREFIX}${clientId}.${track}`, '1');
  } catch {
    // Storage unavailable (private mode).
  }
}

export function getActiveNudgeTrack(company: CompanyReviews | null, writing: boolean, clientId: number): ReviewTrack | null {
  if (!company || writing) {
    return null;
  }
  if (company.canReview && !company.mine && !isReviewNudgeDismissed(clientId, 'MISSION')) {
    return 'MISSION';
  }
  if (company.canReviewInterview && !company.mineInterview && !isReviewNudgeDismissed(clientId, 'INTERVIEW')) {
    return 'INTERVIEW';
  }
  return null;
}

export function runSaveClientReview(
  host: ClientReviewsActionHost,
  reviewService: NetworkReviewService,
  notifications: NotificationService,
  destroyRef: DestroyRef
): void {
  const value = host.form.getRawValue();
  const missingTrackRatings = host.writingTrack === 'MISSION'
    ? value.paymentRating === null
    : (value.communicationRating === null || value.technicalRelevanceRating === null);
  if (host.form.invalid || missingTrackRatings || host.saving) {
    host.form.markAllAsTouched();
    return;
  }
  const draft = host.buildDraft(value);
  host.saving = true;
  reviewService.write(host.clientId, draft).pipe(takeUntilDestroyed(destroyRef)).subscribe({
    next: company => {
      host.saving = false;
      host.writing = false;
      host.show(company);
      const savedMine = host.writingTrack === 'INTERVIEW' ? company.mineInterview : company.mine;
      notifications.success(savedMine?.status === 'HELD' ? 'clients.reviews.held' : 'clients.reviews.published');
      if (host.trackFilter !== null || host.verifiedOnly || host.sort !== 'NEWEST') {
        host.loadCompany();
      }
    },
    error: (error: HttpErrorResponse) => {
      host.saving = false;
      if (error.status === 409) {
        host.writing = false;
        notifications.error('errors.recordChangedMeanwhile');
        host.loadCompany();
        return;
      }
      notifications.error('clients.reviews.saveError');
    }
  });
}

export function runRemoveClientReview(
  host: ClientReviewsActionHost,
  confirm: ConfirmDialogService,
  reviewService: NetworkReviewService,
  notifications: NotificationService,
  destroyRef: DestroyRef,
  track: ReviewTrack
): void {
  if (host.removingTracks.has(track)) {
    return;
  }
  confirm.confirm({ messageKey: 'clients.reviews.deleteConfirm', confirmKey: 'common.delete', danger: true })
    .pipe(takeUntilDestroyed(destroyRef))
    .subscribe(confirmed => {
      if (!confirmed || host.removingTracks.has(track)) {
        return;
      }
      host.removingTracks.add(track);
      const mine = track === 'INTERVIEW' ? host.company?.mineInterview : host.company?.mine;
      const version = mine?.version;
      const req$ = track === 'INTERVIEW'
        ? (version !== undefined ? reviewService.delete(host.clientId, 'INTERVIEW', version) : reviewService.delete(host.clientId, 'INTERVIEW'))
        : (version !== undefined ? reviewService.delete(host.clientId, undefined, version) : reviewService.delete(host.clientId));
      req$.pipe(takeUntilDestroyed(destroyRef)).subscribe({
        next: () => {
          host.removingTracks.delete(track);
          notifications.success('clients.reviews.deleted');
          host.loadCompany();
        },
        error: (error: unknown) => {
          host.removingTracks.delete(track);
          if (error instanceof HttpErrorResponse && error.status === 409) {
            notifications.error('errors.recordChangedMeanwhile');
            host.loadCompany();
            return;
          }
          notifications.error('common.deleteError');
        }
      });
    });
}

export function runToggleReviewHelpful(
  host: ClientReviewsActionHost,
  reviewService: NetworkReviewService,
  notifications: NotificationService,
  destroyRef: DestroyRef,
  review: CompanyReview
): void {
  if (review.mine || host.votingReviewId === review.id) {
    return;
  }
  host.votingReviewId = review.id;
  reviewService.toggleHelpful(review.id).pipe(takeUntilDestroyed(destroyRef)).subscribe({
    next: result => {
      review.helpfulCount = result.helpfulCount;
      review.helpfulVotedByMe = result.votedByMe;
      host.votingReviewId = null;
    },
    error: () => {
      host.votingReviewId = null;
      notifications.error('clients.reviews.voteError');
    }
  });
}

export function runPolishClientReview(
  host: ClientReviewsActionHost,
  reviewService: NetworkReviewService,
  notifications: NotificationService,
  destroyRef: DestroyRef
): void {
  const rawText = (host.form.controls.text.value ?? '').trim();
  if (!rawText || host.polishing) {
    return;
  }
  host.polishing = true;
  reviewService.polish(host.clientId, {
    text: rawText,
    pros: host.form.controls.pros.value?.trim() || null,
    cons: host.form.controls.cons.value?.trim() || null,
    advice: host.form.controls.advice.value?.trim() || null
  }).pipe(takeUntilDestroyed(destroyRef)).subscribe({
    next: res => {
      host.form.patchValue({
        text: res.text,
        pros: res.pros ?? '',
        cons: res.cons ?? '',
        advice: res.advice ?? ''
      });
      host.polishing = false;
      if (res.detectedReasons?.length) {
        notifications.success('clients.reviews.polishedWithReasons', undefined, {
          reasons: host.heldFor(res.detectedReasons)
        });
      } else {
        notifications.success('clients.reviews.polished');
      }
    },
    error: () => {
      host.polishing = false;
      notifications.error('clients.reviews.polishError');
    }
  });
}
