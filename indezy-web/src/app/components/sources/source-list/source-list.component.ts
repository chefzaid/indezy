import { Component, OnInit, OnDestroy, ChangeDetectionStrategy, inject } from '@angular/core';

import { ActivatedRoute, Router } from '@angular/router';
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
import { Subject, debounceTime, forkJoin, takeUntil } from 'rxjs';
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

@Component({
  selector: 'app-source-list',
  providers: [TRANSLATED_PAGINATOR],
  imports: [PageHeaderComponent, LoadFailedComponent, ListSelectionBarComponent,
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
  displayedColumns: string[] = ['select', 'name', 'type', 'totalProjects', 'link', 'popularityRating', 'usefulnessRating', 'actions'];

  readonly sourceTypes = this.sourceService.getSourceTypes();
  readonly selection = new IdSelection();
  deletingSelection = false;
  searchQuery = '';
  typeFilter: SourceType | '' = '';
  /** Minimum usefulness rating (0 keeps every source). */
  minRating = 0;
  sortBy: 'name' | 'type' | 'projects' | 'usefulness' = 'name';
  pageIndex = 0;
  pageSize = 20;
  readonly pageSizeOptions = [10, 20, 50];

  private readonly destroy$ = new Subject<void>();
  private readonly searchInput$ = new Subject<string>();
  private readonly route = inject(ActivatedRoute);

  constructor(
    private readonly sourceService: SourceService,
    private readonly authService: AuthService,
    private readonly router: Router,
    private readonly notificationService: NotificationService,
    private readonly translate: TranslateService,
    private readonly confirmDialog: ConfirmDialogService
  ) {}

  ngOnInit(): void {
    this.searchInput$.pipe(debounceTime(200), takeUntil(this.destroy$)).subscribe(() => this.onFilterChange());
    this.route.queryParamMap.pipe(takeUntil(this.destroy$)).subscribe(params => {
      const q = params.get('q');
      if (q !== null) {
        this.searchQuery = q;
        this.onFilterChange();
      }
    });
    this.loadSources();
  }

  onSearchInput(value: string): void {
    this.searchQuery = value;
    this.searchInput$.next(value);
  }

  onFilterChange(): void {
    this.pageIndex = 0;
    this.applyFilters();
  }

  applyFilters(): void {
    const search = this.searchQuery.trim().toLowerCase();
    const matches = this.sources.filter(source =>
      this.matchesSearch(source, search) &&
      (!this.typeFilter || source.type === this.typeFilter) &&
      (source.usefulnessRating ?? 0) >= this.minRating
    );
    this.filteredSources = matches.sort((a, b) => this.compareSources(a, b));
    const maxPage = Math.max(0, Math.ceil(this.filteredSources.length / this.pageSize) - 1);
    if (this.pageIndex > maxPage) {
      this.pageIndex = 0;
    }
    this.updatePagedSources();
  }

  onPageChange(event: PageEvent): void {
    this.pageIndex = event.pageIndex;
    this.pageSize = event.pageSize;
    this.updatePagedSources();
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
    if (this.sortBy === 'usefulness') {
      const cmp = (b.usefulnessRating ?? 0) - (a.usefulnessRating ?? 0);
      return cmp !== 0 ? cmp : a.name.localeCompare(b.name);
    }
    return a.name.localeCompare(b.name);
  }

  get pageIds(): (number | undefined)[] {
    return this.pagedSources.map(item => item.id);
  }

  clearFilters(): void {
    this.searchQuery = '';
    this.typeFilter = '';
    this.minRating = 0;
    this.pageIndex = 0;
    this.applyFilters();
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
    this.isLoading = true;
    this.loadFailed = false;

    this.sourceService.getByFreelanceId(user.id)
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

  onDelete(source: SourceDto): void {
    if (!source.id) {
      this.notificationService.error('errors.missingSourceId');
      return;
    }
    const sourceId = source.id;
    this.confirmDialog.confirm({
      messageKey: 'sources.confirmDelete',
      messageParams: { name: source.name },
      danger: true
    }).subscribe(confirmed => {
      if (!confirmed) {
        return;
      }
      this.sourceService.delete(sourceId)
        .pipe(takeUntil(this.destroy$))
        .subscribe({
          next: () => {
            this.notificationService.success('sources.deleteSuccess', 2000);
            this.loadSources();
          },
          error: () => {
            this.notificationService.error('errors.deletingSource');
          }
        });
    });
  }

  deleteSelected(): void {
    const ids = this.selection.ids;
    if (!ids.length) {
      return;
    }
    this.confirmDialog.confirm({
      messageKey: countKey('sources.confirmBulkDelete', ids.length),
      messageParams: { count: ids.length },
      confirmKey: 'common.delete',
      danger: true
    }).subscribe(confirmed => {
      if (!confirmed) {
        return;
      }
      this.deletingSelection = true;
      forkJoin(ids.map(id => this.sourceService.delete(id)))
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
      'SMS': 'sms'
    };
    return icons[type] || 'source';
  }

  getRatingDisplay(rating?: number): string {
    if (!rating) {return '-';}
    return '★'.repeat(rating) + '☆'.repeat(5 - rating);
  }
}
