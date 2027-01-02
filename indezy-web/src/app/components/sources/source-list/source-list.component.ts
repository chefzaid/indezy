import { Component, OnInit, OnDestroy, ChangeDetectionStrategy, inject } from '@angular/core';
import { DecimalPipe } from '@angular/common';
import { ActivatedRoute, Params, Router, RouterLink } from '@angular/router';
import { FormsModule } from '@angular/forms';
import { MatTableModule } from '@angular/material/table';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatCardModule } from '@angular/material/card';
import { MatChipsModule } from '@angular/material/chips';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatPaginatorModule, PageEvent } from '@angular/material/paginator';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatTooltipModule } from '@angular/material/tooltip';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { MatMenuModule } from '@angular/material/menu';
import { Subject, Subscription, debounceTime, takeUntil } from 'rxjs';
import { TranslateModule, TranslateService } from '@ngx-translate/core';

import { SourceService } from '../../../services/source/source.service';
import { AuthService } from '../../../services/auth/auth.service';
import { SourceDto, SourceType } from '../../../models/source.models';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { PageHeaderComponent } from '../../../shared/components/page-header/page-header.component';
import { LoadFailedComponent } from '../../../shared/components/load-failed/load-failed.component';
import { ListSelectionBarComponent } from '../../../shared/components/list-selection-bar/list-selection-bar.component';
import { IdSelection } from '../../../shared/utils/id-selection';
import { TRANSLATED_PAGINATOR } from '../../../shared/i18n/translated-paginator-intl';
import { countKey } from '../../../shared/utils/count-key';
import { externalUrl } from '../../../shared/utils/external-url';

export type SourceSortKey = 'name' | 'type' | 'projects' | 'conversion' | 'rate' | 'usefulness';
export type ListingFilter = '' | 'listing' | 'direct';

const VALID_SORTS: SourceSortKey[] = ['name', 'type', 'projects', 'conversion', 'rate', 'usefulness'];

@Component({
  selector: 'app-source-list',
  providers: [TRANSLATED_PAGINATOR],
  imports: [PageHeaderComponent, LoadFailedComponent, ListSelectionBarComponent,
    DecimalPipe,
    RouterLink,
    FormsModule,
    MatTableModule,
    MatButtonModule,
    MatIconModule,
    MatCardModule,
    MatChipsModule,
    MatCheckboxModule,
    MatPaginatorModule,
    MatProgressSpinnerModule,
    MatTooltipModule,
    MatFormFieldModule,
    MatInputModule,
    MatSelectModule,
    MatMenuModule,
    TranslateModule
  ],
  templateUrl: './source-list.component.html',
  changeDetection: ChangeDetectionStrategy.Eager,
  styleUrls: ['./source-list.component.scss']
})
export class SourceListComponent implements OnInit, OnDestroy {
  /** The translation key for a count: its singular for one ({@link countKey}). */
  readonly countKey = countKey;
  readonly externalUrl = externalUrl;

  sources: SourceDto[] = [];
  filteredSources: SourceDto[] = [];
  pagedSources: SourceDto[] = [];
  isLoading = false;
  loadFailed = false;
  displayedColumns: string[] = [
    'select', 'name', 'type', 'totalProjects', 'conversionRate', 'averageDailyRate',
    'link', 'popularityRating', 'usefulnessRating', 'actions'
  ];

  readonly sourceTypes = this.sourceService.getSourceTypes();
  readonly selection = new IdSelection();
  deletingSelection = false;
  searchQuery = '';
  typeFilter: SourceType | '' = '';
  listingFilter: ListingFilter = '';
  /** Minimum usefulness rating (0 keeps every source). */
  minRating = 0;
  sortBy: SourceSortKey = 'name';
  pageIndex = 0;
  pageSize = 20;
  readonly pageSizeOptions = [10, 20, 50];

  private readonly destroy$ = new Subject<void>();
  private readonly searchInput$ = new Subject<string>();
  private readonly route = inject(ActivatedRoute);
  private loadSub?: Subscription;

  constructor(
    private readonly sourceService: SourceService,
    private readonly authService: AuthService,
    private readonly router: Router,
    private readonly notificationService: NotificationService,
    private readonly translate: TranslateService,
    private readonly confirmDialog: ConfirmDialogService
  ) {}

  ngOnInit(): void {
    this.readFiltersFromUrl();
    this.searchInput$.pipe(debounceTime(200), takeUntil(this.destroy$)).subscribe(() => this.onFilterChange());
    this.route.queryParamMap.pipe(takeUntil(this.destroy$)).subscribe(params => {
      const q = params.get('q');
      if (q !== null && q !== this.searchQuery) {
        this.searchQuery = q;
        this.applyFilters();
      }
    });
    this.loadSources();
  }

  private readFiltersFromUrl(): void {
    const params = this.route.snapshot.queryParamMap;
    const q = params.get('q');
    if (q) {
      this.searchQuery = q;
    }
    const type = params.get('type') as SourceType | null;
    if (type && this.sourceTypes.includes(type)) {
      this.typeFilter = type;
    }
    const listing = params.get('listing');
    if (listing === 'listing' || listing === 'direct') {
      this.listingFilter = listing;
    }
    const min = Number(params.get('minRating'));
    if (Number.isInteger(min) && min >= 1 && min <= 5) {
      this.minRating = min;
    }
    const sort = params.get('sort') as SourceSortKey | null;
    if (sort && VALID_SORTS.includes(sort)) {
      this.sortBy = sort;
    }
    const page = Number(params.get('page'));
    if (Number.isInteger(page) && page >= 0) {
      this.pageIndex = page;
    }
    const size = Number(params.get('size'));
    if (this.pageSizeOptions.includes(size)) {
      this.pageSize = size;
    }
  }

  private syncUrl(): void {
    const queryParams: Params = {};
    if (this.searchQuery.trim()) {
      queryParams['q'] = this.searchQuery.trim();
    }
    if (this.typeFilter) {
      queryParams['type'] = this.typeFilter;
    }
    if (this.listingFilter) {
      queryParams['listing'] = this.listingFilter;
    }
    if (this.minRating > 0) {
      queryParams['minRating'] = this.minRating;
    }
    if (this.sortBy !== 'name') {
      queryParams['sort'] = this.sortBy;
    }
    if (this.pageIndex > 0) {
      queryParams['page'] = this.pageIndex;
    }
    if (this.pageSize !== 20) {
      queryParams['size'] = this.pageSize;
    }
    void this.router.navigate([], { relativeTo: this.route, queryParams, replaceUrl: true });
  }

  onSearchInput(value: string): void {
    this.searchQuery = value;
    this.searchInput$.next(value);
  }

  onFilterChange(): void {
    this.pageIndex = 0;
    this.applyFilters();
    this.syncUrl();
  }

  applyFilters(): void {
    const search = this.searchQuery.trim().toLowerCase();
    const matches = this.sources.filter(source =>
      this.matchesSearch(source, search) &&
      (!this.typeFilter || source.type === this.typeFilter) &&
      this.matchesListing(source) &&
      (source.usefulnessRating ?? 0) >= this.minRating
    );
    this.filteredSources = matches.sort((a, b) => this.compareSources(a, b));
    const maxPage = Math.max(0, Math.ceil(this.filteredSources.length / this.pageSize) - 1);
    if (this.pageIndex > maxPage) {
      this.pageIndex = 0;
    }
    this.updatePagedSources();
  }

  private matchesListing(source: SourceDto): boolean {
    if (!this.listingFilter) {
      return true;
    }
    return this.listingFilter === 'listing' ? !!source.isListing : !source.isListing;
  }

  onPageChange(event: PageEvent): void {
    this.pageIndex = event.pageIndex;
    this.pageSize = event.pageSize;
    this.updatePagedSources();
    this.syncUrl();
  }

  private updatePagedSources(): void {
    const start = this.pageIndex * this.pageSize;
    this.pagedSources = this.filteredSources.slice(start, start + this.pageSize);
  }

  private compareSources(a: SourceDto, b: SourceDto): number {
    if (this.sortBy === 'type') {
      const cmp = (a.type ?? '').localeCompare(b.type ?? '');
      return cmp !== 0 ? cmp : a.name.localeCompare(b.name);
    }
    if (this.sortBy === 'projects') {
      const cmp = (b.totalProjects ?? 0) - (a.totalProjects ?? 0);
      return cmp !== 0 ? cmp : a.name.localeCompare(b.name);
    }
    if (this.sortBy === 'conversion') {
      const cmp = (b.conversionRate ?? 0) - (a.conversionRate ?? 0);
      return cmp !== 0 ? cmp : (b.wonProjects ?? 0) - (a.wonProjects ?? 0) || a.name.localeCompare(b.name);
    }
    if (this.sortBy === 'rate') {
      const cmp = (b.averageDailyRate ?? 0) - (a.averageDailyRate ?? 0);
      return cmp !== 0 ? cmp : a.name.localeCompare(b.name);
    }
    if (this.sortBy === 'usefulness') {
      const cmp = (b.usefulnessRating ?? 0) - (a.usefulnessRating ?? 0);
      return cmp !== 0 ? cmp : a.name.localeCompare(b.name);
    }
    return a.name.localeCompare(b.name);
  }

  get pageIds(): (number | undefined)[] {
    return this.pagedSources.map(item => item.id);
  }

  get hasActiveFilters(): boolean {
    return !!(this.searchQuery || this.typeFilter || this.listingFilter || this.minRating);
  }

  clearFilters(): void {
    this.searchQuery = '';
    this.typeFilter = '';
    this.listingFilter = '';
    this.minRating = 0;
    this.pageIndex = 0;
    this.applyFilters();
    this.syncUrl();
  }

  private matchesSearch(source: SourceDto, search: string): boolean {
    if (!search) {return true;}
    const haystack = [source.name, source.notes, source.link].filter(Boolean).join(' ').toLowerCase();
    return haystack.includes(search);
  }

  ngOnDestroy(): void {
    this.destroy$.next();
    this.destroy$.complete();
  }

  loadSources(): void {
    const user = this.authService.getUser();
    if (!user?.id) {return;}
    this.loadSub?.unsubscribe();
    this.isLoading = true;
    this.loadFailed = false;

    this.loadSub = this.sourceService.getByFreelanceId(user.id)
      .pipe(takeUntil(this.destroy$))
      .subscribe({
        next: (sources) => {
          this.sources = sources;
          this.selection.retain(sources.map(item => item.id));
          this.applyFilters();
          this.isLoading = false;
        },
        error: () => {
          this.notificationService.error('errors.loadingSources');
          this.loadFailed = true;
          this.isLoading = false;
        }
      });
  }

  onCreate(): void {
    void this.router.navigate(['/sources/new']);
  }

  onEdit(source: SourceDto): void {
    void this.router.navigate(['/sources', source.id, 'edit']);
  }

  mergeTargets(source: SourceDto): SourceDto[] {
    return this.sources
      .filter(candidate => candidate.id !== undefined && candidate.id !== source.id)
      .sort((a, b) => a.name.localeCompare(b.name));
  }

  merging = false;

  onMerge(source: SourceDto, target: SourceDto): void {
    if (!source.id || !target.id || this.merging) {
      return;
    }
    this.confirmDialog.confirm({
      titleKey: 'sources.mergeTitle',
      messageKey: 'sources.confirmMerge',
      messageParams: { source: source.name, target: target.name },
      confirmKey: 'sources.mergeConfirm',
      danger: true
    }).pipe(takeUntil(this.destroy$)).subscribe(confirmed => {
      if (!confirmed || this.merging) {
        return;
      }
      this.merging = true;
      this.sourceService.merge(source.id!, target.id!)
        .pipe(takeUntil(this.destroy$))
        .subscribe({
          next: () => {
            this.merging = false;
            this.notificationService.success('sources.mergeSuccess', 3000, { source: source.name, target: target.name });
            this.loadSources();
          },
          error: () => {
            this.merging = false;
            this.notificationService.error('errors.mergingSource');
          }
        });
    });
  }

  readonly deletingIds = new Set<number>();

  onDelete(source: SourceDto): void {
    if (!source.id) {
      this.notificationService.error('errors.missingSourceId');
      return;
    }
    const sourceId = source.id;
    if (this.deletingIds.has(sourceId)) {
      return;
    }
    this.confirmDialog.confirm({
      messageKey: 'sources.confirmDelete',
      messageParams: { name: source.name },
      danger: true
    }).pipe(takeUntil(this.destroy$)).subscribe(confirmed => {
      if (!confirmed || this.deletingIds.has(sourceId)) {
        return;
      }
      this.deletingIds.add(sourceId);
      this.sourceService.delete(sourceId)
        .pipe(takeUntil(this.destroy$))
        .subscribe({
          next: () => {
            this.deletingIds.delete(sourceId);
            this.notificationService.success('sources.deleteSuccess', 2000);
            this.loadSources();
          },
          error: () => {
            this.deletingIds.delete(sourceId);
            this.notificationService.error('errors.deletingSource');
          }
        });
    });
  }

  deleteSelected(): void {
    const ids = this.selection.ids;
    if (!ids.length || this.deletingSelection) {
      return;
    }
    this.confirmDialog.confirm({
      messageKey: countKey('sources.confirmBulkDelete', ids.length),
      messageParams: { count: ids.length },
      confirmKey: 'common.delete',
      danger: true
    }).pipe(takeUntil(this.destroy$)).subscribe(confirmed => {
      if (!confirmed || this.deletingSelection) {
        return;
      }
      this.deletingSelection = true;
      this.sourceService.bulkDelete(ids)
        .pipe(takeUntil(this.destroy$))
        .subscribe({
          next: () => {
            this.deletingSelection = false;
            this.selection.clear();
            this.notificationService.success(countKey('sources.bulkDeleted', ids.length), 3000, { count: ids.length });
            this.loadSources();
          },
          error: () => {
            this.deletingSelection = false;
            this.notificationService.error('errors.deletingSource');
            this.loadSources();
          }
        });
    });
  }

  getTypeLabel(type: SourceType): string {
    return this.translate.instant('sources.types.' + type);
  }

  getTypeIcon(type: SourceType): string {
    const icons: Record<SourceType, string> = {
      'JOB_BOARD': 'work',
      'SOCIAL_MEDIA': 'share',
      'EMAIL': 'email',
      'CALL': 'phone',
      'SMS': 'sms',
      'REFERRAL': 'handshake',
      'NETWORK': 'hub'
    };
    return icons[type] || 'source';
  }

  getRatingDisplay(rating?: number): string {
    if (!rating) {return '-';}
    return '★'.repeat(rating) + '☆'.repeat(5 - rating);
  }
}
