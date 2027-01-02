import { ChangeDetectionStrategy, Component, DestroyRef, Input, OnChanges, SimpleChanges, inject } from '@angular/core';
import { DatePipe, DecimalPipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormBuilder, ReactiveFormsModule } from '@angular/forms';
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
import { buildCompanyReviewDraft, hasExtraReviewAxes, reviewToFormValues } from './client-review-draft.util';
import {
  ClientReviewsActionHost,
  createClientReviewForm,
  dismissReviewNudge,
  getActiveNudgeTrack,
  runPolishClientReview,
  runRemoveClientReview,
  runSaveClientReview,
  runToggleReviewHelpful
} from './client-reviews-form-and-actions.helper';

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
  readonly removingTracks = new Set<ReviewTrack>();
  votingReviewId: number | null = null;
  selectedTags = new Set<ReviewProcessTag>();

  readonly form = createClientReviewForm(this.fb);

  get enabled(): boolean {
    return this.capabilities.snapshot().features.SOCIAL_NETWORK === true;
  }

  get extraMissionRatings(): ReviewRating[] {
    return this.company?.kind === 'ESN' ? this.esnExtraRatings : this.clientExtraRatings;
  }

  get activeNudgeTrack(): ReviewTrack | null {
    return getActiveNudgeTrack(this.company, this.writing, this.clientId);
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

  ngOnChanges(changes?: SimpleChanges): void {
    if (changes && !changes['clientId']) {
      return;
    }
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
    this.showExtraAxes = hasExtraReviewAxes(mine);
    this.form.reset(reviewToFormValues(mine));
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

  private actionHost(): ClientReviewsActionHost {
    return this as unknown as ClientReviewsActionHost;
  }

  save(): void {
    runSaveClientReview(this.actionHost(), this.reviewService, this.notifications, this.destroyRef);
  }

  remove(track: ReviewTrack = 'MISSION'): void {
    runRemoveClientReview(this.actionHost(), this.confirm, this.reviewService, this.notifications, this.destroyRef, track);
  }

  toggleHelpful(review: CompanyReview): void {
    runToggleReviewHelpful(this.actionHost(), this.reviewService, this.notifications, this.destroyRef, review);
  }

  dismissNudge(track: ReviewTrack): void {
    dismissReviewNudge(this.clientId, track);
  }

  report(review: CompanyReview): void {
    ReportDialogComponent.open(this.dialog, { target: 'reviews', id: review.id }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe();
  }

  polishDraft(): void {
    runPolishClientReview(this.actionHost(), this.reviewService, this.notifications, this.destroyRef);
  }

  buildDraft(value: ReturnType<ClientReviewsComponent['form']['getRawValue']>): CompanyReviewDraft {
    const mine = this.writingTrack === 'INTERVIEW' ? this.company?.mineInterview : this.company?.mine;
    return buildCompanyReviewDraft(value, this.writingTrack, this.selectedTags, mine?.version);
  }

  show(company: CompanyReviews): void {
    this.company = company;
    this.notMember = false;
  }
}
