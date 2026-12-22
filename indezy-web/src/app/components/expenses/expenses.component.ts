import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DatePipe, DecimalPipe } from '@angular/common';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatDialog } from '@angular/material/dialog';
import { MatIconModule } from '@angular/material/icon';
import { MatMenuModule } from '@angular/material/menu';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { Observable, catchError, forkJoin, of } from 'rxjs';

import { EXPENSE_CATEGORIES, Expense, ExpenseCategory, ExpenseDraft, ExpenseReceipt, ExpenseSummary, ProjectStatus, hasVehicle, needsReceipt } from '../../models';
import { AuthService } from '../../services/auth/auth.service';
import { ExpenseService } from '../../services/expense/expense.service';
import { NotificationService } from '../../services/notification/notification.service';
import { ProjectService } from '../../services/project/project.service';
import { UserManagementService } from '../../services/user-management/user-management.service';
import { PageHeaderComponent } from '../../shared/components/page-header/page-header.component';
import { ConfirmDialogService } from '../../shared/services/confirm-dialog.service';
import { saveBlob } from '../../shared/utils/download-file';
import { dashedWords } from '../../shared/utils/dashed-words';
import { ExpenseDialogComponent, ExpenseDialogData, showReceipt } from './expense-dialog/expense-dialog.component';

/**
 * The workspace's expense reports, month by month as the activity reports go: the month's expenses, and the year's
 * totals by month and category with what they change in the net income under its legal status.
 */
@Component({
  selector: 'app-expenses',
  imports: [PageHeaderComponent, DatePipe, DecimalPipe, RouterLink, MatButtonModule, MatCardModule, MatIconModule, MatMenuModule,
    MatProgressSpinnerModule, TranslateModule],
  templateUrl: './expenses.component.html',
  styleUrls: ['./expenses.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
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

  readonly thisYear = new Date().getFullYear();
  readonly thisMonth = new Date().getMonth();
  year = this.thisYear;
  /** The month shown, 0 for January. */
  month = this.thisMonth;
  /** The year's expenses, the latest first. */
  expenses: Expense[] = [];
  summary: ExpenseSummary | null = null;
  loading = true;
  /** Whether the month's expense report is being written. */
  isDownloadingReport = false;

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

  /** The categories spent on this year, the largest first. */
  get categories(): { category: ExpenseCategory; amount: number }[] {
    const byCategory = this.summary?.byCategory ?? {};
    return EXPENSE_CATEGORIES.filter(category => (byCategory[category] ?? 0) > 0)
      .map(category => ({ category, amount: byCategory[category]! }))
      .sort((a, b) => b.amount - a.amount);
  }

  /** The largest month, for the bars' scale. */
  get largestMonth(): number {
    return Math.max(0, ...(this.summary?.months ?? []));
  }

  /** The bar of a month, as a share of the largest one. */
  barWidth(amount: number): number {
    return this.largestMonth > 0 ? Math.round(amount * 100 / this.largestMonth) : 0;
  }

  /** January to December, as the date pipe writes them. */
  monthDate(index: number): Date {
    return new Date(this.year, index, 1);
  }

  /** The shown month's expenses, the latest first. */
  get monthExpenses(): Expense[] {
    return this.expenses.filter(expense => Number(expense.spentOn.slice(5, 7)) - 1 === this.month);
  }

  /** What the shown month's expenses come to, VAT included. */
  get monthTotal(): number {
    return this.monthExpenses.reduce((sum, expense) => sum + expense.amount, 0);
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
    }
  }

  /** The day a new expense starts on: today in this month, the first of an earlier one. */
  private newExpenseDay(): string {
    return this.isThisMonth ? new Date().toLocaleDateString('sv') : `${this.year}-${String(this.month + 1).padStart(2, '0')}-01`;
  }

  /** The missions the shown month's expenses went to, each once, for a report of one mission's expenses alone. */
  get reportMissions(): { id: number; role: string }[] {
    const missions = new Map<number, string>();
    for (const expense of this.monthExpenses) {
      if (expense.projectId && !missions.has(expense.projectId)) {
        missions.set(expense.projectId, expense.projectRole ?? '');
      }
    }
    return [...missions].map(([id, role]) => ({ id, role }));
  }

  /**
   * The shown month's expense report as a PDF, in the page's language, its receipts appended; one mission's expenses
   * alone when it is given, the file then named after it.
   */
  downloadReport(mission?: { id: number; role: string }): void {
    if (this.isDownloadingReport) {
      return;
    }
    const english = this.translate.currentLang === 'en';
    const month = `${this.year}-${String(this.month + 1).padStart(2, '0')}`;
    const suffix = mission ? `-${dashedWords(mission.role) || mission.id}` : '';
    this.isDownloadingReport = true;
    this.expenseService.report(this.year, this.month + 1, english ? 'EN' : 'FR', mission?.id).subscribe({
      next: blob => {
        this.isDownloadingReport = false;
        saveBlob(blob, `${english ? 'expense-report' : 'note-de-frais'}-${month}${suffix}.pdf`);
      },
      error: () => {
        this.isDownloadingReport = false;
        this.notifications.error('expenses.reportError');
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
    if (!freelanceId) {
      return;
    }
    // The profile's car prices the mileage allowances; without it, the dialog says to set it.
    const car = this.userManagement.getUserPreferences().pipe(catchError(() => of(null)));
    forkJoin({ projects: this.projectService.getByFreelanceId(freelanceId), preferences: car }).subscribe({
      next: ({ projects, preferences }) => {
        const horsepower = preferences?.vehicleHorsepower ?? null;
        const type = preferences?.vehicleType ?? 'CAR';
        const data: ExpenseDialogData = { projects: projects.filter(project => project.status === ProjectStatus.WON || project.id === expense?.projectId),
          expense, draft: written, receipt: writtenReceipt, spentOn: expense ? undefined : this.newExpenseDay(),
          car: hasVehicle(type, horsepower) ? { type, horsepower, electric: !!preferences?.vehicleElectric } : null, yearExpenses: this.expenses };
        const ref = this.dialog.open(ExpenseDialogComponent, { data, width: '560px', maxWidth: '96vw', autoFocus: false });
        ref.afterClosed().subscribe((draft?: ExpenseDraft) => {
          if (draft) {
            // Refused or not saved, the dialog opens again with what was written, its receipt too; saved, its month is shown.
            const receipt = ref.componentInstance?.receipt;
            this.apply(expense ? this.expenseService.update(expense.id, draft) : this.expenseService.create(draft),
              expense ? 'expenses.saved' : 'expenses.created', () => this.write(expense, draft, receipt), draft.spentOn);
          }
        });
      },
      error: () => this.notifications.error('expenses.loadError')
    });
  }

  remove(expense: Expense): void {
    this.confirm.confirm({ messageKey: 'expenses.deleteConfirm', confirmKey: 'common.delete', danger: true }).subscribe(confirmed => {
      if (confirmed) {
        this.apply(this.expenseService.delete(expense.id), 'expenses.deleted');
      }
    });
  }

  private apply(request: Observable<unknown>, successKey: string, failed?: () => void, spentOn?: string): void {
    request.subscribe({
      next: () => {
        this.notifications.success(successKey);
        if (spentOn) {
          this.year = Number(spentOn.slice(0, 4));
          this.month = Number(spentOn.slice(5, 7)) - 1;
        }
        this.load();
      },
      error: () => {
        this.notifications.error('expenses.saveError');
        failed?.();
      }
    });
  }

  private load(): void {
    this.loading = true;
    forkJoin({ expenses: this.expenseService.list(this.year), summary: this.expenseService.summary(this.year) }).subscribe({
      next: ({ expenses, summary }) => {
        this.expenses = expenses;
        this.summary = summary;
        this.loading = false;
      },
      error: () => {
        this.loading = false;
        this.notifications.error('expenses.loadError');
      }
    });
  }
}
