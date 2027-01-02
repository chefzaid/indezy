import { ChangeDetectionStrategy, Component, HostListener, OnDestroy, OnInit, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { HttpErrorResponse } from '@angular/common/http';
import { Router } from '@angular/router';
import { BreakpointObserver } from '@angular/cdk/layout';
import { MatStepper, MatStepperModule } from '@angular/material/stepper';
import { MatButtonModule } from '@angular/material/button';
import { MatChipsModule } from '@angular/material/chips';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatRadioModule } from '@angular/material/radio';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { Subject, map, takeUntil } from 'rxjs';

import { UserProfile } from '../../models/user-management.models';
import { AuthService } from '../../services/auth/auth.service';
import { NotificationService } from '../../services/notification/notification.service';
import { PipelineTemplateService } from '../../services/pipeline-template/pipeline-template.service';
import { UserManagementService } from '../../services/user-management/user-management.service';
import { LoadFailedComponent } from '../../shared/components/load-failed/load-failed.component';
import { skillKey } from '../../shared/utils/skill-names';
import { LeavesUnsaved, warnIfUnsaved } from '../../shared/guards/unsaved-changes.guard';
import { STARTER_PROCESSES, StarterProcess, starterSteps } from './onboarding-processes';
import { MatDialog } from '@angular/material/dialog';
import { CvImportData, ProfileCvImportDialogComponent } from '../profile/cv-import/profile-cv-import-dialog.component';
import { PROFILE_LANGUAGES } from '../profile/profile-languages';

/** Most skills the welcome step takes, aligned with ProfileCvImportDialogComponent and UserDto. */
export const ONBOARDING_SKILLS_MAX = 50;

/**
 * Welcome steps of a new account: who they are and where they work from, the rate they aim for and when they are
 * available, and a starter recruitment process saved as a template; then a first thing to do. Skipping or finishing
 * ends them for good.
 */
@Component({
  selector: 'app-onboarding',
  imports: [
    CommonModule, ReactiveFormsModule, MatStepperModule, MatButtonModule, MatChipsModule, MatFormFieldModule, MatIconModule,
    MatInputModule, MatProgressSpinnerModule, MatRadioModule, LoadFailedComponent, TranslateModule
  ],
  templateUrl: './onboarding.component.html',
  styleUrls: ['./onboarding.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class OnboardingComponent implements OnInit, OnDestroy, LeavesUnsaved {
  private readonly fb = inject(FormBuilder);
  private completed = false;

  hasUnsavedChanges(): boolean {
    return !this.completed && !this.isSaving && (this.aboutForm.dirty || this.rateForm.dirty || this.processForm.dirty);
  }

  @HostListener('window:beforeunload', ['$event'])
  warnBeforeUnload(event: BeforeUnloadEvent): void {
    warnIfUnsaved(this, event);
  }
  private readonly users = inject(UserManagementService);
  private readonly templates = inject(PipelineTemplateService);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly translate = inject(TranslateService);
  private readonly notifications = inject(NotificationService);
  private readonly dialog = inject(MatDialog);
  private readonly destroy$ = new Subject<void>();
  private loadSub?: import('rxjs').Subscription;
  /** What the import took beyond these steps' fields (phone, company, presentation, links, languages, skill years), saved with them. */
  private imported: Partial<UserProfile> = {};

  readonly processes = STARTER_PROCESSES;
  readonly vertical$ = inject(BreakpointObserver).observe('(max-width: 720px)').pipe(map(state => state.matches));

  readonly aboutForm = this.fb.nonNullable.group({
    firstName: ['', [Validators.required, Validators.maxLength(100)]],
    lastName: ['', [Validators.required, Validators.maxLength(100)]],
    position: ['', Validators.maxLength(100)],
    address: ['', Validators.maxLength(255)],
    city: ['', Validators.maxLength(100)]
  });
  readonly rateForm = this.fb.group({
    targetDailyRate: this.fb.control<number | null>(null, [Validators.min(1), Validators.max(100000), Validators.pattern(/^\d+$/)]),
    availabilityDate: this.fb.control<string | null>(null)
  });
  readonly processForm = this.fb.nonNullable.group({ process: 'ESN' as StarterProcess['id'] | 'NONE' });

  skills: string[] = [];
  firstName = '';
  isLoading = true;
  loadFailed = false;
  isSaving = false;
  private profile?: UserProfile;

  get profileLoaded(): boolean {
    return this.profile !== undefined;
  }
  /** The starter process already saved, so going back and forth does not save it twice. */
  private savedProcess?: StarterProcess['id'];

  ngOnInit(): void {
    this.firstName = this.auth.getUser()?.firstName ?? '';
    this.loadProfile();
  }

  loadProfile(): void {
    this.loadSub?.unsubscribe();
    this.isLoading = true;
    this.loadFailed = false;
    this.loadSub = this.users.getUserProfile().pipe(takeUntil(this.destroy$)).subscribe({
      next: profile => {
        this.profile = profile;
        this.firstName = profile.firstName || this.firstName;
        this.aboutForm.patchValue({
          firstName: profile.firstName ?? '', lastName: profile.lastName ?? '', position: profile.position ?? '',
          address: profile.address ?? '', city: profile.city ?? ''
        });
        this.rateForm.patchValue({ targetDailyRate: profile.targetDailyRate ?? null, availabilityDate: profile.availabilityDate ?? null });
        this.skills = [...(profile.skills ?? [])];
        this.isLoading = false;
        this.loadFailed = false;
      },
      error: () => {
        this.isLoading = false;
        this.loadFailed = true;
        this.notifications.error('onboarding.loadError');
      }
    });
  }

  ngOnDestroy(): void {
    this.destroy$.next();
    this.destroy$.complete();
  }

  /** Adds the typed skill on Enter, comma, blur, or Next, once whatever its spelling, and empties the field. */
  addSkill(input: HTMLInputElement, event?: Event): void {
    event?.preventDefault();
    const skill = input.value.trim();
    if (skill && this.skills.length < ONBOARDING_SKILLS_MAX && !this.skills.some(known => skillKey(known) === skillKey(skill))) {
      this.skills = [...this.skills, skill];
      this.aboutForm.markAsDirty();
    }
    input.value = '';
  }

  removeSkill(skill: string): void {
    const next = this.skills.filter(known => known !== skill);
    if (next.length !== this.skills.length) {
      this.skills = next;
      this.aboutForm.markAsDirty();
    }
  }

  /** Starts from a CV or LinkedIn's archive: what is taken fills these steps, the rest is saved with them. */
  importProfile(): void {
    if (!this.profile) {
      return;
    }
    const about = this.aboutForm.getRawValue();
    const current: Partial<UserProfile> = {
      ...this.profile, ...this.imported, firstName: about.firstName, lastName: about.lastName,
      position: about.position, address: about.address, city: about.city, skills: this.skills
    };
    const data: CvImportData = { current, languages: [...PROFILE_LANGUAGES] };
    this.dialog.open(ProfileCvImportDialogComponent, { data, width: '640px', maxWidth: '95vw', autoFocus: false }).afterClosed()
      .pipe(takeUntil(this.destroy$)).subscribe(patch => {
        if (!patch || !Object.keys(patch).length) {
          return;
        }
        const { firstName, lastName, position, address, city, skills, ...rest } = patch;
        this.aboutForm.patchValue({
          ...(firstName ? { firstName } : {}), ...(lastName ? { lastName } : {}),
          ...(position ? { position } : {}), ...(address ? { address } : {}), ...(city ? { city } : {})
        });
        if (skills) {
          this.skills = skills.slice(0, ONBOARDING_SKILLS_MAX);
        }
        this.imported = { ...this.imported, ...rest };
        this.aboutForm.markAsDirty();
        this.notifications.info('onboarding.about.imported');
      });
  }

  /** Saves the first two steps together, on leaving the second one. */
  saveProfile(stepper: MatStepper): void {
    if (!this.profile || this.aboutForm.invalid || this.rateForm.invalid || this.isSaving) {
      this.aboutForm.markAllAsTouched();
      this.rateForm.markAllAsTouched();
      return;
    }
    const about = this.aboutForm.getRawValue();
    const rate = this.rateForm.getRawValue();
    const update: Partial<UserProfile> = {
      ...this.profile,
      ...this.imported,
      version: this.users.resolveUserVersion ? this.users.resolveUserVersion(this.profile.version) : this.profile.version,
      firstName: about.firstName.trim(),
      lastName: about.lastName.trim(),
      position: about.position.trim() || undefined,
      address: about.address.trim() || undefined,
      city: about.city.trim() || undefined,
      skills: this.skills,
      targetDailyRate: rate.targetDailyRate === null || `${rate.targetDailyRate}` === '' ? null : Number(rate.targetDailyRate),
      availabilityDate: rate.availabilityDate || null
    };
    this.isSaving = true;
    this.users.updateUserProfile(update).pipe(takeUntil(this.destroy$)).subscribe({
      next: saved => {
        this.profile = saved;
        this.firstName = saved.firstName;
        this.auth.updateCurrentUser?.({ firstName: saved.firstName, lastName: saved.lastName });
        this.aboutForm.markAsPristine();
        this.rateForm.markAsPristine();
        this.isSaving = false;
        stepper.next();
      },
      error: (error: unknown) => {
        this.isSaving = false;
        if (error instanceof HttpErrorResponse && error.status === 409) {
          this.notifications.errorWithAction('errors.recordChangedMeanwhile', 'common.reload', 8000)
            .pipe(takeUntil(this.destroy$))
            .subscribe(() => this.loadProfile());
          return;
        }
        this.notifications.error('onboarding.saveError');
      }
    });
  }

  /** Saves the chosen starter process as a template, once; a name already taken means it is there. */
  saveProcess(stepper: MatStepper): void {
    const chosen = this.processes.find(process => process.id === this.processForm.getRawValue().process);
    if (!chosen || chosen.id === this.savedProcess) {
      stepper.next();
      return;
    }
    if (this.isSaving) {
      return;
    }
    this.isSaving = true;
    const translate = (key: string): string => this.translate.instant(key);
    this.templates.createFromSteps(translate(chosen.nameKey), starterSteps(chosen, translate)).pipe(takeUntil(this.destroy$)).subscribe({
      next: () => this.processSaved(chosen, stepper),
      error: (error: HttpErrorResponse) => {
        if (error.status === 409) {
          this.processSaved(chosen, stepper);
          return;
        }
        this.isSaving = false;
        this.notifications.error('onboarding.processError');
      }
    });
  }

  /** Ends the welcome steps and opens the page chosen to start with. */
  finish(route: string): void {
    if (this.isSaving) {
      return;
    }
    this.isSaving = true;
    const version = this.users.resolveUserVersion
      ? this.users.resolveUserVersion(this.profile?.version)
      : this.profile?.version;
    const complete$ = version !== undefined ? this.auth.completeOnboarding(version) : this.auth.completeOnboarding();
    complete$.pipe(takeUntil(this.destroy$)).subscribe({
      next: () => {
        this.completed = true;
        this.isSaving = false;
        void this.router.navigateByUrl(route);
      },
      error: (error: unknown) => {
        this.isSaving = false;
        if (error instanceof HttpErrorResponse && error.status === 409) {
          this.notifications.errorWithAction('errors.recordChangedMeanwhile', 'common.reload', 8000)
            .pipe(takeUntil(this.destroy$))
            .subscribe(() => this.loadProfile());
          return;
        }
        this.notifications.error('onboarding.finishError');
      }
    });
  }

  private processSaved(process: StarterProcess, stepper: MatStepper): void {
    this.savedProcess = process.id;
    this.isSaving = false;
    stepper.next();
  }
}
