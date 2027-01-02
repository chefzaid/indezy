import { Component, OnInit, OnDestroy, ChangeDetectionStrategy, inject } from '@angular/core';

import { DatePipe } from '@angular/common';
import { RouterModule, Router, ActivatedRoute } from '@angular/router';
import { MatCardModule } from '@angular/material/card';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatDialog } from '@angular/material/dialog';
import { MatDividerModule } from '@angular/material/divider';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { Subject, Subscription, takeUntil } from 'rxjs';
import { TranslateModule, TranslateService } from '@ngx-translate/core';

import { ContactService } from '../../../services/contact/contact.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { ContactDto, contactName } from '../../../models';
import { ContactInteractionsComponent } from '../contact-interactions/contact-interactions.component';
import { ContactNetworkComponent } from '../contact-network/contact-network.component';
import { ContactInviteComponent } from '../../network/invite/contact-invite.component';
import { ProjectEmailDialogComponent } from '../../projects/project-email/project-email-dialog.component';
import { saveBlob } from '../../../shared/utils/download-file';
import { TranslatedTitleStrategy } from '../../../shared/services/translated-title.strategy';
import { BackNavigationService } from '../../../shared/services/back-navigation.service';

@Component({
    selector: 'app-contact-detail',
    imports: [
    DatePipe,
    RouterModule,
    MatCardModule,
    MatButtonModule,
    MatIconModule,
    MatDividerModule,
    MatProgressSpinnerModule,
    TranslateModule,
    ContactInteractionsComponent,
    ContactNetworkComponent,
    ContactInviteComponent
],
    templateUrl: './contact-detail.component.html',
    changeDetection: ChangeDetectionStrategy.Eager,
    styleUrls: ['./contact-detail.component.scss']
})
export class ContactDetailComponent implements OnInit, OnDestroy {
  /** Names the browser tab after the record shown. */
  private readonly pageTitle = inject(TranslatedTitleStrategy);
  private readonly backNavigation = inject(BackNavigationService);
  private readonly dialog = inject(MatDialog);
  contact?: ContactDto;
  isLoading = false;
  contactId?: number;
  
  private readonly destroy$ = new Subject<void>();
  /** The record being read, dropped when another one is asked: its answer coming later never shows it in the other's place. */
  private reading?: Subscription;

  constructor(
    private readonly contactService: ContactService,
    private readonly router: Router,
    private readonly route: ActivatedRoute,
    private readonly notificationService: NotificationService,
    private readonly translate: TranslateService,
    private readonly confirmDialog: ConfirmDialogService
  ) {}

  ngOnInit(): void {
    this.route.params.pipe(takeUntil(this.destroy$)).subscribe(params => {
      if (params['id']) {
        this.contactId = +params['id'];
        this.loadContact();
      }
    });
  }

  ngOnDestroy(): void {
    this.destroy$.next();
    this.destroy$.complete();
  }

  private loadContact(): void {
    if (!this.contactId) { return; }
    
    this.isLoading = true;
    this.reading?.unsubscribe();
    this.reading = this.contactService.getById(this.contactId)
      .pipe(takeUntil(this.destroy$))
      .subscribe({
        next: (contact) => {
          if (contact) {
            this.contact = contact;
            this.pageTitle.nameCurrentPage([contact.firstName, contact.lastName].filter(part => !!part).join(' '));
          } else {
            this.notificationService.error('errors.contactNotFound');
            void this.router.navigate(['/contacts']);
          }
          this.isLoading = false;
        },
        error: (error) => {
          // The session ended: the login page opens, back to this page once signed in again.
          if (error?.status === 401) {
            this.isLoading = false;
            return;
          }
          console.error('Error loading contact:', error);
          this.notificationService.error(error?.status === 404 ? 'errors.contactNotFound' : 'errors.loadingContact');
          this.isLoading = false;
          // Nothing to show or edit: go back to the list instead of an empty page.
          void this.router.navigate(['/contacts']);
        }
      });
  }

  onEdit(): void {
    if (this.contact) {
      void this.router.navigate(['/contacts', this.contact.id, 'edit']);
    }
  }

  onSendEmail(): void {
    if (!this.contact?.email || this.contact.anonymizedAt) {
      return;
    }
    this.dialog.open(ProjectEmailDialogComponent, {
      width: '640px',
      maxWidth: '95vw',
      data: {
        role: this.getFullName(),
        clientId: this.contact.clientId,
        clientName: this.contact.clientName,
        contact: this.contact,
        defaultContactId: this.contact.id
      }
    });
  }

  deleting = false;

  onDelete(): void {
    if (!this.contact?.id) {
      this.notificationService.error('errors.missingContactId');
      return;
    }
    if (this.deleting) {
      return;
    }
    const contactId = this.contact.id;
    this.confirmDialog.confirm({
      messageKey: 'contacts.confirmDelete',
      messageParams: { name: this.getFullName() },
      danger: true
    }).pipe(takeUntil(this.destroy$)).subscribe(confirmed => {
      if (!confirmed || this.deleting) {
        return;
      }
      this.deleting = true;
      this.contactService.delete(contactId)
        .pipe(takeUntil(this.destroy$))
        .subscribe({
          next: () => {
            this.deleting = false;
            this.notificationService.success('contacts.deleteSuccess');
            void this.router.navigate(['/contacts']);
          },
          error: (error) => {
            this.deleting = false;
            console.error('Error deleting contact:', error);
            this.notificationService.error('errors.deletingContact');
          }
        });
    });
  }

  /** Downloads what the workspace holds about the contact, to hand them on request. */
  onPersonalData(): void {
    const contactId = this.contact?.id;
    if (!contactId) {
      return;
    }
    this.contactService.personalData(contactId).pipe(takeUntil(this.destroy$)).subscribe({
      next: blob => saveBlob(blob, `contact-${contactId}.json`),
      error: () => this.notificationService.error('contacts.privacy.dataError')
    });
  }

  /** Erases the contact on their request, once confirmed; the request is kept in the account's activity. */
  onErase(): void {
    const contactId = this.contact?.id;
    if (!contactId) {
      return;
    }
    this.confirmDialog.confirm({
      titleKey: 'contacts.privacy.eraseTitle',
      messageKey: 'contacts.privacy.eraseMessage',
      messageParams: { name: this.getFullName() },
      confirmKey: 'contacts.privacy.erase',
      danger: true
    }).pipe(takeUntil(this.destroy$)).subscribe(confirmed => {
      if (!confirmed) {
        return;
      }
      this.contactService.erase(contactId).pipe(takeUntil(this.destroy$)).subscribe({
        next: () => {
          this.notificationService.success('contacts.privacy.erased');
          void this.router.navigate(['/contacts']);
        },
        error: () => this.notificationService.error('contacts.privacy.eraseError')
      });
    });
  }

  onBack(): void {
    this.backNavigation.back(['/contacts']);
  }

  getFullName(): string {
    if (!this.contact) { return ''; }
    if (this.contact.anonymizedAt) {
      return this.translate.instant('contacts.privacy.anonymized');
    }
    return contactName(this.contact);
  }
}
