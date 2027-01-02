import { Component, DestroyRef, OnInit, ChangeDetectorRef, ViewChild, ElementRef, OnDestroy, ChangeDetectionStrategy, NgZone, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { CommonModule } from '@angular/common';
import { ActivatedRoute, Router, RouterModule } from '@angular/router';
import { MatIconModule } from '@angular/material/icon';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatButtonToggleModule } from '@angular/material/button-toggle';
import { MatTooltipModule } from '@angular/material/tooltip';
import { MatDialog } from '@angular/material/dialog';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { AuthService } from '../../services/auth/auth.service';
import { ProjectService } from '../../services/project/project.service';
import { ProjectReferralService } from '../../services/project/project-referral.service';
import { User, ProjectDto, DashboardStatsDto, PROJECT_STATUS_COLORS, ProjectReferralSummary } from '../../models';
import { DashboardRemindersComponent } from './dashboard-reminders/dashboard-reminders.component';
import { DailyRateChartComponent } from './daily-rate-chart/daily-rate-chart.component';
import { DashboardOffersComponent } from './dashboard-offers/dashboard-offers.component';
import { DashboardAnalyticsComponent } from './dashboard-analytics/dashboard-analytics.component';
import { DashboardCustomizeDialogComponent, USUAL_LAYOUT } from './customize-dialog/dashboard-customize-dialog.component';
import { DashboardWidget, UserPreferences } from '../../models/user-management.models';
import { UserManagementService } from '../../services/user-management/user-management.service';
import { NotificationService } from '../../services/notification/notification.service';
import { ThemeService } from '../../shared/theme/theme.service';
import { KanbanBoardComponent } from '../kanban-board/kanban-board.component';
import { ProjectListComponent } from '../projects/project-list/project-list.component';
import { SeasonPickerComponent } from '../seasons/season-picker/season-picker.component';
import { PageHeaderComponent } from '../../shared/components/page-header/page-header.component';
import { LoadFailedComponent } from '../../shared/components/load-failed/load-failed.component';
import { Season } from '../../models/season.models';
import { catchError, forkJoin, of, skip, Subscription } from 'rxjs';
import { Chart, ChartConfiguration } from 'chart.js';
import { applyChartTheme, themeColor } from '../../shared/charts/chart-theme';
import { registerAppCharts } from '../../shared/charts/register-charts';
import { countKey } from '../../shared/utils/count-key';
import { toIsoDate } from '../../shared/locale/app-locale';

registerAppCharts();

type ViewMode = 'overview' | 'kanban' | 'list';

@Component({
    selector: 'app-dashboard',
    imports: [
        CommonModule,
        RouterModule,
        MatIconModule,
        MatButtonModule,
        MatCardModule,
        MatButtonToggleModule,
        MatTooltipModule,
        TranslateModule,
        KanbanBoardComponent,
        ProjectListComponent,
        SeasonPickerComponent,
        PageHeaderComponent,
        DashboardRemindersComponent,
        DailyRateChartComponent,
        DashboardOffersComponent,
        DashboardAnalyticsComponent,
        LoadFailedComponent
    ],
    templateUrl: './dashboard.component.html',
    changeDetection: ChangeDetectionStrategy.Eager,
    styleUrls: ['./dashboard.component.scss']
})
export class DashboardComponent implements OnInit, OnDestroy {
  /** The translation key for a count: its singular for one ({@link countKey}). */
  readonly countKey = countKey;

  /** Remembers whether the user last looked at the overview or the pipeline board. */
  static readonly VIEW_MODE_KEY = 'indezy-dashboard-view';
  currentUser: User | null = null;
  recentProjects: ProjectDto[] = [];
  viewMode: ViewMode = 'overview';
  dashboardStats: DashboardStatsDto | null = null;
  referralSummary: ProjectReferralSummary | null = null;
  loadFailed = false;

  /** Season whose dashboard is shown; null shows every opportunity. */
  selectedSeason: Season | null = null;
  /** Set once the season picker has resolved the initial season, so data loads only once. */
  seasonResolved = false;
  /** All-time statistics, loaded to compare a season against the global view. */
  globalStats: DashboardStatsDto | null = null;
  private allProjects: ProjectDto[] = [];
  private loadedProjectsForUserId: number | null = null;
  private statsSubscription: Subscription | null = null;
  private themeSubscription: Subscription | null = null;
  private userSubscription: Subscription | null = null;
  private routeSubscription: Subscription | null = null;
  stats = {
    totalProjects: 0,
    averageDailyRate: 0,
    totalRevenue: 0,
    forecastRevenue: 0,
    activeProjects: 0
  };

  @ViewChild('statusChart') statusChartRef!: ElementRef<HTMLCanvasElement>;
  @ViewChild('workModeChart') workModeChartRef!: ElementRef<HTMLCanvasElement>;

  private statusChart: Chart | null = null;
  private workModeChart: Chart | null = null;
  private readonly users = inject(UserManagementService);
  private readonly referralService = inject(ProjectReferralService);
  private readonly dialog = inject(MatDialog);
  private readonly notifications = inject(NotificationService);
  private readonly theme = inject(ThemeService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  /** The overview's blocks in the account's order, shown or hidden. */
  widgets: DashboardWidget[] = USUAL_LAYOUT;
  private preferences: UserPreferences | null = null;
  private chartSurface = '#fff';
  constructor(
    private readonly authService: AuthService,
    private readonly projectService: ProjectService,
    private readonly cdr: ChangeDetectorRef,
    private readonly translate: TranslateService,
    private readonly ngZone: NgZone
  ) {}

  ngOnInit(): void {
    this.currentUser = this.authService.getUser();
    this.userSubscription = this.authService.currentUser$?.subscribe(user => {
      if (user) {
        this.currentUser = user;
      }
    }) ?? null;
    this.viewMode = DashboardComponent.readSavedViewMode();
    this.routeSubscription = this.route.queryParamMap.subscribe(params => {
      const requested = params.get('view');
      if (requested === 'overview' || requested === 'kanban' || requested === 'list') {
        this.viewMode = requested;
      }
    });
    this.users.getUserPreferences().subscribe({
      next: preferences => {
        this.preferences = preferences;
        this.widgets = preferences.dashboardWidgets?.length ? preferences.dashboardWidgets : USUAL_LAYOUT;
      },
      // The usual layout until the preferences can be read.
      error: () => this.preferences = null
    });
    if (!this.currentUser?.id) {
      // Nothing to pick a season for; keep the page usable.
      this.seasonResolved = true;
    }
    this.themeSubscription = this.theme.isDark$?.pipe(skip(1)).subscribe(() => {
      if (this.dashboardStats && this.isOverviewMode()) {
        this.buildCharts();
      }
    }) ?? null;
  }

  /** Switches the dashboard (and its board) to another season, or to every season. */
  onSeasonChange(season: Season | null): void {
    this.selectedSeason = season;
    this.seasonResolved = true;
    this.loadDashboardData();
  }

  private chartTimer: ReturnType<typeof setTimeout> | null = null;
  private destroyed = false;
  private readonly destroyRef = inject(DestroyRef);

  ngOnDestroy(): void {
    this.destroyed = true;
    if (this.chartTimer !== null) {
      clearTimeout(this.chartTimer);
      this.chartTimer = null;
    }
    this.statsSubscription?.unsubscribe();
    this.themeSubscription?.unsubscribe();
    this.userSubscription?.unsubscribe();
    this.routeSubscription?.unsubscribe();
    this.destroyCharts();
  }

  private scheduleBuildCharts(): void {
    if (this.chartTimer !== null) {
      clearTimeout(this.chartTimer);
    }
    this.chartTimer = setTimeout(() => {
      this.chartTimer = null;
      if (!this.destroyed) {
        this.buildCharts();
      }
    });
  }

  loadDashboardData(forceProjects = false): void {
    if (!this.currentUser?.id) {
      return;
    }
    const freelanceId = this.currentUser.id;
    const seasonId = this.selectedSeason?.id ?? null;

    if (!forceProjects && this.loadedProjectsForUserId === freelanceId) {
      this.updateRecentProjects();
    } else {
      this.projectService.getByFreelanceId(freelanceId).subscribe({
        next: (projects) => {
          this.loadedProjectsForUserId = freelanceId;
          this.allProjects = projects;
          this.updateRecentProjects();
        },
        error: (err) => console.error('Error loading recent projects:', err)
      });
    }

    this.loadFailed = false;
    this.statsSubscription?.unsubscribe();
    this.statsSubscription = forkJoin({
      stats: this.projectService.getDashboardStats(freelanceId, seasonId),
      global: seasonId === null ? of(null) : this.projectService.getDashboardStats(freelanceId),
      referrals: this.referralService.summary(freelanceId).pipe(catchError(() => of(null)))
    }).subscribe({
      next: ({ stats, global, referrals }) => {
        this.loadFailed = false;
        this.dashboardStats = stats;
        this.globalStats = global;
        this.referralSummary = referrals;
        this.stats = {
          totalProjects: stats.totalProjects,
          averageDailyRate: stats.averageDailyRate,
          totalRevenue: stats.totalEstimatedRevenue,
          forecastRevenue: stats.forecastRevenue,
          activeProjects: stats.activeProjects
        };
        this.cdr.detectChanges();
        this.buildCharts();
      },
      error: (err) => {
        console.error('Error loading dashboard stats:', err);
        this.loadFailed = true;
      }
    });
  }

  /** Newest opportunities of the selected season (ids grow with creation order). */
  private updateRecentProjects(): void {
    const seasonId = this.selectedSeason?.id;
    this.recentProjects = this.allProjects
      .filter(project => seasonId === undefined || project.seasonId === seasonId)
      .sort((a, b) => (b.id ?? 0) - (a.id ?? 0))
      .slice(0, 6);
  }

  /** Share of decided opportunities that were accepted, in percent (null before any decision). */
  static successRate(stats: DashboardStatsDto | null): number | null {
    if (!stats) {
      return null;
    }
    const decided = stats.wonProjects + stats.lostProjects;
    return decided > 0 ? Math.round((stats.wonProjects / decided) * 100) : null;
  }

  seasonSuccessRate(): number | null {
    return DashboardComponent.successRate(this.dashboardStats);
  }

  globalSuccessRate(): number | null {
    return DashboardComponent.successRate(this.globalStats);
  }

  /** Whether a season is running today, scheduled in the future, or already closed. */
  seasonState(season: Season): 'running' | 'upcoming' | 'closed' {
    if (season.active) {
      return 'running';
    }
    const today = toIsoDate(new Date())!;
    return !season.closed && season.startDate > today ? 'upcoming' : 'closed';
  }

  /** Days elapsed since the season started (inclusive), capped at its end date; 0 while upcoming. */
  seasonDays(season: Season): number {
    const today = toIsoDate(new Date())!;
    if (season.startDate > today) {
      return 0;
    }
    const lastIso = season.endDate && season.endDate < today ? season.endDate : today;
    const [sy, sm, sd] = season.startDate.split('-').map(Number);
    const [ey, em, ed] = lastIso.split('-').map(Number);
    return Math.max(1, Math.round((Date.UTC(ey, em - 1, ed) - Date.UTC(sy, sm - 1, sd)) / 86_400_000) + 1);
  }

  /** Average daily rate of the season compared with its target, in percent of the target. */
  targetProgress(season: Season): number | null {
    if (!season.targetDailyRate || !this.stats.averageDailyRate) {
      return null;
    }
    return Math.round((this.stats.averageDailyRate / season.targetDailyRate) * 100);
  }

  logout(): void {
    this.authService.logout();
  }

  switchView(mode: string): void {
    if (mode === 'overview' || mode === 'kanban' || mode === 'list') {
      const leavingPipeline = (this.viewMode === 'kanban' || this.viewMode === 'list') && mode === 'overview';
      this.viewMode = mode;
      try {
        localStorage.setItem(DashboardComponent.VIEW_MODE_KEY, mode);
      } catch {
        // Storage can be unavailable (private mode); the choice then lasts for this visit only.
      }
      if (this.route.snapshot.queryParamMap.has('view')) {
        void this.router.navigate([], {
          relativeTo: this.route,
          queryParams: mode === 'list' ? { view: 'list' } : { view: mode === 'overview' ? null : mode },
          queryParamsHandling: mode === 'list' ? 'merge' : '',
          replaceUrl: true
        });
      }
      if (leavingPipeline) {
        this.loadedProjectsForUserId = null;
        this.loadDashboardData(true);
      }
      this.cdr.detectChanges();
      if (mode === 'overview' && this.dashboardStats) {
        this.scheduleBuildCharts();
      }
    }
  }

  private static readSavedViewMode(): ViewMode {
    try {
      const saved = localStorage.getItem(DashboardComponent.VIEW_MODE_KEY);
      if (saved === 'kanban' || saved === 'list') {
        return saved;
      }
      return 'overview';
    } catch {
      return 'overview';
    }
  }

  get visibleWidgets(): DashboardWidget[] {
    return this.widgets.filter(widget => widget.visible);
  }

  /** Lets the account arrange the overview's blocks, then saves the layout alone (the other preferences as the server has them). */
  customize(): void {
    this.dialog.open(DashboardCustomizeDialogComponent, { data: this.widgets, width: '480px', maxWidth: '95vw', autoFocus: false })
      .afterClosed().pipe(takeUntilDestroyed(this.destroyRef)).subscribe((arranged: DashboardWidget[] | undefined) => {
        if (!arranged) {
          return;
        }
        const before = this.widgets;
        this.widgets = arranged;
        const version = this.users.resolveUserVersion
          ? this.users.resolveUserVersion(this.preferences?.version)
          : (this.users.currentUserVersion?.() ?? this.preferences?.version);
        const payload = version !== undefined ? { dashboardWidgets: arranged, version } : { dashboardWidgets: arranged };
        // The layout alone: preferences read as the dashboard opened would undo a theme changed since.
        this.users.updateUserPreferences(payload).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
          next: saved => {
            this.preferences = saved;
            this.notifications.success('dashboard.widgets.saved');
          },
          error: (error: unknown) => {
            this.widgets = before;
            const status = (error as { status?: number } | null)?.status;
            if (status === 409) {
              this.notifications.error('errors.recordChangedMeanwhile');
              this.users.getUserPreferences().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({ next: prefs => this.preferences = prefs, error: () => undefined });
            } else {
              this.notifications.error('dashboard.widgets.saveError');
            }
          }
        });
        // The charts' canvases may have moved or come back.
        this.cdr.detectChanges();
        this.scheduleBuildCharts();
      });
  }

  isOverviewMode(): boolean {
    return this.viewMode === 'overview';
  }

  getGreeting(): string {
    const hour = new Date().getHours();
    if (hour < 12) {
      return this.translate.instant('dashboard.greetingMorning');
    } else if (hour < 18) {
      return this.translate.instant('dashboard.greetingAfternoon');
    } else {
      return this.translate.instant('dashboard.greetingEvening');
    }
  }

  /** The page's title: the greeting of the hour, with the user's first name when it is known. */
  greeting(): string {
    const firstName = this.currentUser?.firstName;
    return firstName ? `${this.getGreeting()}, ${firstName}` : this.getGreeting();
  }

  private buildCharts(): void {
    if (!this.dashboardStats) {return;}
    this.destroyCharts();
    // Chart.js animates and observes resizes through requestAnimationFrame and
    // ResizeObserver; keep those callbacks from triggering application-wide
    // change detection on every frame.
    // Follow the light/dark theme: axis and legend text plus slice separators use app tokens.
    applyChartTheme();
    this.chartSurface = themeColor('--app-surface', '#fff');
    this.ngZone.runOutsideAngular(() => {
      this.buildStatusChart();
      this.buildWorkModeChart();
    });
  }

  /**
   * A stage colour as a bar on the card. The stage colours carry white text, so they are dark: on the dark theme's
   * card they are lifted toward white (60 % of the colour), as the board's columns are.
   */
  private onSurface(color: string): string {
    if (!this.theme.isDark() || !/^#[0-9a-f]{6}$/i.test(color)) {return color;}
    return '#' + color.slice(1).match(/../g)!
      .map(channel => Math.round(Number.parseInt(channel, 16) * 0.6 + 255 * 0.4).toString(16).padStart(2, '0'))
      .join('');
  }

  private destroyCharts(): void {
    this.statusChart?.destroy();
    this.workModeChart?.destroy();
    this.statusChart = null;
    this.workModeChart = null;
  }

  private buildStatusChart(): void {
    if (!this.statusChartRef?.nativeElement || !this.dashboardStats) {return;}

    const statusKeys = Object.keys(this.dashboardStats.projectsByStatus);
    const statusLabels = statusKeys.map(s => this.translate.instant('projects.statuses.' + s));
    const statusData = statusKeys.map(s => this.dashboardStats!.projectsByStatus[s]);
    const statusColors = statusKeys.map(s => this.onSurface(PROJECT_STATUS_COLORS[s as keyof typeof PROJECT_STATUS_COLORS] || '#64748b'));

    // One bar per stage, named on its axis: stages compare by length, which a ring of five slices does not show.
    const config: ChartConfiguration<'bar'> = {
      type: 'bar',
      data: {
        labels: statusLabels,
        datasets: [{
          label: this.translate.instant('dashboard.charts.projects'),
          data: statusData,
          backgroundColor: statusColors,
          borderRadius: 6,
          borderSkipped: false,
          maxBarThickness: 28
        }]
      },
      options: {
        indexAxis: 'y',
        responsive: true,
        maintainAspectRatio: false,
        scales: {
          x: { beginAtZero: true, ticks: { precision: 0 } },
          y: { grid: { display: false } }
        },
        plugins: { legend: { display: false } }
      }
    };

    this.statusChart = new Chart(this.statusChartRef.nativeElement, config);
  }

  private buildWorkModeChart(): void {
    if (!this.workModeChartRef?.nativeElement || !this.dashboardStats) {return;}

    const modeKeys = Object.keys(this.dashboardStats.projectsByWorkMode);
    const modeLabels = modeKeys.map(m => this.translate.instant('projects.workModes.' + m));
    const modeData = modeKeys.map(m => this.dashboardStats!.projectsByWorkMode[m]);
    // Each mode keeps its colour whichever modes the season holds: the logo's indigo, violet and amber.
    const modeTokens: Record<string, string> = {
      REMOTE: '--app-mode-remote', HYBRID: '--app-mode-hybrid', ONSITE: '--app-mode-onsite'
    };
    const modeColors = modeKeys.map(m => themeColor(modeTokens[m] ?? '--app-text-faint', '#706e80'));

    const config: ChartConfiguration<'doughnut'> = {
      type: 'doughnut',
      data: {
        labels: modeLabels,
        datasets: [{
          data: modeData,
          backgroundColor: modeColors,
          borderWidth: 2,
          borderColor: this.chartSurface
        }]
      },
      options: {
        responsive: true,
        maintainAspectRatio: false,
        plugins: {
          legend: {
            position: 'bottom',
            labels: { padding: 16, usePointStyle: true, pointStyle: 'circle' }
          }
        }
      }
    };

    this.workModeChart = new Chart(this.workModeChartRef.nativeElement, config);
  }

}
