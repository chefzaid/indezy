import { Component, OnInit, OnDestroy, ChangeDetectionStrategy, inject } from '@angular/core';
import { ActivatedRoute, Router, RouterModule } from '@angular/router';
import { MatTableModule } from '@angular/material/table';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatCardModule } from '@angular/material/card';
import { MatInputModule } from '@angular/material/input';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatSelectModule } from '@angular/material/select';
import { MatTooltipModule } from '@angular/material/tooltip';
import { MatPaginatorModule, PageEvent } from '@angular/material/paginator';
import { ReactiveFormsModule, FormBuilder, FormGroup } from '@angular/forms';
import { Subject, Subscription, takeUntil, debounceTime } from 'rxjs';
import { TranslateModule } from '@ngx-translate/core';
import { ClientService } from '../../../services/client/client.service';
import { ClientDto } from '../../../models';
import { LoadingComponent } from '../../../shared/components/loading/loading.component';
import { LoadFailedComponent } from '../../../shared/components/load-failed/load-failed.component';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { IdSelection } from '../../../shared/utils/id-selection';
import { ListSelectionBarComponent } from '../../../shared/components/list-selection-bar/list-selection-bar.component';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { PageHeaderComponent } from '../../../shared/components/page-header/page-header.component';
import { TRANSLATED_PAGINATOR } from '../../../shared/i18n/translated-paginator-intl';
import { countKey } from '../../../shared/utils/count-key';
import { saveBlob } from '../../../shared/utils/download-file';

export type ClientTypeFilter = 'ALL' | 'FINAL' | 'ESN' | 'BLACKLISTED';
export type ClientSortField = 'name' | 'city' | 'rating' | 'projects';

interface ClientFilterValues {
  searchQuery: string;
  type: ClientTypeFilter;
  city: string;
  sortBy: ClientSortField;
  sortOrder: 'asc' | 'desc';
}

const DEFAULT_FILTERS: ClientFilterValues = {
  searchQuery: '',
  type: 'ALL',
  city: '',
  sortBy: 'name',
  sortOrder: 'asc'
};

@Component({
  providers: [TRANSLATED_PAGINATOR],
    selector: 'app-client-list',
    imports: [PageHeaderComponent, 
    RouterModule,
    ReactiveFormsModule,
    MatTableModule,
    MatButtonModule,
    MatIconModule,
    MatCardModule,
    MatInputModule,
    MatFormFieldModule,
    MatSelectModule,
    MatTooltipModule,
    MatPaginatorModule,
    LoadingComponent,
    LoadFailedComponent,
    TranslateModule,
    MatCheckboxModule,
    ListSelectionBarComponent
],
    templateUrl: './client-list.component.html',
    changeDetection: ChangeDetectionStrategy.Eager,
    styleUrls: ['./client-list.component.scss']
})
export class ClientListComponent implements OnInit, OnDestroy {
  /** The translation key for a count: its singular for one ({@link countKey}). */
  readonly countKey = countKey;

  clients: ClientDto[] = [];
  filteredClients: ClientDto[] = [];
  pagedClients: ClientDto[] = [];
  cities: string[] = [];
  displayedColumns: string[] = ['select', 'name', 'type', 'city', 'projects', 'contacts', 'actions'];
  /** The clients picked to delete at once. */
  readonly selection = new IdSelection();
  deletingSelection = false;
  isLoading = false;
  loadFailed = false;
  /** Glassdoor snapshot params forwarded from the browser extension to the chosen client's detail page. */
  glassdoorParams: Record<string, string> | null = null;

  pageIndex = 0;
  pageSize = 25;
  readonly pageSizeOptions = [25, 50, 100];

  readonly typeOptions: { value: ClientTypeFilter; labelKey: string }[] = [
    { value: 'ALL', labelKey: 'clients.allTypes' },
    { value: 'FINAL', labelKey: 'clients.finalClients' },
    { value: 'ESN', labelKey: 'clients.esnPlural' },
    { value: 'BLACKLISTED', labelKey: 'clients.blacklistedPlural' }
  ];

  readonly sortOptions: { value: ClientSortField; labelKey: string }[] = [
    { value: 'name', labelKey: 'clients.name' },
    { value: 'city', labelKey: 'clients.city' },
    { value: 'rating', labelKey: 'clients.form.rating' },
    { value: 'projects', labelKey: 'clients.projectCount' }
  ];

  filterForm: FormGroup;

  private readonly route = inject(ActivatedRoute, { optional: true });
  private readonly destroy$ = new Subject<void>();
  private loadSub?: Subscription;
  private initializedFromRoute = false;

  constructor(
    private readonly clientService: ClientService,
    private readonly notificationService: NotificationService,
    private readonly fb: FormBuilder,
    private readonly router: Router,
    private readonly confirmDialog: ConfirmDialogService
  ) {
    this.filterForm = this.fb.group({ ...DEFAULT_FILTERS });
    this.filterForm.valueChanges.pipe(
      debounceTime(150),
      takeUntil(this.destroy$)
    ).subscribe(() => {
      this.pageIndex = 0;
      this.applyFilters(true);
    });
  }

  ngOnInit(): void {
    this.restoreFromUrl();
    this.loadClients();
  }

  ngOnDestroy(): void {
    this.destroy$.next();
    this.destroy$.complete();
  }

  loadClients(): void {
    this.loadSub?.unsubscribe();
    this.isLoading = true;
    this.loadFailed = false;
    this.loadSub = this.clientService.getForCurrentFreelance()
      .pipe(takeUntil(this.destroy$))
      .subscribe({
        next: (clients) => {
          this.clients = clients;
          this.selection.retain(clients.map(item => item.id));
          this.cities = [...new Set(clients.map(client => client.city).filter(Boolean))]
            .sort((a, b) => a.localeCompare(b));
          this.isLoading = false;
          this.applyFilters();
        },
        error: (error) => {
          console.error('Error loading clients:', error);
          this.notificationService.error('errors.loadingClients');
          this.loadFailed = true;
          this.isLoading = false;
        }
      });
  }

  applyFilters(syncUrl = false): void {
    const filters: ClientFilterValues = { ...DEFAULT_FILTERS, ...this.filterForm.value };
    const query = filters.searchQuery.trim().toLowerCase();
    const filtered = this.clients.filter(client =>
      this.matchesType(client, filters.type) &&
      (!filters.city || client.city === filters.city) &&
      (!query || [client.companyName, client.city, client.address, client.notes, client.domain, client.siren, client.vatNumber]
        .some(value => value?.toLowerCase().includes(query)))
    );
    this.filteredClients = this.sortClients(filtered, filters.sortBy, filters.sortOrder);
    if (!this.initializedFromRoute) {
      this.initializedFromRoute = true;
    } else if (syncUrl) {
      this.syncUrl(filters);
    }
    this.updatePage();
  }

  private restoreFromUrl(): void {
    const params = this.route?.snapshot?.queryParamMap;
    if (!params) {
      return;
    }
    const type = params.get('type') as ClientTypeFilter | null;
    const sortBy = params.get('sort') as ClientSortField | null;
    const sortOrder = params.get('order');
    const validTypes: ClientTypeFilter[] = ['ALL', 'FINAL', 'ESN', 'BLACKLISTED'];
    const validSorts: ClientSortField[] = ['name', 'city', 'rating', 'projects'];
    this.filterForm.patchValue({
      searchQuery: params.get('q') ?? '',
      type: type && validTypes.includes(type) ? type : DEFAULT_FILTERS.type,
      city: params.get('city') ?? '',
      sortBy: sortBy && validSorts.includes(sortBy) ? sortBy : DEFAULT_FILTERS.sortBy,
      sortOrder: sortOrder === 'desc' ? 'desc' : 'asc'
    }, { emitEvent: false });
    const page = Number(params.get('page'));
    const size = Number(params.get('size'));
    if (Number.isInteger(page) && page >= 0) {
      this.pageIndex = page;
    }
    if (this.pageSizeOptions.includes(size)) {
      this.pageSize = size;
    }
    const gdKeys = ['gdRating', 'gdRecommend', 'gdCeo', 'gdCount', 'gdUrl'];
    const gd: Record<string, string> = {};
    for (const k of gdKeys) {
      const val = params.get(k);
      if (val) {
        gd[k] = val;
      }
    }
    this.glassdoorParams = gd['gdRating'] ? gd : null;
  }

  private syncUrl(filters: ClientFilterValues): void {
    if (!this.route) {
      return;
    }
    const queryParams: Record<string, string | null> = {
      ...(this.glassdoorParams ?? {}),
      q: filters.searchQuery.trim() || null,
      type: filters.type !== DEFAULT_FILTERS.type ? filters.type : null,
      city: filters.city || null,
      sort: filters.sortBy !== DEFAULT_FILTERS.sortBy ? filters.sortBy : null,
      order: filters.sortOrder !== DEFAULT_FILTERS.sortOrder ? filters.sortOrder : null,
      page: this.pageIndex > 0 ? String(this.pageIndex) : null,
      size: this.pageSize !== 25 ? String(this.pageSize) : null
    };
    void this.router.navigate([], { relativeTo: this.route, queryParams, replaceUrl: true });
  }

  exportCsv(): void {
    const headers = ['Company', 'Type', 'City', 'Address', 'Website', 'SIREN', 'VAT', 'Rating', 'Projects', 'Contacts', 'Blacklisted', 'Notes'];
    const escape = (raw: string | number | boolean | null | undefined): string => {
      const value = String(raw ?? '');
      const safe = /^[=+\-@\t\r]/.test(value) ? `'${value}` : value;
      return `"${safe.replaceAll('"', '""')}"`;
    };
    const rows = this.filteredClients.map(c => [
      c.companyName,
      c.isFinal === false ? 'ESN' : 'Final',
      c.city,
      c.address ?? '',
      c.domain ?? '',
      c.siren ?? '',
      c.vatNumber ?? '',
      c.rating ?? '',
      c.totalProjects ?? 0,
      c.totalContacts ?? 0,
      c.isBlacklisted ? 'Yes' : 'No',
      c.notes ?? ''
    ].map(escape).join(';'));
    const csv = `\uFEFF${headers.map(escape).join(';')}\r\n${rows.join('\r\n')}`;
    saveBlob(new Blob([csv], { type: 'text/csv;charset=utf-8' }), 'clients.csv');
  }

  hasActiveFilters(): boolean {
    const filters: ClientFilterValues = { ...DEFAULT_FILTERS, ...this.filterForm.value };
    return !!filters.searchQuery.trim() || filters.type !== 'ALL' || !!filters.city;
  }

  clearFilters(): void {
    this.pageIndex = 0;
    this.filterForm.reset({ ...DEFAULT_FILTERS });
  }

  onPageChange(event: PageEvent): void {
    this.pageIndex = event.pageIndex;
    this.pageSize = event.pageSize;
    this.updatePage();
    this.syncUrl({ ...DEFAULT_FILTERS, ...this.filterForm.value });
  }

  openClient(client: ClientDto): void {
    if (this.glassdoorParams) {
      void this.router.navigate(['/clients', client.id], { queryParams: this.glassdoorParams });
    } else {
      void this.router.navigate(['/clients', client.id]);
    }
  }

  readonly deletingIds = new Set<number>();

  deleteClient(client: ClientDto): void {
    if (this.deletingIds.has(client.id)) {
      return;
    }
    this.confirmDialog.confirm({
      messageKey: 'clients.confirmDelete',
      messageParams: { name: client.companyName },
      danger: true
    }).pipe(takeUntil(this.destroy$)).subscribe(confirmed => {
      if (!confirmed || this.deletingIds.has(client.id)) {
        return;
      }
      this.deletingIds.add(client.id);
      this.clientService.delete(client.id)
        .pipe(takeUntil(this.destroy$))
        .subscribe({
          next: () => {
            this.deletingIds.delete(client.id);
            this.notificationService.success('clients.deleteSuccess');
            this.loadClients();
          },
          error: (error) => {
            this.deletingIds.delete(client.id);
            console.error('Error deleting client:', error);
            this.notificationService.error(
              error?.status === 409 ? 'clients.deleteInUse' : 'errors.deletingClient', 5000);
          }
        });
    });
  }

  /** External link for the client's website, tolerating values typed without a scheme. */
  websiteUrl(client: ClientDto): string | null {
    const value = client.domain?.trim();
    if (!value || !value.includes('.')) {
      return null;
    }
    return /^https?:\/\//i.test(value) ? value : `https://${value}`;
  }

  private matchesType(client: ClientDto, type: ClientTypeFilter): boolean {
    switch (type) {
      case 'FINAL':
        return client.isFinal !== false;
      case 'ESN':
        return client.isFinal === false;
      case 'BLACKLISTED':
        return !!client.isBlacklisted;
      default:
        return true;
    }
  }

  private sortClients(clients: ClientDto[], sortBy: ClientSortField, sortOrder: 'asc' | 'desc'): ClientDto[] {
    const direction = sortOrder === 'desc' ? -1 : 1;
    const value = (client: ClientDto): string | number => {
      switch (sortBy) {
        case 'city':
          return client.city?.toLowerCase() ?? '';
        case 'rating':
          return client.rating ?? 0;
        case 'projects':
          return client.totalProjects ?? 0;
        default:
          return client.companyName?.toLowerCase() ?? '';
      }
    };
    return [...clients].sort((a, b) => {
      const aValue = value(a);
      const bValue = value(b);
      const comparison = typeof aValue === 'number' && typeof bValue === 'number'
        ? aValue - bValue
        : String(aValue).localeCompare(String(bValue));
      return comparison * direction;
    });
  }

  private updatePage(): void {
    const lastPage = Math.max(0, Math.ceil(this.filteredClients.length / this.pageSize) - 1);
    this.pageIndex = Math.min(this.pageIndex, lastPage);
    const start = this.pageIndex * this.pageSize;
    this.pagedClients = this.filteredClients.slice(start, start + this.pageSize);
  }

  get pageIds(): (number | undefined)[] {
    return this.pagedClients.map(item => item.id);
  }

  /** Deletes the picked clients once confirmed, and says how many were kept for their missions. */
  deleteSelected(): void {
    const ids = this.selection.ids;
    if (!ids.length || this.deletingSelection) {
      return;
    }
    this.confirmDialog.confirm({
      messageKey: countKey('clients.confirmBulkDelete', ids.length),
      messageParams: { count: ids.length },
      confirmKey: 'common.delete',
      danger: true
    }).pipe(takeUntil(this.destroy$)).subscribe(confirmed => {
      if (!confirmed || this.deletingSelection) {
        return;
      }
      this.deletingSelection = true;
      this.clientService.deleteAll(ids).pipe(takeUntil(this.destroy$)).subscribe({
        next: ({ deleted, kept }) => {
          this.deletingSelection = false;
          this.notificationService.success(kept ? 'clients.bulkDeletedSomeKept' : countKey('clients.bulkDeleted', deleted), 5000, { deleted, kept });
          this.selection.clear();
          this.loadClients();
        },
        error: () => {
          this.deletingSelection = false;
          this.notificationService.error('clients.bulkDeleteError');
        }
      });
    });
  }
}
