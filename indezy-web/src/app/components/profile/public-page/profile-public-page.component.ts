import { ChangeDetectionStrategy, Component, Input, OnDestroy, OnInit, inject, forwardRef } from '@angular/core';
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
import { Subject, catchError, of, takeUntil } from 'rxjs';
import { UNSAVED_PART } from '../../../shared/guards/unsaved-changes.guard';


import { CvProfile, SLUG_PATTERN, slugFrom } from '../../../models';
import { CvProfileService } from '../../../services/cv-profile/cv-profile.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { PublicProfileService } from '../../../services/public-profile/public-profile.service';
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
  private readonly destroy$ = new Subject<void>();

  /** The freelancer's name, to offer an address from when none is chosen yet. */
  @Input() name = '';

  readonly form = inject(FormBuilder).nonNullable.group({
    enabled: false,
    slug: ['', [Validators.minLength(3), Validators.maxLength(40), Validators.pattern(SLUG_PATTERN)]],
    cvProfileId: [null as number | null]
  });
  /** Available CV profiles to attach to the public profile page. */
  availableCvs: CvProfile[] = [];
  /** The address as saved, which the link shows. */
  savedSlug: string | null = null;
  savedEnabled = false;
  isSaving = false;
  /** Whether the settings could not be read: their form stays locked, saved from its defaults it would turn the page off. */
  unread = false;

  ngOnInit(): void {
    this.form.disable();
    this.cvProfiles.list().pipe(catchError(() => of([] as CvProfile[])), takeUntil(this.destroy$)).subscribe(cvs => {
      this.availableCvs = cvs;
    });
    this.profiles.settings().pipe(takeUntil(this.destroy$)).subscribe({
      next: settings => {
        this.savedSlug = settings.slug;
        this.savedEnabled = settings.enabled;
        this.form.setValue({
          enabled: settings.enabled,
          slug: settings.slug ?? slugFrom(this.name),
          cvProfileId: settings.cvProfileId ?? null
        });
        this.form.enable();
      },
      error: () => {
        this.unread = true;
        this.notifications.error('profile.publicPage.loadError');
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
    this.profiles.save({ enabled, slug: chosen || null, cvProfileId: cvProfileId ?? null }).pipe(takeUntil(this.destroy$)).subscribe({
      next: saved => {
        this.isSaving = false;
        this.savedSlug = saved.slug;
        this.savedEnabled = saved.enabled;
        this.form.setValue({ enabled: saved.enabled, slug: saved.slug ?? '', cvProfileId: saved.cvProfileId ?? null });
        this.form.markAsPristine();
        this.notifications.success(saved.enabled ? 'profile.publicPage.shown' : 'profile.publicPage.hidden');
      },
      error: (error: HttpErrorResponse) => {
        this.isSaving = false;
        if (error.status === 409) {
          this.form.controls.slug.setErrors({ taken: true });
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
