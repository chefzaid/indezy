import { ChangeDetectionStrategy, Component, OnDestroy, OnInit, inject } from '@angular/core';
import { HttpErrorResponse } from '@angular/common/http';
import { MatCardModule } from '@angular/material/card';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatSlideToggleChange, MatSlideToggleModule } from '@angular/material/slide-toggle';
import { TranslateModule } from '@ngx-translate/core';
import { Subject, Subscription, finalize, switchMap, takeUntil } from 'rxjs';

import { FeatureFlag, FeatureState } from '../../models';
import { AdminService } from '../../services/admin/admin.service';
import { CapabilitiesService } from '../../services/admin/capabilities.service';
import { NotificationService } from '../../services/notification/notification.service';
import { LoadFailedComponent } from '../../shared/components/load-failed/load-failed.component';

/** The features an administrator turns on or off for every account, without a redeploy. */
@Component({
  selector: 'app-admin-features',
  imports: [MatCardModule, MatProgressSpinnerModule, MatSlideToggleModule, LoadFailedComponent, TranslateModule],
  templateUrl: './admin-features.component.html',
  styleUrls: ['./admin-features.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class AdminFeaturesComponent implements OnInit, OnDestroy {
  private readonly admin = inject(AdminService);
  private readonly capabilities = inject(CapabilitiesService);
  private readonly notifications = inject(NotificationService);
  private readonly destroy$ = new Subject<void>();
  private loadSub?: Subscription;

  features: FeatureState[] = [];
  loading = true;
  loadFailed = false;
  /** The features whose change is being saved: their switch waits for the answer, two changes never crossing. */
  readonly saving = new Set<FeatureFlag>();

  ngOnInit(): void {
    this.load();
  }

  load(): void {
    this.loadSub?.unsubscribe();
    this.loading = true;
    this.loadFailed = false;
    this.loadSub = this.admin.features().pipe(takeUntil(this.destroy$)).subscribe({
      next: features => {
        this.features = features;
        this.loading = false;
        this.loadFailed = false;
      },
      error: () => {
        this.loading = false;
        this.loadFailed = true;
        this.notifications.error('admin.loadError');
      }
    });
  }

  ngOnDestroy(): void {
    this.destroy$.next();
    this.destroy$.complete();
  }

  /** Saves the new state, then reads this account's capabilities again so its menu follows. */
  changed(feature: FeatureState, change: MatSlideToggleChange): void {
    this.saving.add(feature.flag);
    const req$ = feature.version !== undefined
      ? this.admin.setFeature(feature.flag, change.checked, feature.version)
      : this.admin.setFeature(feature.flag, change.checked);
    req$.pipe(
      switchMap(features => {
        this.features = features;
        return this.capabilities.refresh();
      }),
      finalize(() => this.saving.delete(feature.flag)),
      takeUntil(this.destroy$)
    ).subscribe({
      next: () => this.notifications.success(change.checked ? 'admin.featureOn' : 'admin.featureOff'),
      error: (error: unknown) => {
        change.source.checked = feature.enabled;
        if (error instanceof HttpErrorResponse && error.status === 409) {
          this.notifications.error('errors.recordChangedMeanwhile');
          this.load();
        } else {
          this.notifications.error('admin.saveError');
        }
      }
    });
  }
}
