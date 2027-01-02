import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Subscription } from 'rxjs';
import { HttpErrorResponse } from '@angular/common/http';
import { DatePipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatButtonToggleModule } from '@angular/material/button-toggle';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { CvShare, CvShareTarget } from '../../../models';
import { CvShareService } from '../../../services/cv-profile/cv-share.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { CopyService } from '../../../shared/services/copy.service';
import { askBeforeClosing } from '../../../shared/guards/ask-before-closing';
import { mailtoLink } from '../../../shared/utils/email-template';


/** What the dialog shares, and the name it is shown under. */
export interface CvShareData {
  name: string;
  cv: CvShareTarget;
}

/**
 * Shares a CV profile, or a CV version kept with an opportunity, through a link of its own (see docs/features.md#cv-profiles): for whom, named or anonymized, for
 * how many days; the link is shown once, to copy. Lists its links with their openings, to revoke one.
 */
@Component({
  selector: 'app-cv-share-dialog',
  imports: [DatePipe, FormsModule, MatButtonModule, MatButtonToggleModule, MatDialogModule, MatFormFieldModule, MatIconModule, MatInputModule,
    MatSelectModule, TranslateModule],
  template: `
    <h2 mat-dialog-title>{{ 'cvShares.title' | translate:{ name: data.name } }}</h2>
    <mat-dialog-content>
      <p class="hint">{{ 'cvShares.hint' | translate }}</p>
      @if (link) {
        <div class="link" role="status" data-cv-share-link>
          <p>{{ 'cvShares.created' | translate:{ recipient: link.recipient } }}</p>
          <mat-form-field appearance="outline" class="wide" subscriptSizing="dynamic">
            <mat-label>{{ 'cvShares.link' | translate }}</mat-label>
            <input matInput [value]="link.url" readonly data-cv-share-url>
          </mat-form-field>
          <div class="link-actions">
            <button mat-stroked-button type="button" (click)="copy()" data-cv-share-copy><mat-icon>content_copy</mat-icon>{{ 'cvShares.copy' | translate }}</button>
            <a mat-stroked-button [href]="mailto(link)" data-cv-share-email><mat-icon>mail</mat-icon>{{ 'cvShares.emailLink' | translate }}</a>
            <button mat-button type="button" (click)="createAnother()" data-cv-share-another><mat-icon>add_link</mat-icon>{{ 'cvShares.createAnother' | translate }}</button>
          </div>
        </div>
      } @else {
        <mat-form-field appearance="outline" class="wide">
          <mat-label>{{ 'cvShares.recipient' | translate }}</mat-label>
          <input matInput [(ngModel)]="recipient" maxlength="120" required [placeholder]="'cvShares.recipientHint' | translate" data-cv-share-recipient>
        </mat-form-field>
        <div class="row">
          <mat-button-toggle-group [(ngModel)]="layout" [attr.aria-label]="'cvShares.layout' | translate" data-cv-share-layout>
            <mat-button-toggle value="NAMED">{{ 'cvShares.named' | translate }}</mat-button-toggle>
            <mat-button-toggle value="ANONYMOUS">{{ 'cvShares.anonymous' | translate }}</mat-button-toggle>
          </mat-button-toggle-group>
          <mat-form-field appearance="outline" subscriptSizing="dynamic">
            <mat-label>{{ 'cvShares.days' | translate }}</mat-label>
            <mat-select [(ngModel)]="days" data-cv-share-days>
              @for (choice of dayChoices; track choice) {
                <mat-option [value]="choice">{{ 'cvShares.forDays' | translate:{ count: choice } }}</mat-option>
              }
            </mat-select>
          </mat-form-field>
        </div>
      }
      @if (leak) {
        <p class="leak" role="alert" data-cv-share-leak>{{ 'cvShares.leak' | translate:{ names: leak } }}</p>
      }
      @if (shares.length) {
        <h3>{{ 'cvShares.existing' | translate }}</h3>
        <ul class="shares">
          @for (share of shares; track share.id) {
            <li [attr.data-cv-share]="share.id">
              <div class="text">
                <strong>{{ share.recipient }}</strong>
                <span class="muted">
                  {{ ('cvShares.' + (share.layout === 'NAMED' ? 'named' : 'anonymous')) | translate }} ·
                  @if (share.active) {
                    {{ 'cvShares.until' | translate:{ date: (share.expiresAt | date:'mediumDate') } }}
                  } @else {
                    {{ (share.revokedAt ? 'cvShares.revoked' : 'cvShares.expired') | translate }}
                  }
                  · {{ 'cvShares.seen' | translate:{ opens: share.openCount, downloads: share.downloadCount } }}
                  @if (share.lastOpenedAt) {
                    · {{ 'cvShares.lastOpened' | translate:{ date: (share.lastOpenedAt | date:'short') } }}
                  }
                </span>
              </div>
              @if (share.active) {
                <button mat-button type="button" (click)="revoke(share)" [disabled]="busyShareIds.has(share.id)" [attr.data-cv-share-revoke]="share.id">{{ 'cvShares.revoke' | translate }}</button>
              } @else {
                <button mat-icon-button type="button" (click)="remove(share)" [disabled]="busyShareIds.has(share.id)" [attr.aria-label]="'common.delete' | translate" [attr.data-cv-share-delete]="share.id">
                  <mat-icon>delete</mat-icon>
                </button>
              }
            </li>
          }
        </ul>
      }
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <button mat-button type="button" mat-dialog-close>{{ 'common.close' | translate }}</button>
      @if (!link) {
        <button mat-flat-button color="primary" type="button" (click)="share()" [disabled]="!recipient.trim() || sharing" data-cv-share-create>
          <mat-icon>link</mat-icon>{{ 'cvShares.create' | translate }}
        </button>
      }
    </mat-dialog-actions>
  `,
  styles: [`
    .hint, .muted { color: var(--app-text-muted); }
    .hint { margin: 0 0 12px; }
    .muted { font-size: .875rem; }
    .wide { width: 100%; }
    .row { display: flex; flex-wrap: wrap; align-items: center; gap: 12px; }
    .link { display: flex; flex-direction: column; gap: 8px; margin-bottom: 12px; align-items: flex-start; }
    .link p { margin: 0; }
    .link-actions { display: flex; flex-wrap: wrap; gap: 8px; }
    h3 { margin: 16px 0 4px; font-size: 1rem; }
    .shares { list-style: none; margin: 0; padding: 0; }
    .leak { color: var(--app-danger); }
    .shares li { display: flex; align-items: center; gap: 8px; padding: 6px 0; border-top: 1px solid var(--app-border); }
    .shares .text { flex: 1; display: flex; flex-direction: column; min-width: 0; }
  `],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class CvShareDialogComponent {
  private readonly service = inject(CvShareService);
  private readonly notifications = inject(NotificationService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly copier = inject(CopyService);
  private readonly translate = inject(TranslateService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);
  private readonly dialogRef = inject(MatDialogRef<CvShareDialogComponent>, { optional: true });
  private loadSub?: Subscription;
  readonly data = inject<CvShareData>(MAT_DIALOG_DATA);

  readonly dayChoices = [3, 7, 14, 30];
  recipient = '';
  layout: 'NAMED' | 'ANONYMOUS' = 'NAMED';
  days = 7;
  sharing = false;
  shares: CvShare[] = [];
  /** The names an anonymized CV still gives, when it was refused for them. */
  leak: string | null = null;
  /** The link just made, shown this once. */
  link: { recipient: string; url: string } | null = null;

  constructor() {
    if (this.dialogRef) {
      askBeforeClosing(this.dialogRef, () => !this.link && !this.sharing && this.recipient.trim().length > 0);
    }
    this.load();
  }

  private load(): void {
    this.loadSub?.unsubscribe();
    this.loadSub = this.service.list().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: shares => {
        const cv = this.data.cv;
        this.shares = shares.filter(share => 'profileId' in cv ? share.profileId === cv.profileId : share.versionId === cv.versionId);
        this.changes.markForCheck();
      },
      error: () => this.notifications.error('cvShares.loadError')
    });
  }

  share(): void {
    const recipient = this.recipient.trim();
    if (!recipient || this.sharing) {
      return;
    }
    this.sharing = true;
    this.leak = null;
    this.service.create(this.data.cv, recipient, this.layout, this.days).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: created => {
        this.sharing = false;
        this.link = { recipient: created.share.recipient, url: `${globalThis.location.origin}/shared-cv#${created.token}` };
        this.load();
      },
      error: (error: HttpErrorResponse) => {
        this.sharing = false;
        // An anonymized CV that still names a client or a contact is not shared: the audit says where.
        const message: string = error.error?.message ?? '';
        this.leak = message.startsWith('The anonymized CV still names') ? message.replace(/^The anonymized CV still names (.*): .*$/, '$1') : null;
        if (!this.leak) {
          this.notifications.error(error.status === 409 ? 'cvShares.limit' : 'cvShares.createError');
        }
        this.changes.markForCheck();
      }
    });
  }

  copy(): void {
    if (this.link) {
      this.copier.copy(this.link.url, 'cvShares.copied');
    }
  }

  mailto(link: { recipient: string; url: string }): string {
    return mailtoLink(null, this.translate.instant('cvShares.emailSubject', { name: this.data.name }),
      this.translate.instant('cvShares.emailBody', { recipient: link.recipient, url: link.url }));
  }

  createAnother(): void {
    this.link = null;
    this.recipient = '';
    this.leak = null;
    this.changes.markForCheck();
  }

  readonly busyShareIds = new Set<number>();

  /** Revokes a link once confirmed: it stops working at once, and only a new link shares the CV again. */
  revoke(share: CvShare): void {
    if (this.busyShareIds.has(share.id)) {
      return;
    }
    this.confirm.confirm({ messageKey: 'cvShares.revokeConfirm', messageParams: { recipient: share.recipient }, confirmKey: 'cvShares.revoke',
      danger: true }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (confirmed && !this.busyShareIds.has(share.id)) {
        this.busyShareIds.add(share.id);
        const req$ = share.version !== undefined
          ? this.service.revoke(share.id, share.version)
          : this.service.revoke(share.id);
        req$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
          next: () => {
            this.busyShareIds.delete(share.id);
            this.load();
          },
          error: (error: unknown) => {
            this.busyShareIds.delete(share.id);
            if ((error as { status?: number })?.status === 409) {
              this.notifications.error('errors.recordChangedMeanwhile');
              this.load();
            } else {
              this.notifications.error('cvShares.revokeError');
            }
            this.changes.markForCheck();
          }
        });
      }
    });
  }

  /** Removes a revoked or expired link from the history list. */
  remove(share: CvShare): void {
    if (this.busyShareIds.has(share.id)) {
      return;
    }
    this.confirm.confirm({ messageKey: 'cvShares.deleteConfirm', messageParams: { recipient: share.recipient }, confirmKey: 'common.delete',
      danger: true }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (confirmed && !this.busyShareIds.has(share.id)) {
        this.busyShareIds.add(share.id);
        this.service.delete(share.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
          next: () => {
            this.busyShareIds.delete(share.id);
            this.load();
          },
          error: () => {
            this.busyShareIds.delete(share.id);
            this.notifications.error('cvShares.deleteError');
          }
        });
      }
    });
  }
}
