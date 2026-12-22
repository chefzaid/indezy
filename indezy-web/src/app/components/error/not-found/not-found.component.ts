import { Component, ChangeDetectionStrategy, inject } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatIconModule } from '@angular/material/icon';
import { RouterModule } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';
import { AuthService } from '../../../services/auth/auth.service';
import { LogoComponent } from '../../../shared/components/logo/logo.component';
import { PublicPageHeaderComponent } from '../../../shared/components/public-page-header/public-page-header.component';

@Component({
    selector: 'app-not-found',
    imports: [MatButtonModule, MatCardModule, MatIconModule, RouterModule, TranslateModule, LogoComponent, PublicPageHeaderComponent],
    template: `
    <app-public-page-header [showLogo]="false"></app-public-page-header>
    <div class="not-found-container">
      <div class="error-container">
        <mat-card class="error-card">
          <mat-card-content>
            <div class="error-content">
              <div class="error-logo">
                <a [routerLink]="auth.isAuthenticated() ? '/dashboard' : '/'" class="brand-link" [attr.aria-label]="'home.brand' | translate">
                  <app-logo class="logo-image" [height]="40"></app-logo>
                </a>
              </div>
              <div class="error-icon">
                <mat-icon aria-hidden="true">search_off</mat-icon>
              </div>
              <div class="error-text">
                <h1 class="error-title">{{ 'errors.notFoundTitle' | translate }}</h1>
                <p class="error-message">{{ 'errors.notFoundMessage' | translate }}</p>
              </div>
              <div class="error-actions">
                <a mat-flat-button color="primary" [routerLink]="auth.isAuthenticated() ? '/dashboard' : '/'">
                  <mat-icon>home</mat-icon>
                  {{ 'common.backToHome' | translate }}
                </a>
              </div>
            </div>
          </mat-card-content>
        </mat-card>
      </div>
    </div>
  `,
    changeDetection: ChangeDetectionStrategy.Eager,
    styleUrls: ['./not-found.component.scss']
})
export class NotFoundComponent {
  readonly auth = inject(AuthService);
}
