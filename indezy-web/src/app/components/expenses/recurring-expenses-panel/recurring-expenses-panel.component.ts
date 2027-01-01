import { DecimalPipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, DestroyRef, EventEmitter, OnInit, Output, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { TranslateModule } from '@ngx-translate/core';
import { Subscription } from 'rxjs';
import {
  ExpenseCategory, ExpenseFrequency, ForwardedExpenseDraft, ForwardingAddress, RecurringExpense
} from '../../../models';
import { BillingService } from '../../../services/billing/billing.service';
import { RecurringExpenseService } from '../../../services/expense/recurring-expense.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { CopyService } from '../../../shared/services/copy.service';

const VAT_RATES = [0, 5.5, 10, 20];

@Component({
  selector: 'app-recurring-expenses-panel',
  standalone: true,
  imports: [
    DecimalPipe, FormsModule, MatButtonModule, MatCardModule, MatFormFieldModule,
    MatIconModule, MatInputModule, MatSelectModule, TranslateModule
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (forwarded().length > 0) {
      <mat-card class="rep-banner" data-forwarded-receipts-banner>
        <mat-card-content>
          <div class="rep-banner-head">
            <mat-icon aria-hidden="true">mark_email_unread</mat-icon>
            <strong>{{ 'expenses.forwarded.bannerTitle' | translate:{ count: forwarded().length } }}</strong>
          </div>
          <ul class="rep-list">
            @for (d of forwarded(); track d.id) {
              <li class="rep-item">
                <div>
                  <strong>{{ d.label || d.subject || ('expenses.categories.' + d.category | translate) }}</strong>
                  <span class="rep-meta">{{ d.spentOn }} · {{ d.amountTtc ? (d.amountTtc | number:'1.2-2') + ' €' : '—' }}</span>
                </div>
                <div class="rep-actions">
                  @if (!d.amountTtc) {
                    <mat-form-field appearance="outline" subscriptSizing="dynamic" class="rep-inline-amt">
                      <mat-label>{{ 'expenses.amount' | translate }}</mat-label>
                      <input matInput type="number" min="0.01" step="0.01"
                        [ngModel]="forwardedAmounts()[d.id] ?? null"
                        (ngModelChange)="setForwardedAmount(d.id, $event)" data-forwarded-amount>
                      <span matTextSuffix>€</span>
                    </mat-form-field>
                  }
                  <button mat-stroked-button color="primary" type="button" [disabled]="busy() || !effectiveForwardedAmount(d)"
                    (click)="confirmForwarded(d)" data-confirm-forwarded>
                    <mat-icon>check</mat-icon>{{ 'expenses.forwarded.confirm' | translate }}
                  </button>
                  <button mat-button type="button" [disabled]="busy()" (click)="dismissForwarded(d)">
                    {{ 'expenses.forwarded.dismiss' | translate }}
                  </button>
                </div>
              </li>
            }
          </ul>
        </mat-card-content>
      </mat-card>
    }

    <mat-card class="rep-card" data-recurring-expenses-panel>
      <mat-card-header class="rep-header">
        <mat-card-title>
          <mat-icon aria-hidden="true">autorenew</mat-icon>
          {{ 'expenses.recurring.title' | translate }}
        </mat-card-title>
        <button mat-button type="button" (click)="expanded.set(!expanded())" [attr.aria-expanded]="expanded()" data-toggle-recurring>
          <mat-icon>{{ expanded() ? 'expand_less' : 'expand_more' }}</mat-icon>
          {{ (expanded() ? 'common.close' : 'expenses.recurring.manage') | translate }}
        </button>
      </mat-card-header>

      @if (expanded()) {
        <mat-card-content class="rep-body">
          @if (forwarding(); as fwd) {
            <div class="rep-forward-box">
              <div class="rep-forward-text">
                <strong>{{ 'expenses.forwarded.addressTitle' | translate }}</strong>
                <code>{{ fwd.address }}</code>
              </div>
              <div class="rep-actions">
                <button mat-stroked-button type="button" (click)="copyAddress(fwd.address)">
                  <mat-icon>content_copy</mat-icon>{{ 'common.copy' | translate }}
                </button>
                <button mat-button type="button" [disabled]="busy()" (click)="rotateAddress()">
                  <mat-icon>refresh</mat-icon>{{ 'expenses.forwarded.rotate' | translate }}
                </button>
              </div>
            </div>
          }

          <div class="rep-form">
            <mat-form-field appearance="outline">
              <mat-label>{{ 'expenses.recurring.label' | translate }}</mat-label>
              <input matInput autocomplete="off" maxlength="200" [ngModel]="label()" (ngModelChange)="label.set($event)" data-rec-label>
            </mat-form-field>
            <mat-form-field appearance="outline">
              <mat-label>{{ 'expenses.amount' | translate }}</mat-label>
              <input matInput type="number" min="0.01" step="0.01" [ngModel]="amountTtc()" (ngModelChange)="amountTtc.set($event)" data-rec-amount>
              <span matTextSuffix>€</span>
            </mat-form-field>
            <mat-form-field appearance="outline">
              <mat-label>{{ 'expenses.category' | translate }}</mat-label>
              <mat-select [ngModel]="category()" (ngModelChange)="onCategoryChange($event)">
                @for (cat of commonCategories; track cat) {
                  <mat-option [value]="cat">{{ 'expenses.categories.' + cat | translate }}</mat-option>
                }
              </mat-select>
            </mat-form-field>
            <mat-form-field appearance="outline">
              <mat-label>{{ 'expenses.vatRate' | translate }}</mat-label>
              <mat-select [ngModel]="vatRate()" (ngModelChange)="vatRate.set($event)" data-rec-vat>
                @for (rate of vatRates; track rate) {
                  <mat-option [value]="rate">{{ rate }} %</mat-option>
                }
              </mat-select>
            </mat-form-field>
            <mat-form-field appearance="outline">
              <mat-label>{{ 'expenses.recurring.frequency' | translate }}</mat-label>
              <mat-select [ngModel]="frequency()" (ngModelChange)="frequency.set($event)">
                <mat-option value="MONTHLY">{{ 'expenses.recurring.frequencies.MONTHLY' | translate }}</mat-option>
                <mat-option value="QUARTERLY">{{ 'expenses.recurring.frequencies.QUARTERLY' | translate }}</mat-option>
                <mat-option value="ANNUAL">{{ 'expenses.recurring.frequencies.ANNUAL' | translate }}</mat-option>
              </mat-select>
            </mat-form-field>
            <mat-form-field appearance="outline">
              <mat-label>{{ 'expenses.recurring.dayOfMonth' | translate }}</mat-label>
              <input matInput type="number" min="1" max="28" [ngModel]="dayOfMonth()" (ngModelChange)="dayOfMonth.set($event)" data-rec-day>
            </mat-form-field>
            <div class="rep-form-actions">
              <button mat-raised-button color="primary" type="button" [disabled]="!label().trim() || !amountTtc()"
                (click)="editingId() !== null ? saveEdit() : addRecurring()" data-rec-add>
                <mat-icon>{{ editingId() !== null ? 'save' : 'add' }}</mat-icon>
                {{ (editingId() !== null ? 'common.save' : 'expenses.recurring.add') | translate }}
              </button>
              @if (editingId() !== null) {
                <button mat-button type="button" (click)="cancelEdit()" data-rec-cancel-edit>
                  {{ 'common.cancel' | translate }}
                </button>
              }
            </div>
          </div>

          @if (recurring().length === 0) {
            <p class="rep-empty">{{ 'expenses.recurring.empty' | translate }}</p>
          } @else {
            <ul class="rep-list">
              @for (r of recurring(); track r.id) {
                <li class="rep-item">
                  <div>
                    <strong>{{ r.label }}</strong>
                    <span class="rep-meta">
                      {{ r.amountTtc | number:'1.2-2' }} € · {{ r.vatRate }} % · {{ 'expenses.recurring.frequencies.' + r.frequency | translate }} · {{ 'expenses.recurring.dayBadge' | translate:{ day: r.dayOfMonth } }}
                      @if (r.lastGeneratedMonth) { · {{ 'expenses.recurring.lastConfirmed' | translate:{ month: r.lastGeneratedMonth } }} }
                    </span>
                  </div>
                  <div class="rep-actions">
                    @if (r.dueThisMonth) {
                      <button mat-stroked-button color="primary" type="button" [disabled]="busy()" (click)="confirmRecurring(r)" data-rec-confirm>
                        <mat-icon>check</mat-icon>{{ 'expenses.recurring.confirmMonth' | translate }}
                      </button>
                    }
                    <button mat-icon-button type="button" (click)="startEdit(r)" [attr.aria-label]="'common.edit' | translate" data-rec-edit>
                      <mat-icon>edit</mat-icon>
                    </button>
                    <button mat-icon-button type="button" [disabled]="busy()" (click)="deleteRecurring(r)" [attr.aria-label]="'common.delete' | translate">
                      <mat-icon>delete_outline</mat-icon>
                    </button>
                  </div>
                </li>
              }
            </ul>
          }
        </mat-card-content>
      }
    </mat-card>
  `,
  styles: `
    .rep-banner, .rep-card { margin-bottom: 16px; }
    .rep-banner { border-left: 4px solid var(--app-link); }
    .rep-banner-head { display: flex; align-items: center; gap: 8px; margin-bottom: 10px; }
    .rep-header { display: flex; align-items: center; justify-content: space-between; }
    .rep-header mat-card-title { display: flex; align-items: center; gap: 8px; font-size: 1rem; }
    .rep-body { display: flex; flex-direction: column; gap: 14px; padding-top: 8px; }
    .rep-forward-box { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 10px;
      padding: 10px 12px; border-radius: 8px; background: var(--app-subtle); border: 1px solid var(--app-border); }
    .rep-forward-text { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
    .rep-forward-text code { font-family: var(--app-font-mono); font-size: .8125rem; overflow-wrap: anywhere; }
    .rep-form { display: grid; grid-template-columns: repeat(auto-fit, minmax(140px, 1fr)); gap: 10px; align-items: center; }
    .rep-form-actions { display: flex; align-items: center; gap: 6px; }
    .rep-inline-amt { width: 120px; }
    .rep-list { list-style: none; padding: 0; margin: 0; display: flex; flex-direction: column; gap: 8px; }
    .rep-item { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 8px;
      padding: 8px 12px; border: 1px solid var(--app-border); border-radius: 8px; }
    .rep-meta { display: block; font-size: .8125rem; color: var(--app-text-muted); }
    .rep-actions { display: flex; align-items: center; gap: 6px; }
    .rep-empty { margin: 0; font-size: .875rem; color: var(--app-text-muted); }
  `
})
export class RecurringExpensesPanelComponent implements OnInit {
  @Output() expenseConfirmed = new EventEmitter<void>();

  private readonly service = inject(RecurringExpenseService);
  private readonly billing = inject(BillingService, { optional: true });
  private readonly notifications = inject(NotificationService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly copier = inject(CopyService);
  private readonly destroyRef = inject(DestroyRef);
  private loadRecurringSub?: Subscription;
  private loadForwardedSub?: Subscription;

  readonly busy = signal(false);
  readonly expanded = signal(false);
  readonly recurring = signal<RecurringExpense[]>([]);
  readonly forwarded = signal<ForwardedExpenseDraft[]>([]);
  readonly forwarding = signal<ForwardingAddress | null>(null);
  readonly vatExempt = signal(false);
  readonly editingId = signal<number | null>(null);
  readonly forwardedAmounts = signal<Record<number, number | null>>({});

  readonly label = signal('');
  readonly amountTtc = signal<number | null>(null);
  readonly category = signal<ExpenseCategory>('SOFTWARE');
  readonly vatRate = signal<number>(20);
  readonly frequency = signal<ExpenseFrequency>('MONTHLY');
  readonly dayOfMonth = signal<number>(1);

  readonly vatRates = VAT_RATES;
  readonly commonCategories: ExpenseCategory[] = [
    'SOFTWARE', 'PHONE_INTERNET', 'COWORKING', 'BANK_FEES', 'INSURANCE', 'FEES', 'PUBLIC_TRANSPORT', 'OTHER'
  ];

  ngOnInit(): void {
    this.billing?.identity?.().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: id => {
        this.vatExempt.set(Boolean(id?.vatExempt));
        if (this.editingId() === null) {
          this.vatRate.set(this.defaultVatFor(this.category()));
        }
      },
      error: () => undefined
    });
    this.service.forwardingAddress().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({ next: addr => this.forwarding.set(addr), error: () => undefined });
    this.load();
  }

  defaultVatFor(cat: ExpenseCategory): number {
    if (this.vatExempt() || cat === 'BANK_FEES' || cat === 'INSURANCE') {
      return 0;
    }
    if (cat === 'PUBLIC_TRANSPORT') {
      return 10;
    }
    return 20;
  }

  onCategoryChange(cat: ExpenseCategory): void {
    this.category.set(cat);
    if (this.editingId() === null) {
      this.vatRate.set(this.defaultVatFor(cat));
    }
  }

  load(): void {
    this.loadRecurringSub?.unsubscribe();
    this.loadForwardedSub?.unsubscribe();
    this.loadRecurringSub = this.service.listRecurring().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({ next: rows => this.recurring.set(rows), error: () => undefined });
    this.loadForwardedSub = this.service.listForwarded().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({ next: rows => this.forwarded.set(rows), error: () => undefined });
  }

  private normalizedDay(): number {
    const raw = Number(this.dayOfMonth());
    if (!Number.isFinite(raw)) {
      return 1;
    }
    return Math.min(28, Math.max(1, Math.round(raw)));
  }

  addRecurring(): void {
    const lbl = this.label().trim();
    const amt = this.amountTtc();
    if (this.busy() || !lbl || !amt || amt <= 0) { return; }
    this.busy.set(true);
    this.service.createRecurring({
      label: lbl,
      category: this.category(),
      amountTtc: amt,
      vatRate: this.vatRate(),
      frequency: this.frequency(),
      dayOfMonth: this.normalizedDay()
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: created => {
        this.busy.set(false);
        this.recurring.set([created, ...this.recurring()]);
        this.resetForm();
        this.notifications.success('expenses.recurring.saved');
      },
      error: () => {
        this.busy.set(false);
        this.notifications.error('expenses.recurring.saveError');
      }
    });
  }

  private editingVersion: number | undefined;

  startEdit(item: RecurringExpense): void {
    this.editingId.set(item.id);
    this.editingVersion = item.version;
    this.label.set(item.label);
    this.amountTtc.set(item.amountTtc);
    this.category.set(item.category);
    this.vatRate.set(item.vatRate ?? this.defaultVatFor(item.category));
    this.frequency.set(item.frequency);
    this.dayOfMonth.set(item.dayOfMonth || 1);
  }

  cancelEdit(): void {
    this.resetForm();
  }

  saveEdit(): void {
    const id = this.editingId();
    const lbl = this.label().trim();
    const amt = this.amountTtc();
    if (this.busy() || id === null || !lbl || !amt || amt <= 0) { return; }
    this.busy.set(true);
    this.service.updateRecurring(id, {
      label: lbl,
      category: this.category(),
      amountTtc: amt,
      vatRate: this.vatRate(),
      frequency: this.frequency(),
      dayOfMonth: this.normalizedDay(),
      ...(this.editingVersion !== undefined ? { version: this.editingVersion } : {})
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: updated => {
        this.busy.set(false);
        this.recurring.set(this.recurring().map(r => r.id === id ? updated : r));
        this.resetForm();
        this.notifications.success('expenses.recurring.saved');
      },
      error: (error: { status?: number }) => {
        this.busy.set(false);
        if (error?.status === 409) {
          this.notifications.errorWithAction('errors.recordChangedMeanwhile', 'common.reload', 8000)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe(() => this.load());
          return;
        }
        this.notifications.error('expenses.recurring.saveError');
      }
    });
  }

  private resetForm(): void {
    this.editingId.set(null);
    this.editingVersion = undefined;
    this.label.set('');
    this.amountTtc.set(null);
    this.vatRate.set(this.defaultVatFor(this.category()));
    this.dayOfMonth.set(1);
  }

  confirmRecurring(item: RecurringExpense): void {
    if (this.busy()) { return; }
    this.busy.set(true);
    const req = item.version !== undefined
      ? this.service.confirmRecurring(item.id, undefined, item.version)
      : this.service.confirmRecurring(item.id);
    req.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.busy.set(false);
        this.notifications.success('expenses.recurring.confirmed');
        this.load();
        this.expenseConfirmed.emit();
      },
      error: (error: { status?: number }) => {
        this.busy.set(false);
        if (error?.status === 409) {
          this.notifications.errorWithAction('errors.recordChangedMeanwhile', 'common.reload', 8000)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe(() => this.load());
          return;
        }
        this.notifications.error('expenses.recurring.confirmError');
      }
    });
  }

  deleteRecurring(item: RecurringExpense): void {
    if (this.busy()) { return; }
    this.confirm.confirm({
      messageKey: 'expenses.recurring.deleteConfirm',
      messageParams: { label: item.label },
      confirmKey: 'common.delete',
      danger: true
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (!confirmed || this.busy()) { return; }
      this.busy.set(true);
      this.service.deleteRecurring(item.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: () => {
          this.busy.set(false);
          this.recurring.set(this.recurring().filter(r => r.id !== item.id));
          if (this.editingId() === item.id) {
            this.resetForm();
          }
        },
        error: () => {
          this.busy.set(false);
          this.notifications.error('expenses.recurring.deleteError');
        }
      });
    });
  }

  setForwardedAmount(id: number, value: number | null): void {
    this.forwardedAmounts.set({ ...this.forwardedAmounts(), [id]: value });
  }

  effectiveForwardedAmount(draft: ForwardedExpenseDraft): number | undefined {
    const val = draft.amountTtc ?? this.forwardedAmounts()[draft.id] ?? null;
    return val && val > 0 ? val : undefined;
  }

  confirmForwarded(draft: ForwardedExpenseDraft): void {
    if (this.busy()) { return; }
    const amount = this.effectiveForwardedAmount(draft);
    this.busy.set(true);
    const req = draft.version !== undefined
      ? this.service.confirmForwarded(draft.id, amount, draft.version)
      : this.service.confirmForwarded(draft.id, amount);
    req.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.busy.set(false);
        this.forwarded.set(this.forwarded().filter(d => d.id !== draft.id));
        this.notifications.success('expenses.forwarded.confirmed');
        this.expenseConfirmed.emit();
      },
      error: (error: { status?: number }) => {
        this.busy.set(false);
        if (error?.status === 409) {
          this.notifications.errorWithAction('errors.recordChangedMeanwhile', 'common.reload', 8000)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe(() => this.load());
          return;
        }
        this.notifications.error('expenses.forwarded.confirmError');
      }
    });
  }

  dismissForwarded(draft: ForwardedExpenseDraft): void {
    if (this.busy()) { return; }
    this.confirm.confirm({
      messageKey: 'expenses.forwarded.dismissConfirm',
      confirmKey: 'expenses.forwarded.dismiss',
      danger: true
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (!confirmed || this.busy()) { return; }
      this.busy.set(true);
      const req = draft.version !== undefined
        ? this.service.dismissForwarded(draft.id, draft.version)
        : this.service.dismissForwarded(draft.id);
      req.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: () => {
          this.busy.set(false);
          this.forwarded.set(this.forwarded().filter(d => d.id !== draft.id));
        },
        error: (error: { status?: number }) => {
          this.busy.set(false);
          if (error?.status === 409) {
            this.notifications.errorWithAction('errors.recordChangedMeanwhile', 'common.reload', 8000)
              .pipe(takeUntilDestroyed(this.destroyRef))
              .subscribe(() => this.load());
            return;
          }
          this.notifications.error('expenses.forwarded.dismissError');
        }
      });
    });
  }

  copyAddress(addr: string): void {
    this.copier.copy(addr, 'expenses.forwarded.copied', 'expenses.forwarded.copyFailed');
  }

  rotateAddress(): void {
    if (this.busy()) { return; }
    this.confirm.confirm({
      messageKey: 'expenses.forwarded.rotateConfirm',
      confirmKey: 'expenses.forwarded.rotate',
      danger: true
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (!confirmed || this.busy()) { return; }
      this.busy.set(true);
      this.service.rotateForwardingAddress().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: addr => {
          this.busy.set(false);
          this.forwarding.set(addr);
          this.notifications.success('expenses.forwarded.rotated');
        },
        error: () => {
          this.busy.set(false);
          this.notifications.error('expenses.forwarded.rotateError');
        }
      });
    });
  }
}
