import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DatePipe } from '@angular/common';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatDialog } from '@angular/material/dialog';
import { MatIconModule } from '@angular/material/icon';
import { MatMenuModule } from '@angular/material/menu';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { HttpErrorResponse } from '@angular/common/http';
import { Observable, Subscription, forkJoin } from 'rxjs';

import { ComplianceDocument, CompliancePack, CompliancePackRequest } from '../../models';
import { ComplianceService } from '../../services/compliance/compliance.service';
import { NotificationService } from '../../services/notification/notification.service';
import { ConfirmDialogService } from '../../shared/services/confirm-dialog.service';
import { saveBlob } from '../../shared/utils/download-file';
import {
  ComplianceDocumentDialogComponent, ComplianceDocumentDialogData, ComplianceDocumentDialogResult
} from './document-dialog/compliance-document-dialog.component';
import { ComplianceShareDialogComponent, ComplianceShareDialogData } from './share-dialog/compliance-share-dialog.component';
import { CompliancePreviewDialogComponent } from './preview-dialog/compliance-preview-dialog.component';
import { PageHeaderComponent } from '../../shared/components/page-header/page-header.component';
import { LoadFailedComponent } from '../../shared/components/load-failed/load-failed.component';
import { HelpLinkComponent } from '../help/help-link.component';
import { TrainingsSectionComponent } from './trainings/trainings-section.component';
import { mailtoLink } from '../../shared/utils/email-template';
import { countKey } from '../../shared/utils/count-key';

/** The link just created, shown until the page is left: its token is given only once. */
export interface SharedLink {
  recipient: string;
  url: string;
}

/**
 * The compliance vault: the documents ESNs ask for with when they expire, and the links that share them for a few days,
 * each opening counted, until revoked.
 */
@Component({
  selector: 'app-compliance',
  imports: [PageHeaderComponent, LoadFailedComponent, HelpLinkComponent, TrainingsSectionComponent, DatePipe, MatButtonModule, MatCardModule, MatIconModule, MatMenuModule, MatProgressSpinnerModule,
    TranslateModule],
  templateUrl: './compliance.component.html',
  styleUrls: ['./compliance.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class ComplianceComponent implements OnInit {
  /** The translation key for a count: its singular for one ({@link countKey}). */
  readonly countKey = countKey;

  private readonly compliance = inject(ComplianceService);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly translate = inject(TranslateService);
  private readonly notifications = inject(NotificationService);
  private readonly destroyRef = inject(DestroyRef);
  readonly removingDocIds = new Set<number>();
  readonly editingDocIds = new Set<number>();
  readonly downloadingIds = new Set<number>();
  readonly revokingPackIds = new Set<number>();

  isDocBusy(id: number): boolean {
    return this.editingDocIds.has(id) || this.replacingIds.has(id) || this.removingDocIds.has(id);
  }

  documents: ComplianceDocument[] = [];
  packs: CompliancePack[] = [];
  loading = true;
  loadFailed = false;
  sharedLink: SharedLink | null = null;

  ngOnInit(): void {
    this.load();
  }

  private loadSub?: Subscription;

  load(): void {
    this.loading = true;
    this.loadFailed = false;
    this.loadSub?.unsubscribe();
    this.loadSub = forkJoin({ documents: this.compliance.list(), packs: this.compliance.packs() })
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
      next: ({ documents, packs }) => {
        this.documents = documents;
        this.packs = packs;
        this.loading = false;
        this.loadFailed = false;
      },
      error: () => {
        this.loading = false;
        this.loadFailed = true;
        this.notifications.error('compliance.loadError');
      }
    });
  }

  /** Stores a new document; not stored, the dialog opens again with what was written (and the file, unless it was refused). */
  add(written?: ComplianceDocumentDialogResult): void {
    this.openDocument({ written }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(result => {
      if (!result?.file) {
        return;
      }
      this.compliance.upload(result.file, result.details).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: document => {
          this.documents = this.sorted([...this.documents, document]);
          this.notifications.success('compliance.added');
        },
        error: (error: HttpErrorResponse) => {
          this.notifications.error(error.status === 409 ? 'compliance.full' : error.status === 400 ? 'compliance.refused' : 'compliance.saveError');
          if (error.status !== 409) {
            this.add({ details: result.details, file: error.status === 400 ? null : result.file });
          }
        }
      });
    });
  }

  edit(document: ComplianceDocument, written?: ComplianceDocumentDialogResult): void {
    if (this.isDocBusy(document.id)) {
      return;
    }
    this.openDocument({ document, written }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(result => {
      if (!result || this.isDocBusy(document.id)) {
        return;
      }
      this.editingDocIds.add(document.id);
      const details = document.version !== undefined ? { ...result.details, version: document.version } : result.details;
      this.compliance.update(document.id, details).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: saved => {
          this.editingDocIds.delete(document.id);
          this.documents = this.sorted(this.documents.map(item => item.id === saved.id ? saved : item));
          this.notifications.success('compliance.saved');
        },
        error: (error: HttpErrorResponse) => {
          this.editingDocIds.delete(document.id);
          if (error.status === 409) {
            this.notifications.errorWithAction('errors.recordChangedMeanwhile', 'common.reload', 8000)
              .pipe(takeUntilDestroyed(this.destroyRef))
              .subscribe(() => this.load());
            return;
          }
          this.notifications.error('compliance.saveError');
          this.edit(document, result);
        }
      });
    });
  }

  download(document: ComplianceDocument): void {
    if (this.downloadingIds.has(document.id)) {
      return;
    }
    this.downloadingIds.add(document.id);
    this.compliance.content(document.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: blob => {
        this.downloadingIds.delete(document.id);
        saveBlob(blob, document.fileName);
      },
      error: () => {
        this.downloadingIds.delete(document.id);
        this.notifications.error('compliance.downloadError');
      }
    });
  }

  /** Opens an inline PDF or image preview of the stored document. */
  preview(document: ComplianceDocument): void {
    this.dialog.open(CompliancePreviewDialogComponent, { data: document, width: '820px', maxWidth: '95vw' });
  }

  readonly replacingIds = new Set<number>();

  /** Opens the renewal dialog to pick a replacement file and optionally update issuedOn/expiresOn dates in one step. */
  startReplaceFile(document: ComplianceDocument): void {
    if (this.isDocBusy(document.id)) {
      return;
    }
    this.openDocument({ document, replaceFile: true }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(result => {
      if (!result?.file || this.isDocBusy(document.id)) {
        return;
      }
      this.replacingIds.add(document.id);
      this.compliance.replaceFile(
        document.id, result.file, document.version, result.details.issuedOn, result.details.expiresOn
      ).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: saved => {
          this.replacingIds.delete(document.id);
          this.documents = this.sorted(this.documents.map(item => item.id === saved.id ? saved : item));
          this.notifications.success('compliance.fileReplaced');
        },
        error: (error: HttpErrorResponse) => {
          this.replacingIds.delete(document.id);
          if (error.status === 409) {
            this.notifications.errorWithAction('errors.recordChangedMeanwhile', 'common.reload', 8000)
              .pipe(takeUntilDestroyed(this.destroyRef))
              .subscribe(() => this.load());
            return;
          }
          const key = error.status === 413 ? 'compliance.tooLarge'
            : error.status === 503 ? 'compliance.scanUnavailable'
              : error.status === 400 ? 'compliance.refused' : 'compliance.saveError';
          this.notifications.error(key);
        }
      });
    });
  }

  remove(document: ComplianceDocument): void {
    if (this.isDocBusy(document.id)) {
      return;
    }
    this.confirm.confirm({ titleKey: 'compliance.deleteTitle', messageKey: 'compliance.deleteMessage', confirmKey: 'common.delete',
      danger: true }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (!confirmed || this.isDocBusy(document.id)) {
        return;
      }
      this.removingDocIds.add(document.id);
      this.compliance.delete(document.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: () => {
          this.removingDocIds.delete(document.id);
          this.documents = this.documents.filter(item => item.id !== document.id);
          this.packs = this.packs.map(pack => ({ ...pack, documentIds: pack.documentIds.filter(id => id !== document.id) }));
          this.notifications.success('compliance.deleted');
        },
        error: () => {
          this.removingDocIds.delete(document.id);
          this.notifications.error('common.deleteError');
        }
      });
    });
  }

  share(): void {
    this.dialog.open<ComplianceShareDialogComponent, ComplianceShareDialogData, CompliancePackRequest>(ComplianceShareDialogComponent, {
      data: { documents: this.documents }, width: '520px', maxWidth: '95vw'
    }).afterClosed().pipe(takeUntilDestroyed(this.destroyRef)).subscribe(request => {
      if (!request) {
        return;
      }
      this.compliance.share(request).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: created => {
          this.packs = [created.pack, ...this.packs];
          this.sharedLink = { recipient: created.pack.recipient, url: `${globalThis.location.origin}/documents-pack#${created.token}` };
          this.notifications.success('compliance.linkCreated');
        },
        error: (error: HttpErrorResponse) => this.notifications.error(error.status === 409 ? 'compliance.tooManyLinks' : 'compliance.saveError')
      });
    });
  }

  copy(link: SharedLink): void {
    navigator.clipboard.writeText(link.url).then(
      () => this.notifications.success('compliance.copied'),
      () => this.notifications.error('compliance.copyError'));
  }

  /** The link by email, with a subject and a word on what it opens. */
  mailto(link: SharedLink): string {
    return mailtoLink(null, this.translate.instant('compliance.emailSubject'), this.translate.instant('compliance.emailBody', { url: link.url }));
  }

  revoke(pack: CompliancePack): void {
    if (this.revokingPackIds.has(pack.id)) {
      return;
    }
    this.confirm.confirm({ titleKey: 'compliance.revokeTitle', messageKey: 'compliance.revokeMessage',
      messageParams: { recipient: pack.recipient }, confirmKey: 'compliance.revoke', danger: true })
      .pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
        if (!confirmed || this.revokingPackIds.has(pack.id)) {
          return;
        }
        this.revokingPackIds.add(pack.id);
        const req$ = pack.version !== undefined
          ? this.compliance.revoke(pack.id, pack.version)
          : this.compliance.revoke(pack.id);
        req$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
          next: revoked => {
            this.revokingPackIds.delete(pack.id);
            this.packs = this.packs.map(item => item.id === revoked.id ? revoked : item);
            this.notifications.success('compliance.revoked');
          },
          error: (error: unknown) => {
            this.revokingPackIds.delete(pack.id);
            if ((error as { status?: number })?.status === 409) {
              this.notifications.error('errors.recordChangedMeanwhile');
              this.load();
            } else {
              this.notifications.error('compliance.revokeError');
            }
          }
        });
      });
  }

  /** The names of a pack's documents still in the vault. */
  packDocuments(pack: CompliancePack): ComplianceDocument[] {
    return this.documents.filter(document => pack.documentIds.includes(document.id));
  }

  private openDocument(data: ComplianceDocumentDialogData): Observable<ComplianceDocumentDialogResult | undefined> {
    return this.dialog.open<ComplianceDocumentDialogComponent, ComplianceDocumentDialogData, ComplianceDocumentDialogResult>(
      ComplianceDocumentDialogComponent, { data, width: '560px', maxWidth: '95vw' }).afterClosed();
  }

  /** In the order of the types, as the server lists them, the newest first within a type. */
  private sorted(documents: ComplianceDocument[]): ComplianceDocument[] {
    const order = ['URSSAF_VIGILANCE', 'COMPANY_REGISTRATION', 'PROFESSIONAL_INSURANCE', 'BANK_DETAILS', 'IDENTITY', 'OTHER'];
    return [...documents].sort((a, b) => order.indexOf(a.type) - order.indexOf(b.type) || b.createdAt.localeCompare(a.createdAt));
  }
}
