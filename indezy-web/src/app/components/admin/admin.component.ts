import { ChangeDetectionStrategy, Component, OnDestroy, OnInit, inject } from '@angular/core';
import { DecimalPipe, DatePipe } from '@angular/common';
import { MatCardModule } from '@angular/material/card';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatTabsModule } from '@angular/material/tabs';
import { TranslateModule } from '@ngx-translate/core';
import { Subject, Subscription, takeUntil } from 'rxjs';

import { AdminOverview, AiSpendSummary, HelpFeedbackTotals, OfferSiteHealth } from '../../models';
import { AdminService } from '../../services/admin/admin.service';
import { NotificationService } from '../../services/notification/notification.service';
import { LoadFailedComponent } from '../../shared/components/load-failed/load-failed.component';
import { AdminAccountsComponent } from './admin-accounts.component';
import { AdminFeaturesComponent } from './admin-features.component';
import { AdminSupportComponent } from './admin-support.component';
import { AdminModerationComponent } from './admin-moderation.component';
import { PageHeaderComponent } from '../../shared/components/page-header/page-header.component';

/** The admin console: how Indezy is used, AI spend, scraper health, its accounts, the features turned on or off, and moderation. */
@Component({
  selector: 'app-admin',
  imports: [DecimalPipe, DatePipe, AdminSupportComponent, LoadFailedComponent, PageHeaderComponent, MatCardModule, MatProgressSpinnerModule, MatTabsModule, TranslateModule,
    AdminAccountsComponent, AdminFeaturesComponent, AdminModerationComponent],
  templateUrl: './admin.component.html',
  styleUrls: ['./admin.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class AdminComponent implements OnInit, OnDestroy {
  private readonly admin = inject(AdminService);
  private readonly notifications = inject(NotificationService);
  private readonly destroy$ = new Subject<void>();
  private loadSubs: Subscription[] = [];

  overview?: AdminOverview;
  loadFailed = false;
  features: { name: string; count: number }[] = [];
  /** How each help article helped its readers lately; empty until read. */
  helpFeedback: HelpFeedbackTotals[] = [];
  /** Monthly AI usage & cost breakdown. */
  aiSpend?: AiSpendSummary;
  /** Job board scraper site health summary. */
  offerSites?: OfferSiteHealth;

  ngOnInit(): void {
    this.loadOverview();
  }

  loadOverview(): void {
    this.loadSubs.forEach(s => s.unsubscribe());
    this.loadSubs = [];
    this.loadFailed = false;
    this.loadSubs.push(this.admin.overview().pipe(takeUntil(this.destroy$)).subscribe({
      next: overview => {
        this.overview = overview;
        this.loadFailed = false;
        this.features = Object.entries(overview.featureWorkspaces).map(([name, count]) => ({ name, count }))
          .sort((a, b) => b.count - a.count || a.name.localeCompare(b.name));
      },
      error: () => {
        this.loadFailed = true;
        this.notifications.error('admin.loadError');
      }
    }));
    this.loadSubs.push(this.admin.helpFeedback().pipe(takeUntil(this.destroy$)).subscribe({
      next: totals => this.helpFeedback = Array.isArray(totals) ? totals : [],
      error: () => undefined
    }));
    if (typeof this.admin.aiSpend === 'function') {
      this.loadSubs.push(this.admin.aiSpend().pipe(takeUntil(this.destroy$)).subscribe({
        next: spend => this.aiSpend = spend,
        error: () => undefined
      }));
    }
    if (typeof this.admin.offerSites === 'function') {
      this.loadSubs.push(this.admin.offerSites().pipe(takeUntil(this.destroy$)).subscribe({
        next: health => this.offerSites = health,
        error: () => undefined
      }));
    }
  }

  /** Converts cost in millionths of a dollar into USD. */
  dollars(costMicros: number): number {
    return costMicros / 1_000_000;
  }

  /** The share of an article's answers saying it helped, in whole percent. */
  helpfulShare(totals: HelpFeedbackTotals): number {
    const answers = totals.helpful + totals.unhelpful;
    return answers ? Math.round(totals.helpful * 100 / answers) : 0;
  }

  ngOnDestroy(): void {
    this.destroy$.next();
    this.destroy$.complete();
  }

  /** The feature's share of the accounts, in whole percent. */
  share(count: number): number {
    return this.overview?.accounts ? Math.round(count * 100 / this.overview.accounts) : 0;
  }
}
