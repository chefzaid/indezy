import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, QueryList, ViewChild, ViewChildren, inject, HostListener } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';

import { AbstractControlOptions, FormBuilder, FormGroup, FormGroupDirective, FormsModule, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatCardModule } from '@angular/material/card';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatTabsModule } from '@angular/material/tabs';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { MatSlideToggleModule } from '@angular/material/slide-toggle';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { UserManagementService, TwoFactorSetup } from '../../services/user-management/user-management.service';
import { AuthService } from '../../services/auth/auth.service';
import { UserProfile, UserPreferences, PasswordChangeRequest } from '../../models/user-management.models';
import { VEHICLE_HORSEPOWERS, VEHICLE_TYPES, VehicleType } from '../../models/expense.models';
import { TranslateModule } from '@ngx-translate/core';
import { NotificationService } from '../../services/notification/notification.service';
import { ProfilePersonalInfoComponent } from './personal-info/profile-personal-info.component';
import { ProfileCareerComponent } from './career/profile-career.component';
import { BillingTemplatesComponent } from './billing-templates/billing-templates.component';
import { ProfileCvCardComponent } from './cv-card/profile-cv-card.component';
import { ProfileCvProfilesComponent } from './cv-profiles/profile-cv-profiles.component';
import { BlockedPublishersComponent } from './blocked-publishers/blocked-publishers.component';
import { EmailTemplatesSettingsComponent } from './email-templates-settings/email-templates-settings.component';
import { PipelineTemplatesSettingsComponent } from './pipeline-templates-settings/pipeline-templates-settings.component';
import { LANGUAGE_STORAGE_KEY, fromIsoDate, getSavedLanguage, toIsoDate } from '../../shared/locale/app-locale';
import { ThemeService } from '../../shared/theme/theme.service';
import { passwordMaxBytes } from '../../shared/utils/password-max-bytes';
import { trimmed, trimmedEmail } from '../../shared/utils/trimmed-email';
import { saveBlob } from '../../shared/utils/download-file';
import { rejectedPasswordField } from './password-rejection';
import { ProfileAccountDeletionComponent } from './account-deletion/profile-account-deletion.component';
import { ProfileDataImportComponent } from './data-import/profile-data-import.component';
import { ProfileStorageCardComponent } from './storage/profile-storage-card.component';
import { ProfilePublicPageComponent } from './public-page/profile-public-page.component';
import { ProfileNetworkComponent } from './network/profile-network.component';
import { ProfilePrivacyComponent, type ProfileTab } from './privacy/profile-privacy.component';
import { CapabilitiesService } from '../../services/admin/capabilities.service';
import { ProfileSessionsComponent } from './sessions/profile-sessions.component';
import { ProfileApiTokensComponent } from './api-tokens/profile-api-tokens.component';
import { ProfileWebhooksComponent } from './webhooks/profile-webhooks.component';
import { ProfileNotificationsComponent } from './notifications/profile-notifications.component';
import { ProfileBillingComponent } from './billing/profile-billing.component';
import { InboxWatcherComponent } from './inbox-watcher/inbox-watcher.component';
import { AiSettingsComponent } from './ai-settings/ai-settings.component';
import { PageHeaderComponent } from '../../shared/components/page-header/page-header.component';
import { LoadFailedComponent } from '../../shared/components/load-failed/load-failed.component';
import { DossierButtonComponent } from './dossier-button/dossier-button.component';
import { CvRewriteButtonComponent } from './cv-rewrite-button/cv-rewrite-button.component';
import { CvProfileService } from '../../services/cv-profile/cv-profile.service';
import { LeavesUnsaved, UNSAVED_PART, warnIfUnsaved } from '../../shared/guards/unsaved-changes.guard';
import { BIO_MAX } from '../../shared/utils/text-limits';
import { countKey } from '../../shared/utils/count-key';
import { buildQrCodeSvg, QrCodeSvg } from '../../shared/utils/qr-code';
import { CopyService } from '../../shared/services/copy.service';

/** The tabs before **Network** (personal information to billing), the public page aside when it shows. */
const PROFILE_TABS_BEFORE_NETWORK = 7;

@Component({
    selector: 'app-profile',
    imports: [AiSettingsComponent, InboxWatcherComponent, DossierButtonComponent, CvRewriteButtonComponent, LoadFailedComponent, PageHeaderComponent,
    ProfileDataImportComponent, ProfileStorageCardComponent, ProfilePublicPageComponent, ProfileNetworkComponent, ProfilePrivacyComponent, ProfileSessionsComponent, ProfileApiTokensComponent,
    ProfileWebhooksComponent, ProfileAccountDeletionComponent,
    ProfileNotificationsComponent, ProfileBillingComponent, ProfilePersonalInfoComponent, ProfileCareerComponent, ProfileCvCardComponent, ProfileCvProfilesComponent, BillingTemplatesComponent,
    BlockedPublishersComponent, EmailTemplatesSettingsComponent, PipelineTemplatesSettingsComponent, ReactiveFormsModule, FormsModule, RouterLink, TranslateModule,
    MatCardModule, MatButtonModule, MatIconModule, MatTabsModule, MatFormFieldModule, MatInputModule, MatSelectModule,
    MatSlideToggleModule, MatProgressSpinnerModule
],
    templateUrl: './profile.component.html',
    changeDetection: ChangeDetectionStrategy.Eager,
    styleUrls: ['./profile.component.scss']
})
export class ProfileComponent implements OnInit, LeavesUnsaved {
  /** The translation key for a count: its singular for one ({@link countKey}). */
  readonly countKey = countKey;
  private readonly authService = inject(AuthService);
  private readonly cvProfileService = inject(CvProfileService, { optional: true });

  /**
   * Whether leaving would lose what was typed and not saved, each saved by its button: the profile and the preferences,
   * and in the tabs opened, the billing identity, the public page's settings, a template being written, the network's
   * About section and an AI key.
   */
  private reloadTimer: ReturnType<typeof setTimeout> | null = null;

  hasUnsavedChanges(): boolean {
    return !!this.profileForm?.dirty || !!this.preferencesForm?.dirty || !!this.passwordForm?.dirty || this.twoFactorSetup !== null
      || [...(this.unsavedParts ?? []), this.emailTemplates, this.aiSettings].some(tab => tab?.hasUnsavedChanges());
  }

  @HostListener('window:beforeunload', ['$event'])
  warnBeforeUnload(event: BeforeUnloadEvent): void {
    warnIfUnsaved(this, event);
  }

  @ViewChild('passwordFormDirective') private passwordFormDirective?: FormGroupDirective;
  @ViewChild('career') private career?: ProfileCareerComponent;
  /** The tabs opened that may hold what was typed (billing, public page, network): queried by token, their code loaded as they open. */
  @ViewChildren(UNSAVED_PART) private unsavedParts?: QueryList<LeavesUnsaved>;
  @ViewChild(EmailTemplatesSettingsComponent) private emailTemplates?: EmailTemplatesSettingsComponent;
  @ViewChild(AiSettingsComponent) private aiSettings?: AiSettingsComponent;
  /** The retention periods offered for contacts, in years; 0 for never. */
  readonly retentionYears = [0, 1, 2, 3, 5];
  readonly vehicleTypes = VEHICLE_TYPES;
  /** Avatars are stored inline, so photos are cropped to a small square before upload. */
  static readonly AVATAR_SIZE = 256;

  private readonly themeService = inject(ThemeService);
  private readonly copier = inject(CopyService);
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);
  private readonly destroyRef = inject(DestroyRef);
  readonly capabilities = inject(CapabilitiesService);

  userProfile: UserProfile | null = null;
  profileForm!: FormGroup;
  passwordForm!: FormGroup;
  preferencesForm!: FormGroup;
  /** Whether the preferences could not be read: their form stays locked. */
  preferencesUnread = false;

  isLoading = false;
  loadFailed = false;
  isUpdating = false;
  isExporting = false;
  selectedTabIndex = 0;
  hideCurrentPassword = true;
  hideNewPassword = true;
  hideConfirmPassword = true;

  twoFactorEnabled = false;
  twoFactorSetup: TwoFactorSetup | null = null;
  twoFactorQr: QrCodeSvg | null = null;
  twoFactorCode = '';
  isProcessingTwoFactor = false;

  constructor(
    private readonly fb: FormBuilder,
    private readonly userManagementService: UserManagementService,
    private readonly notificationService: NotificationService
  ) {
    this.initializeForms();
  }

  ngOnInit(): void {
    // `?tab=` opens any of the 11 tabs reactively when linked from other pages or switched while already on /profile.
    this.route.queryParamMap.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(params => {
      const features = this.capabilities.snapshot().features;
      const tab = params.get('tab');
      if (!tab) {
        return;
      }
      if (tab === 'personal') {
        this.selectedTabIndex = 0;
      } else if (tab === 'security') {
        this.selectedTabIndex = 1;
      } else if (tab === 'preferences') {
        this.selectedTabIndex = 2;
      } else if (tab === 'notifications') {
        this.selectedTabIndex = 3;
      } else if (tab === 'offers') {
        this.selectedTabIndex = 4;
      } else if (tab === 'emails') {
        this.selectedTabIndex = 5;
      } else if (tab === 'billing') {
        this.selectedTabIndex = 6;
      } else if ((tab === 'public' || tab === 'publicPage') && features.PUBLIC_PROFILES) {
        this.selectedTabIndex = PROFILE_TABS_BEFORE_NETWORK;
      } else if (tab === 'network' && features.SOCIAL_NETWORK) {
        this.selectedTabIndex = PROFILE_TABS_BEFORE_NETWORK + (features.PUBLIC_PROFILES ? 1 : 0);
      } else if (tab === 'privacy') {
        this.selectedTabIndex = this.tabIndex('account') - 1;
      } else if (tab === 'account') {
        this.selectedTabIndex = this.tabIndex('account');
      }
    });
    this.destroyRef.onDestroy(() => {
      if (this.reloadTimer !== null) {
        clearTimeout(this.reloadTimer);
        this.reloadTimer = null;
      }
    });
    this.loadUserProfile();
    this.loadSecuritySettings();
  }

  /** Opens another tab, from the privacy tab's links. */
  openTab(tab: ProfileTab): void {
    this.selectedTabIndex = this.tabIndex(tab);
  }

  /** Where a tab stands, the public page and the network's being there only while their features are on. */
  private tabIndex(tab: ProfileTab): number {
    const features = this.capabilities.snapshot().features;
    const publicPage = features.PUBLIC_PROFILES ? 1 : 0;
    const network = features.SOCIAL_NETWORK ? 1 : 0;
    switch (tab) {
      case 'preferences':
        return 2;
      case 'notifications':
        return 3;
      case 'offers':
        return 4;
      case 'publicPage':
        return PROFILE_TABS_BEFORE_NETWORK;
      case 'network':
        return PROFILE_TABS_BEFORE_NETWORK + publicPage;
      default:
        // The account's tab comes last, after the privacy tab.
        return PROFILE_TABS_BEFORE_NETWORK + publicPage + network + 1;
    }
  }

  private loadSecuritySettings(): void {
    this.userManagementService.getSecuritySettings().subscribe({
      next: settings => this.twoFactorEnabled = settings.twoFactorEnabled,
      error: () => { /* leave 2FA state at its default when settings can't be loaded */ }
    });
  }

  /** Begins 2FA setup: fetches a secret, renders its QR code, and shows the one-time recovery codes. */
  startTwoFactorSetup(): void {
    if (this.isProcessingTwoFactor) {
      return;
    }
    this.isProcessingTwoFactor = true;
    this.userManagementService.enableTwoFactor().subscribe({
      next: setup => {
        this.twoFactorSetup = setup;
        this.twoFactorQr = buildQrCodeSvg(setup.otpauthUri);
        this.twoFactorCode = '';
        this.isProcessingTwoFactor = false;
      },
      error: () => {
        this.isProcessingTwoFactor = false;
        this.notificationService.error('profile.twoFactor.error');
      }
    });
  }

  copyTwoFactorSecret(): void {
    if (this.twoFactorSetup?.secret) {
      this.copier.copy(this.twoFactorSetup.secret, 'profile.twoFactor.secretCopied');
    }
  }

  copyRecoveryCodes(): void {
    const codes = this.twoFactorSetup?.recoveryCodes;
    if (codes?.length) {
      this.copier.copy(codes.join('\n'), 'profile.twoFactor.recoveryCopied');
    }
  }

  /** Confirms setup by verifying the entered code; activates 2FA on success. */
  verifyTwoFactorSetup(): void {
    if (this.isProcessingTwoFactor || !this.twoFactorCode.trim()) {
      return;
    }
    this.isProcessingTwoFactor = true;
    this.userManagementService.verifyTwoFactor(this.twoFactorCode.trim()).subscribe({
      next: success => {
        this.isProcessingTwoFactor = false;
        if (success) {
          this.twoFactorEnabled = true;
          this.twoFactorSetup = null;
          this.twoFactorQr = null;
          this.twoFactorCode = '';
          this.notificationService.success('profile.twoFactor.enabled');
        } else {
          this.notificationService.error('profile.twoFactor.invalidCode');
        }
      },
      error: () => {
        this.isProcessingTwoFactor = false;
        this.notificationService.error('profile.twoFactor.error');
      }
    });
  }

  /** Disables 2FA after validating a current code. */
  disableTwoFactor(): void {
    if (this.isProcessingTwoFactor || !this.twoFactorCode.trim()) {
      return;
    }
    this.isProcessingTwoFactor = true;
    this.userManagementService.disableTwoFactor(this.twoFactorCode.trim()).subscribe({
      next: () => {
        this.isProcessingTwoFactor = false;
        this.twoFactorEnabled = false;
        this.twoFactorCode = '';
        this.notificationService.success('profile.twoFactor.disabled');
      },
      error: () => {
        this.isProcessingTwoFactor = false;
        this.notificationService.error('profile.twoFactor.invalidCode');
      }
    });
  }

  cancelTwoFactorSetup(): void {
    this.twoFactorSetup = null;
    this.twoFactorQr = null;
    this.twoFactorCode = '';
  }

  private initializeForms(): void {
    this.profileForm = this.fb.group({
      firstName: ['', [trimmed(Validators.required), trimmed(Validators.minLength(2)), Validators.maxLength(255)]],
      lastName: ['', [trimmed(Validators.required), trimmed(Validators.minLength(2)), Validators.maxLength(255)]],
      email: ['', [trimmed(Validators.required), trimmedEmail]],
      phone: ['', Validators.maxLength(255)],
      birthDate: [''],
      address: ['', Validators.maxLength(255)],
      city: ['', Validators.maxLength(255)],
      bio: ['', [Validators.maxLength(BIO_MAX)]],
      company: ['', Validators.maxLength(255)],
      position: ['', Validators.maxLength(255)],
      targetDailyRate: [null, [Validators.min(1), Validators.max(2147483647), Validators.pattern('^[0-9]+$')]],
      billedDaysTarget: [null, [Validators.min(1), Validators.max(366), Validators.pattern('^[0-9]+$')]],
      reversionRate: [null, [Validators.min(0), Validators.max(100)]],
      incomeTaxRate: [null, [Validators.min(0), Validators.max(50)]],
      maxDriveMinutes: [null, [Validators.min(1), Validators.max(600), Validators.pattern('^[0-9]+$')]],
      maxTransitMinutes: [null, [Validators.min(1), Validators.max(600), Validators.pattern('^[0-9]+$')]],
      matchWeightSkills: [1],
      matchWeightRate: [1],
      matchWeightPlace: [1],
      matchWeightStart: [1],
      kmRate: [null, [Validators.min(0), Validators.max(5), Validators.pattern('^[0-9]+([.,][0-9]{1,2})?$')]],
      transitPassMonthly: [null, [Validators.min(0), Validators.max(1000), Validators.pattern('^[0-9]+([.,][0-9]{1,2})?$')]],
      availabilityDate: [null],
      website: ['', Validators.maxLength(255)],
      linkedin: ['', Validators.maxLength(255)],
      github: ['', Validators.maxLength(255)],
      skills: [[]],
      skillDetails: [{}],
      languages: [[]]
    });

    this.passwordForm = this.fb.group({
      currentPassword: ['', [Validators.required]],
      newPassword: ['', [Validators.required, Validators.minLength(8), passwordMaxBytes]],
      confirmPassword: ['', [Validators.required]]
    }, { validators: this.passwordMatchValidator } as AbstractControlOptions);

    this.preferencesForm = this.fb.group({
      theme: ['light'],
      language: ['fr'],
      autoArchive: [false],
      contactRetentionYears: [0],
      inactivityDays: [null, [Validators.required, Validators.min(1), Validators.max(365), Validators.pattern('^[0-9]+$')]],
      followUpDays: [5, [Validators.required, Validators.min(1), Validators.max(60), Validators.pattern('^[0-9]+$')]],
      // The vehicle driven to missions, for the kilometre scale of the professional kilometres and the mileage allowances.
      vehicleType: ['CAR' as VehicleType],
      vehicleHorsepower: [null as number | null],
      vehicleElectric: [false]
    });
    // Locked until the account's preferences are read (after the profile): saved from these defaults, they would replace them.
    this.preferencesForm.disable();
  }

  private passwordMatchValidator(group: FormGroup): { passwordMismatch: boolean } | null {
    const newPassword = group.get('newPassword');
    const confirmPassword = group.get('confirmPassword');

    if (newPassword && confirmPassword && newPassword.value !== confirmPassword.value) {
      // Added to the field's own errors (such as required), not in their place.
      confirmPassword.setErrors({ ...confirmPassword.errors, passwordMismatch: true });
      return { passwordMismatch: true };
    }

    if (confirmPassword?.hasError('passwordMismatch')) {
      const others = Object.entries(confirmPassword.errors!).filter(([key]) => key !== 'passwordMismatch');
      confirmPassword.setErrors(others.length > 0 ? Object.fromEntries(others) : null);
    }

    return null;
  }

  /** The headline, summary and positions the AI rewrote were written to the profile: shown again as saved. */
  cvRewritten(): void {
    this.loadUserProfile();
    this.career?.reload();
  }

  loadUserProfile(): void {
    this.isLoading = true;
    this.loadFailed = false;

    this.userManagementService.getUserProfile().subscribe({
      next: (profile: UserProfile) => {
        this.userProfile = profile;
        this.populateForms(profile);
        this.isLoading = false;
        this.loadFailed = false;
      },
      error: (error: unknown) => {
        console.error('Error loading profile:', error);
        this.notificationService.error('profile.errors.loadingProfile');
        // The preferences are read after the profile: not read either, their form stays locked.
        this.preferencesUnread = true;
        this.loadFailed = true;
        this.isLoading = false;
      }
    });
  }

  private populateForms(profile: UserProfile): void {
    this.profileForm.patchValue({
      firstName: profile.firstName,
      lastName: profile.lastName,
      email: profile.email,
      phone: profile.phone,
      birthDate: fromIsoDate(profile.birthDate),
      address: profile.address,
      city: profile.city,
      bio: profile.bio,
      company: profile.company,
      position: profile.position,
      targetDailyRate: profile.targetDailyRate ?? null,
      billedDaysTarget: profile.billedDaysTarget ?? null,
      reversionRate: profile.reversionRate ?? null,
      incomeTaxRate: profile.incomeTaxRate ?? null,
      maxDriveMinutes: profile.maxDriveMinutes ?? null,
      maxTransitMinutes: profile.maxTransitMinutes ?? null,
      matchWeightSkills: profile.matchWeightSkills ?? 1,
      matchWeightRate: profile.matchWeightRate ?? 1,
      matchWeightPlace: profile.matchWeightPlace ?? 1,
      matchWeightStart: profile.matchWeightStart ?? 1,
      kmRate: profile.kmRate ?? null,
      transitPassMonthly: profile.transitPassMonthly ?? null,
      availabilityDate: fromIsoDate(profile.availabilityDate),
      website: profile.website,
      linkedin: profile.linkedin,
      github: profile.github,
      skills: profile.skills || [],
      skillDetails: profile.skillDetails ?? {},
      languages: profile.languages || []
    });

    this.userManagementService.getUserPreferences().subscribe({
      next: (preferences: UserPreferences) => {
        this.preferencesUnread = false;
        this.preferencesForm.patchValue({ ...preferences, vehicleType: preferences.vehicleType ?? 'CAR' });
        this.applyVehicleType();
        this.preferencesForm.enable();
      },
      error: () => {
        this.preferencesUnread = true;
        this.notificationService.error('profile.errors.loadingPreferences');
      }
    });
  }

  onUpdateProfile(): void {
    if (this.isUpdating || this.profileForm.invalid) {
      return;
    }
    this.isUpdating = true;
    const formValue = this.profileForm.value;

    const updatedProfile: Partial<UserProfile> = {
      ...formValue,
      birthDate: toIsoDate(formValue.birthDate) ?? null,
      availabilityDate: toIsoDate(formValue.availabilityDate) ?? null,
      ...(this.userProfile?.version !== undefined ? { version: this.userProfile.version } : {})
    };

    const before = this.userProfile;
    this.userManagementService.updateUserProfile(updatedProfile).subscribe({
      next: (profile: UserProfile) => {
        this.userProfile = profile;
        this.authService.updateCurrentUser?.({ firstName: profile.firstName, lastName: profile.lastName });
        this.cvProfileService?.changed?.next?.();
        this.isUpdating = false;
        this.profileForm.markAsPristine();
        if (suggestionInputsChanged(before, profile)) {
          // What the offer feed's searches are suggested from changed: offer to see them.
          this.notificationService.successWithAction('profile.updateSuccessSuggestions', 'profile.seeSuggestions', 8000)
            .subscribe(() => this.router.navigate(['/offers'], { state: { openSuggestions: true } }));
        } else {
          this.notificationService.success('profile.updateSuccess');
        }
      },
      error: (error: unknown) => {
        console.error('Error updating profile:', error);
        this.isUpdating = false;
        if (error instanceof HttpErrorResponse && error.status === 409) {
          this.notificationService.errorWithAction('errors.recordChangedMeanwhile', 'common.reload', 8000)
            .subscribe(() => this.loadUserProfile());
          return;
        }
        this.notificationService.error('profile.errors.updatingProfile');
      }
    });
  }

  onChangePassword(): void {
    if (this.isUpdating || this.passwordForm.invalid) {
      return;
    }
    if (this.passwordForm.valid) {
      this.isUpdating = true;
      const passwordData: PasswordChangeRequest = this.passwordForm.value;

      this.userManagementService.changePassword(passwordData).subscribe({
        next: () => {
          this.isUpdating = false;
          // Its submitted state reset too, or the emptied required fields show an error at once.
          if (this.passwordFormDirective) {
            this.passwordFormDirective.resetForm();
          } else {
            this.passwordForm.reset();
          }
          this.notificationService.success('profile.passwordChanged');
        },
        error: (error: unknown) => {
          console.error('Error changing password:', error);
          this.isUpdating = false;
          const rejected = rejectedPasswordField(error);
          if (rejected) {
            // The server checked what the form cannot: the current password, or the confirmation once more.
            const control = this.passwordForm.get(rejected.field)!;
            control.setErrors({ ...control.errors, [rejected.error]: true });
            control.markAsTouched();
          } else {
            this.notificationService.error('profile.errors.changingPassword');
          }
        }
      });
    }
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

  onUpdatePreferences(): void {
    if (this.isUpdating || this.preferencesForm.invalid) {
      return;
    }
    if (this.preferencesForm.valid) {
      this.isUpdating = true;
      const preferences: Partial<UserPreferences> = this.preferencesForm.value;

      this.userManagementService.updateUserPreferences(preferences).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: () => {
          this.isUpdating = false;
          this.preferencesForm.markAsPristine();
          this.notificationService.success('profile.preferencesUpdated');
          this.themeService.apply(preferences.theme);
          const language = preferences.language;
          if ((language === 'fr' || language === 'en') && language !== getSavedLanguage()) {
            // Apply the preferred language like the toolbar switch does (formats need a reload).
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
          this.notificationService.error('profile.errors.updatingPreferences');
        }
      });
    }
  }

  /** Separated so tests can stub the full page reload. */
  reloadPage(): void {
    window.location.reload();
  }

  onAvatarUpload(event: Event): void {
    if (this.isUpdating) {
      return;
    }
    const input = event.target as HTMLInputElement;
    const file = input.files?.[0];
    input.value = '';
    if (!file) {
      return;
    }
    if (!file.type.startsWith('image/')) {
      this.notificationService.error('profile.errors.selectImage');
      return;
    }
    if (file.size > 10 * 1024 * 1024) {
      this.notificationService.error('profile.errors.imageTooLarge');
      return;
    }

    this.isUpdating = true;
    ProfileComponent.downscaleImage(file, ProfileComponent.AVATAR_SIZE)
      .then(blob => {
        this.userManagementService.uploadAvatar(blob).subscribe({
          next: (avatarUrl: string) => {
            if (this.userProfile) {
              this.userProfile = { ...this.userProfile, avatar: avatarUrl };
            }
            this.isUpdating = false;
            this.notificationService.success('profile.avatarUpdated');
          },
          error: (error: unknown) => {
            console.error('Error uploading avatar:', error);
            this.isUpdating = false;
            this.notificationService.error('profile.errors.uploadingAvatar');
          }
        });
      })
      .catch(() => {
        this.isUpdating = false;
        this.notificationService.error('profile.errors.selectImage');
      });
  }

  /** Center-crops an image to a square and scales it down to size x size pixels (JPEG). */
  static downscaleImage(file: Blob, size: number): Promise<Blob> {
    return new Promise((resolve, reject) => {
      const url = URL.createObjectURL(file);
      const image = new Image();
      image.onload = (): void => {
        const side = Math.min(image.naturalWidth, image.naturalHeight);
        const canvas = document.createElement('canvas');
        canvas.width = size;
        canvas.height = size;
        const context = canvas.getContext('2d');
        if (!context || side === 0) {
          URL.revokeObjectURL(url);
          reject(new Error('Unreadable image'));
          return;
        }
        context.fillStyle = '#ffffff';
        context.fillRect(0, 0, size, size);
        context.drawImage(image,
          (image.naturalWidth - side) / 2, (image.naturalHeight - side) / 2, side, side,
          0, 0, size, size);
        URL.revokeObjectURL(url);
        canvas.toBlob(blob => blob ? resolve(blob) : reject(new Error('Encoding failed')), 'image/jpeg', 0.85);
      };
      image.onerror = (): void => {
        URL.revokeObjectURL(url);
        reject(new Error('Unreadable image'));
      };
      image.src = url;
    });
  }

  onExportData(): void {
    if (this.isExporting) {
      return;
    }
    this.isExporting = true;
    this.userManagementService.exportUserData().subscribe({
      next: (blob: Blob) => {
        this.isExporting = false;
        saveBlob(blob, 'indezy-user-data.json');
        this.notificationService.success('profile.dataExported');
      },
      error: (error: unknown) => {
        this.isExporting = false;
        console.error('Error exporting data:', error);
        this.notificationService.error('profile.errors.exportingData');
      }
    });
  }

}

/** Whether the job title, skills, target daily rate or city changed: the offer feed suggests searches from them. */
function suggestionInputsChanged(before: UserProfile | null | undefined, after: UserProfile): boolean {
  const inputs = (profile: UserProfile | null | undefined): string => JSON.stringify([profile?.position?.trim() || null,
    [...(profile?.skills ?? [])].sort((a, b) => a.localeCompare(b)), profile?.targetDailyRate ?? null, profile?.city?.trim() || null]);
  return inputs(before) !== inputs(after);
}
