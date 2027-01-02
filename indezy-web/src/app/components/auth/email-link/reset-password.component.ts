import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { AbstractControl, FormBuilder, ReactiveFormsModule, ValidationErrors, Validators } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule } from '@ngx-translate/core';

import { AuthService } from '../../../services/auth/auth.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { LogoComponent } from '../../../shared/components/logo/logo.component';
import { PublicPageHeaderComponent } from '../../../shared/components/public-page-header/public-page-header.component';
import { passwordMaxBytes } from '../../../shared/utils/password-max-bytes';
import { emailLinkToken } from './email-link-token';

/** The reset link's page: a new password, typed twice, set and signed in; an expired link says so and offers another. */
@Component({
  selector: 'app-reset-password',
  imports: [ReactiveFormsModule, RouterLink, MatButtonModule, MatCardModule, MatFormFieldModule, MatIconModule, MatInputModule,
    MatProgressSpinnerModule, TranslateModule, LogoComponent, PublicPageHeaderComponent],
  template: `
    <app-public-page-header [showLogo]="false"></app-public-page-header>
    <div class="auth-shell">
      <mat-card class="card">
        <mat-card-header>
          <div class="auth-header">
            <a routerLink="/" class="brand-link" [attr.aria-label]="'home.brand' | translate">
              <app-logo [height]="40"></app-logo>
            </a>
            <h1 mat-card-title>{{ 'auth.reset.title' | translate }}</h1>
          </div>
        </mat-card-header>
        <mat-card-content>
          @if (expired || !token) {
            <p class="state" role="alert" data-reset-expired><mat-icon aria-hidden="true">link_off</mat-icon>
              <span>{{ 'auth.reset.expired' | translate }}</span></p>
            <p class="back"><a routerLink="/forgot-password">{{ 'auth.reset.askAgain' | translate }}</a></p>
          } @else {
            <form [formGroup]="form" (ngSubmit)="save()">
              <mat-form-field appearance="outline" class="full-width">
                <mat-label>{{ 'auth.reset.password' | translate }}</mat-label>
                <input matInput [type]="hidePassword ? 'password' : 'text'" formControlName="password" maxlength="128" autocomplete="new-password" data-reset-password>
                <button mat-icon-button matSuffix type="button" (click)="hidePassword = !hidePassword"
                  [attr.aria-label]="'auth.hidePassword' | translate" [attr.aria-pressed]="hidePassword">
                  <mat-icon>{{ hidePassword ? 'visibility_off' : 'visibility' }}</mat-icon>
                </button>
                <mat-hint>{{ 'auth.reset.passwordHint' | translate }}</mat-hint>
                @if (form.controls.password.hasError('required')) {
                  <mat-error>{{ 'auth.passwordRequired' | translate }}</mat-error>
                } @else if (form.controls.password.hasError('minlength')) {
                  <mat-error>{{ 'common.minChars' | translate:{ count: 8 } }}</mat-error>
                } @else if (form.controls.password.hasError('maxBytes')) {
                  <mat-error>{{ 'common.passwordMaxBytes' | translate:{ max: 72 } }}</mat-error>
                }
              </mat-form-field>
              <mat-form-field appearance="outline" class="full-width">
                <mat-label>{{ 'auth.reset.confirm' | translate }}</mat-label>
                <input matInput [type]="hideConfirm ? 'password' : 'text'" formControlName="confirm" maxlength="128" autocomplete="new-password" data-reset-confirm>
                <button mat-icon-button matSuffix type="button" (click)="hideConfirm = !hideConfirm"
                  [attr.aria-label]="'auth.hideConfirmPassword' | translate" [attr.aria-pressed]="hideConfirm">
                  <mat-icon>{{ hideConfirm ? 'visibility_off' : 'visibility' }}</mat-icon>
                </button>
                @if (form.controls.confirm.hasError('required')) {
                  <mat-error>{{ 'auth.confirmPasswordRequired' | translate }}</mat-error>
                } @else if (form.controls.confirm.hasError('mismatch')) {
                  <mat-error>{{ 'auth.reset.mismatch' | translate }}</mat-error>
                }
              </mat-form-field>
              <button mat-flat-button color="primary" type="submit" class="submit-button full-width" [disabled]="form.invalid || saving" data-reset-save>
                @if (saving) {
                  <mat-spinner diameter="18" class="submit-spinner" [attr.aria-label]="'common.loading' | translate"></mat-spinner>
                }
                <span>{{ 'auth.reset.save' | translate }}</span>
              </button>
            </form>
          }
        </mat-card-content>
      </mat-card>
    </div>
  `,
  styleUrls: ['./email-link.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class ResetPasswordComponent {
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly notifications = inject(NotificationService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);

  /** The link's token after `#`, never sent to the server or another site; `?token=` from the links emailed before. */
  readonly token = emailLinkToken(inject(ActivatedRoute));
  readonly form = inject(FormBuilder).nonNullable.group({
    password: ['', [Validators.required, Validators.minLength(8), passwordMaxBytes]],
    confirm: ['', Validators.required]
  }, { validators: (group: AbstractControl): ValidationErrors | null => {
    const password = group.get('password');
    const confirm = group.get('confirm');
    const mismatch = password?.value !== confirm?.value;
    if (confirm) {
      if (mismatch && confirm.value) {
        if (!confirm.hasError('mismatch')) {
          confirm.setErrors({ ...confirm.errors, mismatch: true });
        }
      } else if (confirm.hasError('mismatch')) {
        const remaining = Object.entries(confirm.errors!).filter(([key]) => key !== 'mismatch');
        confirm.setErrors(remaining.length ? Object.fromEntries(remaining) : null);
      }
    }
    return mismatch ? { mismatch: true } : null;
  } });
  hidePassword = true;
  hideConfirm = true;
  saving = false;
  expired = false;

  save(): void {
    if (this.form.invalid || !this.token || this.saving) {
      return;
    }
    this.saving = true;
    this.auth.resetPassword(this.token, this.form.getRawValue().password).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: response => {
        this.saving = false;
        if (response?.token) {
          this.notifications.success('auth.reset.saved');
          void this.router.navigateByUrl('/dashboard');
        } else {
          this.notifications.success('auth.reset.savedSignIn');
          void this.router.navigateByUrl('/login');
        }
      },
      error: (error: { status?: number; error?: { field?: string; fieldErrors?: Record<string, string> } }) => {
        this.saving = false;
        const passwordRejected = error.error?.field === 'password' || Boolean(error.error?.fieldErrors?.['password']);
        if (error.status === 400 && !passwordRejected) {
          this.expired = true;
        } else {
          this.notifications.error('auth.reset.saveError');
        }
        this.changes.markForCheck();
      }
    });
  }
}
