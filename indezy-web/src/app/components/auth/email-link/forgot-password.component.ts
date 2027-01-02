import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { RouterLink } from '@angular/router';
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

/** **Forgot your password?**: the email to send a reset link to; the page says the same whether an account exists or not. */
@Component({
  selector: 'app-forgot-password',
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
            <h1 mat-card-title>{{ 'auth.reset.forgotTitle' | translate }}</h1>
          </div>
        </mat-card-header>
        <mat-card-content>
          @if (sent) {
            <p class="state" role="status" data-forgot-sent><mat-icon aria-hidden="true">mark_email_read</mat-icon>
              <span>{{ 'auth.reset.sent' | translate }}</span></p>
          } @else {
            <p>{{ 'auth.reset.forgotIntro' | translate }}</p>
            <form [formGroup]="form" (ngSubmit)="send()">
              <mat-form-field appearance="outline" class="full-width">
                <mat-label>{{ 'common.email' | translate }}</mat-label>
                <input matInput type="email" formControlName="email" maxlength="255" autocomplete="email" data-forgot-email>
                <mat-icon matSuffix>email</mat-icon>
                @if (form.controls.email.hasError('required')) {
                  <mat-error>{{ 'auth.emailRequired' | translate }}</mat-error>
                } @else if (form.controls.email.invalid) {
                  <mat-error>{{ 'common.invalidEmail' | translate }}</mat-error>
                }
              </mat-form-field>
              <button mat-flat-button color="primary" type="submit" class="submit-button full-width" [disabled]="form.invalid || sending" data-forgot-send>
                @if (sending) {
                  <mat-spinner diameter="18" class="submit-spinner" [attr.aria-label]="'common.loading' | translate"></mat-spinner>
                }
                <span>{{ 'auth.reset.send' | translate }}</span>
              </button>
            </form>
          }
          <p class="back"><a routerLink="/login">{{ 'auth.reset.backToLogin' | translate }}</a></p>
        </mat-card-content>
      </mat-card>
    </div>
  `,
  styleUrls: ['./email-link.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class ForgotPasswordComponent {
  private readonly auth = inject(AuthService);
  private readonly notifications = inject(NotificationService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);

  readonly form = inject(FormBuilder).nonNullable.group({ email: ['', [Validators.required, trimmedEmail]] });
  sending = false;
  sent = false;

  send(): void {
    if (this.form.invalid || this.sending) {
      return;
    }
    this.sending = true;
    this.auth.forgotPassword(this.form.getRawValue().email.trim()).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.sent = true;
        this.sending = false;
        this.changes.markForCheck();
      },
      error: () => {
        this.sending = false;
        this.notifications.error('auth.reset.sendError');
        this.changes.markForCheck();
      }
    });
  }
}
