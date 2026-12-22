import { ChangeDetectionStrategy, Component, OnDestroy, OnInit, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatPaginatorModule, PageEvent } from '@angular/material/paginator';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule } from '@ngx-translate/core';
import { Subject, EMPTY, catchError, debounceTime, distinctUntilChanged, finalize, switchMap, takeUntil } from 'rxjs';

import { AdminAccount, AdminAccountPage } from '../../models';
import { AdminService } from '../../services/admin/admin.service';
import { NotificationService } from '../../services/notification/notification.service';
import { LoadFailedComponent } from '../../shared/components/load-failed/load-failed.component';
import { ConfirmDialogService } from '../../shared/services/confirm-dialog.service';
import { TRANSLATED_PAGINATOR } from '../../shared/i18n/translated-paginator-intl';

/** Accounts found by email or name, newest first, each disabled or enabled again after a confirmation. */
@Component({
  providers: [TRANSLATED_PAGINATOR],
  selector: 'app-admin-accounts',
  imports: [CommonModule, FormsModule, MatButtonModule, MatCardModule, MatFormFieldModule, MatIconModule, MatInputModule, MatPaginatorModule,
    MatProgressSpinnerModule, LoadFailedComponent, TranslateModule],
  templateUrl: './admin-accounts.component.html',
  styleUrls: ['./admin-accounts.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class AdminAccountsComponent implements OnInit, OnDestroy {
  private readonly admin = inject(AdminService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly notifications = inject(NotificationService);
  private readonly destroy$ = new Subject<void>();
  private readonly searches = new Subject<{ query: string; page: number; seq?: number }>();
  private retrySeq = 0;

  query = '';
  result?: AdminAccountPage;
  loading = true;
  loadFailed = false;
  readonly toggling = new Set<number>();

  ngOnInit(): void {
    this.searches.pipe(
      debounceTime(250),
      distinctUntilChanged((a, b) => a.query === b.query && a.page === b.page && a.seq === b.seq),
      switchMap(search => {
        this.loading = true;
        this.loadFailed = false;
        return this.admin.accounts(search.query, search.page).pipe(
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
    this.searches.next({ query: this.query.trim(), page });
  }

  reload(): void {
    this.searches.next({ query: this.query.trim(), page: this.result?.page ?? 0, seq: ++this.retrySeq });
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
      if (!confirmed) {
        return;
      }
      this.toggling.add(account.id);
      this.admin.setDisabled(account.id, disabling).pipe(
        finalize(() => this.toggling.delete(account.id)),
        takeUntil(this.destroy$)
      ).subscribe({
        next: saved => {
          if (this.result) {
            this.result = { ...this.result, accounts: this.result.accounts.map(item => item.id === saved.id ? saved : item) };
          }
          this.notifications.success(disabling ? 'admin.disabledDone' : 'admin.enabledDone');
        },
        error: () => this.notifications.error('admin.saveError')
      });
    });
  }
}
