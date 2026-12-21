import { Component, OnInit, OnDestroy, ChangeDetectionStrategy, LOCALE_ID, inject } from '@angular/core';
import { DatePipe } from '@angular/common';

import { Router, RouterModule } from '@angular/router';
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
import { MatPaginatorModule, PageEvent } from '@angular/material/paginator';
import { MatTooltipModule } from '@angular/material/tooltip';
import { Subject, takeUntil, debounceTime, distinctUntilChanged } from 'rxjs';
import { TranslateModule, TranslateService } from '@ngx-translate/core';

import { ContactService } from '../../../services/contact/contact.service';
import { ClientService } from '../../../services/client/client.service';
import { AuthService } from '../../../services/auth/auth.service';
import { ContactImportDialogComponent } from '../contact-import-dialog/contact-import-dialog.component';
import { ContactDto, ClientDto, contactName } from '../../../models';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { IdSelection } from '../../../shared/utils/id-selection';
import { ListSelectionBarComponent } from '../../../shared/components/list-selection-bar/list-selection-bar.component';
import { LoadFailedComponent } from '../../../shared/components/load-failed/load-failed.component';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { relativeDay } from '../../../shared/utils/relative-time';
import { PageHeaderComponent } from '../../../shared/components/page-header/page-header.component';
import { countKey } from '../../../shared/utils/count-key';
import { TRANSLATED_PAGINATOR } from '../../../shared/i18n/translated-paginator-intl';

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
  private readonly destroy$ = new Subject<void>();
  private readonly searchSubject = new Subject<string>();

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
      this.applyFilters();
    });
  }

  ngOnInit(): void {
    this.loadContacts();
    this.loadClients();
  }

  ngOnDestroy(): void {
    this.destroy$.next();
    this.destroy$.complete();
  }

  loadContacts(): void {
    this.isLoading = true;
    this.loadFailed = false;
    this.contactService.getForCurrentFreelance()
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
    this.clientService.getForCurrentFreelance()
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
    this.applyFilters();
  }

  onSortChange(): void {
    this.pageIndex = 0;
    this.applyFilters();
  }

  onPageChange(event: PageEvent): void {
    this.pageIndex = event.pageIndex;
    this.pageSize = event.pageSize;
    this.updatePagedContacts();
  }

  private applyFilters(): void {
    const words = this.searchQuery.trim().toLowerCase().split(/\s+/).filter(Boolean);
    const matches = this.contacts.filter(contact => {
      if (this.selectedClient !== '' && contact.clientId !== this.selectedClient) {
        return false;
      }
      if (!words.length) {
        return true;
      }
      const haystack = [this.getFullName(contact), contact.firstName, contact.lastName,
        contact.jobTitle, contact.email, contact.phone, contact.clientName]
        .filter(Boolean).join(' ').toLowerCase();
      return words.every(word => haystack.includes(word));
    });
    this.filteredContacts = matches.sort((a, b) => this.compareContacts(a, b));
    const maxPage = Math.max(0, Math.ceil(this.filteredContacts.length / this.pageSize) - 1);
    if (this.pageIndex > maxPage) {
      this.pageIndex = 0;
    }
    this.updatePagedContacts();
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
    return !!this.searchQuery.trim() || this.selectedClient !== '';
  }

  clearFilters(): void {
    this.searchQuery = '';
    this.selectedClient = '';
    this.pageIndex = 0;
    this.searchSubject.next('');
    this.applyFilters();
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
    this.dialog.open(ContactImportDialogComponent, { width: '560px', maxWidth: '95vw' })
      .afterClosed()
      .pipe(takeUntil(this.destroy$))
      .subscribe((content?: string) => {
        if (!content) {
          return;
        }
        const defaultClientId = this.selectedClient !== '' ? this.selectedClient : null;
        this.contactService.importForFreelance(freelanceId, content, defaultClientId)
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

  onDelete(contact: ContactDto): void {
    if (!contact.id) {
      this.notificationService.error('errors.missingContactId');
      return;
    }

    const contactId = contact.id;
    this.confirmDialog.confirm({
      messageKey: 'contacts.confirmDelete',
      messageParams: { name: this.getFullName(contact) },
      danger: true
    }).subscribe(confirmed => {
      if (!confirmed) {
        return;
      }
      this.contactService.delete(contactId)
        .pipe(takeUntil(this.destroy$))
        .subscribe({
          next: () => {
            this.notificationService.success('contacts.deleteSuccess');
            this.loadContacts();
          },
          error: (error) => {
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
    return contact.lastContactedOn ? relativeDay(contact.lastContactedOn, this.locale) : '';
  }

  get pageIds(): (number | undefined)[] {
    return this.pagedContacts.map(item => item.id);
  }

  /** Deletes the picked contacts once confirmed. */
  deleteSelected(): void {
    const ids = this.selection.ids;
    this.confirmDialog.confirm({
      messageKey: countKey('contacts.confirmBulkDelete', ids.length),
      messageParams: { count: ids.length },
      confirmKey: 'common.delete',
      danger: true
    }).subscribe(confirmed => {
      if (!confirmed) {
        return;
      }
      this.deletingSelection = true;
      this.contactService.deleteAll(ids).subscribe({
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
