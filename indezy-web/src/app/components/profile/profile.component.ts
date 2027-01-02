import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, QueryList, ViewChild, ViewChildren, inject, HostListener } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';

import { FormBuilder, FormGroup, Validators } from '@angular/forms';
import { MatCardModule } from '@angular/material/card';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatTabsModule } from '@angular/material/tabs';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { Subscription } from 'rxjs';
import { UserManagementService } from '../../services/user-management/user-management.service';
import { AuthService } from '../../services/auth/auth.service';
import { UserProfile } from '../../models/user-management.models';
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
import { fromIsoDate, toIsoDate } from '../../shared/locale/app-locale';
import { trimmed, trimmedEmail } from '../../shared/utils/trimmed-email';
import { saveBlob } from '../../shared/utils/download-file';
import { ProfileAccountDeletionComponent } from './account-deletion/profile-account-deletion.component';
import { ProfileDataImportComponent } from './data-import/profile-data-import.component';
import { ProfileStorageCardComponent } from './storage/profile-storage-card.component';
import { ProfilePublicPageComponent } from './public-page/profile-public-page.component';
import { ProfileNetworkComponent } from './network/profile-network.component';
import { ProfilePrivacyComponent, type ProfileTab } from './privacy/profile-privacy.component';
import { CapabilitiesService } from '../../services/admin/capabilities.service';
import { ProfileSecurityComponent } from './security/profile-security.component';
import { ProfilePreferencesComponent } from './preferences/profile-preferences.component';
import { ProfileNotificationsComponent } from './notifications/profile-notifications.component';
import { ProfileBillingComponent } from './billing/profile-billing.component';
import { PageHeaderComponent } from '../../shared/components/page-header/page-header.component';
import { LoadFailedComponent } from '../../shared/components/load-failed/load-failed.component';
import { DossierButtonComponent } from './dossier-button/dossier-button.component';
import { CvRewriteButtonComponent } from './cv-rewrite-button/cv-rewrite-button.component';
import { CvProfileService } from '../../services/cv-profile/cv-profile.service';
import { LeavesUnsaved, UNSAVED_PART, warnIfUnsaved } from '../../shared/guards/unsaved-changes.guard';
import { BIO_MAX } from '../../shared/utils/text-limits';

/** The tabs before **Network** (personal information to billing), the public page aside when it shows. */
const PROFILE_TABS_BEFORE_NETWORK = 7;

@Component({
    selector: 'app-profile',
    imports: [DossierButtonComponent, CvRewriteButtonComponent, LoadFailedComponent, PageHeaderComponent,
    ProfileDataImportComponent, ProfileStorageCardComponent, ProfilePublicPageComponent, ProfileNetworkComponent, ProfilePrivacyComponent,
    ProfileSecurityComponent, ProfilePreferencesComponent, ProfileAccountDeletionComponent,
    ProfileNotificationsComponent, ProfileBillingComponent, ProfilePersonalInfoComponent, ProfileCareerComponent, ProfileCvCardComponent, ProfileCvProfilesComponent, BillingTemplatesComponent,
    BlockedPublishersComponent, EmailTemplatesSettingsComponent, PipelineTemplatesSettingsComponent, RouterLink, TranslateModule,
    MatCardModule, MatButtonModule, MatIconModule, MatTabsModule, MatProgressSpinnerModule
],
    templateUrl: './profile.component.html',
    changeDetection: ChangeDetectionStrategy.Eager,
    styleUrls: ['./profile.component.scss']
})
export class ProfileComponent implements OnInit, LeavesUnsaved {
  private readonly authService = inject(AuthService);
  private readonly cvProfileService = inject(CvProfileService, { optional: true });

  /**
   * Whether leaving would lose what was typed and not saved: personal info and any opened tab
   * providing {@link UNSAVED_PART} (security, preferences, billing, public page, network) or email templates.
   */
  hasUnsavedChanges(): boolean {
    return !!this.profileForm?.dirty
      || [...(this.unsavedParts ?? []), this.emailTemplates].some(tab => tab?.hasUnsavedChanges());
  }

  @HostListener('window:beforeunload', ['$event'])
  warnBeforeUnload(event: BeforeUnloadEvent): void {
    warnIfUnsaved(this, event);
  }

  @ViewChild('career') private career?: ProfileCareerComponent;
  @ViewChild(ProfileBillingComponent) private billingTab?: ProfileBillingComponent;
  @ViewChildren(UNSAVED_PART) private unsavedParts?: QueryList<LeavesUnsaved>;
  @ViewChild(EmailTemplatesSettingsComponent) private emailTemplates?: EmailTemplatesSettingsComponent;
  /** Avatars are stored inline, so photos are cropped to a small square before upload. */
  static readonly AVATAR_SIZE = 256;

  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);
  private readonly destroyRef = inject(DestroyRef);
  readonly capabilities = inject(CapabilitiesService);

  userProfile: UserProfile | null = null;
  profileForm!: FormGroup;

  isLoading = false;
  loadFailed = false;
  isUpdating = false;
  isExporting = false;
  selectedTabIndex = 0;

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
    this.loadUserProfile();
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
  }

  /** The headline, summary and positions the AI rewrote were written to the profile: shown again as saved. */
  cvRewritten(): void {
    this.loadUserProfile();
    this.career?.reload();
  }

  private loadProfileSub?: Subscription;

  loadUserProfile(): void {
    this.loadProfileSub?.unsubscribe();
    this.isLoading = true;
    this.loadFailed = false;

    this.loadProfileSub = this.userManagementService.getUserProfile().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: (profile: UserProfile) => {
        this.userProfile = profile;
        this.populateForms(profile);
        this.isLoading = false;
        this.loadFailed = false;
      },
      error: (error: unknown) => {
        console.error('Error loading profile:', error);
        this.notificationService.error('profile.errors.loadingProfile');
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
  }

  onUpdateProfile(): void {
    if (this.isUpdating || this.profileForm.invalid) {
      return;
    }
    this.isUpdating = true;
    const formValue = this.profileForm.value;

    const version = this.userManagementService.resolveUserVersion
      ? this.userManagementService.resolveUserVersion(this.userProfile?.version)
      : (this.userManagementService.currentUserVersion?.() ?? this.userProfile?.version);
    const updatedProfile: Partial<UserProfile> = {
      ...formValue,
      birthDate: toIsoDate(formValue.birthDate) ?? null,
      availabilityDate: toIsoDate(formValue.availabilityDate) ?? null,
      ...(version !== undefined ? { version } : {})
    };

    const before = this.userProfile;
    this.userManagementService.updateUserProfile(updatedProfile).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: (profile: UserProfile) => {
        this.userProfile = profile;
        this.authService.updateCurrentUser?.({ firstName: profile.firstName, lastName: profile.lastName });
        this.cvProfileService?.changed?.next?.();
        this.isUpdating = false;
        this.profileForm.markAsPristine();
        this.billingTab?.syncVersion();
        if (suggestionInputsChanged(before, profile)) {
          // What the offer feed's searches are suggested from changed: offer to see them.
          this.notificationService.successWithAction('profile.updateSuccessSuggestions', 'profile.seeSuggestions', 8000)
            .pipe(takeUntilDestroyed(this.destroyRef))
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
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe(() => this.loadUserProfile());
          return;
        }
        this.notificationService.error('profile.errors.updatingProfile');
      }
    });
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
        this.userManagementService.uploadAvatar(blob).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
          next: (avatarUrl: string) => {
            if (this.userProfile) {
              this.userProfile = { ...this.userProfile, avatar: avatarUrl };
            }
            this.isUpdating = false;
            this.notificationService.success('profile.avatarUpdated');
            this.refreshProfileVersion();
          },
          error: (error: unknown) => {
            console.error('Error uploading avatar:', error);
            this.isUpdating = false;
            if ((error as { status?: number } | null)?.status === 409) {
              this.notificationService.error('errors.recordChangedMeanwhile');
              this.refreshProfileVersion();
            } else {
              this.notificationService.error('profile.errors.uploadingAvatar');
            }
          }
        });
      })
      .catch(() => {
        this.isUpdating = false;
        this.notificationService.error('profile.errors.selectImage');
      });
  }

  private versionSyncSub?: Subscription;

  /** Syncs the cached optimistic-lock version after sibling tabs or avatar uploads mutate the User row without resetting dirty form edits. */
  refreshProfileVersion(): void {
    this.versionSyncSub?.unsubscribe();
    this.versionSyncSub = this.userManagementService.getUserProfile().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: fresh => {
        if (this.userProfile && fresh?.version !== undefined) {
          this.userProfile = { ...this.userProfile, version: fresh.version };
        }
        this.billingTab?.syncVersion();
      },
      error: () => {
        // Non-blocking background version sync: a real conflict is still handled on save.
      }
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
    this.userManagementService.exportUserData().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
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
