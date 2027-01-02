import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, OnInit, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DatePipe, DecimalPipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatDialog } from '@angular/material/dialog';
import { MatIconModule } from '@angular/material/icon';
import { MatMenuModule } from '@angular/material/menu';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { currentLanguage } from '../../shared/locale/app-locale';
import { Observable, catchError, finalize, forkJoin, of } from 'rxjs';

import { EXPENSE_CATEGORIES, Expense, ExpenseCategory, ExpenseDraft, ExpenseReceipt, ExpenseSummary, ProjectStatus, hasVehicle, needsReceipt } from '../../models';
import { AuthService } from '../../services/auth/auth.service';
import { ExpenseService } from '../../services/expense/expense.service';
import { NotificationService } from '../../services/notification/notification.service';
import { ProjectService } from '../../services/project/project.service';
import { UserManagementService } from '../../services/user-management/user-management.service';
import { PageHeaderComponent } from '../../shared/components/page-header/page-header.component';
import { LoadFailedComponent } from '../../shared/components/load-failed/load-failed.component';
import { ConfirmDialogService } from '../../shared/services/confirm-dialog.service';
import { saveBlob } from '../../shared/utils/download-file';
import { dashedWords } from '../../shared/utils/dashed-words';
import { ExpenseDialogComponent, ExpenseDialogData, showReceipt } from './expense-dialog/expense-dialog.component';
import { RecurringExpensesPanelComponent } from './recurring-expenses-panel/recurring-expenses-panel.component';

/**
 * The workspace's expense reports, month by month as the activity reports go: the month's expenses, and the year's
 * totals by month and category with what they change in the net income under its legal status.
 */
@Component({
  selector: 'app-expenses',
  imports: [PageHeaderComponent, LoadFailedComponent, RecurringExpensesPanelComponent, DatePipe, DecimalPipe, RouterLink, MatButtonModule, MatCardModule, MatIconModule, MatMenuModule,
    MatProgressSpinnerModule, TranslateModule],
  templateUrl: './expenses.component.html',
  styleUrls: ['./expenses.component.scss'],
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class ExpensesComponent implements OnInit {
  private readonly expenseService = inject(ExpenseService);
  private readonly projectService = inject(ProjectService);
  private readonly userManagement = inject(UserManagementService);
  private readonly auth = inject(AuthService);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly notifications = inject(NotificationService);
  private readonly translate = inject(TranslateService);
  private readonly route = inject(ActivatedRoute);
  private readonly destroyRef = inject(DestroyRef);
  private readonly cdr = inject(ChangeDetectorRef);
  private openingDialog = false;

  readonly thisYear = new Date().getFullYear();
  readonly thisMonth = new Date().getMonth();
  year = this.thisYear;
  /** The month shown, 0 for January. */
  private _month = this.thisMonth;
  get month(): number { return this._month; }
  set month(value: number) { this._month = value; this.recomputeMonth(); }
  /** The year's expenses, the latest first. */
  private _expenses: Expense[] = [];
  get expenses(): Expense[] { return this._expenses; }
  set expenses(value: Expense[]) { this._expenses = value; this.recomputeMonth(); }
  private _summary: ExpenseSummary | null = null;
  get summary(): ExpenseSummary | null { return this._summary; }
  set summary(value: ExpenseSummary | null) { this._summary = value; this.recompute(); }
  loading = true;
  loadFailed = false;
  /** Whether the month's expense report is being written. */
  isDownloadingReport = false;

  categories: { category: ExpenseCategory; amount: number }[] = [];
  largestMonth = 0;
  monthExpenses: Expense[] = [];
  monthTotal = 0;
  reportMissions: { id: number; role: string }[] = [];

  private recompute(): void {
    const byCategory = this.summary?.byCategory ?? {};
    this.categories = EXPENSE_CATEGORIES.filter(category => (byCategory[category] ?? 0) > 0)
      .map(category => ({ category, amount: byCategory[category]! }))
      .sort((a, b) => b.amount - a.amount);
    this.largestMonth = Math.max(0, ...(this.summary?.months ?? []));
    this.recomputeMonth();
  }

  private recomputeMonth(): void {
    this.monthExpenses = this.expenses.filter(expense => Number(expense.spentOn.slice(5, 7)) - 1 === this.month);
    this.monthTotal = this.monthExpenses.reduce((sum, expense) => sum + expense.amount, 0);
    const missions = new Map<number, string>();
    for (const expense of this.monthExpenses) {
      if (expense.projectId && !missions.has(expense.projectId)) {
        missions.set(expense.projectId, expense.projectRole ?? '');
      }
    }
    this.reportMissions = [...missions].map(([id, role]) => ({ id, role }));
    this.cdr.markForCheck();
  }

  ngOnInit(): void {
    const initialMonth = this.parseMonthParam(this.route.snapshot.queryParamMap.get('month'));
    if (initialMonth) {
      this.year = initialMonth.year;
      this.month = initialMonth.month;
    }
    this.load();
    this.route.queryParamMap.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(params => {
      const target = this.parseMonthParam(params.get('month'));
      if (target && (target.year !== this.year || target.month !== this.month)) {
        this.showMonth(target.year, target.month);
      }
    });
  }

  private parseMonthParam(value: string | null): { year: number; month: number } | null {
    const match = /^(\d{4})-(\d{2})$/.exec(value ?? '');
    if (!match) {
      return null;
    }
    const year = Number(match[1]);
    const month = Number(match[2]) - 1;
    if (month < 0 || month > 11 || year > this.thisYear || (year === this.thisYear && month > this.thisMonth)) {
      return null;
    }
    return { year, month };
  }

  /** The bar of a month, as a share of the largest one. */
  barWidth(amount: number): number {
    return this.largestMonth > 0 ? Math.round(amount * 100 / this.largestMonth) : 0;
  }

  /** January to December, as the date pipe writes them. */
  monthDate(index: number): Date {
    return new Date(this.year, index, 1);
  }

  /** Whether the month shown is this one: there is none after it to show. */
  get isThisMonth(): boolean {
    return this.year === this.thisYear && this.month === this.thisMonth;
  }

  /** The month before or after, the year's expenses read again when it is another year. */
  changeMonth(step: number): void {
    const target = new Date(this.year, this.month + step, 1);
    this.showMonth(target.getFullYear(), target.getMonth());
  }

  /** Shows a month, read again when it is of another year; never one after this month. */
  showMonth(year: number, month: number): void {
    if (year > this.thisYear || (year === this.thisYear && month > this.thisMonth)) {
      return;
    }
    const otherYear = year !== this.year;
    this.year = year;
    this.month = month;
    if (otherYear) {
      this.load();
    } else {
      this.recomputeMonth();
    }
  }

  /** The day a new expense starts on: today in this month, the first of an earlier one. */
  private newExpenseDay(): string {
    return this.isThisMonth ? new Date().toLocaleDateString('sv') : `${this.year}-${String(this.month + 1).padStart(2, '0')}-01`;
  }

  /**
   * The shown month's expense report as a PDF, in the page's language, its receipts appended; one mission's expenses
   * alone when it is given, the file then named after it.
   */
  downloadReport(mission?: { id: number; role: string }): void {
    if (this.isDownloadingReport) {
      return;
    }
    const english = currentLanguage(this.translate) === 'en';
    const month = `${this.year}-${String(this.month + 1).padStart(2, '0')}`;
    const suffix = mission ? `-${dashedWords(mission.role) || mission.id}` : '';
    this.isDownloadingReport = true;
    this.cdr.markForCheck();
    this.expenseService.report(this.year, this.month + 1, english ? 'EN' : 'FR', mission?.id)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
      next: blob => {
        this.isDownloadingReport = false;
        saveBlob(blob, `${english ? 'expense-report' : 'note-de-frais'}-${month}${suffix}.pdf`);
        this.cdr.markForCheck();
      },
      error: () => {
        this.isDownloadingReport = false;
        this.notifications.error('expenses.reportError');
        this.cdr.markForCheck();
      }
    });
  }

  /** Downloads the current month's or year's expenses register as CSV. */
  downloadCsv(wholeYear: boolean): void {
    if (this.isDownloadingReport) {
      return;
    }
    const english = currentLanguage(this.translate) === 'en';
    const monthParam = wholeYear ? null : this.month + 1;
    const period = wholeYear ? `${this.year}` : `${this.year}-${String(this.month + 1).padStart(2, '0')}`;
    this.isDownloadingReport = true;
    this.cdr.markForCheck();
    this.expenseService.exportCsv(this.year, monthParam, english ? 'EN' : 'FR')
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
      next: blob => {
        this.isDownloadingReport = false;
        saveBlob(blob, `${english ? 'expenses' : 'depenses'}-${period}.csv`);
        this.cdr.markForCheck();
      },
      error: () => {
        this.isDownloadingReport = false;
        this.notifications.error('expenses.reportError');
        this.cdr.markForCheck();
      }
    });
  }

  /** An expense that should hold a receipt and holds none, written before receipts were asked. */
  lacksReceipt(expense: Expense): boolean {
    return !expense.receipt && needsReceipt(expense.category);
  }

  viewReceipt(expense: Expense): void {
    if (expense.receipt) {
      showReceipt(expense.receipt, this.expenseService, this.dialog, this.notifications);
    }
  }

  write(expense?: Expense, written?: ExpenseDraft, writtenReceipt?: ExpenseReceipt | null): void {
    const freelanceId = this.auth.getUser()?.id;
    if (!freelanceId || this.openingDialog) {
      return;
    }
    this.openingDialog = true;
    // The profile's car prices the mileage allowances; without it, the dialog says to set it.
    const car = this.userManagement.getUserPreferences().pipe(catchError(() => of(null)));
    forkJoin({ projects: this.projectService.getByFreelanceId(freelanceId), preferences: car })
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
      next: ({ projects, preferences }) => {
        this.openingDialog = false;
        this.cdr.markForCheck();
        const horsepower = preferences?.vehicleHorsepower ?? null;
        const type = preferences?.vehicleType ?? 'CAR';
        const data: ExpenseDialogData = { projects: projects.filter(project => project.status === ProjectStatus.WON || project.id === expense?.projectId),
          expense, draft: written, receipt: writtenReceipt, spentOn: expense ? undefined : this.newExpenseDay(),
          car: hasVehicle(type, horsepower) ? { type, horsepower, electric: !!preferences?.vehicleElectric } : null, yearExpenses: this.expenses };
        const ref = this.dialog.open(ExpenseDialogComponent, { data, width: '560px', maxWidth: '95vw', autoFocus: false });
        ref.afterClosed().pipe(takeUntilDestroyed(this.destroyRef)).subscribe((draft?: ExpenseDraft) => {
          if (draft) {
            // Refused or not saved, the dialog opens again with what was written, its receipt too; saved, its month is shown.
            const receipt = ref.componentInstance?.receipt;
            const payload = expense && expense.version !== undefined ? { ...draft, version: expense.version } : draft;
            this.apply(expense ? this.expenseService.update(expense.id, payload) : this.expenseService.create(draft),
              expense ? 'expenses.saved' : 'expenses.created',
              (error: HttpErrorResponse) => {
                if (error?.status === 409) {
                  this.notifications.errorWithAction('errors.recordChangedMeanwhile', 'common.reload', 8000)
                    .pipe(takeUntilDestroyed(this.destroyRef))
                    .subscribe(() => this.load());
                } else {
                  this.write(expense, draft, receipt);
                }
              }, draft.spentOn);
          }
        });
      },
      error: () => {
        this.openingDialog = false;
        this.notifications.error('expenses.loadError');
        this.cdr.markForCheck();
      }
    });
  }

  readonly removingIds = new Set<number>();

  remove(expense: Expense): void {
    if (this.removingIds.has(expense.id)) {
      return;
    }
    this.confirm.confirm({ messageKey: 'expenses.deleteConfirm', confirmKey: 'common.delete', danger: true })
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(confirmed => {
        if (confirmed && !this.removingIds.has(expense.id)) {
          this.removingIds.add(expense.id);
          this.cdr.markForCheck();
          const del$ = expense.version !== undefined
            ? this.expenseService.delete(expense.id, expense.version)
            : this.expenseService.delete(expense.id);
          this.apply(
            del$.pipe(finalize(() => {
              this.removingIds.delete(expense.id);
              this.cdr.markForCheck();
            })),
            'expenses.deleted',
            (error: HttpErrorResponse) => {
              if (error?.status === 409) {
                this.notifications.error('errors.recordChangedMeanwhile');
                this.load();
              }
            }
          );
        }
      });
  }

  private apply(request: Observable<unknown>, successKey: string, failed?: (error: HttpErrorResponse) => void, spentOn?: string): void {
    request.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.notifications.success(successKey);
        if (spentOn) {
          this.year = Number(spentOn.slice(0, 4));
          this.month = Number(spentOn.slice(5, 7)) - 1;
        }
        this.load();
      },
      error: (error: HttpErrorResponse) => {
        if (error?.status !== 409 || !failed) {
          this.notifications.error('expenses.saveError');
        }
        failed?.(error);
        this.cdr.markForCheck();
      }
    });
  }

  private loadSub?: import('rxjs').Subscription;

  load(): void {
    this.loadSub?.unsubscribe();
    this.loading = true;
    this.loadFailed = false;
    this.cdr.markForCheck();
    this.loadSub = forkJoin({ expenses: this.expenseService.list(this.year), summary: this.expenseService.summary(this.year) })
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: ({ expenses, summary }) => {
          this.expenses = expenses;
          this.summary = summary;
          this.loading = false;
          this.loadFailed = false;
          this.recompute();
        },
        error: () => {
          this.loading = false;
          this.loadFailed = true;
          this.notifications.error('expenses.loadError');
          this.cdr.markForCheck();
        }
      });
  }
}
