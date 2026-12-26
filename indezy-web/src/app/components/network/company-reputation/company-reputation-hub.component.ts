import { ChangeDetectionStrategy, Component, OnInit, inject } from '@angular/core';
import { DatePipe, DecimalPipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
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
import { CompanyReview, ReviewKind } from '../../../models';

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

  query = '';
  kindFilter: ReviewKind | null = null;
  minRating: number | null = null;
  maxPaymentDays: number | null = null;
  withReviewsOnly = false;

  notMember = false;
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

  ngOnInit(): void {
    this.route.paramMap.subscribe(params => {
      const key = params.get('companyKey');
      this.selectedKey = key;
      this.selectedBrief = null;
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
    this.reputation.search({
      q: this.query,
      kind: this.kindFilter,
      minRating: this.minRating,
      maxPaymentDays: this.maxPaymentDays,
      withReviewsOnly: this.withReviewsOnly
    }).subscribe({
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

  loadLeaderboards(): void {
    this.reputation.leaderboards().subscribe({
      next: lb => this.leaderboards = lb,
      error: () => this.leaderboards = null
    });
  }

  loadWatchlist(): void {
    this.reputation.watchlist().subscribe({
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
      this.reputation.unwatch(summary.companyKey).subscribe({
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
      }).subscribe({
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

  removeWatched(companyKey: string): void {
    if (this.watchBusyKey === companyKey) {
      return;
    }
    this.watchBusyKey = companyKey;
    this.reputation.unwatch(companyKey).subscribe({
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
  }

  generateBrief(companyKey: string): void {
    if (this.loadingBrief) {
      return;
    }
    this.loadingBrief = true;
    this.reputation.aiSummary(companyKey).subscribe({
      next: brief => {
        this.selectedBrief = brief;
        this.loadingBrief = false;
      },
      error: () => {
        this.loadingBrief = false;
        this.notifications.error('network.companies.briefError');
      }
    });
  }

  loadProfile(companyKey: string): void {
    this.loading = true;
    this.reputation.profile(companyKey).subscribe({
      next: profile => {
        this.selectedProfile = profile;
        this.loading = false;
        this.notMember = false;
      },
      error: (err: HttpErrorResponse) => {
        this.loading = false;
        this.selectedProfile = null;
        this.notMember = err.status === 409;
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
    }).subscribe({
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
    this.reviewService.toggleHelpful(review.id).subscribe({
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
