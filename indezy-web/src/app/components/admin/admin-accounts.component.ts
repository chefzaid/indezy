import { ChangeDetectionStrategy, Component, OnDestroy, OnInit, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatButtonToggleModule } from '@angular/material/button-toggle';
import { MatCardModule } from '@angular/material/card';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatMenuModule } from '@angular/material/menu';
import { MatPaginatorModule, PageEvent } from '@angular/material/paginator';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule } from '@ngx-translate/core';
import { Subject, EMPTY, catchError, debounceTime, distinctUntilChanged, finalize, switchMap, takeUntil } from 'rxjs';

import { AdminAccount, AdminAccountPage, AdminAccountStatus } from '../../models';
import { AdminService } from '../../services/admin/admin.service';
import { NotificationService } from '../../services/notification/notification.service';
import { LoadFailedComponent } from '../../shared/components/load-failed/load-failed.component';
import { ConfirmDialogService } from '../../shared/services/confirm-dialog.service';
import { TRANSLATED_PAGINATOR } from '../../shared/i18n/translated-paginator-intl';

/** Accounts found by email or name and status filter, newest first, with security and lifecycle controls. */
@Component({
  providers: [TRANSLATED_PAGINATOR],
  selector: 'app-admin-accounts',
  imports: [CommonModule, FormsModule, MatButtonModule, MatButtonToggleModule, MatCardModule, MatFormFieldModule, MatIconModule,
    MatInputModule, MatMenuModule, MatPaginatorModule, MatProgressSpinnerModule, LoadFailedComponent, TranslateModule],
  templateUrl: './admin-accounts.component.html',
  styleUrls: ['./admin-accounts.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class AdminAccountsComponent implements OnInit, OnDestroy {
  private readonly admin = inject(AdminService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly notifications = inject(NotificationService);
  private readonly destroy$ = new Subject<void>();
  private readonly searches = new Subject<{ query: string; status: AdminAccountStatus; page: number; seq?: number }>();
  private retrySeq = 0;

  readonly statuses: AdminAccountStatus[] = ['all', 'active', 'disabled', 'deleted', 'unverified'];
  query = '';
  status: AdminAccountStatus = 'all';
  result?: AdminAccountPage;
  loading = true;
  loadFailed = false;
  readonly toggling = new Set<number>();

  ngOnInit(): void {
    this.searches.pipe(
      debounceTime(250),
      distinctUntilChanged((a, b) => a.query === b.query && a.status === b.status && a.page === b.page && a.seq === b.seq),
      switchMap(search => {
        this.loading = true;
        this.loadFailed = false;
        const call$ = search.status === 'all'
          ? this.admin.accounts(search.query, search.page)
          : this.admin.accounts(search.query, search.page, search.status);
        return call$.pipe(
          catchError(() => {
            this.loading = false;
            this.loadFailed = true;
            this.notifications.error('admin.loadError');
            return EMPTY;
          })
        );
      }),
      takeUntil(this.destroy$)
    ).subscribe(result => {
      this.result = result;
      this.loading = false;
      this.loadFailed = false;
    });
    this.search(0);
  }

  ngOnDestroy(): void {
    this.destroy$.next();
    this.destroy$.complete();
  }

  search(page = 0): void {
    this.searches.next({ query: this.query.trim(), status: this.status, page });
  }

  reload(): void {
    this.searches.next({ query: this.query.trim(), status: this.status, page: this.result?.page ?? 0, seq: ++this.retrySeq });
  }

  pageChanged(event: PageEvent): void {
    this.search(event.pageIndex);
  }

  /** Disables or enables the account again once confirmed, and shows its new state. */
  toggle(account: AdminAccount): void {
    if (this.toggling.has(account.id)) {
      return;
    }
    const disabling = !account.disabledAt;
    const name = `${account.firstName ?? ''} ${account.lastName ?? ''}`.trim() || account.email;
    this.confirm.confirm({
      titleKey: disabling ? 'admin.disableTitle' : 'admin.enableTitle',
      messageKey: disabling ? 'admin.disableMessage' : 'admin.enableMessage',
      messageParams: { name },
      confirmKey: disabling ? 'admin.disable' : 'admin.enable',
      danger: disabling
    }).pipe(takeUntil(this.destroy$)).subscribe(confirmed => {
      if (!confirmed || this.toggling.has(account.id)) {
        return;
      }
      this.toggling.add(account.id);
      const req$ = account.version !== undefined
        ? this.admin.setDisabled(account.id, disabling, account.version)
        : this.admin.setDisabled(account.id, disabling);
      req$.pipe(
        finalize(() => this.toggling.delete(account.id)),
        takeUntil(this.destroy$)
      ).subscribe({
        next: saved => {
          this.replaceAccount(saved);
          this.notifications.success(disabling ? 'admin.disabledDone' : 'admin.enabledDone');
        },
        error: (err: unknown) => {
          if ((err as { status?: number })?.status === 409) {
            this.notifications.error('errors.recordChangedMeanwhile');
            this.reload();
          } else {
            this.notifications.error('admin.saveError');
          }
        }
      });
    });
  }

  forceSignOut(account: AdminAccount): void {
    if (this.toggling.has(account.id)) {
      return;
    }
    this.confirm.confirm({
      titleKey: 'admin.forceSignOutTitle',
      messageKey: 'admin.forceSignOutMessage',
      messageParams: { name: account.email },
      confirmKey: 'admin.forceSignOut',
      danger: true
    }).pipe(takeUntil(this.destroy$)).subscribe(confirmed => {
      if (!confirmed || this.toggling.has(account.id)) {
        return;
      }
      this.toggling.add(account.id);
      const req$ = account.version !== undefined
        ? this.admin.forceSignOut(account.id, account.version)
        : this.admin.forceSignOut(account.id);
      req$.pipe(
        finalize(() => this.toggling.delete(account.id)),
        takeUntil(this.destroy$)
      ).subscribe({
        next: saved => {
          this.replaceAccount(saved);
          this.notifications.success('admin.signedOutDone');
        },
        error: (err: unknown) => {
          if ((err as { status?: number })?.status === 409) {
            this.notifications.error('errors.recordChangedMeanwhile');
            this.reload();
          } else {
            this.notifications.error('admin.saveError');
          }
        }
      });
    });
  }

  resetTwoFactor(account: AdminAccount): void {
    if (this.toggling.has(account.id)) {
      return;
    }
    this.confirm.confirm({
      titleKey: 'admin.reset2faTitle',
      messageKey: 'admin.reset2faMessage',
      messageParams: { name: account.email },
      confirmKey: 'admin.reset2fa',
      danger: true
    }).pipe(takeUntil(this.destroy$)).subscribe(confirmed => {
      if (!confirmed || this.toggling.has(account.id)) {
        return;
      }
      this.toggling.add(account.id);
      const req$ = account.version !== undefined
        ? this.admin.resetTwoFactor(account.id, account.version)
        : this.admin.resetTwoFactor(account.id);
      req$.pipe(
        finalize(() => this.toggling.delete(account.id)),
        takeUntil(this.destroy$)
      ).subscribe({
        next: saved => {
          this.replaceAccount(saved);
          this.notifications.success('admin.reset2faDone');
        },
        error: (err: unknown) => {
          if ((err as { status?: number })?.status === 409) {
            this.notifications.error('errors.recordChangedMeanwhile');
            this.reload();
          } else {
            this.notifications.error('admin.saveError');
          }
        }
      });
    });
  }

  resendVerification(account: AdminAccount): void {
    if (this.toggling.has(account.id)) {
      return;
    }
    this.toggling.add(account.id);
    this.admin.resendVerification(account.id).pipe(
      finalize(() => this.toggling.delete(account.id)),
      takeUntil(this.destroy$)
    ).subscribe({
      next: () => this.notifications.success('admin.verificationResent'),
      error: () => this.notifications.error('admin.saveError')
    });
  }

  private replaceAccount(saved: AdminAccount): void {
    if (this.result) {
      this.result = { ...this.result, accounts: this.result.accounts.map(item => item.id === saved.id ? saved : item) };
    }
  }
}
