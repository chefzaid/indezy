import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, inject } from '@angular/core';
import { DatePipe, DecimalPipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Subscription } from 'rxjs';
import { MatButtonModule } from '@angular/material/button';
import { MatButtonToggleModule } from '@angular/material/button-toggle';
import { MatCardModule } from '@angular/material/card';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatSelectModule } from '@angular/material/select';
import { MatTabsModule } from '@angular/material/tabs';
import { MatTooltipModule } from '@angular/material/tooltip';
import { TranslateModule } from '@ngx-translate/core';
import { NetworkNavComponent } from '../nav/network-nav.component';
import {
  CompanyReputationLeaderboards,
  CompanyReputationProfile,
  CompanyReputationService,
  CompanyReputationSummary,
  ReputationBrief,
  WatchedCompany
} from '../../../services/company-reputation/company-reputation.service';
import { NetworkReviewService } from '../../../services/network-review/network-review.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { CompanyReview, ReviewKind, ReviewProcessTag } from '../../../models';

const PROCESS_TAGS: ReviewProcessTag[] = [
  'FAST_AND_RESPECTFUL',
  'CLEAR_TECHNICAL_FIT',
  'GHOSTING',
  'RATE_BAIT_AND_SWITCH',
  'PHANTOM_MISSION',
  'EXCESSIVE_STEPS'
];

/**
 * 360° Company & ESN Reputation Hub (/network/companies & /network/companies/:companyKey):
 * searchable company/ESN directory, Community Leaderboards & Red-Flag Watchlist, dual-lens 360° detail view
 * (Indezy Freelancer Reviews strictly separated from External Public Benchmarks), and 1-click "Add to my CRM".
 */
@Component({
  selector: 'app-company-reputation-hub',
  imports: [
    DatePipe,
    DecimalPipe,
    FormsModule,
    RouterLink,
    MatButtonModule,
    MatButtonToggleModule,
    MatCardModule,
    MatCheckboxModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    MatProgressSpinnerModule,
    MatSelectModule,
    MatTabsModule,
    MatTooltipModule,
    TranslateModule,
    NetworkNavComponent
  ],
  templateUrl: './company-reputation-hub.component.html',
  styleUrls: ['./company-reputation-hub.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class CompanyReputationHubComponent implements OnInit {
  private readonly reputation = inject(CompanyReputationService);
  private readonly reviewService = inject(NetworkReviewService);
  private readonly notifications = inject(NotificationService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly destroyRef = inject(DestroyRef);

  private searchSub?: Subscription;
  private profileSub?: Subscription;

  query = '';
  kindFilter: ReviewKind | null = null;
  minRating: number | null = null;
  maxPaymentDays: number | null = null;
  withReviewsOnly = false;

  notMember = false;
  profileNotFound = false;
  loading = false;
  addingKey: string | null = null;
  votingReviewId: number | null = null;
  watchBusyKey: string | null = null;
  loadingBrief = false;

  results: CompanyReputationSummary[] = [];
  leaderboards: CompanyReputationLeaderboards | null = null;
  watchlist: WatchedCompany[] = [];
  watchedKeys = new Set<string>();
  selectedProfile: CompanyReputationProfile | null = null;
  selectedBrief: ReputationBrief | null = null;
  selectedKey: string | null = null;

  get profileInterviewTagEntries(): { tag: ReviewProcessTag; count: number }[] {
    const counts = this.selectedProfile?.interviewAverages?.tagCounts;
    if (!counts) {
      return [];
    }
    return PROCESS_TAGS
      .map(tag => ({ tag, count: counts[tag] ?? 0 }))
      .filter(entry => entry.count > 0);
  }

  isTagNegative(tag: ReviewProcessTag): boolean {
    return tag === 'GHOSTING' || tag === 'RATE_BAIT_AND_SWITCH' || tag === 'PHANTOM_MISSION' || tag === 'EXCESSIVE_STEPS';
  }

  private briefSub?: Subscription;

  ngOnInit(): void {
    this.destroyRef.onDestroy(() => {
      this.searchSub?.unsubscribe();
      this.profileSub?.unsubscribe();
      this.briefSub?.unsubscribe();
    });
    this.route.paramMap.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(params => {
      const key = params.get('companyKey');
      this.selectedKey = key;
      this.selectedBrief = null;
      this.loadingBrief = false;
      this.briefSub?.unsubscribe();
      this.searchSub?.unsubscribe();
      this.profileSub?.unsubscribe();
      this.profileNotFound = false;
      this.loadWatchlist();
      if (key) {
        this.loadProfile(key);
      } else {
        this.selectedProfile = null;
        this.runSearch();
        this.loadLeaderboards();
      }
    });
  }

  runSearch(): void {
    this.loading = true;
    this.searchSub?.unsubscribe();
    this.searchSub = this.reputation.search({
      q: this.query,
      kind: this.kindFilter,
      minRating: this.minRating,
      maxPaymentDays: this.maxPaymentDays,
      withReviewsOnly: this.withReviewsOnly
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: list => {
        this.results = list;
        this.loading = false;
        this.notMember = false;
      },
      error: (err: HttpErrorResponse) => {
        this.loading = false;
        this.notMember = err.status === 409;
      }
    });
  }

  private leaderboardsSub?: Subscription;
  private watchlistSub?: Subscription;

  loadLeaderboards(): void {
    this.leaderboardsSub?.unsubscribe();
    this.leaderboardsSub = this.reputation.leaderboards().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: lb => this.leaderboards = lb,
      error: () => this.leaderboards = null
    });
  }

  loadWatchlist(): void {
    this.watchlistSub?.unsubscribe();
    this.watchlistSub = this.reputation.watchlist().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: list => {
        this.watchlist = list;
        this.watchedKeys = new Set(list.map(w => w.companyKey));
      },
      error: () => {
        this.watchlist = [];
        this.watchedKeys = new Set<string>();
      }
    });
  }

  isWatched(companyKey: string): boolean {
    return this.watchedKeys.has(companyKey);
  }

  toggleWatch(summary: CompanyReputationSummary): void {
    if (this.watchBusyKey === summary.companyKey) {
      return;
    }
    this.watchBusyKey = summary.companyKey;
    if (this.watchedKeys.has(summary.companyKey)) {
      this.reputation.unwatch(summary.companyKey).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: () => {
          this.watchBusyKey = null;
          this.watchedKeys.delete(summary.companyKey);
          this.watchlist = this.watchlist.filter(w => w.companyKey !== summary.companyKey);
          this.notifications.success('network.companies.unwatched');
        },
        error: () => {
          this.watchBusyKey = null;
          this.notifications.error('network.companies.watchError');
        }
      });
    } else {
      this.reputation.watch({
        companyKey: summary.companyKey,
        companyName: summary.companyName,
        siren: summary.siren,
        kind: summary.kind
      }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: item => {
          this.watchBusyKey = null;
          this.watchedKeys.add(item.companyKey);
          this.watchlist = [item, ...this.watchlist.filter(w => w.companyKey !== item.companyKey)];
          this.notifications.success('network.companies.watched');
        },
        error: () => {
          this.watchBusyKey = null;
          this.notifications.error('network.companies.watchError');
        }
      });
    }
  }

  private readonly confirm = inject(ConfirmDialogService);

  removeWatched(companyKey: string): void {
    if (this.watchBusyKey === companyKey) {
      return;
    }
    this.confirm.confirm({
      messageKey: 'network.companies.unwatchConfirm',
      confirmKey: 'network.companies.unwatch',
      danger: true
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (!confirmed || this.watchBusyKey === companyKey) {
        return;
      }
      this.watchBusyKey = companyKey;
      this.reputation.unwatch(companyKey).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: () => {
          this.watchBusyKey = null;
          this.watchedKeys.delete(companyKey);
          this.watchlist = this.watchlist.filter(w => w.companyKey !== companyKey);
          this.notifications.success('network.companies.unwatched');
        },
        error: () => {
          this.watchBusyKey = null;
          this.notifications.error('network.companies.watchError');
        }
      });
    });
  }

  generateBrief(companyKey: string): void {
    if (this.loadingBrief) {
      return;
    }
    this.loadingBrief = true;
    this.briefSub?.unsubscribe();
    this.briefSub = this.reputation.aiSummary(companyKey).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: brief => {
        this.loadingBrief = false;
        if (companyKey === this.selectedKey) {
          this.selectedBrief = brief;
        }
      },
      error: () => {
        this.loadingBrief = false;
        if (companyKey === this.selectedKey) {
          this.notifications.error('network.companies.briefError');
        }
      }
    });
  }

  loadProfile(companyKey: string): void {
    this.loading = true;
    this.profileNotFound = false;
    this.profileSub?.unsubscribe();
    this.profileSub = this.reputation.profile(companyKey).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: profile => {
        this.selectedProfile = profile;
        this.loading = false;
        this.notMember = false;
        this.profileNotFound = false;
      },
      error: (err: HttpErrorResponse) => {
        this.loading = false;
        this.selectedProfile = null;
        this.notMember = err.status === 409;
        this.profileNotFound = err.status !== 409;
      }
    });
  }

  openCompany(companyKey: string): void {
    void this.router.navigate(['/network/companies', companyKey]);
  }

  addToCrm(summary: CompanyReputationSummary): void {
    if (this.addingKey === summary.companyKey) {
      return;
    }
    this.addingKey = summary.companyKey;
    this.reputation.addToCrm({
      companyName: summary.companyName,
      siren: summary.siren,
      kind: summary.kind
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: res => {
        this.addingKey = null;
        summary.inMyCrm = true;
        summary.myClientId = res.clientId;
        this.notifications.success(res.created ? 'network.companies.addedToCrm' : 'network.companies.alreadyInCrm');
      },
      error: () => {
        this.addingKey = null;
        this.notifications.error('network.companies.addError');
      }
    });
  }

  toggleHelpful(review: CompanyReview): void {
    if (review.mine || this.votingReviewId === review.id) {
      return;
    }
    this.votingReviewId = review.id;
    this.reviewService.toggleHelpful(review.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: res => {
        review.helpfulCount = res.helpfulCount;
        review.helpfulVotedByMe = res.votedByMe;
        this.votingReviewId = null;
      },
      error: () => {
        this.votingReviewId = null;
        this.notifications.error('clients.reviews.voteError');
      }
    });
  }
}
