import { Component, OnInit, OnDestroy, ChangeDetectionStrategy, LOCALE_ID, inject } from '@angular/core';
import { DatePipe } from '@angular/common';

import { ActivatedRoute, Router, RouterModule } from '@angular/router';
import { FormsModule } from '@angular/forms';
import { MatTableModule } from '@angular/material/table';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatSelectModule } from '@angular/material/select';
import { MatCardModule } from '@angular/material/card';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatDialog } from '@angular/material/dialog';
import { MatMenuModule } from '@angular/material/menu';
import { MatPaginatorModule, PageEvent } from '@angular/material/paginator';
import { MatTooltipModule } from '@angular/material/tooltip';
import { Subject, Subscription, takeUntil, debounceTime, distinctUntilChanged } from 'rxjs';
import { TranslateModule, TranslateService } from '@ngx-translate/core';

import { ContactService } from '../../../services/contact/contact.service';
import { ClientService } from '../../../services/client/client.service';
import { AuthService } from '../../../services/auth/auth.service';
import { ContactImportDialogComponent, ContactImportDialogResult } from '../contact-import-dialog/contact-import-dialog.component';
import { ContactDto, ClientDto, contactName } from '../../../models';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { IdSelection } from '../../../shared/utils/id-selection';
import { ListSelectionBarComponent } from '../../../shared/components/list-selection-bar/list-selection-bar.component';
import { LoadFailedComponent } from '../../../shared/components/load-failed/load-failed.component';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { relativeDay } from '../../../shared/utils/relative-time';
import { resolvedLocale } from '../../../shared/locale/app-locale';
import { PageHeaderComponent } from '../../../shared/components/page-header/page-header.component';
import { countKey } from '../../../shared/utils/count-key';
import { saveBlob } from '../../../shared/utils/download-file';
import { TRANSLATED_PAGINATOR } from '../../../shared/i18n/translated-paginator-intl';

export type ContactStatusFilter = 'all' | 'doNotContact' | 'anonymized' | 'neverContacted';

@Component({
    selector: 'app-contact-list',
    providers: [TRANSLATED_PAGINATOR],
    imports: [PageHeaderComponent, 
    RouterModule,
    FormsModule,
    MatTableModule,
    MatButtonModule,
    MatIconModule,
    MatInputModule,
    MatFormFieldModule,
    MatSelectModule,
    MatCardModule,
    MatProgressSpinnerModule,
    MatMenuModule,
    MatPaginatorModule,
    MatTooltipModule,
    TranslateModule,
    DatePipe,
    MatCheckboxModule,
    ListSelectionBarComponent,
    LoadFailedComponent
],
    templateUrl: './contact-list.component.html',
    changeDetection: ChangeDetectionStrategy.Eager,
    styleUrls: ['./contact-list.component.scss']
})
export class ContactListComponent implements OnInit, OnDestroy {
  /** The translation key for a count: its singular for one ({@link countKey}). */
  readonly countKey = countKey;

  contacts: ContactDto[] = [];
  filteredContacts: ContactDto[] = [];
  pagedContacts: ContactDto[] = [];
  clients: ClientDto[] = [];
  isLoading = false;
  loadFailed = false;
  searchQuery = '';
  selectedClient: number | '' = '';
  statusFilter: ContactStatusFilter = 'all';
  sortBy: 'name' | 'client' | 'lastContact' = 'name';
  pageIndex = 0;
  pageSize = 20;
  readonly pageSizeOptions = [10, 20, 50];

  displayedColumns: string[] = ['select', 'name', 'jobTitle', 'email', 'phone', 'client', 'lastContact', 'actions'];
  /** The contacts picked to delete at once. */
  readonly selection = new IdSelection();
  deletingSelection = false;

  private readonly locale = inject(LOCALE_ID);
  private readonly authService = inject(AuthService);
  private readonly route = inject(ActivatedRoute, { optional: true });
  private readonly destroy$ = new Subject<void>();
  private readonly searchSubject = new Subject<string>();
  private contactsSub?: Subscription;
  private clientsSub?: Subscription;

  constructor(
    private readonly contactService: ContactService,
    private readonly clientService: ClientService,
    private readonly router: Router,
    private readonly dialog: MatDialog,
    private readonly notificationService: NotificationService,
    private readonly translate: TranslateService,
    private readonly confirmDialog: ConfirmDialogService
  ) {
    this.searchSubject.pipe(
      debounceTime(200),
      distinctUntilChanged(),
      takeUntil(this.destroy$)
    ).subscribe(() => {
      this.pageIndex = 0;
      this.applyFilters(true);
    });
  }

  ngOnInit(): void {
    this.restoreFromUrl();
    this.loadContacts();
    this.loadClients();
  }

  ngOnDestroy(): void {
    this.destroy$.next();
    this.destroy$.complete();
  }

  loadContacts(): void {
    this.contactsSub?.unsubscribe();
    this.isLoading = true;
    this.loadFailed = false;
    this.contactsSub = this.contactService.getForCurrentFreelance()
      .pipe(takeUntil(this.destroy$))
      .subscribe({
        next: (contacts) => {
          this.contacts = [...contacts].sort((a, b) => this.getFullName(a).localeCompare(this.getFullName(b)));
          this.selection.retain(contacts.map(item => item.id));
          this.isLoading = false;
          this.applyFilters();
        },
        error: (error) => {
          console.error('Error loading contacts:', error);
          this.notificationService.error('errors.loadingContacts');
          this.loadFailed = true;
          this.isLoading = false;
        }
      });
  }

  private loadClients(): void {
    this.clientsSub?.unsubscribe();
    this.clientsSub = this.clientService.getForCurrentFreelance()
      .pipe(takeUntil(this.destroy$))
      .subscribe({
        next: (clients) => {
          this.clients = [...clients].sort((a, b) => a.companyName.localeCompare(b.companyName));
        },
        error: (error) => {
          console.error('Error loading clients:', error);
        }
      });
  }

  onSearchChange(query: string): void {
    this.searchQuery = query;
    this.searchSubject.next(query);
  }

  onClientFilterChange(): void {
    this.pageIndex = 0;
    this.applyFilters(true);
  }

  onStatusFilterChange(): void {
    this.pageIndex = 0;
    this.applyFilters(true);
  }

  onSortChange(): void {
    this.pageIndex = 0;
    this.applyFilters(true);
  }

  onPageChange(event: PageEvent): void {
    this.pageIndex = event.pageIndex;
    this.pageSize = event.pageSize;
    this.updatePagedContacts();
    this.syncUrl();
  }

  private applyFilters(syncUrl = false): void {
    const words = this.searchQuery.trim().toLowerCase().split(/\s+/).filter(Boolean);
    const matches = this.contacts.filter(contact => {
      if (this.selectedClient !== '' && contact.clientId !== this.selectedClient) {
        return false;
      }
      if (this.statusFilter === 'doNotContact' && !contact.doNotContact) {
        return false;
      }
      if (this.statusFilter === 'anonymized' && !contact.anonymizedAt) {
        return false;
      }
      if (this.statusFilter === 'neverContacted' && !!contact.lastContactedOn) {
        return false;
      }
      if (!words.length) {
        return true;
      }
      const haystack = [this.getFullName(contact), contact.firstName, contact.lastName,
        contact.jobTitle, contact.email, contact.phone, contact.clientName, contact.notes]
        .filter(Boolean).join(' ').toLowerCase();
      return words.every(word => haystack.includes(word));
    });
    this.filteredContacts = matches.sort((a, b) => this.compareContacts(a, b));
    const maxPage = Math.max(0, Math.ceil(this.filteredContacts.length / this.pageSize) - 1);
    if (this.pageIndex > maxPage) {
      this.pageIndex = 0;
    }
    this.updatePagedContacts();
    if (syncUrl) {
      this.syncUrl();
    }
  }

  private restoreFromUrl(): void {
    const params = this.route?.snapshot?.queryParamMap;
    if (!params) {
      return;
    }
    this.searchQuery = params.get('q') ?? '';
    const clientParam = params.get('client');
    const parsedClient = clientParam ? Number(clientParam) : Number.NaN;
    this.selectedClient = Number.isInteger(parsedClient) && parsedClient > 0 ? parsedClient : '';
    const status = params.get('status') as ContactStatusFilter | null;
    const validStatuses: ContactStatusFilter[] = ['all', 'doNotContact', 'anonymized', 'neverContacted'];
    this.statusFilter = status && validStatuses.includes(status) ? status : 'all';
    const sort = params.get('sort');
    this.sortBy = sort === 'client' || sort === 'lastContact' ? sort : 'name';
    const page = Number(params.get('page'));
    const size = Number(params.get('size'));
    if (Number.isInteger(page) && page >= 0) {
      this.pageIndex = page;
    }
    if (this.pageSizeOptions.includes(size)) {
      this.pageSize = size;
    }
  }

  private syncUrl(): void {
    if (!this.route) {
      return;
    }
    const queryParams: Record<string, string | null> = {
      q: this.searchQuery.trim() || null,
      client: this.selectedClient !== '' ? String(this.selectedClient) : null,
      status: this.statusFilter !== 'all' ? this.statusFilter : null,
      sort: this.sortBy !== 'name' ? this.sortBy : null,
      page: this.pageIndex > 0 ? String(this.pageIndex) : null,
      size: this.pageSize !== 20 ? String(this.pageSize) : null
    };
    void this.router.navigate([], { relativeTo: this.route, queryParams, replaceUrl: true });
  }

  exportCsv(): void {
    const headers = ['First name', 'Last name', 'Job title', 'Email', 'Phone', 'Company', 'Last contact', 'Do not contact', 'Notes'];
    const escape = (value: string): string => {
      const safe = /^[=+\-@\t\r]/.test(value) ? `'${value}` : value;
      return `"${safe.replaceAll('"', '""')}"`;
    };
    const rows = this.filteredContacts.map(c => [
      c.firstName ?? '',
      c.lastName ?? '',
      c.jobTitle ?? '',
      c.email ?? '',
      c.phone ?? '',
      c.clientName ?? '',
      c.lastContactedOn ?? '',
      c.doNotContact ? 'Yes' : 'No',
      c.notes ?? ''
    ].map(escape).join(';'));
    const csv = `\uFEFF${headers.map(escape).join(';')}\r\n${rows.join('\r\n')}`;
    saveBlob(new Blob([csv], { type: 'text/csv;charset=utf-8' }), 'contacts.csv');
  }

  exportVcard(): void {
    const esc = (v: string | null | undefined): string =>
      (v ?? '').replaceAll('\\', '\\\\').replaceAll('\r\n', '\\n').replaceAll('\n', '\\n').replaceAll(';', '\\;').replaceAll(',', '\\,');
    const cards = this.filteredContacts.map(c => {
      const lines = [
        'BEGIN:VCARD',
        'VERSION:3.0',
        `N:${esc(c.lastName)};${esc(c.firstName)};;;`,
        `FN:${esc(this.getFullName(c))}`
      ];
      if (c.clientName) { lines.push(`ORG:${esc(c.clientName)}`); }
      if (c.jobTitle) { lines.push(`TITLE:${esc(c.jobTitle)}`); }
      if (c.email) { lines.push(`EMAIL;TYPE=INTERNET:${esc(c.email)}`); }
      if (c.phone) { lines.push(`TEL;TYPE=CELL:${esc(c.phone)}`); }
      if (c.notes) { lines.push(`NOTE:${esc(c.notes)}`); }
      lines.push('END:VCARD');
      return lines.join('\r\n');
    });
    saveBlob(new Blob([cards.join('\r\n') + '\r\n'], { type: 'text/vcard;charset=utf-8' }), 'contacts.vcf');
  }

  private updatePagedContacts(): void {
    const start = this.pageIndex * this.pageSize;
    this.pagedContacts = this.filteredContacts.slice(start, start + this.pageSize);
  }

  private compareContacts(a: ContactDto, b: ContactDto): number {
    if (this.sortBy === 'client') {
      const cmp = (a.clientName ?? '').localeCompare(b.clientName ?? '');
      return cmp !== 0 ? cmp : this.getFullName(a).localeCompare(this.getFullName(b));
    }
    if (this.sortBy === 'lastContact') {
      const aDate = a.lastContactedOn ?? '';
      const bDate = b.lastContactedOn ?? '';
      if (aDate !== bDate) {
        return bDate.localeCompare(aDate);
      }
    }
    return this.getFullName(a).localeCompare(this.getFullName(b));
  }

  hasActiveFilters(): boolean {
    return !!this.searchQuery.trim() || this.selectedClient !== '' || this.statusFilter !== 'all';
  }

  clearFilters(): void {
    this.searchQuery = '';
    this.selectedClient = '';
    this.statusFilter = 'all';
    this.pageIndex = 0;
    this.searchSubject.next('');
    this.applyFilters(true);
  }

  onCreate(): void {
    const clientId = this.selectedClient;
    void this.router.navigate(['/contacts/new'], clientId !== '' ? { queryParams: { clientId } } : {});
  }

  onImport(): void {
    const freelanceId = this.authService.getUser()?.id;
    if (!freelanceId) {
      return;
    }
    this.dialog.open(ContactImportDialogComponent, { width: '560px', maxWidth: '95vw', data: { showCompanyOptions: true } })
      .afterClosed()
      .pipe(takeUntil(this.destroy$))
      .subscribe((result?: string | ContactImportDialogResult) => {
        if (!result) {
          return;
        }
        const content = typeof result === 'string' ? result : result.content;
        const newClientsFinal = typeof result === 'string' ? undefined : result.newClientsFinal;
        const defaultCity = typeof result === 'string' ? undefined : result.defaultCity;
        const defaultClientId = this.selectedClient !== '' ? this.selectedClient : null;
        this.contactService.importForFreelance(freelanceId, content, defaultClientId, newClientsFinal, defaultCity)
          .pipe(takeUntil(this.destroy$))
          .subscribe({
            next: result => {
              this.notificationService.success(
                'contacts.import.result',
                4500,
                { imported: result.imported, skipped: result.skipped }
              );
              this.loadContacts();
              this.loadClients();
            },
            error: (err: { status?: number }) => this.notificationService.error(
              err?.status === 400 ? 'contacts.import.tooMany' : 'contacts.import.error'
            )
          });
      });
  }

  onView(contact: ContactDto): void {
    void this.router.navigate(['/contacts', contact.id]);
  }

  onEdit(contact: ContactDto): void {
    void this.router.navigate(['/contacts', contact.id, 'edit']);
  }

  readonly deletingIds = new Set<number>();

  onDelete(contact: ContactDto): void {
    if (!contact.id) {
      this.notificationService.error('errors.missingContactId');
      return;
    }
    const contactId = contact.id;
    if (this.deletingIds.has(contactId)) {
      return;
    }
    this.confirmDialog.confirm({
      messageKey: 'contacts.confirmDelete',
      messageParams: { name: this.getFullName(contact) },
      danger: true
    }).pipe(takeUntil(this.destroy$)).subscribe(confirmed => {
      if (!confirmed || this.deletingIds.has(contactId)) {
        return;
      }
      this.deletingIds.add(contactId);
      this.contactService.delete(contactId)
        .pipe(takeUntil(this.destroy$))
        .subscribe({
          next: () => {
            this.deletingIds.delete(contactId);
            this.notificationService.success('contacts.deleteSuccess');
            this.loadContacts();
          },
          error: (error) => {
            this.deletingIds.delete(contactId);
            console.error('Error deleting contact:', error);
            this.notificationService.error('errors.deletingContact');
          }
        });
    });
  }

  getFullName(contact: ContactDto): string {
    if (contact.anonymizedAt) {
      return this.translate.instant('contacts.privacy.anonymized');
    }
    return contactName(contact);
  }

  /** How long ago the contact's latest exchange was, in words ("il y a 3 semaines"). */
  lastContact(contact: ContactDto): string {
    return contact.lastContactedOn ? relativeDay(contact.lastContactedOn, resolvedLocale(this.translate, this.locale)) : '';
  }

  get pageIds(): (number | undefined)[] {
    return this.pagedContacts.map(item => item.id);
  }

  /** Deletes the picked contacts once confirmed. */
  deleteSelected(): void {
    const ids = this.selection.ids;
    if (!ids.length || this.deletingSelection) {
      return;
    }
    this.confirmDialog.confirm({
      messageKey: countKey('contacts.confirmBulkDelete', ids.length),
      messageParams: { count: ids.length },
      confirmKey: 'common.delete',
      danger: true
    }).pipe(takeUntil(this.destroy$)).subscribe(confirmed => {
      if (!confirmed || this.deletingSelection) {
        return;
      }
      this.deletingSelection = true;
      this.contactService.deleteAll(ids).pipe(takeUntil(this.destroy$)).subscribe({
        next: ({ deleted, kept }) => {
          this.deletingSelection = false;
          this.notificationService.success(kept ? 'contacts.bulkDeletedSomeKept' : countKey('contacts.bulkDeleted', deleted), 5000, { deleted, kept });
          this.selection.clear();
          this.loadContacts();
        },
        error: () => {
          this.deletingSelection = false;
          this.notificationService.error('contacts.bulkDeleteError');
        }
      });
    });
  }
}
