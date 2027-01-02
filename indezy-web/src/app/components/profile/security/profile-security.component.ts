import { ChangeDetectionStrategy, Component, DestroyRef, EventEmitter, OnInit, Output, ViewChild, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { AbstractControlOptions, FormBuilder, FormGroup, FormGroupDirective, FormsModule, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule } from '@ngx-translate/core';
import { PasswordChangeRequest } from '../../../models/user-management.models';
import { NotificationService } from '../../../services/notification/notification.service';
import { TwoFactorSetup, UserManagementService } from '../../../services/user-management/user-management.service';
import { LeavesUnsaved, UNSAVED_PART } from '../../../shared/guards/unsaved-changes.guard';
import { CopyService } from '../../../shared/services/copy.service';
import { passwordMaxBytes } from '../../../shared/utils/password-max-bytes';
import { buildQrCodeSvg, QrCodeSvg } from '../../../shared/utils/qr-code';
import { ProfileApiTokensComponent } from '../api-tokens/profile-api-tokens.component';
import { rejectedPasswordField } from '../password-rejection';
import { ProfileSessionsComponent } from '../sessions/profile-sessions.component';
import { ProfileWebhooksComponent } from '../webhooks/profile-webhooks.component';

/** Profile → Security tab: password change, TOTP two-factor authentication, sessions, API tokens and webhooks. */
@Component({
  selector: 'app-profile-security',
  imports: [
    FormsModule,
    ReactiveFormsModule,
    MatButtonModule,
    MatCardModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    MatProgressSpinnerModule,
    TranslateModule,
    ProfileSessionsComponent,
    ProfileApiTokensComponent,
    ProfileWebhooksComponent
  ],
  providers: [{ provide: UNSAVED_PART, useExisting: ProfileSecurityComponent }],
  templateUrl: './profile-security.component.html',
  styleUrls: ['./profile-security.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class ProfileSecurityComponent implements OnInit, LeavesUnsaved {
  @Output() readonly userMutated = new EventEmitter<void>();
  @ViewChild('passwordFormDirective') private passwordFormDirective?: FormGroupDirective;

  private readonly fb = inject(FormBuilder);
  private readonly userManagementService = inject(UserManagementService);
  private readonly notificationService = inject(NotificationService);
  private readonly copier = inject(CopyService);
  private readonly destroyRef = inject(DestroyRef);

  passwordForm: FormGroup;
  isUpdating = false;
  hideCurrentPassword = true;
  hideNewPassword = true;
  hideConfirmPassword = true;

  twoFactorEnabled = false;
  twoFactorSetup: TwoFactorSetup | null = null;
  twoFactorQr: QrCodeSvg | null = null;
  twoFactorCode = '';
  isProcessingTwoFactor = false;

  constructor() {
    this.passwordForm = this.fb.group({
      currentPassword: ['', [Validators.required]],
      newPassword: ['', [Validators.required, Validators.minLength(8), passwordMaxBytes]],
      confirmPassword: ['', [Validators.required]]
    }, { validators: this.passwordMatchValidator } as AbstractControlOptions);
  }

  ngOnInit(): void {
    this.loadSecuritySettings();
  }

  hasUnsavedChanges(): boolean {
    return !!this.passwordForm?.dirty || this.twoFactorSetup !== null;
  }

  private settingsSub?: import('rxjs').Subscription;

  loadSecuritySettings(): void {
    this.settingsSub?.unsubscribe();
    this.settingsSub = this.userManagementService.getSecuritySettings().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: settings => this.twoFactorEnabled = settings.twoFactorEnabled,
      error: () => { /* leave 2FA state at its default when settings can't be loaded */ }
    });
  }

  private passwordMatchValidator(group: FormGroup): { passwordMismatch: boolean } | null {
    const newPassword = group.get('newPassword');
    const confirmPassword = group.get('confirmPassword');

    if (newPassword && confirmPassword && newPassword.value !== confirmPassword.value) {
      confirmPassword.setErrors({ ...confirmPassword.errors, passwordMismatch: true });
      return { passwordMismatch: true };
    }

    if (confirmPassword?.hasError('passwordMismatch')) {
      const others = Object.entries(confirmPassword.errors!).filter(([key]) => key !== 'passwordMismatch');
      confirmPassword.setErrors(others.length > 0 ? Object.fromEntries(others) : null);
    }

    return null;
  }

  onChangePassword(): void {
    if (this.isUpdating || !this.passwordForm.valid) {
      return;
    }
    this.isUpdating = true;
    const passwordData: PasswordChangeRequest = this.passwordForm.value;

    this.userManagementService.changePassword(passwordData).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.isUpdating = false;
        if (this.passwordFormDirective) {
          this.passwordFormDirective.resetForm();
        } else {
          this.passwordForm.reset();
        }
        this.notificationService.success('profile.passwordChanged');
        this.userMutated.emit();
      },
      error: (error: unknown) => {
        console.error('Error changing password:', error);
        this.isUpdating = false;
        if ((error as { status?: number } | null)?.status === 409) {
          this.notificationService.error('errors.recordChangedMeanwhile');
          this.userMutated.emit();
          this.loadSecuritySettings();
          return;
        }
        const rejected = rejectedPasswordField(error);
        if (rejected) {
          const control = this.passwordForm.get(rejected.field)!;
          control.setErrors({ ...control.errors, [rejected.error]: true });
          control.markAsTouched();
        } else {
          this.notificationService.error('profile.errors.changingPassword');
        }
      }
    });
  }

  /** Begins 2FA setup: fetches a secret, renders its QR code, and shows the one-time recovery codes. */
  startTwoFactorSetup(): void {
    if (this.isProcessingTwoFactor) {
      return;
    }
    this.isProcessingTwoFactor = true;
    this.userManagementService.enableTwoFactor().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: setup => {
        this.twoFactorSetup = setup;
        this.twoFactorQr = buildQrCodeSvg(setup.otpauthUri);
        this.twoFactorCode = '';
        this.isProcessingTwoFactor = false;
        this.userMutated.emit();
      },
      error: (error: unknown) => {
        this.isProcessingTwoFactor = false;
        if ((error as { status?: number } | null)?.status === 409) {
          this.notificationService.error('errors.recordChangedMeanwhile');
          this.userMutated.emit();
          this.loadSecuritySettings();
        } else {
          this.notificationService.error('profile.twoFactor.error');
        }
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
    this.userManagementService.verifyTwoFactor(this.twoFactorCode.trim()).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: success => {
        this.isProcessingTwoFactor = false;
        if (success) {
          this.twoFactorEnabled = true;
          this.twoFactorSetup = null;
          this.twoFactorQr = null;
          this.twoFactorCode = '';
          this.notificationService.success('profile.twoFactor.enabled');
          this.userMutated.emit();
        } else {
          this.notificationService.error('profile.twoFactor.invalidCode');
        }
      },
      error: (error: unknown) => {
        this.isProcessingTwoFactor = false;
        if ((error as { status?: number } | null)?.status === 409) {
          this.notificationService.error('errors.recordChangedMeanwhile');
          this.userMutated.emit();
          this.loadSecuritySettings();
        } else {
          this.notificationService.error('profile.twoFactor.error');
        }
      }
    });
  }

  /** Disables 2FA after validating a current code. */
  disableTwoFactor(): void {
    if (this.isProcessingTwoFactor || !this.twoFactorCode.trim()) {
      return;
    }
    this.isProcessingTwoFactor = true;
    this.userManagementService.disableTwoFactor(this.twoFactorCode.trim()).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.isProcessingTwoFactor = false;
        this.twoFactorEnabled = false;
        this.twoFactorCode = '';
        this.notificationService.success('profile.twoFactor.disabled');
        this.userMutated.emit();
      },
      error: (error: unknown) => {
        this.isProcessingTwoFactor = false;
        if ((error as { status?: number } | null)?.status === 409) {
          this.notificationService.error('errors.recordChangedMeanwhile');
          this.userMutated.emit();
          this.loadSecuritySettings();
        } else {
          this.notificationService.error('profile.twoFactor.invalidCode');
        }
      }
    });
  }

  cancelTwoFactorSetup(): void {
    this.twoFactorSetup = null;
    this.twoFactorQr = null;
    this.twoFactorCode = '';
  }
}
