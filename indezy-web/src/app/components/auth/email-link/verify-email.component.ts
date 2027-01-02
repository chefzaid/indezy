import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, OnInit, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl, ReactiveFormsModule, Validators } from '@angular/forms';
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
import { trimmedEmail } from '../../../shared/utils/trimmed-email';
import { emailLinkToken } from './email-link-token';

/**
 * The confirmation link's page: requires an explicit click to confirm (protecting single-use tokens from mail scanners)
 * and offers an inline resend form when the link is missing, expired, or already used.
 */
@Component({
  selector: 'app-verify-email',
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
            <h1 mat-card-title>{{ 'auth.verification.title' | translate }}</h1>
          </div>
        </mat-card-header>
        <mat-card-content>
          @if (failed) {
            <p class="state" role="alert" data-verify-failed><mat-icon aria-hidden="true">link_off</mat-icon>
              <span>{{ 'auth.verification.failed' | translate }}</span></p>
            @if (resent) {
              <p class="state" role="status" data-verify-resent><mat-icon aria-hidden="true">mark_email_read</mat-icon>
                <span>{{ 'auth.verification.resent' | translate }}</span></p>
            } @else {
              <form (submit)="$event.preventDefault(); resend()" data-verify-resend-form>
                <mat-form-field appearance="outline" class="full-width">
                  <mat-label>{{ 'auth.email' | translate }}</mat-label>
                  <input matInput type="email" [formControl]="resendEmail" maxlength="255" autocomplete="email" data-verify-resend-email>
                  @if (resendEmail.hasError('required')) {
                    <mat-error>{{ 'auth.emailRequired' | translate }}</mat-error>
                  } @else if (resendEmail.hasError('email')) {
                    <mat-error>{{ 'auth.emailInvalid' | translate }}</mat-error>
                  }
                </mat-form-field>
                <button mat-stroked-button color="primary" type="submit" class="submit-button full-width"
                  [disabled]="resendEmail.invalid || resending" data-verify-resend-submit>
                  @if (resending) {
                    <mat-spinner diameter="18" class="submit-spinner" [attr.aria-label]="'common.loading' | translate"></mat-spinner>
                  }
                  <span>{{ 'auth.verification.resend' | translate }}</span>
                </button>
              </form>
            }
            <p class="back"><a routerLink="/login">{{ 'auth.reset.backToLogin' | translate }}</a></p>
          } @else {
            <p class="intro">{{ 'auth.verification.confirmPrompt' | translate }}</p>
            <button mat-flat-button color="primary" type="button" class="submit-button full-width"
              [disabled]="verifying" (click)="confirm()" data-verify-confirm>
              @if (verifying) {
                <mat-spinner diameter="18" class="submit-spinner" [attr.aria-label]="'common.loading' | translate"></mat-spinner>
              }
              <span>{{ (verifying ? 'auth.verification.checking' : 'auth.verification.confirmAction') | translate }}</span>
            </button>
          }
        </mat-card-content>
      </mat-card>
    </div>
  `,
  styleUrls: ['./email-link.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class VerifyEmailComponent implements OnInit {
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly notifications = inject(NotificationService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);
  /** The link's token after `#`, never sent to the server or another site; `?token=` from the links emailed before. */
  private readonly token = emailLinkToken(inject(ActivatedRoute));

  readonly resendEmail = new FormControl('', { nonNullable: true, validators: [Validators.required, trimmedEmail] });
  failed = false;
  verifying = false;
  resending = false;
  resent = false;

  ngOnInit(): void {
    if (!this.token) {
      this.failed = true;
    }
  }

  confirm(): void {
    if (!this.token || this.verifying) {
      return;
    }
    this.verifying = true;
    this.auth.verifyEmail(this.token).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.verifying = false;
        this.notifications.success('auth.verification.done');
        void this.router.navigateByUrl('/dashboard');
      },
      error: () => {
        this.verifying = false;
        this.failed = true;
        this.changes.markForCheck();
      }
    });
  }

  resend(): void {
    if (this.resendEmail.invalid || this.resending) {
      return;
    }
    this.resending = true;
    this.auth.resendVerification(this.resendEmail.value.trim()).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.resending = false;
        this.resent = true;
        this.changes.markForCheck();
      },
      error: () => {
        this.resending = false;
        this.notifications.error('auth.verification.resendError');
        this.changes.markForCheck();
      }
    });
  }
}
