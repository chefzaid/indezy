import { Component, DestroyRef, OnInit, ChangeDetectionStrategy, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DatePipe } from '@angular/common';

import { FormBuilder, FormGroup, Validators, ReactiveFormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterModule } from '@angular/router';
import { loginDestination } from '../../../shared/utils/login-destination';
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
import { environment } from '../../../../environments/environment';
import { trimmedEmail } from '../../../shared/utils/trimmed-email';

@Component({
    selector: 'app-login',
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
    PublicPageHeaderComponent,
    DatePipe
],
    templateUrl: './login.component.html',
    changeDetection: ChangeDetectionStrategy.Eager,
    styleUrls: ['./login.component.scss']
})
export class LoginComponent implements OnInit {
  private readonly route = inject(ActivatedRoute);
  private readonly destroyRef = inject(DestroyRef);
  loginForm: FormGroup;
  isLoading = false;
  hidePassword = true;
  /** Set when the API accepted the password but asks for the authenticator code. */
  needsTotpCode = false;
  /** The day the account signing in will be deleted, while it is on hold; none otherwise. */
  onHold: string | null = null;
  /** The account on hold signed in through Keycloak, so restoring it needs no password. */
  heldThroughSso = false;
  readonly ssoEnabled = environment.production;
  /** The address whose account must confirm its email before signing in; null otherwise. */
  unverifiedEmail: string | null = null;
  resending = false;

  /** Sends the confirmation link again to the account that tried to sign in. */
  resendVerification(): void {
    if (!this.unverifiedEmail || this.resending) {
      return;
    }
    this.resending = true;
    this.authService.resendVerification(this.unverifiedEmail).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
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

  constructor(
    private readonly fb: FormBuilder,
    private readonly authService: AuthService,
    private readonly router: Router,
    private readonly notificationService: NotificationService,
    private readonly translateService: TranslateService
  ) {
    this.loginForm = this.fb.group({
      email: ['', [Validators.required, trimmedEmail]],
      password: ['', [Validators.required]],
      totpCode: ['']
    });
    this.loginForm.get('email')?.valueChanges.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(() => {
      if (this.needsTotpCode) {
        this.needsTotpCode = false;
        const totp = this.loginForm.get('totpCode');
        totp?.clearValidators();
        totp?.setValue('', { emitEvent: false });
        totp?.updateValueAndValidity();
      }
    });
  }

  ngOnInit(): void {
    const params = this.route.snapshot.queryParamMap;
    this.onHold = params.get('onHold');
    this.heldThroughSso = this.onHold !== null && params.get('sso') === '1';
    if (params.get('ssoTwoFactor') === '1') {
      this.notificationService.info('auth.ssoTwoFactorRequired');
    }
    // Redirect if already authenticated
    if (this.onHold === null && this.authService.isAuthenticated()) {
      this.openDestination();
    }
  }

  /** Takes the account off hold: through Keycloak, or signing in again with the password given. */
  restore(): void {
    if (this.isLoading) {
      return;
    }
    if (this.heldThroughSso) {
      this.isLoading = true;
      this.authService.restoreSso().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: () => this.restored(),
        error: () => {
          this.isLoading = false;
          this.notificationService.error('auth.restoreError');
        }
      });
      return;
    }
    this.onSubmit(true);
  }

  private restored(): void {
    this.isLoading = false;
    this.onHold = null;
    this.notificationService.success('auth.restored');
    void this.router.navigateByUrl('/dashboard');
  }

  onSubmit(restore = false): void {
    if (this.loginForm.valid && !this.isLoading) {
      // Signing in again right after a session ended: a refused password is told, not held back with the old page's errors.
      this.notificationService.release();
      this.isLoading = true;
      const { totpCode, ...credentials } = this.loginForm.value;
      // An address pasted with a stray space signs in as typed without it.
      credentials.email = credentials.email?.trim();
      if (this.needsTotpCode) {
        credentials.totpCode = totpCode;
      }
      if (restore) {
        credentials.restore = true;
      }

      this.authService.login(credentials).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: () => {
          if (restore) {
            this.restored();
            return;
          }
          this.isLoading = false;
          this.notificationService.success('auth.loginSuccess');
          this.openDestination();
        },
        error: (error) => {
          this.isLoading = false;
          let errorMessage = this.translateService.instant('auth.loginError');
          if (error.status === 403 && error.error?.emailVerificationRequired) {
            this.unverifiedEmail = credentials.email;
            return;
          }
          if (error.status === 409 && error.error?.accountOnHold) {
            this.onHold = error.error.purgeOn;
            this.heldThroughSso = false;
            return;
          }
          
          if (error.status === 401 && error.error?.twoFactorRequired) {
            this.needsTotpCode = true;
            this.loginForm.get('totpCode')?.setValidators([Validators.required, Validators.pattern(/^\s*(\d{6}|[A-Za-z0-9]{4}-?[A-Za-z0-9]{4})\s*$/)]);
            this.loginForm.get('totpCode')?.updateValueAndValidity();
            this.notificationService.info('auth.totpRequired');
            return;
          }
          if (error.status === 401) {
            errorMessage = this.translateService.instant('auth.invalidCredentials');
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

  private openDestination(): void {
    void this.router.navigateByUrl(loginDestination(this.route.snapshot.queryParamMap.get('returnUrl')));
  }

  onSsoLogin(): void {
    this.authService.startSsoLogin();
  }

  getErrorMessage(field: string): string {
    const control = this.loginForm.get(field);
    if (control?.hasError('required')) {
      return this.translateService.instant(field === 'email' ? 'auth.emailRequired' : 'auth.passwordRequired');
    }
    if (control?.hasError('email')) {
      return this.translateService.instant('common.invalidEmail');
    }
    if (control?.hasError('minlength')) {
      return this.translateService.instant('auth.passwordMinLength');
    }
    return '';
  }
}
