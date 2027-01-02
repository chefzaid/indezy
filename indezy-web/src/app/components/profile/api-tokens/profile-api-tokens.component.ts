import { ChangeDetectionStrategy, Component, OnDestroy, OnInit, ViewChild, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormBuilder, FormGroupDirective, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatCardModule } from '@angular/material/card';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatSelectModule } from '@angular/material/select';
import { TranslateModule } from '@ngx-translate/core';
import { Subject, Subscription, finalize, takeUntil } from 'rxjs';

import { API_TOKEN_SCOPES, ApiToken, ApiTokenScope, CreatedApiToken } from '../../../models';
import { environment } from '../../../../environments/environment';
import { AccountSecurityService } from '../../../services/account-security/account-security.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { LoadFailedComponent } from '../../../shared/components/load-failed/load-failed.component';
import { HelpLinkComponent } from '../../help/help-link.component';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { CopyService } from '../../../shared/services/copy.service';

/** Read-only tokens for another tool, each shown once when created and revoked on request. */
@Component({
  selector: 'app-profile-api-tokens',
  imports: [CommonModule, ReactiveFormsModule, MatButtonModule, MatCardModule, MatCheckboxModule, MatFormFieldModule, MatIconModule, MatInputModule,
    MatProgressSpinnerModule, MatSelectModule, LoadFailedComponent, HelpLinkComponent, TranslateModule],
  templateUrl: './profile-api-tokens.component.html',
  styleUrls: ['./profile-api-tokens.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class ProfileApiTokensComponent implements OnInit, OnDestroy {
  /** The form's directive, reset with it after a send so its emptied fields show no error. */
  @ViewChild('tokenForm') private tokenForm?: FormGroupDirective;

  /** The most an account holds, as the server allows. */
  static readonly MAX_TOKENS = 10;
  /** Days a token lasts; 0 for one that does not expire (a null option would clear the select). */
  readonly lifetimes = [30, 90, 365, 0];
  readonly apiUrl = new URL(environment.apiUrl, window.location.origin).href.replace(/\/$/, '');

  private readonly security = inject(AccountSecurityService);
  private readonly copier = inject(CopyService);
  private readonly notifications = inject(NotificationService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly destroy$ = new Subject<void>();
  private loadSub?: Subscription;

  readonly form = inject(FormBuilder).nonNullable.group({
    name: ['', [Validators.required, Validators.maxLength(60)]],
    expiresInDays: [90]
  });
  readonly scopes = API_TOKEN_SCOPES;
  /** The whole workspace, or only the parts chosen. */
  everything = true;
  readonly chosen = new Set<ApiTokenScope>();
  noScope = false;
  tokens: ApiToken[] = [];
  loading = true;
  loadFailed = false;
  readonly revoking = new Set<number>();
  created?: CreatedApiToken;
  creating = false;

  get full(): boolean {
    return this.tokens.length >= ProfileApiTokensComponent.MAX_TOKENS;
  }

  ngOnInit(): void {
    this.load();
  }

  load(): void {
    this.loadSub?.unsubscribe();
    this.loading = true;
    this.loadFailed = false;
    this.loadSub = this.security.apiTokens().pipe(takeUntil(this.destroy$)).subscribe({
      next: tokens => {
        this.tokens = tokens;
        this.loading = false;
        this.loadFailed = false;
      },
      error: () => {
        this.loading = false;
        this.loadFailed = true;
        this.notifications.error('profile.apiTokens.loadError');
      }
    });
  }

  ngOnDestroy(): void {
    this.destroy$.next();
    this.destroy$.complete();
  }

  setEverything(everything: boolean): void {
    this.everything = everything;
    this.noScope = false;
  }

  toggleScope(scope: ApiTokenScope, checked: boolean): void {
    if (checked) {
      this.chosen.add(scope);
    } else {
      this.chosen.delete(scope);
    }
    this.noScope = !this.everything && this.chosen.size === 0;
  }

  create(): void {
    const name = this.form.controls.name.value.trim();
    this.noScope = !this.everything && this.chosen.size === 0;
    if (!name || this.form.invalid || this.creating || this.noScope) {
      this.form.markAllAsTouched();
      return;
    }
    this.creating = true;
    const scopes = this.everything ? [] : API_TOKEN_SCOPES.filter(scope => this.chosen.has(scope));
    this.security.createApiToken(name, this.form.controls.expiresInDays.value || null, scopes).pipe(takeUntil(this.destroy$)).subscribe({
      next: created => {
        this.created = created;
        this.tokens = [created.token, ...this.tokens];
        this.resetAfterSubmit(this.tokenForm, { name: '', expiresInDays: 90 });
        this.everything = true;
        this.chosen.clear();
        this.creating = false;
      },
      error: () => {
        this.creating = false;
        this.notifications.error('profile.apiTokens.createError');
      }
    });
  }

  copy(): void {
    if (this.created) {
      this.copier.copy(this.created.secret, 'profile.apiTokens.copied');
    }
  }

  /** Forgets the token shown once: it cannot be shown again. */
  done(): void {
    this.created = undefined;
  }

  revoke(token: ApiToken): void {
    if (this.revoking.has(token.id)) {
      return;
    }
    this.confirm.confirm({
      titleKey: 'profile.apiTokens.revokeTitle',
      messageKey: 'profile.apiTokens.revokeMessage',
      messageParams: { name: token.name },
      confirmKey: 'profile.apiTokens.revoke',
      danger: true
    }).pipe(takeUntil(this.destroy$)).subscribe(confirmed => {
      if (!confirmed) {
        return;
      }
      this.revoking.add(token.id);
      const req$ = token.version !== undefined
        ? this.security.revokeApiToken(token.id, token.version)
        : this.security.revokeApiToken(token.id);
      req$.pipe(
        finalize(() => this.revoking.delete(token.id)),
        takeUntil(this.destroy$)
      ).subscribe({
        next: () => {
          this.tokens = this.tokens.filter(item => item.id !== token.id);
          if (this.created?.token.id === token.id) {
            this.created = undefined;
          }
          this.notifications.success('profile.apiTokens.revoked');
        },
        error: (err: { status?: number }) => {
          if (err?.status === 409) {
            this.notifications.error('errors.recordChangedMeanwhile');
            this.load();
            return;
          }
          this.notifications.error('profile.apiTokens.revokeError');
        }
      });
    });
  }

  /** Empties the form after a send: its submitted state too, or its required fields show an error at once. */
  private resetAfterSubmit(directive: FormGroupDirective | undefined, value?: Parameters<typeof this.form.reset>[0]): void {
    if (directive) {
      directive.resetForm(value);
    } else {
      this.form.reset(value);
    }
  }
}
