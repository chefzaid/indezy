import { ChangeDetectionStrategy, Component, EventEmitter, Injector, Input, OnDestroy, OnInit, Output, ProviderToken, inject, forwardRef } from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { HttpErrorResponse } from '@angular/common/http';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { MatSlideToggleModule } from '@angular/material/slide-toggle';
import { TranslateModule } from '@ngx-translate/core';
import { Subject, Subscription, catchError, of, takeUntil } from 'rxjs';
import { UNSAVED_PART } from '../../../shared/guards/unsaved-changes.guard';


import { CvProfile, ProfileCv, SLUG_PATTERN, slugFrom } from '../../../models';
import { CvProfileService } from '../../../services/cv-profile/cv-profile.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ProfileCvService } from '../../../services/profile-cv/profile-cv.service';
import { PublicProfileService } from '../../../services/public-profile/public-profile.service';
import { UserManagementService } from '../../../services/user-management/user-management.service';
import { TestimonialsSectionComponent } from '../testimonials/testimonials-section.component';
import { CopyService } from '../../../shared/services/copy.service';

/**
 * The public profile's settings: whether anyone with the link sees it, and its address name, offered from the
 * freelancer's name the first time; the link, once saved, is copied or opened from here.
 */
@Component({
  selector: 'app-profile-public-page',
  providers: [{ provide: UNSAVED_PART, useExisting: forwardRef(() => ProfilePublicPageComponent) }],
  imports: [TestimonialsSectionComponent, ReactiveFormsModule, MatButtonModule, MatCardModule, MatFormFieldModule, MatIconModule, MatInputModule, MatSelectModule, MatSlideToggleModule,
    TranslateModule],
  templateUrl: './profile-public-page.component.html',
  styleUrls: ['./profile-public-page.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class ProfilePublicPageComponent implements OnInit, OnDestroy {
  private readonly profiles = inject(PublicProfileService);
  private readonly cvProfiles = inject(CvProfileService);
  private readonly notifications = inject(NotificationService);
  private readonly copier = inject(CopyService);
  private readonly injector = inject(Injector);
  private readonly destroy$ = new Subject<void>();
  private settingsSub?: Subscription;
  private cvProfilesSub?: Subscription;

  /** Sentinel value in the CV dropdown indicating the uploaded Kept CV file. */
  readonly keptCvSentinel = -1;

  private optionalService<T>(token: ProviderToken<T>): T | null {
    try {
      return this.injector.get(token);
    } catch {
      return null;
    }
  }

  /** The freelancer's name, to offer an address from when none is chosen yet. */
  @Input() name = '';
  /** Emitted after saving settings so the parent Profile tab refreshes its cached User @Version. */
  @Output() readonly userMutated = new EventEmitter<void>();

  readonly form = inject(FormBuilder).nonNullable.group({
    enabled: false,
    slug: ['', [Validators.minLength(3), Validators.maxLength(40), Validators.pattern(SLUG_PATTERN)]],
    cvProfileId: [null as number | null]
  });
  /** Active (non-archived) CV profiles available to attach to the public profile page. */
  availableCvs: CvProfile[] = [];
  /** Kept CV file uploaded in the profile, when present. */
  keptCv: ProfileCv | null = null;
  /** The address as saved, which the link shows. */
  savedSlug: string | null = null;
  savedEnabled = false;
  private version?: number;
  isSaving = false;
  /** Whether the settings could not be read: their form stays locked, saved from its defaults it would turn the page off. */
  unread = false;

  ngOnInit(): void {
    this.form.disable();
    this.loadCvProfiles();
    this.cvProfiles.changed?.pipe?.(takeUntil(this.destroy$)).subscribe(() => this.loadCvProfiles());
    const keptCvs = this.optionalService(ProfileCvService);
    keptCvs?.info?.().pipe(catchError(() => of(null)), takeUntil(this.destroy$)).subscribe(cv => {
      this.keptCv = cv;
    });
    this.loadSettings();
  }

  private loadSettings(): void {
    this.settingsSub?.unsubscribe();
    this.settingsSub = this.profiles.settings().pipe(takeUntil(this.destroy$)).subscribe({
      next: settings => {
        this.unread = false;
        this.savedSlug = settings.slug;
        this.savedEnabled = settings.enabled;
        this.version = settings.version;
        this.optionalService(UserManagementService)?.syncUserVersion?.(settings.version);
        this.form.setValue({
          enabled: settings.enabled,
          slug: settings.slug ?? slugFrom(this.name),
          cvProfileId: settings.useKeptCv ? this.keptCvSentinel : (settings.cvProfileId ?? null)
        });
        this.form.markAsPristine();
        this.form.enable();
      },
      error: () => {
        this.unread = true;
        this.notifications.error('profile.publicPage.loadError');
      }
    });
  }

  private loadCvProfiles(): void {
    this.cvProfilesSub?.unsubscribe();
    this.cvProfilesSub = this.cvProfiles.list().pipe(catchError(() => of([] as CvProfile[])), takeUntil(this.destroy$)).subscribe(cvs => {
      this.availableCvs = cvs.filter(cv => !cv.archived);
      const selected = this.form.controls.cvProfileId.value;
      if (selected !== null && selected !== this.keptCvSentinel && !this.availableCvs.some(cv => cv.id === selected)) {
        this.form.controls.cvProfileId.setValue(null, { emitEvent: false });
      }
    });
  }

  ngOnDestroy(): void {
    this.destroy$.next();
    this.destroy$.complete();
  }

  get link(): string | null {
    return this.savedSlug ? `${globalThis.location.origin}/p/${this.savedSlug}` : null;
  }

  /** Whether leaving would lose a change to the page's settings, not saved. */
  hasUnsavedChanges(): boolean {
    return this.form.dirty;
  }

  save(): void {
    if (this.form.disabled) {
      return;
    }
    const { enabled, slug, cvProfileId } = this.form.getRawValue();
    const chosen = slug.trim().toLowerCase();
    if (enabled && !chosen) {
      this.form.controls.slug.setErrors({ required: true });
    }
    if (this.form.invalid || this.isSaving) {
      this.form.markAllAsTouched();
      return;
    }
    this.isSaving = true;
    const useKeptCv = cvProfileId === this.keptCvSentinel;
    const userSvc = this.optionalService(UserManagementService);
    const version = userSvc?.resolveUserVersion
      ? userSvc.resolveUserVersion(this.version)
      : (userSvc?.currentUserVersion?.() ?? this.version);
    const base = useKeptCv
      ? { enabled, slug: chosen || null, cvProfileId: null, useKeptCv: true }
      : { enabled, slug: chosen || null, cvProfileId: cvProfileId ?? null };
    const payload = version !== undefined ? { ...base, version } : base;
    this.profiles.save(payload).pipe(takeUntil(this.destroy$)).subscribe({
      next: saved => {
        this.isSaving = false;
        this.savedSlug = saved.slug;
        this.savedEnabled = saved.enabled;
        this.version = saved.version;
        this.optionalService(UserManagementService)?.syncUserVersion?.(saved.version);
        this.form.setValue({
          enabled: saved.enabled,
          slug: saved.slug ?? '',
          cvProfileId: saved.useKeptCv ? this.keptCvSentinel : (saved.cvProfileId ?? null)
        });
        this.form.markAsPristine();
        this.userMutated.emit();
        this.notifications.success(saved.enabled ? 'profile.publicPage.shown' : 'profile.publicPage.hidden');
      },
      error: (error: HttpErrorResponse) => {
        this.isSaving = false;
        if (error.status === 409) {
          const message = String(error.error?.message ?? '');
          if (/changed meanwhile|modified concurrently|optimistic/i.test(message)) {
            this.notifications.errorWithAction('errors.recordChangedMeanwhile', 'common.reload', 8000)
              .pipe(takeUntil(this.destroy$))
              .subscribe(() => this.loadSettings());
            return;
          }
          this.form.controls.slug.setErrors({ taken: true });
          return;
        }
        if (error.status === 404) {
          this.form.controls.cvProfileId.setValue(null);
          this.loadCvProfiles();
          this.notifications.error('profile.publicPage.cvUnavailable');
          return;
        }
        this.notifications.error('profile.publicPage.saveError');
      }
    });
  }

  copyLink(): void {
    if (this.link) {
      this.copier.copy(this.link, 'profile.publicPage.copied');
    }
  }
}
