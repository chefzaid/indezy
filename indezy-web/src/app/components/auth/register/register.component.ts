import { Component, OnDestroy, OnInit, ChangeDetectionStrategy } from '@angular/core';
import { Subject, takeUntil } from 'rxjs';

import { AbstractControlOptions, FormBuilder, FormGroup, Validators, ReactiveFormsModule } from '@angular/forms';
import { Router, RouterModule } from '@angular/router';
import { MatCardModule } from '@angular/material/card';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatSnackBarModule } from '@angular/material/snack-bar';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { AuthService } from '../../../services/auth/auth.service';
import { LogoComponent } from '../../../shared/components/logo/logo.component';
import { PublicPageHeaderComponent } from '../../../shared/components/public-page-header/public-page-header.component';
import { NotificationService } from '../../../services/notification/notification.service';
import { passwordMaxBytes } from '../../../shared/utils/password-max-bytes';
import { trimmed, trimmedEmail } from '../../../shared/utils/trimmed-email';

@Component({
    selector: 'app-register',
    imports: [
    ReactiveFormsModule,
    RouterModule,
    MatCardModule,
    MatFormFieldModule,
    MatInputModule,
    MatButtonModule,
    MatIconModule,
    MatSnackBarModule,
    MatProgressSpinnerModule,
    TranslateModule,
    LogoComponent,
    PublicPageHeaderComponent
],
    templateUrl: './register.component.html',
    changeDetection: ChangeDetectionStrategy.Eager,
    styleUrls: ['./register.component.scss']
})
export class RegisterComponent implements OnInit, OnDestroy {
  private readonly destroy$ = new Subject<void>();
  registerForm: FormGroup;
  isLoading = false;
  hidePassword = true;
  hideConfirmPassword = true;

  constructor(
    private readonly fb: FormBuilder,
    private readonly authService: AuthService,
    private readonly router: Router,
    private readonly notificationService: NotificationService,
    private readonly translateService: TranslateService
  ) {
    this.registerForm = this.fb.group({
      firstName: ['', [trimmed(Validators.required), trimmed(Validators.minLength(2)), Validators.maxLength(100)]],
      lastName: ['', [trimmed(Validators.required), trimmed(Validators.minLength(2)), Validators.maxLength(100)]],
      email: ['', [trimmed(Validators.required), trimmedEmail, Validators.maxLength(255)]],
      password: ['', [Validators.required, Validators.minLength(8), passwordMaxBytes]],
      confirmPassword: ['', [Validators.required]]
    }, { validators: this.passwordMatchValidator } as AbstractControlOptions);
  }

  ngOnInit(): void {
    // Redirect if already authenticated
    if (this.authService.isAuthenticated()) {
      void this.router.navigate(['/dashboard']);
    }
  }

  passwordMatchValidator(form: FormGroup): void {
    const password = form.get('password');
    const confirmPassword = form.get('confirmPassword');

    if (password && confirmPassword && password.value !== confirmPassword.value) {
      confirmPassword.setErrors({ ...confirmPassword.errors, passwordMismatch: true });
    } else if (confirmPassword?.hasError('passwordMismatch')) {
      const remaining = Object.entries(confirmPassword.errors!).filter(([key]) => key !== 'passwordMismatch');
      confirmPassword.setErrors(remaining.length ? Object.fromEntries(remaining) : null);
    }
  }

  /** The address a confirmation link went to, after registering in production; null before. */
  awaitingEmail: string | null = null;
  resending = false;

  ngOnDestroy(): void {
    this.destroy$.next();
    this.destroy$.complete();
  }

  /** Sends the confirmation link again. */
  resend(): void {
    if (!this.awaitingEmail || this.resending) {
      return;
    }
    this.resending = true;
    this.authService.resendVerification(this.awaitingEmail).pipe(takeUntil(this.destroy$)).subscribe({
      next: () => {
        this.resending = false;
        this.notificationService.success('auth.verification.resent');
      },
      error: () => {
        this.resending = false;
        this.notificationService.error('auth.verification.resendError');
      }
    });
  }

  onSubmit(): void {
    if (this.registerForm.valid && !this.isLoading) {
      this.isLoading = true;
      const userData = {
        firstName: this.registerForm.value.firstName?.trim(),
        lastName: this.registerForm.value.lastName?.trim(),
        email: this.registerForm.value.email?.trim(),
        password: this.registerForm.value.password
      };

      this.authService.register(userData).pipe(takeUntil(this.destroy$)).subscribe({
        next: (response) => {
          this.isLoading = false;
          if (response.emailVerificationRequired) {
            this.awaitingEmail = userData.email;
            return;
          }
          this.notificationService.success('auth.registerSuccess');
          void this.router.navigate(['/dashboard']);
        },
        error: (error) => {
          this.isLoading = false;
          let errorMessage = this.translateService.instant('auth.registerError');
          
          if (error.status === 409) {
            errorMessage = this.translateService.instant('auth.emailExists');
          } else if (error.status === 429) {
            errorMessage = this.translateService.instant('auth.tooManyAttempts');
          } else if (error.status === 0) {
            errorMessage = this.translateService.instant('auth.serverUnavailable');
          }

          this.notificationService.errorText(errorMessage, 5000);
        }
      });
    }
  }

  getErrorMessage(field: string): string {
    const control = this.registerForm.get(field);
    if (control?.hasError('required')) {
      return this.translateService.instant(`auth.${field}Required`);
    }
    if (control?.hasError('email')) {
      return this.translateService.instant('common.invalidEmail');
    }
    if (control?.hasError('minlength')) {
      const minLength = control.errors?.['minlength'].requiredLength;
      return this.translateService.instant('common.minChars', { count: minLength });
    }
    if (control?.hasError('maxBytes')) {
      return this.translateService.instant('common.passwordMaxBytes', { max: control.errors?.['maxBytes'].max });
    }
    if (control?.hasError('passwordMismatch')) {
      return this.translateService.instant('common.passwordMismatch');
    }
    return '';
  }
}
