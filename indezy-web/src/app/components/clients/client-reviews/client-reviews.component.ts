import { ChangeDetectionStrategy, Component, DestroyRef, Input, OnChanges, inject } from '@angular/core';
import { DatePipe, DecimalPipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { Subscription } from 'rxjs';
import { MatButtonModule } from '@angular/material/button';
import { MatButtonToggleModule } from '@angular/material/button-toggle';
import { MatCardModule } from '@angular/material/card';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatDialog } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { MatTooltipModule } from '@angular/material/tooltip';
import { TranslateModule, TranslateService } from '@ngx-translate/core';

import {
  CompanyReview,
  CompanyReviewDraft,
  CompanyReviews,
  MyCompanyReview,
  ReviewProcessTag,
  ReviewSort,
  ReviewTrack
} from '../../../models';
import { CapabilitiesService } from '../../../services/admin/capabilities.service';
import { NetworkReviewService } from '../../../services/network-review/network-review.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { ReportDialogComponent } from '../../network/report-dialog/report-dialog.component';
import { countKey } from '../../../shared/utils/count-key';

export type ReviewRating =
  | 'paymentRating'
  | 'processRating'
  | 'rateRating'
  | 'communicationRating'
  | 'technicalRelevanceRating'
  | 'engineeringCultureRating'
  | 'techStackAutonomyRating'
  | 'remoteRealityRating'
  | 'renewalFriendlinessRating'
  | 'marginTransparencyRating'
  | 'adminSmoothnessRating'
  | 'accountManagerRating'
  | 'contractFairnessRating';

export const PROCESS_TAGS: ReviewProcessTag[] = [
  'FAST_AND_RESPECTFUL',
  'CLEAR_TECHNICAL_FIT',
  'GHOSTING',
  'RATE_BAIT_AND_SWITCH',
  'PHANTOM_MISSION',
  'EXCESSIVE_STEPS'
];

export const TJM_BRACKETS = ['<450', '450-550', '550-650', '650-750', '750-850', '850-1000', '1000+'];

/**
 * What the network's members say of a client or an ESN, split cleanly into Mission Reviews and Interview Reviews,
 * with differentiated Client/ESN axes, verification badges, helpful votes, 12-month trend, k-anonymous TJM brackets,
 * structured Pros/Cons/Advice, and dismissible review nudges.
 */
@Component({
  selector: 'app-client-reviews',
  imports: [
    DatePipe,
    DecimalPipe,
    ReactiveFormsModule,
    RouterLink,
    MatButtonModule,
    MatButtonToggleModule,
    MatCardModule,
    MatCheckboxModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    MatSelectModule,
    MatTooltipModule,
    TranslateModule
  ],
  templateUrl: './client-reviews.component.html',
  styleUrls: ['./client-reviews.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class ClientReviewsComponent implements OnChanges {
  /** The translation key for a count: its singular for one ({@link countKey}). */
  readonly countKey = countKey;
  private static readonly NUDGE_DISMISS_PREFIX = 'indezy.reviewNudge.dismissed.';

  @Input({ required: true }) clientId!: number;

  private readonly reviewService = inject(NetworkReviewService);
  private readonly capabilities = inject(CapabilitiesService);
  private readonly notifications = inject(NotificationService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly dialog = inject(MatDialog);
  private readonly fb = inject(FormBuilder);
  private readonly translate = inject(TranslateService);
  private readonly destroyRef = inject(DestroyRef);
  private loadSub?: Subscription;

  readonly ratings: ReviewRating[] = ['paymentRating', 'processRating', 'rateRating'];
  readonly interviewRatings: ReviewRating[] = [
    'processRating',
    'communicationRating',
    'rateRating',
    'technicalRelevanceRating'
  ];
  readonly clientExtraRatings: ReviewRating[] = [
    'engineeringCultureRating',
    'techStackAutonomyRating',
    'remoteRealityRating',
    'renewalFriendlinessRating'
  ];
  readonly esnExtraRatings: ReviewRating[] = [
    'marginTransparencyRating',
    'adminSmoothnessRating',
    'accountManagerRating',
    'contractFairnessRating'
  ];
  readonly processTags = PROCESS_TAGS;
  readonly tjmBrackets = TJM_BRACKETS;
  readonly scale = [1, 2, 3, 4, 5];
  readonly sortOptions: ReviewSort[] = ['NEWEST', 'HELPFUL', 'HIGHEST', 'LOWEST'];
  readonly quarters = [1, 2, 3, 4];
  readonly years = Array.from({ length: 6 }, (_, i) => new Date().getFullYear() + 1 - i);

  company: CompanyReviews | null = null;
  /** The reader is not a member of the network: it asks them to join. */
  notMember = false;
  writing = false;
  writingTrack: ReviewTrack = 'MISSION';
  showExtraAxes = false;

  /** Active view filters & sorting. */
  trackFilter: ReviewTrack | null = null;
  verifiedOnly = false;
  sort: ReviewSort = 'NEWEST';

  /** The record the form was opened for. */
  private shownId?: number;
  saving = false;
  polishing = false;
  votingReviewId: number | null = null;
  selectedTags = new Set<ReviewProcessTag>();

  readonly form = this.fb.group({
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

  get enabled(): boolean {
    return this.capabilities.snapshot().features.SOCIAL_NETWORK === true;
  }

  get extraMissionRatings(): ReviewRating[] {
    return this.company?.kind === 'ESN' ? this.esnExtraRatings : this.clientExtraRatings;
  }

  get activeNudgeTrack(): ReviewTrack | null {
    if (!this.company || this.writing) {
      return null;
    }
    if (this.company.canReview && !this.company.mine && !this.isNudgeDismissed('MISSION')) {
      return 'MISSION';
    }
    if (this.company.canReviewInterview && !this.company.mineInterview && !this.isNudgeDismissed('INTERVIEW')) {
      return 'INTERVIEW';
    }
    return null;
  }

  get interviewTagEntries(): { tag: ReviewProcessTag; count: number }[] {
    const counts = this.company?.interviewAverages?.tagCounts;
    if (!counts) {
      return [];
    }
    return this.processTags
      .map(tag => ({ tag, count: counts[tag] ?? 0 }))
      .filter(entry => entry.count > 0);
  }

  ngOnChanges(): void {
    // Another record shown (the page reused for it): what was being written belonged to the one before.
    if (this.shownId !== undefined && this.clientId !== this.shownId) {
      this.writing = false;
      this.trackFilter = null;
      this.verifiedOnly = false;
      this.sort = 'NEWEST';
    }
    this.shownId = this.clientId;
    if (!this.enabled) {
      return;
    }
    this.loadCompany();
  }

  loadCompany(): void {
    const hasCustomQuery = this.trackFilter !== null || this.verifiedOnly || this.sort !== 'NEWEST';
    const request$ = hasCustomQuery
      ? this.reviewService.company(this.clientId, {
          track: this.trackFilter,
          verifiedOnly: this.verifiedOnly,
          sort: this.sort
        })
      : this.reviewService.company(this.clientId);
    this.loadSub?.unsubscribe();
    this.loadSub = request$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: company => this.show(company),
      error: (error: HttpErrorResponse) => this.notMember = error.status === 409
    });
  }

  setTrackFilter(track: ReviewTrack | null): void {
    this.trackFilter = track;
    this.loadCompany();
  }

  toggleVerifiedOnly(checked: boolean): void {
    this.verifiedOnly = checked;
    this.loadCompany();
  }

  setSort(sort: ReviewSort): void {
    this.sort = sort;
    this.loadCompany();
  }

  /** Why one's own review is held, in words, joined: "a link, a phone number". */
  heldFor(reasons: string[]): string {
    return reasons.map(reason => this.translate.instant(`clients.reviews.heldReasons.${reason}`)).join(', ');
  }

  average(key: 'paymentAverage' | 'processAverage' | 'rateAverage'): number | null {
    return this.company?.[key] ?? null;
  }

  isTagNegative(tag: ReviewProcessTag): boolean {
    return tag === 'GHOSTING' || tag === 'RATE_BAIT_AND_SWITCH' || tag === 'PHANTOM_MISSION' || tag === 'EXCESSIVE_STEPS';
  }

  write(track: ReviewTrack = 'MISSION'): void {
    this.writingTrack = track;
    const mine: MyCompanyReview | null | undefined = track === 'INTERVIEW' ? this.company?.mineInterview : this.company?.mine;
    this.selectedTags = new Set(mine?.processTags ?? []);
    this.showExtraAxes = Boolean(
      mine && (mine.engineeringCultureRating || mine.techStackAutonomyRating || mine.remoteRealityRating ||
        mine.renewalFriendlinessRating || mine.marginTransparencyRating || mine.adminSmoothnessRating ||
        mine.accountManagerRating || mine.contractFairnessRating)
    );
    this.form.reset({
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
    });
    this.writing = true;
  }

  setRating(rating: ReviewRating, value: number): void {
    this.form.controls[rating].setValue(value);
  }

  toggleTag(tag: ReviewProcessTag): void {
    if (this.selectedTags.has(tag)) {
      this.selectedTags.delete(tag);
    } else {
      this.selectedTags.add(tag);
    }
  }

  save(): void {
    const value = this.form.getRawValue();
    const missingTrackRatings = this.writingTrack === 'MISSION'
      ? value.paymentRating === null
      : (value.communicationRating === null || value.technicalRelevanceRating === null);
    if (this.form.invalid || missingTrackRatings || this.saving) {
      this.form.markAllAsTouched();
      return;
    }
    const draft = this.buildDraft(value);
    this.saving = true;
    this.reviewService.write(this.clientId, draft).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: company => {
        this.saving = false;
        this.writing = false;
        this.show(company);
        const savedMine = this.writingTrack === 'INTERVIEW' ? company.mineInterview : company.mine;
        this.notifications.success(savedMine?.status === 'HELD' ? 'clients.reviews.held' : 'clients.reviews.published');
        if (this.trackFilter !== null || this.verifiedOnly || this.sort !== 'NEWEST') {
          this.loadCompany();
        }
      },
      error: () => {
        this.saving = false;
        this.notifications.error('clients.reviews.saveError');
      }
    });
  }

  remove(track: ReviewTrack = 'MISSION'): void {
    this.confirm.confirm({ messageKey: 'clients.reviews.deleteConfirm', confirmKey: 'common.delete', danger: true })
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(confirmed => {
        if (!confirmed) {
          return;
        }
        const req$ = track === 'INTERVIEW'
          ? this.reviewService.delete(this.clientId, 'INTERVIEW')
          : this.reviewService.delete(this.clientId);
        req$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
          next: () => {
            this.notifications.success('clients.reviews.deleted');
            this.loadCompany();
          },
          error: () => this.notifications.error('common.deleteError')
        });
      });
  }

  toggleHelpful(review: CompanyReview): void {
    if (review.mine || this.votingReviewId === review.id) {
      return;
    }
    this.votingReviewId = review.id;
    this.reviewService.toggleHelpful(review.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: result => {
        review.helpfulCount = result.helpfulCount;
        review.helpfulVotedByMe = result.votedByMe;
        this.votingReviewId = null;
      },
      error: () => {
        this.votingReviewId = null;
        this.notifications.error('clients.reviews.voteError');
      }
    });
  }

  dismissNudge(track: ReviewTrack): void {
    try {
      localStorage.setItem(`${ClientReviewsComponent.NUDGE_DISMISS_PREFIX}${this.clientId}.${track}`, '1');
    } catch {
      // Storage unavailable (private mode).
    }
  }

  report(review: CompanyReview): void {
    ReportDialogComponent.open(this.dialog, { target: 'reviews', id: review.id }).subscribe();
  }

  polishDraft(): void {
    const rawText = (this.form.controls.text.value ?? '').trim();
    if (!rawText || this.polishing) {
      return;
    }
    this.polishing = true;
    this.reviewService.polish(this.clientId, {
      text: rawText,
      pros: this.form.controls.pros.value?.trim() || null,
      cons: this.form.controls.cons.value?.trim() || null,
      advice: this.form.controls.advice.value?.trim() || null
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: res => {
        this.form.patchValue({
          text: res.text,
          pros: res.pros ?? '',
          cons: res.cons ?? '',
          advice: res.advice ?? ''
        });
        this.polishing = false;
        if (res.detectedReasons?.length) {
          this.notifications.success('clients.reviews.polishedWithReasons', undefined, {
            reasons: this.heldFor(res.detectedReasons)
          });
        } else {
          this.notifications.success('clients.reviews.polished');
        }
      },
      error: () => {
        this.polishing = false;
        this.notifications.error('clients.reviews.polishError');
      }
    });
  }

  private isNudgeDismissed(track: ReviewTrack): boolean {
    try {
      return localStorage.getItem(`${ClientReviewsComponent.NUDGE_DISMISS_PREFIX}${this.clientId}.${track}`) === '1';
    } catch {
      return false;
    }
  }

  private buildDraft(value: ReturnType<ClientReviewsComponent['form']['getRawValue']>): CompanyReviewDraft {
    const clean = (s: string | null | undefined): string | null => {
      const trimmed = s?.trim() ?? '';
      return trimmed.length ? trimmed : null;
    };
    const isSimpleMission = this.writingTrack === 'MISSION'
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
        text: value.text!.trim()
      };
    }

    const base: CompanyReviewDraft = {
      track: this.writingTrack,
      paymentRating: this.writingTrack === 'MISSION' ? value.paymentRating : null,
      processRating: value.processRating!,
      rateRating: value.rateRating!,
      text: value.text!.trim(),
      pros: clean(value.pros),
      cons: clean(value.cons),
      advice: clean(value.advice),
      missionYear: value.missionYear,
      missionQuarter: value.missionQuarter,
      pricingKind: clean(value.pricingKind),
      workMode: clean(value.workMode)
    };
    if (this.writingTrack === 'MISSION') {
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
      base.processTags = Array.from(this.selectedTags);
    }
    return base;
  }

  private show(company: CompanyReviews): void {
    this.company = company;
    this.notMember = false;
  }
}
