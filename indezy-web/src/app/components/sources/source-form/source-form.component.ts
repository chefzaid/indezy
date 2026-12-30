import { Component, OnInit, OnDestroy, ChangeDetectionStrategy, HostListener, inject } from '@angular/core';

import { Router, ActivatedRoute } from '@angular/router';
import { ReactiveFormsModule, FormBuilder, FormGroup, Validators } from '@angular/forms';
import { MatCardModule } from '@angular/material/card';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatSelectModule } from '@angular/material/select';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { Subject, takeUntil } from 'rxjs';
import { TranslateModule, TranslateService } from '@ngx-translate/core';

import { SourceService } from '../../../services/source/source.service';
import { AuthService } from '../../../services/auth/auth.service';
import { SourceType } from '../../../models/source.models';
import { NotificationService } from '../../../services/notification/notification.service';
import { fieldError } from '../../../shared/utils/form-errors';
import { PageHeaderComponent } from '../../../shared/components/page-header/page-header.component';
import { LeavesUnsaved, warnIfUnsaved } from '../../../shared/guards/unsaved-changes.guard';
import { FREE_TEXT_MAX } from '../../../shared/utils/text-limits';
import { blankToNull } from '../../../shared/utils/form-payload';
import { trimmed } from '../../../shared/utils/trimmed-email';
import { BackNavigationService } from '../../../shared/services/back-navigation.service';

@Component({
    selector: 'app-source-form',
    imports: [PageHeaderComponent, 
    ReactiveFormsModule,
    MatCardModule,
    MatButtonModule,
    MatIconModule,
    MatInputModule,
    MatFormFieldModule,
    MatSelectModule,
    MatCheckboxModule,
    MatProgressSpinnerModule,
    TranslateModule
],
    templateUrl: './source-form.component.html',
    changeDetection: ChangeDetectionStrategy.Eager,
    styleUrls: ['./source-form.component.scss']
})
export class SourceFormComponent implements OnInit, OnDestroy, LeavesUnsaved {
  readonly freeTextMax = FREE_TEXT_MAX;
  /** Set once saved: the page is then left without asking. */
  private saved = false;

  /** Whether what was typed would be lost by leaving: the form changed and not saved. */
  hasUnsavedChanges(): boolean {
    return !this.saved && this.sourceForm.dirty;
  }

  @HostListener('window:beforeunload', ['$event'])
  warnBeforeUnload(event: BeforeUnloadEvent): void {
    warnIfUnsaved(this, event);
  }

  /** The version of the source read, sent back with the change. */
  private loadedVersion?: number;
  sourceForm: FormGroup;
  isLoading = false;
  isSubmitting = false;
  isEditMode = false;
  sourceId?: number;

  sourceTypes: { value: SourceType; labelKey: string; icon: string }[] = [
    { value: 'JOB_BOARD', labelKey: 'sources.types.jobBoard', icon: 'work' },
    { value: 'SOCIAL_MEDIA', labelKey: 'sources.types.socialMedia', icon: 'share' },
    { value: 'EMAIL', labelKey: 'sources.types.email', icon: 'email' },
    { value: 'CALL', labelKey: 'sources.types.call', icon: 'phone' },
    { value: 'SMS', labelKey: 'sources.types.sms', icon: 'sms' },
    { value: 'REFERRAL', labelKey: 'sources.types.referral', icon: 'handshake' },
    { value: 'NETWORK', labelKey: 'sources.types.network', icon: 'hub' }
  ];

  private readonly destroy$ = new Subject<void>();
  private readonly backNavigation = inject(BackNavigationService);
  private loadSourceSub?: import('rxjs').Subscription;

  constructor(
    private readonly fb: FormBuilder,
    private readonly sourceService: SourceService,
    private readonly authService: AuthService,
    private readonly router: Router,
    private readonly route: ActivatedRoute,
    private readonly notificationService: NotificationService,
    private readonly translate: TranslateService
  ) {
    this.sourceForm = this.createForm();
  }

  ngOnInit(): void {
    this.route.params.pipe(takeUntil(this.destroy$)).subscribe(params => {
      this.loadSourceSub?.unsubscribe();
      if (params['id']) {
        this.sourceId = +params['id'];
        this.isEditMode = true;
        this.loadSource();
      } else {
        this.sourceId = undefined;
        this.isEditMode = false;
        this.loadedVersion = undefined;
        this.isLoading = false;
        this.sourceForm.reset({
          name: '', type: 'JOB_BOARD', link: '', isListing: false,
          popularityRating: null, usefulnessRating: null, notes: ''
        }, { emitEvent: false });
      }
    });
  }

  ngOnDestroy(): void {
    this.loadSourceSub?.unsubscribe();
    this.destroy$.next();
    this.destroy$.complete();
  }

  private createForm(): FormGroup {
    return this.fb.group({
      name: ['', [trimmed(Validators.required), trimmed(Validators.minLength(2)), Validators.maxLength(255)]],
      type: ['JOB_BOARD', [Validators.required]],
      link: ['', Validators.maxLength(255)],
      isListing: [false],
      popularityRating: [null, [Validators.min(1), Validators.max(5)]],
      usefulnessRating: [null, [Validators.min(1), Validators.max(5)]],
      notes: ['', Validators.maxLength(FREE_TEXT_MAX)],
    });
  }

  private loadSource(): void {
    if (!this.sourceId) { return; }

    this.loadSourceSub?.unsubscribe();
    this.isLoading = true;
    this.loadSourceSub = this.sourceService.getById(this.sourceId)
      .pipe(takeUntil(this.destroy$))
      .subscribe({
        next: (source) => {
          this.loadedVersion = source.version;
          this.sourceForm.patchValue({
            name: source.name,
            type: source.type,
            link: source.link,
            isListing: source.isListing,
            popularityRating: source.popularityRating,
            usefulnessRating: source.usefulnessRating,
            notes: source.notes,
          });
          this.isLoading = false;
        },
        error: (error) => {
          // The session ended: the login page opens, back to this page once signed in again.
          if (error?.status === 401) {
            this.isLoading = false;
            return;
          }
          console.error('Error loading source:', error);
          this.notificationService.error('errors.loadingSource');
          this.isLoading = false;
          void this.router.navigate(['/sources']);
        }
      });
  }

  onSubmit(): void {
    if (this.isSubmitting) {
      return;
    }
    if (this.sourceForm.valid) {
      this.isSubmitting = true;
      const formValue = blankToNull(this.sourceForm.value);

      const freelanceId = this.authService.getUser()?.id;
      if (!freelanceId) {
        this.notificationService.error('errors.freelanceNotFound');
        this.isSubmitting = false;
        return;
      }

      const sourceData = { ...formValue, freelanceId, version: this.isEditMode ? this.loadedVersion : undefined };

      const operation = this.isEditMode && this.sourceId
        ? this.sourceService.update(this.sourceId, sourceData)
        : this.sourceService.create(sourceData);

      operation.pipe(takeUntil(this.destroy$)).subscribe({
        next: () => {
          this.notificationService.success(this.isEditMode ? 'sources.updateSuccess' : 'sources.createSuccess');
          this.saved = true;
          this.backNavigation.leaveForm(['/sources'], '/sources');
        },
        error: (error) => {
          console.error('Error saving source:', error);
          if (error?.status === 409) {
            const msg = String(error?.error?.message ?? '');
            if (!this.isEditMode || msg.toLowerCase().includes('already exists')) {
              this.notificationService.error('sources.duplicateName');
            } else {
              // Changed meanwhile (another tab, another device): offer one-click reload of the latest version.
              this.notificationService.errorWithAction('errors.recordChangedMeanwhile', 'common.reload', 8000)
                .pipe(takeUntil(this.destroy$))
                .subscribe(() => {
                  this.sourceForm.markAsPristine();
                  this.loadSource();
                });
            }
          } else {
            this.notificationService.error(this.isEditMode ? 'errors.updatingSource' : 'errors.creatingSource');
          }
          this.isSubmitting = false;
        }
      });
    } else {
      this.sourceForm.markAllAsTouched();
    }
  }

  onCancel(): void {
    this.backNavigation.back(['/sources']);
  }

  getFieldError(fieldName: string): string {
    return fieldError(this.sourceForm.get(fieldName), this.translate);
  }

  get pageTitle(): string {
    return this.isEditMode ? this.translate.instant('sources.editSource') : this.translate.instant('sources.newSource');
  }

  get submitButtonText(): string {
    return this.isEditMode ? this.translate.instant('common.edit') : this.translate.instant('common.create');
  }
}
