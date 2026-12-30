import { HttpErrorResponse } from '@angular/common/http';
import { Component, DestroyRef, ElementRef, Injector, Input, OnInit, ViewChild, afterNextRender, inject, ChangeDetectionStrategy } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { catchError, debounce, forkJoin, of, timer } from 'rxjs';
import { CommonModule } from '@angular/common';
import { ActivatedRoute, Router, RouterModule } from '@angular/router';
import { FormBuilder, FormGroup, ReactiveFormsModule } from '@angular/forms';
import { MatCardModule } from '@angular/material/card';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { MatChipsModule } from '@angular/material/chips';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatSnackBarModule } from '@angular/material/snack-bar';
import { MatDatepickerModule } from '@angular/material/datepicker';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatExpansionModule } from '@angular/material/expansion';
import { MatDividerModule } from '@angular/material/divider';
import { MatButtonToggleModule } from '@angular/material/button-toggle';
import { MatMenuModule } from '@angular/material/menu';
import { MatDialog } from '@angular/material/dialog';
import { MatTooltipModule } from '@angular/material/tooltip';
import { MatPaginatorModule, PageEvent } from '@angular/material/paginator';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { ProjectService } from '../../../services/project/project.service';
import { FreelanceService } from '../../../services/freelance/freelance.service';
import { CommuteService } from '../../../services/commute/commute.service';
import { AuthService } from '../../../services/auth/auth.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { InvoiceService } from '../../../services/invoice/invoice.service';
import { SeasonService } from '../../../services/season/season.service';
import { SourceService } from '../../../services/source/source.service';
import { Season } from '../../../models/season.models';
import { SourceDto } from '../../../models/source.models';
import {
  ProjectFilterValues,
  countActiveFilters,
  filterProjects,
  getProjectStatus,
  sortProjects
} from '../../../services/project/project-filter.util';
import { ProjectDto, User, FreelanceDto, ProjectStatus, PROJECT_STATUS_COLORS, DEFAULT_DAYS_PER_YEAR } from '../../../models';
import { TravelMode, CommuteInfoDto } from '../../../models/commute.models';
import { KeyboardShortcutsService } from '../../../shared/shortcuts/keyboard-shortcuts.service';
import { saveBlob } from '../../../shared/utils/download-file';
import { IdSelection } from '../../../shared/utils/id-selection';
import { parseTechTags } from '../../../shared/utils/skill-match';
import { filtersFromParams, filtersToParams } from '../../../services/project/project-filter-url';
import { ProjectSelectionBarComponent } from '../../project-selection-bar/project-selection-bar.component';
import { PageHeaderComponent } from '../../../shared/components/page-header/page-header.component';
import { CardCommute, byProject, cardCommutes } from './project-list-commutes';
import { ProjectAdvancedFiltersComponent } from './advanced-filters/project-advanced-filters.component';
import { LoadFailedComponent } from '../../../shared/components/load-failed/load-failed.component';
import { SkillNamesService } from '../../../services/skill/skill-names.service';
import { SkillNames } from '../../../shared/utils/skill-names';
import { RenameTagDialogComponent, RenameTagResult } from '../rename-tag-dialog/rename-tag-dialog.component';
import { TRANSLATED_PAGINATOR } from '../../../shared/i18n/translated-paginator-intl';
import { countKey } from '../../../shared/utils/count-key';

@Component({
  providers: [TRANSLATED_PAGINATOR],
    selector: 'app-project-list',
    imports: [PageHeaderComponent, 
        CommonModule,
        RouterModule,
        ReactiveFormsModule,
        MatCardModule,
        MatButtonModule,
        MatIconModule,
        MatFormFieldModule,
        MatInputModule,
        MatSelectModule,
        MatChipsModule,
        MatProgressSpinnerModule,
        MatSnackBarModule,
        MatDatepickerModule,
        MatCheckboxModule,
        MatExpansionModule,
        MatDividerModule,
        MatButtonToggleModule,
        MatMenuModule,
        MatTooltipModule,
        MatPaginatorModule,
        TranslateModule,
        ProjectSelectionBarComponent,
        ProjectAdvancedFiltersComponent,
        LoadFailedComponent
    ],
    templateUrl: './project-list.component.html',
    changeDetection: ChangeDetectionStrategy.Eager,
    styleUrls: ['./project-list.component.scss', './project-list-rates.component.scss']
})
export class ProjectListComponent implements OnInit {
  /** The translation key for a count: its singular for one ({@link countKey}). */
  readonly countKey = countKey;

  /** When true (embedded inside Dashboard), hides the page header and syncs with the Dashboard season picker. */
  @Input() embedded = false;

  private _externalSeasonId: number | null | undefined = undefined;

  @Input()
  set externalSeasonId(value: number | null | undefined) {
    this._externalSeasonId = value;
    if (this.embedded && this.filterForm) {
      const next = value ?? '';
      if (this.filterForm.get('season')?.value !== next) {
        this.filterForm.get('season')?.setValue(next, { emitEvent: false });
        this.applyFilters();
      }
    }
  }

  get externalSeasonId(): number | null | undefined {
    return this._externalSeasonId;
  }

  @ViewChild('projectSearch') private projectSearch?: ElementRef<HTMLInputElement>;
  private readonly injector = inject(Injector);
  private readonly shortcuts = inject(KeyboardShortcutsService);
  private readonly skillNamesService = inject(SkillNamesService);
  private readonly dialog = inject(MatDialog);
  private skillNames: SkillNames = SkillNames.NONE;
  projects: ProjectDto[] = [];
  filteredProjects: ProjectDto[] = [];
  /** The slice of filteredProjects shown on the current page. */
  pagedProjects: ProjectDto[] = [];
  /** The opportunities picked for a change applied to all of them at once. */
  readonly selection = new IdSelection();

  get pagedProjectIds(): (number | undefined)[] {
    return this.pagedProjects.map(project => project.id);
  }
  pageIndex = 0;
  pageSize = 12;
  readonly pageSizeOptions = [12, 24, 48];
  isLoading = false;
  loadFailed = false;
  filterForm: FormGroup;
  currentUser: User | null = null;
  /** Filters start collapsed on phones so the missions are visible without scrolling. */
  filtersExpanded = typeof window === 'undefined' || !window.matchMedia('(max-width: 768px)').matches;

  // Commute: each card's trips, and the sort by commute time
  commutesLoaded = false;
  isCommuteLoading = false;
  commuteTravelMode: TravelMode = 'DRIVING';
  /** The chosen way's trips, which the commute sort orders by. */
  commuteData: Map<number, CommuteInfoDto> = new Map();
  /** Each opportunity's distance and trips by car and by public transport, whatever its work mode. */
  cardCommutes = new Map<number, CardCommute>();
  private trips: Record<TravelMode, Map<number, CommuteInfoDto>> = { DRIVING: new Map(), TRANSIT: new Map() };

  /** The taux de réversion: the share of the gross daily rate the freelance keeps, in percent. */
  freelanceProfile: FreelanceDto | null = null;
  reversionRate = 55;
  incomeTaxRate = 5;
  useCustomRate = false;
  /** Last saved values so the UI can flag unsaved changes to the reversion calculator. */
  private savedReversionRate = 55;
  private savedIncomeTaxRate = 5;
  readonly DEFAULT_DAYS_PER_YEAR = DEFAULT_DAYS_PER_YEAR;
  /** Social charges taken from the gross, with the income tax, when deriving the reversion rate, without an official rate. */
  static readonly SOCIAL_CHARGES_RATE = 40;

  /** The social charges used: the micro-entreprise's official rate (or the member's own) when known, else 40 %. */
  socialChargesRate = ProjectListComponent.SOCIAL_CHARGES_RATE;
  /** Whether {@link socialChargesRate} is the official micro-entreprise rate or the member's own rather than the estimate. */
  knownChargesRate = false;

  workModeOptions = [
    { value: 'REMOTE', labelKey: 'projects.workModes.REMOTE' },
    { value: 'ONSITE', labelKey: 'projects.workModes.ONSITE' },
    { value: 'HYBRID', labelKey: 'projects.workModes.HYBRID' }
  ];

  statusOptions = Object.values(ProjectStatus).map(status => ({
    value: status,
    labelKey: 'projects.statuses.' + status
  }));
  readonly statusColors = PROJECT_STATUS_COLORS;

  durationOptions = [
    { value: '1-3', labelKey: 'projects.durations.1-3' },
    { value: '3-6', labelKey: 'projects.durations.3-6' },
    { value: '6-12', labelKey: 'projects.durations.6-12' },
    { value: '12+', labelKey: 'projects.durations.12+' }
  ];


  sortOptions = [
    { value: 'startDate', labelKey: 'projects.startDate' },
    { value: 'dailyRate', labelKey: 'projects.dailyRate' },
    { value: 'fixedBudget', labelKey: 'projects.sortFixedBudget' },
    { value: 'totalRevenue', labelKey: 'projects.sortTotalRevenue' },
    { value: 'role', labelKey: 'projects.projectName' },
    { value: 'clientName', labelKey: 'projects.client' },
    { value: 'commuteTime', labelKey: 'projects.commuteTime' }
  ];

  seasons: Season[] = [];
  sources: SourceDto[] = [];
  readonly exportYears = [new Date().getFullYear(), new Date().getFullYear() - 1, new Date().getFullYear() - 2];

  private readonly destroyRef = inject(DestroyRef);
  private readonly seasonService = inject(SeasonService);
  private readonly sourceService = inject(SourceService);
  private readonly invoiceService = inject(InvoiceService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);

  constructor(
    private readonly projectService: ProjectService,
    private readonly freelanceService: FreelanceService,
    private readonly commuteService: CommuteService,
    private readonly authService: AuthService,
    private readonly fb: FormBuilder,
    private readonly notificationService: NotificationService,
    private readonly translate: TranslateService,
    private readonly confirmDialog: ConfirmDialogService
  ) {
    this.filterForm = this.fb.group({
      // Basic filters
      searchQuery: [''],
      minRate: [''],
      maxRate: [''],
      workMode: [''],
      techStack: [''],

      // Advanced filters
      status: [''],
      season: [''],
      source: [''],
      pricingKind: [''],
      middleman: [''],
      lostReason: [''],
      isFavorite: [false],
      startDateFrom: [''],
      startDateTo: [''],
      endDateFrom: [''],
      endDateTo: [''],
      duration: [''],
      client: [''],
      selectedTechStack: [[]],
      archived: [''],

      // Sorting
      sortBy: ['startDate'],
      sortOrder: ['desc']
    });
  }

  ngOnInit(): void {
    this.shortcuts.focusProjectSearch$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(() => {
      this.filtersExpanded = true;
      this.shortcuts.acknowledgeSearchFocus();
      afterNextRender(() => this.projectSearch?.nativeElement.focus(), { injector: this.injector });
    });
    this.currentUser = this.authService.getUser();
    // The address's filters apply from the first list shown.
    this.setupFilters();
    this.loadProjects();
    this.loadCommuteData();
    this.loadSeasons();
    this.loadSources();
    this.loadFreelanceProfile();
    this.skillNamesService.names$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(names => {
      this.skillNames = names;
      this.applyFilters();
    });
  }

  /** Loads the opportunities; quietly after a bulk action, so the list and its selection bar stay in place meanwhile. */
  loadProjects(quiet = false): void {
    if (!this.currentUser?.id) {
      return;
    }

    this.isLoading = !quiet;
    this.loadFailed = false;
    this.projectService.getByFreelanceId(this.currentUser.id).subscribe({
      next: (projects) => {
        this.projects = projects;
        this.selection.retain(projects.map(project => project.id));
        this.isLoading = false;
        this.applyFilters();
      },
      error: (error) => {
        this.isLoading = false;
        this.loadFailed = !quiet;
        this.notificationService.error('projects.loadError');
        console.error('Error loading projects:', error);
      }
    });
  }

  private loadSeasons(): void {
    if (!this.currentUser?.id) {
      return;
    }
    this.seasonService.getByFreelanceId(this.currentUser.id, true)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: seasons => this.seasons = seasons,
        error: () => this.seasons = []
      });
  }

  private loadSources(): void {
    if (!this.currentUser?.id) {
      return;
    }
    this.sourceService.getByFreelanceId(this.currentUser.id, true)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: sources => this.sources = [...sources].sort((a, b) => a.name.localeCompare(b.name)),
        error: () => this.sources = []
      });
  }

  /** Starts from the filters in the address, and keeps the address in step so the view can be bookmarked. */
  setupFilters(): void {
    const initial = filtersFromParams(this.route.snapshot.queryParamMap);
    if (this.embedded && this._externalSeasonId !== undefined && initial.season === undefined) {
      initial.season = this._externalSeasonId ?? '';
    }
    this.filterForm.patchValue(initial, { emitEvent: false });
    let previousQuery = this.filterForm.value.searchQuery ?? '';
    this.filterForm.valueChanges
      .pipe(
        debounce(filters => {
          const query = filters?.searchQuery ?? '';
          const queryChanged = query !== previousQuery;
          previousQuery = query;
          return queryChanged && query !== '' ? timer(150) : of(null);
        }),
        takeUntilDestroyed(this.destroyRef)
      )
      .subscribe(filters => {
        this.applyFilters();
        const params = this.embedded ? { view: 'list', ...filtersToParams(filters) } : filtersToParams(filters);
        void this.router.navigate([], { relativeTo: this.route, queryParams: params, replaceUrl: true });
      });
  }

  applyFilters(): void {
    const filters: ProjectFilterValues = this.filterForm.value;
    let filtered = filterProjects(this.projects, filters, this.skillNames);
    if (filters.sortBy) {
      filtered = sortProjects(filtered, filters.sortBy, filters.sortOrder ?? 'desc', this.commuteData);
    }
    this.filteredProjects = filtered;
    this.pageIndex = 0;
    this.updatePage();
  }

  clearFilters(): void {
    this.filterForm.reset({
      sortBy: 'startDate',
      sortOrder: 'desc',
      selectedTechStack: [],
      isFavorite: false,
      season: this.embedded ? (this.externalSeasonId ?? null) : null
    });
  }

  onPageChange(event: PageEvent): void {
    this.pageIndex = event.pageIndex;
    this.pageSize = event.pageSize;
    this.updatePage();
  }

  private updatePage(): void {
    const lastPage = Math.max(0, Math.ceil(this.filteredProjects.length / this.pageSize) - 1);
    this.pageIndex = Math.min(this.pageIndex, lastPage);
    const start = this.pageIndex * this.pageSize;
    this.pagedProjects = this.filteredProjects.slice(start, start + this.pageSize);
  }

  toggleFilters(): void {
    this.filtersExpanded = !this.filtersExpanded;
  }

  getFilterCount(): number {
    return countActiveFilters(this.filterForm.value);
  }

  deleteProject(projectId: number): void {
    this.confirmDialog.confirm({
      messageKey: 'projects.deleteConfirm',
      danger: true
    }).subscribe(confirmed => {
      if (!confirmed) {
        return;
      }
      this.projectService.delete(projectId).subscribe({
        next: () => {
          this.projects = this.projects.filter(p => p.id !== projectId);
          this.selection.retain(this.projects.map(project => project.id));
          const pageIndex = this.pageIndex;
          this.applyFilters();
          this.pageIndex = pageIndex;
          this.updatePage();
          this.notificationService.success('projects.deleteSuccess');
        },
        error: (error) => {
          this.notificationService.error('projects.deleteError');
          console.error('Error deleting project:', error);
        }
      });
    });
  }

  /** Downloads a CSV summary of the chosen year's (or all) projects for the accountant, in the interface's language. */
  exportSummary(year: number | null = new Date().getFullYear()): void {
    if (!this.currentUser?.id) {return;}

    const language = this.translate.getCurrentLang() === 'en' ? 'EN' : 'FR';
    this.projectService.downloadYearlySummary(this.currentUser.id, year, language).subscribe({
      next: (blob) => saveBlob(blob, `indezy-summary-${year ?? 'all'}.csv`),
      error: () => this.notificationService.error('projects.exportError')
    });
  }

  getWorkModeLabel(workMode: string): string {
    return this.translate.instant('projects.workModes.' + workMode);
  }

  getStatusColor(project: ProjectDto): string {
    return this.statusColors[project.status ?? ProjectStatus.CONTACT];
  }

  /** Delivery phase of a signed mission (upcoming / in progress / completed), null for opportunities. */
  getMissionPhaseKey(project: ProjectDto): string | null {
    if (project.status !== ProjectStatus.WON) {
      return null;
    }
    switch (getProjectStatus(project)) {
      case 'upcoming':
        return 'projects.upcoming';
      case 'inProgress':
        return 'projects.inProgress';
      case 'completed':
        return 'projects.completed';
      default:
        return null;
    }
  }

  // Commute methods
  onSortByChange(sortBy: string): void {
    if (sortBy === 'commuteTime') {
      // The shortest commute first: descending would open on the dearest and on those without a time.
      this.filterForm.patchValue({ sortOrder: 'asc' });
      if (!this.commutesLoaded && !this.isCommuteLoading) {
        this.loadCommuteData();
      }
    }
  }

  onTravelModeChange(mode: TravelMode): void {
    this.commuteTravelMode = mode;
    this.commuteData = this.trips[mode];
    this.applyFilters();
  }

  /** Every opportunity's trip by car and by public transport; a failure says so only while sorting by commute. */
  loadCommuteData(): void {
    if (!this.currentUser?.id) {
      return;
    }

    this.isCommuteLoading = true;
    forkJoin({
      DRIVING: this.commuteService.getProjectsSortedByCommute(this.currentUser.id, 'DRIVING'),
      TRANSIT: this.commuteService.getProjectsSortedByCommute(this.currentUser.id, 'TRANSIT')
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: results => {
        this.trips = { DRIVING: byProject(results.DRIVING), TRANSIT: byProject(results.TRANSIT) };
        this.cardCommutes = cardCommutes(this.trips.DRIVING, this.trips.TRANSIT);
        this.commuteData = this.trips[this.commuteTravelMode];
        this.commutesLoaded = true;
        this.isCommuteLoading = false;
        this.applyFilters();
      },
      error: (error) => {
        this.isCommuteLoading = false;
        if (this.filterForm.get('sortBy')?.value === 'commuteTime') {
          this.notificationService.error('projects.commuteLoadError');
        }
        console.error('Error loading commute data:', error);
      }
    });
  }

  /** The chosen way's trip, which the commute sort's monthly time comes from. */
  getCommuteInfo(projectId: number | undefined): CommuteInfoDto | undefined {
    if (!projectId) {
      return undefined;
    }
    return this.commuteData.get(projectId);
  }

  /** The commute's hours a month, to the tenth. */
  monthlyHours(commute: CommuteInfoDto): number {
    return Math.round((commute.monthlySeconds ?? 0) / 360) / 10;
  }

  // Reversion rate methods
  private loadFreelanceProfile(): void {
    if (!this.currentUser?.id) {
      return;
    }
    // Load profile and official contribution estimate together so a faster contributions response never overwrites a saved custom rate.
    forkJoin({
      profile: this.freelanceService.getById(this.currentUser.id).pipe(
        catchError(err => {
          console.error('Error loading freelance profile:', err);
          return of(null);
        })
      ),
      estimate: this.invoiceService.contributions().pipe(catchError(() => of(null)))
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(({ profile, estimate }) => {
      if (profile) {
        this.freelanceProfile = profile;
        if (profile.reversionRate !== undefined && profile.reversionRate !== null) {
          this.reversionRate = profile.reversionRate;
          this.useCustomRate = true;
        }
        if (profile.incomeTaxRate !== undefined && profile.incomeTaxRate !== null) {
          this.incomeTaxRate = profile.incomeTaxRate;
        }
      }
      // The micro-entreprise's official contribution rate (or the member's own) replaces the 40 % estimate.
      if (estimate?.rate !== null && estimate?.rate !== undefined) {
        this.socialChargesRate = estimate.rate;
        this.knownChargesRate = true;
        // A rate the member never set follows it, as the income tax does.
        if (!this.useCustomRate) {
          this.reversionRate = Math.max(0, 100 - this.socialChargesRate - this.incomeTaxRate);
        }
      }
      this.savedReversionRate = this.reversionRate;
      this.savedIncomeTaxRate = this.incomeTaxRate;
    });
  }

  get reversionDirty(): boolean {
    return this.reversionRate !== this.savedReversionRate || this.incomeTaxRate !== this.savedIncomeTaxRate;
  }

  onReversionRateChange(value: string | number): void {
    const rate = ProjectListComponent.toPercent(value, 100);
    if (rate === null) {
      return;
    }
    this.reversionRate = rate;
    this.useCustomRate = true;
  }

  onIncomeTaxRateChange(value: string | number): void {
    const tax = ProjectListComponent.toPercent(value, 50);
    if (tax === null) {
      return;
    }
    this.incomeTaxRate = tax;
    // Derive reversion rate from social charges + tax only when the member has not set a custom reversion rate.
    if (!this.useCustomRate) {
      this.reversionRate = Math.max(0, 100 - this.socialChargesRate - tax);
    }
  }

  /** Parses a percentage typed in a number input, rejecting values outside [0, max]. */
  private static toPercent(value: string | number, max: number): number | null {
    const parsed = typeof value === 'number' ? value : Number.parseFloat(String(value).replace(',', '.'));
    if (!Number.isFinite(parsed) || parsed < 0 || parsed > max) {
      return null;
    }
    return parsed;
  }

  saveReversionRate(): void {
    if (!this.currentUser?.id || !this.freelanceProfile) {
      return;
    }
    const updated = { ...this.freelanceProfile, reversionRate: this.reversionRate, incomeTaxRate: this.incomeTaxRate };
    this.freelanceService.update(this.currentUser.id, updated).subscribe({
      next: (saved) => {
        this.freelanceProfile = saved;
        this.savedReversionRate = this.reversionRate;
        this.savedIncomeTaxRate = this.incomeTaxRate;
        this.notificationService.success('projects.reversion.saved', 2000);
      },
      error: (error: unknown) => {
        if (error instanceof HttpErrorResponse && error.status === 409) {
          this.notificationService.errorWithAction('errors.recordChangedMeanwhile', 'common.reload', 8000)
            .subscribe(() => this.loadFreelanceProfile());
          return;
        }
        this.notificationService.error('projects.reversion.saveError');
      }
    });
  }

  getNetDailyRate(project: ProjectDto): number {
    if (!project.dailyRate) {
      return 0;
    }
    return Math.round(project.dailyRate * this.reversionRate / 100);
  }

  getNetForfait(project: ProjectDto): number {
    if (!project.fixedBudget) {
      return 0;
    }
    return Math.round(project.fixedBudget * this.reversionRate / 100);
  }

  private effectiveDaysPerYear(project: ProjectDto): number {
    return project.daysPerYear || this.freelanceProfile?.billedDaysTarget || this.DEFAULT_DAYS_PER_YEAR;
  }

  getNetMonthly(project: ProjectDto): number {
    const daysPerYear = this.effectiveDaysPerYear(project);
    return Math.round(this.getNetDailyRate(project) * daysPerYear / 12);
  }

  getNetYearly(project: ProjectDto): number {
    const daysPerYear = this.effectiveDaysPerYear(project);
    return Math.round(this.getNetDailyRate(project) * daysPerYear);
  }

  /** Distinct skill tags used across all loaded opportunities, sorted alphabetically. */
  get allProjectTags(): string[] {
    const seen = new Map<string, string>();
    for (const project of this.projects) {
      for (const tag of parseTechTags(project.techStack)) {
        if (!seen.has(tag.toLowerCase())) {
          seen.set(tag.toLowerCase(), tag);
        }
      }
    }
    return [...seen.values()].sort((a, b) => a.localeCompare(b));
  }

  /** Renames a skill tag across opportunities, profile skills, experiences, CV profiles, and saved searches. */
  openRenameTag(): void {
    const tags = this.allProjectTags;
    const freelanceId = this.currentUser?.id ?? this.authService.getUser()?.id;
    if (tags.length === 0 || !freelanceId) {
      return;
    }
    this.dialog.open(RenameTagDialogComponent, { data: { tags }, width: '440px', maxWidth: '95vw', autoFocus: false })
      .afterClosed()
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((result: RenameTagResult | undefined) => {
        if (!result) {
          return;
        }
        this.projectService.renameTag(freelanceId, result.from, result.to)
          .pipe(takeUntilDestroyed(this.destroyRef))
          .subscribe({
            next: count => {
              this.notificationService.success(countKey('projects.skills.renameSuccess', count), 3000, { count });
              this.loadProjects();
            },
            error: (error: HttpErrorResponse) =>
              this.notificationService.error(error.status === 400 ? 'projects.skills.renameRefused' : 'projects.skills.renameError')
          });
      });
  }
}
