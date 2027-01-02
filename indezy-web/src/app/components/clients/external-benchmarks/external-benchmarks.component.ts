import { ChangeDetectionStrategy, Component, DestroyRef, Input, OnChanges, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Subscription } from 'rxjs';
import { DatePipe, DecimalPipe } from '@angular/common';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { ActivatedRoute } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatTooltipModule } from '@angular/material/tooltip';
import { TranslateModule } from '@ngx-translate/core';
import {
  ExternalBenchmarks,
  ExternalBenchmarksService,
  ExternalSnapshotRequest
} from '../../../services/external-benchmarks/external-benchmarks.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';

/**
 * Dual-lens External Public Benchmarks card (Salaried / Market Lens): French official open-data (INSEE Sirene +
 * Egapro), smart external lookup links, private Glassdoor snapshot, and the CDI vs. Freelance Reality Gap banner.
 * Strictly separated from Indezy Freelancer Reviews — never averaged together.
 */
@Component({
  selector: 'app-external-benchmarks',
  imports: [
    DatePipe,
    DecimalPipe,
    ReactiveFormsModule,
    MatButtonModule,
    MatCardModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    MatTooltipModule,
    TranslateModule
  ],
  templateUrl: './external-benchmarks.component.html',
  styleUrls: ['./external-benchmarks.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class ExternalBenchmarksComponent implements OnChanges {
  @Input({ required: true }) clientId!: number;

  private readonly service = inject(ExternalBenchmarksService);
  private readonly notifications = inject(NotificationService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly fb = inject(FormBuilder);
  private readonly route = inject(ActivatedRoute);

  benchmarks: ExternalBenchmarks | null = null;
  editing = false;
  saving = false;
  private shownId?: number;

  readonly form = this.fb.group({
    overallRating: [null as number | null, [Validators.required, Validators.min(1), Validators.max(5)]],
    cultureRating: [null as number | null, [Validators.min(1), Validators.max(5)]],
    workLifeRating: [null as number | null, [Validators.min(1), Validators.max(5)]],
    managementRating: [null as number | null, [Validators.min(1), Validators.max(5)]],
    compensationRating: [null as number | null, [Validators.min(1), Validators.max(5)]],
    recommendPercent: [null as number | null, [Validators.min(0), Validators.max(100)]],
    ceoApprovalPercent: [null as number | null, [Validators.min(0), Validators.max(100)]],
    reviewCount: [null as number | null, [Validators.min(0)]],
    sourceUrl: ['', [Validators.maxLength(500)]],
    notes: ['', [Validators.maxLength(500)]]
  });

  private readonly destroyRef = inject(DestroyRef);
  private loadSub?: Subscription;
  private extensionPrefilled = false;
  deleting = false;

  ngOnChanges(): void {
    if (this.shownId !== undefined && this.clientId !== this.shownId) {
      this.editing = false;
      this.benchmarks = null;
      this.extensionPrefilled = false;
    }
    this.shownId = this.clientId;
    this.loadSub?.unsubscribe();
    if (!this.clientId) {
      return;
    }
    this.load();
  }

  load(): void {
    const id = this.clientId;
    this.loadSub?.unsubscribe();
    this.loadSub = this.service.get(id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: data => {
        if (id !== this.clientId) {
          return;
        }
        this.benchmarks = data;
        this.prefillFromExtensionQuery();
      },
      error: () => {
        if (id === this.clientId) {
          this.benchmarks = null;
        }
      }
    });
  }

  openEditor(): void {
    const snap = this.benchmarks?.snapshot;
    this.form.reset({
      overallRating: snap?.overallRating ?? null,
      cultureRating: snap?.cultureRating ?? null,
      workLifeRating: snap?.workLifeRating ?? null,
      managementRating: snap?.managementRating ?? null,
      compensationRating: snap?.compensationRating ?? null,
      recommendPercent: snap?.recommendPercent ?? null,
      ceoApprovalPercent: snap?.ceoApprovalPercent ?? null,
      reviewCount: snap?.reviewCount ?? null,
      sourceUrl: snap?.sourceUrl ?? '',
      notes: snap?.notes ?? ''
    });
    this.editing = true;
  }

  save(): void {
    if (this.form.invalid || this.saving) {
      this.form.markAllAsTouched();
      return;
    }
    const raw = this.form.getRawValue();
    const request: ExternalSnapshotRequest = {
      source: 'GLASSDOOR',
      overallRating: raw.overallRating!,
      cultureRating: raw.cultureRating,
      workLifeRating: raw.workLifeRating,
      managementRating: raw.managementRating,
      compensationRating: raw.compensationRating,
      recommendPercent: raw.recommendPercent,
      ceoApprovalPercent: raw.ceoApprovalPercent,
      reviewCount: raw.reviewCount,
      sourceUrl: raw.sourceUrl?.trim() ? raw.sourceUrl.trim() : null,
      notes: raw.notes?.trim() ? raw.notes.trim() : null,
      ...(this.benchmarks?.snapshot?.version !== undefined ? { version: this.benchmarks.snapshot.version } : {})
    };
    this.saving = true;
    this.service.saveSnapshot(this.clientId, request).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: updated => {
        this.benchmarks = updated;
        this.saving = false;
        this.editing = false;
        this.notifications.success('clients.externalBenchmarks.saved');
      },
      error: (err: { status?: number }) => {
        this.saving = false;
        if (err?.status === 409) {
          this.editing = false;
          this.notifications.error('errors.recordChangedMeanwhile');
          this.load();
          return;
        }
        this.notifications.error('clients.externalBenchmarks.saveError');
      }
    });
  }

  removeSnapshot(): void {
    if (this.deleting) {
      return;
    }
    this.confirm.confirm({
      messageKey: 'clients.externalBenchmarks.deleteConfirm',
      confirmKey: 'common.delete',
      danger: true
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (!confirmed || this.deleting) {
        return;
      }
      this.deleting = true;
      this.service.deleteSnapshot(this.clientId).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: () => {
          this.deleting = false;
          this.notifications.success('clients.externalBenchmarks.deleted');
          this.load();
        },
        error: () => {
          this.deleting = false;
          this.notifications.error('common.deleteError');
        }
      });
    });
  }

  private prefillFromExtensionQuery(): void {
    if (this.extensionPrefilled) {
      return;
    }
    const params = this.route.snapshot?.queryParamMap;
    const gdRating = params?.get('gdRating');
    if (!gdRating) {
      return;
    }
    const rating = Number(gdRating);
    if (!Number.isFinite(rating) || rating < 1 || rating > 5) {
      return;
    }
    this.extensionPrefilled = true;
    const parseIntOrNull = (val: string | null): number | null => {
      if (!val) {
        return null;
      }
      const n = Number.parseInt(val, 10);
      return Number.isFinite(n) ? n : null;
    };
    this.form.reset({
      overallRating: rating,
      cultureRating: null,
      workLifeRating: null,
      managementRating: null,
      compensationRating: null,
      recommendPercent: parseIntOrNull(params.get('gdRecommend')),
      ceoApprovalPercent: parseIntOrNull(params.get('gdCeo')),
      reviewCount: parseIntOrNull(params.get('gdCount')),
      sourceUrl: params.get('gdUrl') ?? '',
      notes: ''
    });
    this.editing = true;
  }
}
