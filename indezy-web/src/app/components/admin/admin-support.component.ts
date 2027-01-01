import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, OnInit, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DatePipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatButtonToggleModule } from '@angular/material/button-toggle';
import { MatCardModule } from '@angular/material/card';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatSelectModule } from '@angular/material/select';
import { TranslateModule } from '@ngx-translate/core';
import { Subscription } from 'rxjs';
import { ReceivedSupportRequest, SUPPORT_KINDS, SupportAttachment, SupportKind } from '../../models';
import { NotificationService } from '../../services/notification/notification.service';
import { SupportService } from '../../services/support/support.service';
import { LoadFailedComponent } from '../../shared/components/load-failed/load-failed.component';
import { ConfirmDialogService } from '../../shared/services/confirm-dialog.service';
import { saveBlob } from '../../shared/utils/download-file';

/**
 * **Admin → Support**: the members' requests and the visitors' from the Contact page, open ones first, filterable by
 * status, kind and text, each answered, closed without reply, or reopened from here.
 */
@Component({
  selector: 'app-admin-support',
  imports: [DatePipe, FormsModule, MatButtonModule, MatButtonToggleModule, MatCardModule, MatFormFieldModule, MatIconModule,
    MatInputModule, MatProgressSpinnerModule, MatSelectModule, LoadFailedComponent, TranslateModule],
  template: `
    @if (loadFailed) {
      <app-load-failed messageKey="admin.support.loadError" (retry)="load()"></app-load-failed>
    } @else if (loading) {
      <div class="loading-container"><mat-spinner diameter="36" [attr.aria-label]="'common.loading' | translate"></mat-spinner></div>
    } @else {
      @if (requests.length) {
        <div class="filter-bar">
          <mat-button-toggle-group [(ngModel)]="statusFilter" hideSingleSelectionIndicator [attr.aria-label]="'common.filter' | translate">
            <mat-button-toggle value="ALL">{{ 'admin.support.filterAll' | translate }} ({{ requests.length }})</mat-button-toggle>
            <mat-button-toggle value="OPEN">{{ 'support.statuses.OPEN' | translate }}</mat-button-toggle>
            <mat-button-toggle value="ANSWERED">{{ 'support.statuses.ANSWERED' | translate }}</mat-button-toggle>
            <mat-button-toggle value="CLOSED">{{ 'support.statuses.CLOSED' | translate }}</mat-button-toggle>
          </mat-button-toggle-group>
          <mat-form-field appearance="outline" subscriptSizing="dynamic" class="kind-filter">
            <mat-label>{{ 'admin.support.kindFilter' | translate }}</mat-label>
            <mat-select [(ngModel)]="kindFilter" data-admin-support-kind>
              <mat-option value="ALL">{{ 'admin.support.filterAll' | translate }}</mat-option>
              @for (kind of kinds; track kind) {
                <mat-option [value]="kind">{{ 'support.kinds.' + kind | translate }}</mat-option>
              }
            </mat-select>
          </mat-form-field>
          <mat-form-field appearance="outline" subscriptSizing="dynamic" class="search-filter">
            <mat-icon matPrefix>search</mat-icon>
            <mat-label>{{ 'admin.support.search' | translate }}</mat-label>
            <input matInput type="search" [(ngModel)]="searchQuery" maxlength="100" data-admin-support-search>
          </mat-form-field>
        </div>
      }
      <div class="support-list">
        @for (entry of filteredRequests; track entry.request.id) {
          <mat-card class="request" [attr.data-admin-support]="entry.request.id">
            <mat-card-content>
              <header>
                <strong>{{ entry.request.subject }}</strong>
                <span class="status" [class]="entry.request.status">{{ 'support.statuses.' + entry.request.status | translate }}</span>
              </header>
              <p class="meta">
                {{ 'support.kinds.' + entry.request.kind | translate }} · {{ entry.email }}@if (entry.userId === null) {
                  <span class="visitor" data-admin-support-visitor>{{ 'admin.support.visitor' | translate }}</span>
                } · {{ entry.request.createdAt | date:'medium' }}
              </p>
              <p class="text">{{ entry.request.description }}</p>
              @if (entry.request.context) {
                <pre class="context">{{ entry.request.context }}</pre>
              }
              @if (entry.request.attachments.length) {
                <div class="files">
                  @for (attachment of entry.request.attachments; track attachment.id) {
                    <button mat-stroked-button type="button" (click)="download(attachment)" [attr.data-admin-support-file]="attachment.fileName">
                      <mat-icon>{{ attachment.contentType === 'application/pdf' ? 'picture_as_pdf' : 'image' }}</mat-icon>{{ attachment.fileName }}
                    </button>
                  }
                </div>
              }
              @if (entry.request.messages?.length) {
                @for (msg of entry.request.messages; track $index) {
                  <div class="answer" [class.member-msg]="msg.authorRole === 'MEMBER'">
                    <p class="meta">{{ (msg.authorRole === 'MEMBER' ? 'support.memberReplied' : 'support.answered') | translate:{ date: (msg.sentAt | date:'medium') } }}</p>
                    <p>{{ msg.body }}</p>
                  </div>
                }
              } @else if (entry.request.answer) {
                <p class="answer">{{ entry.request.answer }}</p>
              }
              @if (entry.request.status !== 'CLOSED') {
                <mat-form-field appearance="outline" class="full">
                  <mat-label>{{ 'admin.support.answer' | translate }}</mat-label>
                  <textarea matInput rows="3" [(ngModel)]="drafts[entry.request.id]" maxlength="5000" data-admin-support-answer></textarea>
                </mat-form-field>
                <div class="actions">
                  <button mat-button type="button" (click)="closeOnly(entry)" [disabled]="sending.has(entry.request.id)" data-admin-support-close-only>
                    {{ 'admin.support.closeWithoutReply' | translate }}
                  </button>
                  <button mat-stroked-button type="button" (click)="answer(entry, false)"
                    [disabled]="sending.has(entry.request.id) || !drafts[entry.request.id]?.trim()">
                    {{ 'admin.support.reply' | translate }}
                  </button>
                  <button mat-flat-button color="primary" type="button" (click)="answer(entry, true)"
                    [disabled]="sending.has(entry.request.id) || !drafts[entry.request.id]?.trim()" data-admin-support-close>
                    {{ 'admin.support.replyAndClose' | translate }}
                  </button>
                </div>
              } @else {
                <div class="actions">
                  <button mat-stroked-button type="button" (click)="reopen(entry)" [disabled]="sending.has(entry.request.id)" data-admin-support-reopen>
                    {{ 'admin.support.reopen' | translate }}
                  </button>
                </div>
              }
            </mat-card-content>
          </mat-card>
        } @empty {
          <p class="empty">{{ 'admin.support.none' | translate }}</p>
        }
      </div>
    }
  `,
  styles: [`
    .filter-bar { display: flex; flex-wrap: wrap; align-items: center; gap: 12px; padding-top: 16px; }
    .kind-filter { min-width: 160px; }
    .search-filter { flex: 1 1 200px; }
    .support-list { display: flex; flex-direction: column; gap: 12px; padding-top: 16px; }
    header { display: flex; flex-wrap: wrap; justify-content: space-between; align-items: center; gap: 4px 12px; }
    .status { padding: 2px 10px; border-radius: 999px; background: var(--app-chip-neutral-bg); color: var(--app-chip-neutral-text); font-size: .75rem; font-weight: 600; }
    .status.ANSWERED, .status.CLOSED { background: var(--app-chip-positive-bg); color: var(--app-chip-positive-text); }
    .meta { margin: 4px 0; color: var(--app-text-muted); font-size: .8125rem; overflow-wrap: anywhere; }
    .visitor { margin-left: 6px; padding: 0 6px; border-radius: 999px; background: var(--app-chip-indigo-bg); color: var(--app-chip-indigo-text); }
    .text, .answer { white-space: pre-line; overflow-wrap: anywhere; }
    .answer { padding-left: 12px; border-left: 3px solid var(--app-link); }
    .context { padding: 8px; border-radius: 6px; background: var(--app-subtle); font-family: var(--app-font-mono); font-size: .75rem; white-space: pre-wrap; overflow-wrap: anywhere; }
    .full { width: 100%; }
    .files { display: flex; flex-wrap: wrap; gap: 8px; margin: 8px 0; }
    .actions { display: flex; flex-wrap: wrap; justify-content: flex-end; gap: 8px; }
    .empty { color: var(--app-text-muted); }
  `],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class AdminSupportComponent implements OnInit {
  private readonly support = inject(SupportService);
  private readonly notifications = inject(NotificationService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);
  private loadSub?: Subscription;

  readonly kinds: SupportKind[] = SUPPORT_KINDS;
  requests: ReceivedSupportRequest[] = [];
  statusFilter: 'ALL' | ReceivedSupportRequest['request']['status'] = 'ALL';
  kindFilter: 'ALL' | SupportKind = 'ALL';
  searchQuery = '';
  loading = true;
  loadFailed = false;
  readonly sending = new Set<number>();
  readonly drafts: Record<number, string> = {};

  get filteredRequests(): ReceivedSupportRequest[] {
    const q = this.searchQuery.trim().toLowerCase();
    return this.requests.filter(entry =>
      (this.statusFilter === 'ALL' || entry.request.status === this.statusFilter) &&
      (this.kindFilter === 'ALL' || entry.request.kind === this.kindFilter) &&
      (!q ||
        entry.request.subject.toLowerCase().includes(q) ||
        entry.request.description.toLowerCase().includes(q) ||
        (entry.email ?? '').toLowerCase().includes(q))
    );
  }

  ngOnInit(): void {
    this.load();
  }

  load(): void {
    this.loadSub?.unsubscribe();
    this.loading = true;
    this.loadFailed = false;
    this.loadSub = this.support.received().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: requests => {
        this.requests = requests;
        this.loading = false;
        this.loadFailed = false;
        this.changes.markForCheck();
      },
      error: () => {
        this.loading = false;
        this.loadFailed = true;
        this.notifications.error('admin.support.loadError');
        this.changes.markForCheck();
      }
    });
  }

  download(attachment: SupportAttachment): void {
    this.support.file(attachment).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: blob => saveBlob(blob, attachment.fileName),
      error: () => this.notifications.error('support.downloadError')
    });
  }

  answer(entry: ReceivedSupportRequest, close: boolean): void {
    const id = entry.request.id;
    const text = this.drafts[id]?.trim();
    if (!text || this.sending.has(id)) {
      return;
    }
    this.sending.add(id);
    const req$ = entry.request.version !== undefined
      ? this.support.answer(id, text, close, entry.request.version)
      : this.support.answer(id, text, close);
    req$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: request => {
        this.sending.delete(id);
        entry.request = request;
        delete this.drafts[request.id];
        this.notifications.success(entry.userId === null ? 'admin.support.answeredVisitor' : 'admin.support.answered');
        this.changes.markForCheck();
      },
      error: (err: HttpErrorResponse) => {
        this.sending.delete(id);
        if (err.status === 409) {
          this.notifications.error('errors.recordChangedMeanwhile');
          this.load();
        } else {
          this.notifications.error('admin.support.answerError');
          this.changes.markForCheck();
        }
      }
    });
  }

  closeOnly(entry: ReceivedSupportRequest): void {
    const id = entry.request.id;
    if (this.sending.has(id)) {
      return;
    }
    this.confirm.confirm({
      messageKey: 'admin.support.closeConfirm',
      confirmKey: 'admin.support.closeWithoutReply',
      danger: true
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (!confirmed || this.sending.has(id)) {
        return;
      }
      this.sending.add(id);
      this.changes.markForCheck();
      const req$ = entry.request.version !== undefined
        ? this.support.close(id, entry.request.version)
        : this.support.close(id);
      req$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: request => {
          this.sending.delete(id);
          entry.request = request;
          this.notifications.success('admin.support.closed');
          this.changes.markForCheck();
        },
        error: (err: HttpErrorResponse) => {
          this.sending.delete(id);
          if (err.status === 409) {
            this.notifications.error('errors.recordChangedMeanwhile');
            this.load();
          } else {
            this.notifications.error('admin.support.answerError');
            this.changes.markForCheck();
          }
        }
      });
    });
  }

  reopen(entry: ReceivedSupportRequest): void {
    const id = entry.request.id;
    if (this.sending.has(id)) {
      return;
    }
    this.sending.add(id);
    const req$ = entry.request.version !== undefined
      ? this.support.reopen(id, entry.request.version)
      : this.support.reopen(id);
    req$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: request => {
        this.sending.delete(id);
        entry.request = request;
        this.notifications.success('admin.support.reopened');
        this.changes.markForCheck();
      },
      error: (err: HttpErrorResponse) => {
        this.sending.delete(id);
        if (err.status === 409) {
          this.notifications.error('errors.recordChangedMeanwhile');
          this.load();
        } else {
          this.notifications.error('admin.support.answerError');
          this.changes.markForCheck();
        }
      }
    });
  }
}
