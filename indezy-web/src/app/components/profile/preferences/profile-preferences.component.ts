import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, DestroyRef, EventEmitter, OnInit, Output, ViewChild, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Subscription } from 'rxjs';
import { FormBuilder, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatSelectModule } from '@angular/material/select';
import { MatSlideToggleModule } from '@angular/material/slide-toggle';
import { TranslateModule } from '@ngx-translate/core';
import { VEHICLE_HORSEPOWERS, VEHICLE_TYPES, VehicleType } from '../../../models/expense.models';
import { UserPreferences } from '../../../models/user-management.models';
import { NotificationService } from '../../../services/notification/notification.service';
import { UserManagementService } from '../../../services/user-management/user-management.service';
import { LeavesUnsaved, UNSAVED_PART } from '../../../shared/guards/unsaved-changes.guard';
import { LANGUAGE_STORAGE_KEY, getSavedLanguage } from '../../../shared/locale/app-locale';
import { ThemeService } from '../../../shared/theme/theme.service';
import { countKey } from '../../../shared/utils/count-key';
import { AiSettingsComponent } from '../ai-settings/ai-settings.component';
import { InboxWatcherComponent } from '../inbox-watcher/inbox-watcher.component';

/** Profile → Preferences tab: theme, language, follow-up & retention timings, vehicle scale, AI settings and inbox watcher. */
@Component({
  selector: 'app-profile-preferences',
  imports: [
    ReactiveFormsModule,
    MatButtonModule,
    MatCardModule,
    MatFormFieldModule,
    MatInputModule,
    MatProgressSpinnerModule,
    MatSelectModule,
    MatSlideToggleModule,
    TranslateModule,
    AiSettingsComponent,
    InboxWatcherComponent
  ],
  providers: [{ provide: UNSAVED_PART, useExisting: ProfilePreferencesComponent }],
  templateUrl: './profile-preferences.component.html',
  styleUrls: ['./profile-preferences.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class ProfilePreferencesComponent implements OnInit, LeavesUnsaved {
  @Output() readonly userMutated = new EventEmitter<void>();
  @ViewChild(AiSettingsComponent) private aiSettings?: AiSettingsComponent;

  readonly countKey = countKey;
  readonly retentionYears = [0, 1, 2, 3, 5];
  readonly vehicleTypes = VEHICLE_TYPES;

  private readonly fb = inject(FormBuilder);
  private readonly userManagementService = inject(UserManagementService);
  private readonly notificationService = inject(NotificationService);
  private readonly themeService = inject(ThemeService);
  private readonly destroyRef = inject(DestroyRef);
  private loadSub?: Subscription;
  private reloadTimer: ReturnType<typeof setTimeout> | null = null;

  preferencesForm: FormGroup;
  preferencesUnread = false;
  isUpdating = false;
  private version?: number;

  constructor() {
    this.preferencesForm = this.fb.group({
      theme: ['light'],
      language: ['fr'],
      autoArchive: [false],
      contactRetentionYears: [0],
      inactivityDays: [null, [Validators.required, Validators.min(1), Validators.max(365), Validators.pattern('^[0-9]+$')]],
      followUpDays: [5, [Validators.required, Validators.min(1), Validators.max(60), Validators.pattern('^[0-9]+$')]],
      vehicleType: ['CAR' as VehicleType],
      vehicleHorsepower: [null as number | null],
      vehicleElectric: [false]
    });
    this.preferencesForm.disable();
  }

  ngOnInit(): void {
    this.destroyRef.onDestroy(() => {
      if (this.reloadTimer !== null) {
        clearTimeout(this.reloadTimer);
        this.reloadTimer = null;
      }
    });
    this.load();
  }

  hasUnsavedChanges(): boolean {
    return !!this.preferencesForm?.dirty || !!this.aiSettings?.hasUnsavedChanges();
  }

  load(): void {
    this.loadSub?.unsubscribe();
    this.loadSub = this.userManagementService.getUserPreferences().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: (preferences: UserPreferences) => {
        this.preferencesUnread = false;
        this.version = preferences.version;
        this.preferencesForm.patchValue({ ...preferences, vehicleType: preferences.vehicleType ?? 'CAR' });
        this.applyVehicleType();
        this.preferencesForm.markAsPristine();
        this.preferencesForm.enable();
      },
      error: () => {
        this.preferencesUnread = true;
        this.notificationService.error('profile.errors.loadingPreferences');
      }
    });
  }

  /** The horsepowers offered for the vehicle picked: a car's, a motorcycle's bands, none for a moped. */
  get vehicleHorsepowers(): number[] {
    return VEHICLE_HORSEPOWERS[this.vehicleType];
  }

  get vehicleType(): VehicleType {
    return (this.preferencesForm.get('vehicleType')?.value as VehicleType | null) ?? 'CAR';
  }

  /** Another vehicle picked: a horsepower it does not offer is dropped, and a motorcycle needs its band. */
  applyVehicleType(): void {
    const horsepower = this.preferencesForm.get('vehicleHorsepower')!;
    if (horsepower.value !== null && !this.vehicleHorsepowers.includes(horsepower.value)) {
      horsepower.setValue(null);
    }
    horsepower.setValidators(this.vehicleType === 'MOTORCYCLE' ? Validators.required : null);
    horsepower.updateValueAndValidity();
  }

  /** Drops stale local preference version when child AI/Inbox widgets mutate the User row. */
  onChildUserMutated(): void {
    this.version = undefined;
    this.userMutated.emit();
  }

  onUpdatePreferences(): void {
    if (this.isUpdating || !this.preferencesForm.valid) {
      return;
    }
    this.isUpdating = true;
    const version = this.userManagementService.resolveUserVersion
      ? this.userManagementService.resolveUserVersion(this.version)
      : (this.userManagementService.currentUserVersion?.() ?? this.version);
    const preferences: Partial<UserPreferences> = {
      ...this.preferencesForm.value,
      ...(version !== undefined ? { version } : {})
    };

    this.userManagementService.updateUserPreferences(preferences).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: saved => {
        this.version = saved?.version ?? this.version;
        this.isUpdating = false;
        this.preferencesForm.markAsPristine();
        this.notificationService.success('profile.preferencesUpdated');
        this.userMutated.emit();
        this.themeService.apply(preferences.theme);
        const language = preferences.language;
        if ((language === 'fr' || language === 'en') && language !== getSavedLanguage()) {
          try {
            localStorage.setItem(LANGUAGE_STORAGE_KEY, language);
          } catch {
            // Storage blocked: the preference is still saved on the server.
          }
          if (this.reloadTimer !== null) {
            clearTimeout(this.reloadTimer);
          }
          this.reloadTimer = setTimeout(() => {
            this.reloadTimer = null;
            this.reloadPage();
          }, 800);
        }
      },
      error: (error: unknown) => {
        console.error('Error updating preferences:', error);
        this.isUpdating = false;
        if (error instanceof HttpErrorResponse && error.status === 409) {
          this.notificationService.errorWithAction('errors.recordChangedMeanwhile', 'common.reload', 8000)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe(() => this.load());
          return;
        }
        this.notificationService.error('profile.errors.updatingPreferences');
      }
    });
  }

  /** Separated so tests can stub the full page reload. */
  reloadPage(): void {
    window.location.reload();
  }
}
