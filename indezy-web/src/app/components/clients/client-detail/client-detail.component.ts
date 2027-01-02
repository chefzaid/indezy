import { Component, OnInit, OnDestroy, ChangeDetectionStrategy, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { RouterModule, Router, ActivatedRoute } from '@angular/router';
import { MatCardModule } from '@angular/material/card';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatDividerModule } from '@angular/material/divider';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatTableModule } from '@angular/material/table';
import { MatTabsModule } from '@angular/material/tabs';
import { MatTooltipModule } from '@angular/material/tooltip';
import { MatDialog } from '@angular/material/dialog';
import { Subject, Subscription, forkJoin, takeUntil } from 'rxjs';
import { TranslateModule } from '@ngx-translate/core';
import { ClientService } from '../../../services/client/client.service';
import { ContactService } from '../../../services/contact/contact.service';
import { ProjectService } from '../../../services/project/project.service';
import { missionLastDay } from '../../../services/project/project-filter.util';
import { ClientDto, ContactDto, PROJECT_STATUS_COLORS, ProjectDto, ProjectStatus, contactName } from '../../../models';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { ContactImportDialogComponent } from '../../contacts/contact-import-dialog/contact-import-dialog.component';
import { ProjectEmailDialogComponent } from '../../projects/project-email/project-email-dialog.component';
import { ClientOrgChartComponent } from '../client-org-chart/client-org-chart.component';

/** Tab order of the client page; the "tab" query parameter selects one by name. */
const TABS = ['details', 'projects', 'contacts'] as const;

import { PaymentDelayComponent } from '../../../shared/components/payment-delay/payment-delay.component';
import { CompanyHealthComponent } from '../../../shared/components/company-health/company-health.component';
import { CompanyScorecardComponent } from '../../../shared/components/company-scorecard/company-scorecard.component';
import { MembersScorecardComponent } from '../../../shared/components/members-scorecard/members-scorecard.component';
import { ClientReviewsComponent } from '../client-reviews/client-reviews.component';
import { ExternalBenchmarksComponent } from '../external-benchmarks/external-benchmarks.component';
import { TranslatedTitleStrategy } from '../../../shared/services/translated-title.strategy';
import { BackNavigationService } from '../../../shared/services/back-navigation.service';
import { LoadFailedComponent } from '../../../shared/components/load-failed/load-failed.component';
import { HttpErrorResponse } from '@angular/common/http';

@Component({
    selector: 'app-client-detail',
    imports: [ClientReviewsComponent, ExternalBenchmarksComponent, CompanyHealthComponent, CompanyScorecardComponent, MembersScorecardComponent, PaymentDelayComponent, LoadFailedComponent,
    CommonModule,
    RouterModule,
    MatCardModule,
    MatButtonModule,
    MatIconModule,
    MatDividerModule,
    MatProgressSpinnerModule,
    MatTableModule,
    MatTabsModule,
    MatTooltipModule,
    TranslateModule,
    ClientOrgChartComponent
],
    templateUrl: './client-detail.component.html',
    changeDetection: ChangeDetectionStrategy.Eager,
    styleUrls: ['./client-detail.component.scss']
})
export class ClientDetailComponent implements OnInit, OnDestroy {
  /** Names the browser tab after the record shown. */
  private readonly pageTitle = inject(TranslatedTitleStrategy);
  private readonly backNavigation = inject(BackNavigationService);
  client?: ClientDto;
  contacts: ContactDto[] = [];
  /** Missions delivered for this client or intermediated by it. */
  projects: ProjectDto[] = [];
  isLoading = false;
  loadFailed = false;
  isLoadingContacts = false;
  clientId?: number;
  selectedTabIndex = 0;

  readonly statusColors = PROJECT_STATUS_COLORS;
  contactDisplayedColumns: string[] = ['name', 'jobTitle', 'email', 'phone', 'actions'];
  projectDisplayedColumns: string[] = ['role', 'status', 'dailyRate', 'startDate'];

  private readonly destroy$ = new Subject<void>();
  /** The record being read, dropped when another one is asked: its answer coming later never shows it in the other's place. */
  private reading?: Subscription;
  private contactsSub?: Subscription;

  constructor(
    private readonly clientService: ClientService,
    private readonly contactService: ContactService,
    private readonly projectService: ProjectService,
    private readonly router: Router,
    private readonly route: ActivatedRoute,
    private readonly notificationService: NotificationService,
    private readonly dialog: MatDialog,
    private readonly confirmDialog: ConfirmDialogService
  ) {}

  ngOnInit(): void {
    const applyTab = (tab: string | null): void => {
      const tabIndex = TABS.indexOf(tab as typeof TABS[number]);
      this.selectedTabIndex = tabIndex >= 0 ? tabIndex : 0;
    };
    if (this.route.queryParamMap) {
      this.route.queryParamMap.pipe(takeUntil(this.destroy$)).subscribe(params => applyTab(params.get('tab')));
    } else {
      applyTab(this.route.snapshot.queryParamMap.get('tab'));
    }

    this.route.params.pipe(takeUntil(this.destroy$)).subscribe(params => {
      if (params['id']) {
        this.clientId = +params['id'];
        this.loadClient();
      }
    });
  }

  ngOnDestroy(): void {
    this.destroy$.next();
    this.destroy$.complete();
  }

  loadClient(): void {
    if (!this.clientId) {
      return;
    }
    const clientId = this.clientId;

    this.isLoading = true;
    this.loadFailed = false;
    this.reading?.unsubscribe();
    this.reading = forkJoin({
      client: this.clientService.getById(clientId),
      contacts: this.contactService.getByClientId(clientId),
      // The company's own opportunities, as client or as intermediary: not every one of the workspace to filter here.
      projects: this.projectService.getByClientId(clientId)
    })
      .pipe(takeUntil(this.destroy$))
      .subscribe({
        next: ({ client, contacts, projects }) => {
          this.client = client;
          this.pageTitle.nameCurrentPage(client.companyName);
          this.contacts = contacts;
          this.projects = projects
            .filter(project => project.clientId === clientId || project.middlemanId === clientId)
            .sort((a, b) => (b.startDate ?? '').localeCompare(a.startDate ?? ''));
          this.isLoading = false;
        },
        error: (error) => {
          console.error('Error loading client:', error);
          this.notificationService.error(error?.status === 404 ? 'errors.clientNotFound' : 'errors.loadingClient');
          this.isLoading = false;
          if (error?.status === 404) {
            void this.router.navigate(['/clients']);
          } else {
            this.loadFailed = true;
          }
        }
      });
  }

  private loadContacts(): void {
    if (!this.clientId) {
      return;
    }

    this.isLoadingContacts = true;
    this.contactsSub?.unsubscribe();
    this.contactsSub = this.contactService.getByClientId(this.clientId)
      .pipe(takeUntil(this.destroy$))
      .subscribe({
        next: (contacts) => {
          this.contacts = contacts;
          this.isLoadingContacts = false;
        },
        error: (error) => {
          console.error('Error loading contacts:', error);
          this.notificationService.error('errors.loadingContacts');
          this.isLoadingContacts = false;
        }
      });
  }

  onTabChange(index: number): void {
    this.selectedTabIndex = index;
    void this.router.navigate([], {
      relativeTo: this.route,
      queryParams: { tab: index > 0 ? TABS[index] : null },
      queryParamsHandling: 'merge',
      replaceUrl: true
    });
  }

  onEdit(): void {
    if (this.client) {
      void this.router.navigate(['/clients', this.client.id, 'edit']);
    }
  }

  get hasEmailableContact(): boolean {
    return this.contacts.some(c => !!c.email && !c.anonymizedAt);
  }

  onSendEmail(contact?: ContactDto): void {
    if (!this.client) {
      return;
    }
    this.dialog.open(ProjectEmailDialogComponent, {
      width: '640px',
      maxWidth: '95vw',
      data: {
        role: this.client.companyName,
        clientId: this.client.id,
        clientName: this.client.companyName,
        contact,
        defaultContactId: contact?.id
      }
    });
  }

  deleting = false;

  onDelete(): void {
    if (!this.client || this.deleting) {
      return;
    }
    const client = this.client;
    if (this.projects.length > 0) {
      this.notificationService.error('clients.deleteInUse', 5000);
      return;
    }
    this.confirmDialog.confirm({
      messageKey: 'clients.confirmDelete',
      messageParams: { name: client.companyName },
      danger: true
    }).pipe(takeUntil(this.destroy$)).subscribe(confirmed => {
      if (!confirmed || this.deleting) {
        return;
      }
      this.deleting = true;
      this.clientService.delete(client.id)
        .pipe(takeUntil(this.destroy$))
        .subscribe({
          next: () => {
            this.deleting = false;
            this.notificationService.success('clients.deleteSuccess');
            void this.router.navigate(['/clients']);
          },
          error: (error) => {
            this.deleting = false;
            console.error('Error deleting client:', error);
            this.notificationService.error(error?.status === 409 ? 'clients.deleteInUse' : 'errors.deletingClient', 5000);
          }
        });
    });
  }

  onBack(): void {
    this.backNavigation.back(['/clients']);
  }

  onNewProject(): void {
    const queryParams = this.clientId
      ? (this.client?.isFinal === false ? { middlemanId: this.clientId } : { clientId: this.clientId })
      : {};
    void this.router.navigate(['/projects/new'], Object.keys(queryParams).length ? { queryParams } : {});
  }

  openProject(project: ProjectDto): void {
    void this.router.navigate(['/projects', project.id]);
  }

  /** Role this client plays in a mission: the final client or the intermediary. */
  isIntermediaryFor(project: ProjectDto): boolean {
    return project.middlemanId === this.clientId && project.clientId !== this.clientId;
  }

  getProjectStatusColor(project: ProjectDto): string {
    return this.statusColors[project.status ?? ProjectStatus.CONTACT];
  }

  /** Non-solicitation clauses on accepted missions involving this company (as final client or ESN). */
  get nonSolicitationClauses(): { projectId: number; role: string; counterparty: string; months: number; endsOn: string | null }[] {
    return this.projects
      .filter(p => p.status === ProjectStatus.WON && !!p.nonSolicitationMonths && p.nonSolicitationMonths > 0)
      .map(p => {
        const last = missionLastDay(p);
        let endsOn: string | null = null;
        if (last && p.nonSolicitationMonths) {
          const [y, m, d] = last.split('-').map(Number);
          const target = new Date(Date.UTC(y, m - 1 + p.nonSolicitationMonths, 1));
          const maxDay = new Date(Date.UTC(target.getUTCFullYear(), target.getUTCMonth() + 1, 0)).getUTCDate();
          target.setUTCDate(Math.min(d, maxDay));
          endsOn = target.toISOString().slice(0, 10);
        }
        const counterparty = this.isIntermediaryFor(p) ? (p.clientName ?? '') : (p.middlemanName ?? '');
        return { projectId: p.id!, role: p.role, counterparty, months: p.nonSolicitationMonths!, endsOn };
      });
  }

  /** Whether any custom activity report PDF template field is configured on this company. */
  hasCustomActivityReportTemplate(): boolean {
    const c = this.client;
    if (!c) {
      return false;
    }
    return Boolean(c.activityReportTitle || c.activityReportLayout || c.activityReportLanguage ||
      c.activityReportFooter || c.activityReportShowsLocation !== undefined && c.activityReportShowsLocation !== null);
  }

  /** External link for the client's website, tolerating values typed without a scheme. */
  websiteUrl(): string | null {
    const value = this.client?.domain?.trim();
    if (!value || !value.includes('.')) {
      return null;
    }
    return /^https?:\/\//i.test(value) ? value : `https://${value}`;
  }

  // Contact management methods
  onAddContact(): void {
    if (this.clientId) {
      void this.router.navigate(['/clients', this.clientId, 'contacts', 'new']);
    }
  }

  onImportContacts(): void {
    if (!this.clientId) {
      return;
    }
    const clientId = this.clientId;
    this.dialog.open(ContactImportDialogComponent, { width: '560px', maxWidth: '95vw', autoFocus: false })
      .afterClosed()
      .pipe(takeUntil(this.destroy$))
      .subscribe((content: string | undefined) => {
        if (!content) {
          return;
        }
        this.contactService.importForClient(clientId, content)
          .pipe(takeUntil(this.destroy$))
          .subscribe({
            next: result => {
              this.notificationService.success('contacts.import.result', 4000,
                { imported: result.imported, skipped: result.skipped });
              this.loadContacts();
            },
            error: (error: HttpErrorResponse) =>
              this.notificationService.error(error.status === 400 ? 'contacts.import.tooMany' : 'contacts.import.error')
          });
      });
  }

  onEditContact(contact: ContactDto): void {
    if (this.clientId) {
      void this.router.navigate(['/clients', this.clientId, 'contacts', contact.id, 'edit']);
    }
  }

  onViewContact(contact: ContactDto): void {
    void this.router.navigate(['/contacts', contact.id]);
  }

  readonly deletingContactIds = new Set<number>();

  onDeleteContact(contact: ContactDto): void {
    if (!contact.id) {
      this.notificationService.error('errors.missingContactId');
      return;
    }

    const contactId = contact.id;
    if (this.deletingContactIds.has(contactId)) {
      return;
    }
    this.confirmDialog.confirm({
      messageKey: 'contacts.confirmDelete',
      messageParams: { name: this.getContactName(contact) },
      danger: true
    }).pipe(takeUntil(this.destroy$)).subscribe(confirmed => {
      if (!confirmed || this.deletingContactIds.has(contactId)) {
        return;
      }
      this.deletingContactIds.add(contactId);
      this.contactService.delete(contactId)
        .pipe(takeUntil(this.destroy$))
        .subscribe({
          next: () => {
            this.deletingContactIds.delete(contactId);
            this.notificationService.success('contacts.deleteSuccess');
            this.loadContacts();
          },
          error: (error) => {
            this.deletingContactIds.delete(contactId);
            console.error('Error deleting contact:', error);
            this.notificationService.error('errors.deletingContact');
          }
        });
    });
  }

  readonly getContactName = contactName;
}
