import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, OnInit, inject, Input } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DatePipe } from '@angular/common';
import { FormControl, ReactiveFormsModule, Validators } from '@angular/forms';
import { HttpErrorResponse } from '@angular/common/http';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule } from '@ngx-translate/core';

import { NetworkDraft, isHeld } from '../../../models';
import { NetworkService } from '../../../services/network/network.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { PageHeaderComponent } from '../../../shared/components/page-header/page-header.component';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { ConfidentialityGuardService } from '../confidentiality/confidentiality-guard.service';
import { NetworkNavComponent } from '../nav/network-nav.component';
import { POST_KIND_ICONS } from '../post-kind/post-kind-fields.component';
import { finalize, Subscription } from 'rxjs';

/** The reader's drafts (`/network/drafts`): the scheduled ones first, each to edit, reschedule, publish now or delete. */
@Component({
  selector: 'app-network-drafts',
  imports: [NetworkNavComponent, DatePipe, ReactiveFormsModule, MatButtonModule, MatFormFieldModule, MatIconModule, MatInputModule,
    MatProgressSpinnerModule, TranslateModule, PageHeaderComponent],
  templateUrl: './network-drafts.component.html',
  styleUrls: ['./network-drafts.component.scss'],
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class NetworkDraftsComponent implements OnInit {
  /** Within the reader's own page, as one of its tabs: without the network's tabs and its own header. */
  @Input() embedded = false;

  private readonly network = inject(NetworkService);
  private readonly confidentiality = inject(ConfidentialityGuardService);
  private readonly notifications = inject(NotificationService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);
  private loadSub?: Subscription;

  readonly kindIcons = POST_KIND_ICONS;
  readonly deletingIds = new Set<number>();
  drafts: NetworkDraft[] = [];
  loaded = false;
  editingId: number | null = null;
  saving = false;
  readonly editText = new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(3000)] });
  readonly editScheduleAt = new FormControl('', { nonNullable: true });

  ngOnInit(): void {
    this.load();
  }

  private load(): void {
    this.loadSub?.unsubscribe();
    this.loadSub = this.network.drafts().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: drafts => {
        this.drafts = drafts;
        this.loaded = true;
        this.changes.markForCheck();
      },
      error: () => this.notifications.error('network.drafts.loadError')
    });
  }

  isDraftBusy(id: number): boolean {
    return this.publishing.has(id) || this.deletingIds.has(id) || (this.saving && this.editingId === id);
  }

  /** Opens inline edit and rescheduling controls for a draft. */
  startEdit(draft: NetworkDraft): void {
    if (this.isDraftBusy(draft.id)) {
      return;
    }
    this.editingId = draft.id;
    this.editText.setValue(draft.text);
    this.editScheduleAt.setValue(draft.scheduledAt ? toLocalDateTimeInput(draft.scheduledAt) : '');
    this.changes.markForCheck();
  }

  cancelEdit(): void {
    this.editingId = null;
    this.saving = false;
    this.changes.markForCheck();
  }

  clearSchedule(): void {
    this.editScheduleAt.setValue('');
  }

  /** Saves updated text and/or schedule time for the edited draft. */
  saveEdit(draft: NetworkDraft): void {
    const trimmed = this.editText.value.trim();
    if (!trimmed || this.editText.invalid || this.saving || this.isDraftBusy(draft.id)) {
      return;
    }
    const scheduledAt = this.editScheduleAt.value ? new Date(this.editScheduleAt.value).toISOString() : null;
    this.saving = true;
    this.changes.markForCheck();
    const update$ = draft.version !== undefined
      ? this.network.updateDraft(draft.id, trimmed, scheduledAt, draft.kind, draft.details, draft.poll, undefined, draft.version)
      : this.network.updateDraft(draft.id, trimmed, scheduledAt, draft.kind, draft.details, draft.poll);
    update$.pipe(finalize(() => {
      this.saving = false;
      this.changes.markForCheck();
    }), takeUntilDestroyed(this.destroyRef)).subscribe({
      next: updated => {
        this.drafts = this.drafts.map(item => item.id === draft.id ? updated : item);
        this.editingId = null;
        this.notifications.success('network.drafts.updated');
        this.changes.markForCheck();
      },
      error: (error: HttpErrorResponse) => {
        if (error.status === 409) {
          this.editingId = null;
          this.notifications.error('errors.recordChangedMeanwhile');
          this.load();
          return;
        }
        this.notifications.error(error.status === 400 ? 'network.drafts.scheduleError' : 'network.drafts.saveError');
      }
    });
  }

  /** The drafts being published: a second click on one publishes nothing more. */
  readonly publishing = new Set<number>();

  publish(draft: NetworkDraft): void {
    if (this.isDraftBusy(draft.id)) {
      return;
    }
    this.publishing.add(draft.id);
    this.changes.markForCheck();
    const checkText = [
      draft.text,
      draft.details?.role,
      draft.details?.client,
      draft.details?.city,
      ...(draft.poll?.choices ?? [])
    ].filter((part): part is string => !!part && part.trim().length > 0).join('\n');
    this.confidentiality.review(checkText).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(choice => {
      if (!choice) {
        this.publishing.delete(draft.id);
        this.changes.markForCheck();
        return;
      }
      if (choice.action === 'edit') {
        const lineCount = draft.text.split('\n').length;
        const updatedText = choice.text.split('\n').slice(0, lineCount).join('\n') || draft.text;
        const anon$ = draft.version !== undefined
          ? this.network.updateDraft(draft.id, updatedText, draft.scheduledAt, draft.kind, draft.details, draft.poll, undefined, draft.version)
          : this.network.updateDraft(draft.id, updatedText, draft.scheduledAt, draft.kind, draft.details, draft.poll);
        anon$.pipe(finalize(() => {
          this.publishing.delete(draft.id);
          this.changes.markForCheck();
        }), takeUntilDestroyed(this.destroyRef)).subscribe({
          next: updated => {
            this.drafts = this.drafts.map(item => item.id === draft.id ? updated : item);
            this.notifications.success('network.confidentiality.anonymized');
            this.changes.markForCheck();
          },
          error: (error: HttpErrorResponse) => {
            if (error.status === 409) {
              this.notifications.error('errors.recordChangedMeanwhile');
              this.load();
              return;
            }
            this.notifications.error('network.drafts.saveError');
          }
        });
        return;
      }
      const pub$ = draft.version !== undefined
        ? this.network.publishDraft(draft.id, draft.version)
        : this.network.publishDraft(draft.id);
      pub$.pipe(finalize(() => {
        this.publishing.delete(draft.id);
        this.changes.markForCheck();
      }), takeUntilDestroyed(this.destroyRef)).subscribe({
        next: answer => {
          this.drafts = this.drafts.filter(item => item.id !== draft.id);
          this.notifications.success(isHeld(answer) ? 'network.feed.held' : 'network.drafts.published');
          this.changes.markForCheck();
        },
        error: (error: unknown) => {
          if (error instanceof HttpErrorResponse && error.status === 409) {
            this.notifications.error('errors.recordChangedMeanwhile');
            this.load();
            return;
          }
          this.notifications.error('network.feed.postError');
        }
      });
    });
  }

  remove(draft: NetworkDraft): void {
    if (this.isDraftBusy(draft.id)) {
      return;
    }
    this.confirm.confirm({ messageKey: 'network.drafts.deleteConfirm', confirmKey: 'common.delete', danger: true })
      .pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (confirmed && !this.isDraftBusy(draft.id)) {
        this.deletingIds.add(draft.id);
        this.changes.markForCheck();
        const del$ = draft.version !== undefined
          ? this.network.deleteDraft(draft.id, draft.version)
          : this.network.deleteDraft(draft.id);
        del$.pipe(
          finalize(() => {
            this.deletingIds.delete(draft.id);
            this.changes.markForCheck();
          }),
          takeUntilDestroyed(this.destroyRef)
        ).subscribe({
          next: () => {
            this.drafts = this.drafts.filter(item => item.id !== draft.id);
            this.changes.markForCheck();
          },
          error: (error: unknown) => {
            if (error instanceof HttpErrorResponse && error.status === 409) {
              this.notifications.error('errors.recordChangedMeanwhile');
              this.load();
              return;
            }
            this.notifications.error('common.deleteError');
          }
        });
      }
    });
  }
}

function toLocalDateTimeInput(iso: string): string {
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) {
    return '';
  }
  const pad = (n: number): string => String(n).padStart(2, '0');
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}T${pad(date.getHours())}:${pad(date.getMinutes())}`;
}
