import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, OnInit, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressBarModule } from '@angular/material/progress-bar';
import { TranslateModule } from '@ngx-translate/core';
import { StorageBreakdown, StorageUsage } from '../../../models/user-management.models';
import { UserManagementService } from '../../../services/user-management/user-management.service';

interface StorageCategoryRow {
  key: keyof StorageBreakdown;
  bytes: number;
}

@Component({
  selector: 'app-profile-storage-card',
  imports: [MatIconModule, MatProgressBarModule, TranslateModule],
  template: `
    @if (usage; as u) {
      <section class="storage-card" data-profile-storage>
        <div class="storage-header">
          <div>
            <h3>{{ 'profile.storage.title' | translate }}</h3>
            <p class="storage-desc">{{ 'profile.storage.description' | translate }}</p>
          </div>
          <strong class="storage-summary" [class.near-limit]="isNearLimit">
            {{ 'profile.storage.usedOf' | translate: { used: formatBytes(u.usedBytes), quota: formatBytes(u.quotaBytes), percent: u.percentUsed } }}
          </strong>
        </div>
        <mat-progress-bar mode="determinate" [value]="u.percentUsed" [color]="isNearLimit ? 'warn' : 'primary'" [attr.aria-label]="'profile.storage.title' | translate"></mat-progress-bar>
        @if (isNearLimit) {
          <p class="storage-warning" role="alert" data-storage-warning>
            <mat-icon aria-hidden="true">warning_amber</mat-icon>
            {{ 'profile.storage.nearLimit' | translate }}
          </p>
        }
        @if (nonZeroCategories.length) {
          <ul class="storage-breakdown">
            @for (cat of nonZeroCategories; track cat.key) {
              <li>
                <span>{{ 'profile.storage.categories.' + cat.key | translate }}</span>
                <strong>{{ formatBytes(cat.bytes) }}</strong>
              </li>
            }
          </ul>
        }
      </section>
    }
  `,
  styles: [`
    .storage-card {
      padding: 12px 0 18px;
      border-bottom: 1px solid var(--app-border-subtle, rgba(128, 128, 128, 0.2));
      margin-bottom: 16px;
      display: flex;
      flex-direction: column;
      gap: 10px;
    }
    .storage-header {
      display: flex;
      flex-wrap: wrap;
      justify-content: space-between;
      align-items: flex-start;
      gap: 8px;
    }
    .storage-header h3 {
      margin: 0 0 4px;
      font-size: 1rem;
    }
    .storage-desc {
      margin: 0;
      font-size: 0.875rem;
      opacity: 0.78;
    }
    .storage-summary {
      font-size: 0.875rem;
      font-variant-numeric: tabular-nums;
    }
    .storage-summary.near-limit,
    .storage-warning {
      color: #b45309;
    }
    :host-context(.dark-theme) .storage-summary.near-limit,
    :host-context(.dark-theme) .storage-warning {
      color: #fcd34d;
    }
    .storage-warning {
      display: flex;
      align-items: center;
      gap: 6px;
      margin: 0;
      font-size: 0.8125rem;
    }
    .storage-breakdown {
      list-style: none;
      margin: 4px 0 0;
      padding: 0;
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
      gap: 6px 16px;
      font-size: 0.8125rem;
    }
    .storage-breakdown li {
      display: flex;
      justify-content: space-between;
      gap: 8px;
    }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class ProfileStorageCardComponent implements OnInit {
  private readonly users = inject(UserManagementService);
  private readonly cdr = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);

  usage: StorageUsage | null = null;

  ngOnInit(): void {
    this.users.getStorageUsage()
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: usage => {
          this.usage = usage;
          this.cdr.markForCheck();
        },
        error: () => {
          this.usage = null;
          this.cdr.markForCheck();
        }
      });
  }

  get isNearLimit(): boolean {
    return (this.usage?.percentUsed ?? 0) >= 80;
  }

  get nonZeroCategories(): StorageCategoryRow[] {
    if (!this.usage?.breakdown) {
      return [];
    }
    const keys: (keyof StorageBreakdown)[] = [
      'projectAttachments',
      'complianceDocuments',
      'expenseReceipts',
      'profileCv',
      'billingDocuments',
      'networkFiles',
      'supportAttachments'
    ];
    return keys
      .map(key => ({ key, bytes: this.usage!.breakdown[key] }))
      .filter(row => row.bytes > 0);
  }

  formatBytes(bytes: number): string {
    if (bytes < 1024) {
      return `${bytes} B`;
    }
    if (bytes < 1024 * 1024) {
      return `${(bytes / 1024).toFixed(1)} KB`;
    }
    return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
  }
}
