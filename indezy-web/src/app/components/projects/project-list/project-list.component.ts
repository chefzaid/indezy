import { HttpErrorResponse } from '@angular/common/http';
import { Component, DestroyRef, ElementRef, Injector, Input, OnInit, ViewChild, afterNextRender, inject, ChangeDetectionStrategy } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Subscription, debounce, of, timer } from 'rxjs';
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
  ProjectFilterValues
} from '../../../services/project/project-filter.util';
import {
  PROJECT_DURATION_OPTIONS,
  PROJECT_SORT_OPTIONS,
  PROJECT_STATUS_OPTIONS,
  PROJECT_WORK_MODE_OPTIONS,
  ProjectListFilterState
} from './project-list-filter-state.helper';
import { ProjectDto, User, FreelanceDto, ProjectStatus, PROJECT_STATUS_COLORS, DEFAULT_DAYS_PER_YEAR } from '../../../models';
import { TravelMode, CommuteInfoDto } from '../../../models/commute.models';
import { KeyboardShortcutsService } from '../../../shared/shortcuts/keyboard-shortcuts.service';
import { saveBlob } from '../../../shared/utils/download-file';
import { IdSelection } from '../../../shared/utils/id-selection';
import { filtersFromParams, filtersToParams } from '../../../services/project/project-filter-url';
import { ProjectSelectionBarComponent } from '../../project-selection-bar/project-selection-bar.component';
import { PageHeaderComponent } from '../../../shared/components/page-header/page-header.component';
import { CardCommute } from './project-list-commutes';
import {
  collectProjectTags,
  computeNetDailyRate,
  computeNetForfait,
  computeNetMonthly,
  computeNetYearly
} from './project-reversion';
import { ProjectCommuteReversionHelper } from './project-commute-reversion.helper';
import { ProjectAdvancedFiltersComponent } from './advanced-filters/project-advanced-filters.component';
import { ProjectNetCalculatorBarComponent } from './net-calculator-bar/project-net-calculator-bar.component';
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
        ProjectNetCalculatorBarComponent,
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

  /** The taux de réversion: the share of the gross daily rate the freelance keeps, in percent. */
  freelanceProfile: FreelanceDto | null = null;
  reversionRate = 55;
  incomeTaxRate = 5;
  useCustomRate = false;
  readonly DEFAULT_DAYS_PER_YEAR = DEFAULT_DAYS_PER_YEAR;
  /** Social charges taken from the gross, with the income tax, when deriving the reversion rate, without an official rate. */
  static readonly SOCIAL_CHARGES_RATE = 40;

  /** The social charges used: the micro-entreprise's official rate (or the member's own) when known, else 40 %. */
  socialChargesRate = ProjectListComponent.SOCIAL_CHARGES_RATE;
  /** Whether {@link socialChargesRate} is the official micro-entreprise rate or the member's own rather than the estimate. */
  knownChargesRate = false;

  workModeOptions = PROJECT_WORK_MODE_OPTIONS;
  statusOptions = PROJECT_STATUS_OPTIONS;
  readonly statusColors = PROJECT_STATUS_COLORS;
  durationOptions = PROJECT_DURATION_OPTIONS;
  sortOptions = PROJECT_SORT_OPTIONS;

  seasons: Season[] = [];
  sources: SourceDto[] = [];
  readonly exportYears = [new Date().getFullYear(), new Date().getFullYear() - 1, new Date().getFullYear() - 2];

  readonly destroyRef = inject(DestroyRef);
  private readonly seasonService = inject(SeasonService);
  private readonly sourceService = inject(SourceService);
  readonly invoiceService = inject(InvoiceService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly commuteReversion = new ProjectCommuteReversionHelper(this);

  constructor(
    private readonly projectService: ProjectService,
    readonly freelanceService: FreelanceService,
    readonly commuteService: CommuteService,
    private readonly authService: AuthService,
    private readonly fb: FormBuilder,
    readonly notificationService: NotificationService,
    private readonly translate: TranslateService,
    private readonly confirmDialog: ConfirmDialogService
  ) {
    this.filterForm = ProjectListFilterState.buildFilterForm(this.fb);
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

  private loadSub?: Subscription;

  /** Loads the opportunities; quietly after a bulk action, so the list and its selection bar stay in place meanwhile. */
  loadProjects(quiet = false): void {
    if (!this.currentUser?.id) {
      return;
    }

    this.loadSub?.unsubscribe();
    this.isLoading = !quiet;
    this.loadFailed = false;
    this.loadSub = this.projectService.getByFreelanceId(this.currentUser.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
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
    this.filteredProjects = ProjectListFilterState.computeFiltered(this.projects, filters, this.skillNames, this.commuteData);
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
    const slice = ProjectListFilterState.slicePage(this.filteredProjects, this.pageIndex, this.pageSize);
    this.pageIndex = slice.pageIndex;
    this.pagedProjects = slice.paged;
  }

  toggleFilters(): void {
    this.filtersExpanded = !this.filtersExpanded;
  }

  getFilterCount(): number {
    return ProjectListFilterState.countActive(this.filterForm.value);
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
    return ProjectListFilterState.missionPhaseKey(project);
  }

  // Commute methods
  onSortByChange(sortBy: string): void {
    this.commuteReversion.onSortByChange(sortBy);
  }

  onTravelModeChange(mode: TravelMode): void {
    this.commuteReversion.onTravelModeChange(mode);
  }

  /** Every opportunity's trip by car and by public transport; a failure says so only while sorting by commute. */
  loadCommuteData(): void {
    this.commuteReversion.loadCommuteData();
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
    this.commuteReversion.loadFreelanceProfile();
  }

  get reversionDirty(): boolean {
    return this.commuteReversion.reversionDirty;
  }

  onReversionRateChange(value: string | number): void {
    this.commuteReversion.onReversionRateChange(value);
  }

  onIncomeTaxRateChange(value: string | number): void {
    this.commuteReversion.onIncomeTaxRateChange(value);
  }

  savingReversion = false;

  saveReversionRate(): void {
    this.commuteReversion.saveReversionRate();
  }

  getNetDailyRate(project: ProjectDto): number {
    return computeNetDailyRate(project, this.reversionRate);
  }

  getNetForfait(project: ProjectDto): number {
    return computeNetForfait(project, this.reversionRate);
  }

  getNetMonthly(project: ProjectDto): number {
    return computeNetMonthly(project, this.reversionRate, this.freelanceProfile?.billedDaysTarget, this.DEFAULT_DAYS_PER_YEAR);
  }

  getNetYearly(project: ProjectDto): number {
    return computeNetYearly(project, this.reversionRate, this.freelanceProfile?.billedDaysTarget, this.DEFAULT_DAYS_PER_YEAR);
  }

  private cachedTagsSource: ProjectDto[] | null = null;
  private cachedTags: string[] = [];

  /** Distinct skill tags used across all loaded opportunities, sorted alphabetically (memoized by projects reference). */
  get allProjectTags(): string[] {
    if (this.cachedTagsSource !== this.projects) {
      this.cachedTagsSource = this.projects;
      this.cachedTags = collectProjectTags(this.projects);
    }
    return this.cachedTags;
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
