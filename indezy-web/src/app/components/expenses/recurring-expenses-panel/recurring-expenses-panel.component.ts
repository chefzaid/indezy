import { DecimalPipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, EventEmitter, OnInit, Output, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { TranslateModule } from '@ngx-translate/core';
import {
  ExpenseCategory, ExpenseFrequency, ForwardedExpenseDraft, ForwardingAddress, RecurringExpense
} from '../../../models';
import { RecurringExpenseService } from '../../../services/expense/recurring-expense.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { CopyService } from '../../../shared/services/copy.service';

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
                  <button mat-stroked-button color="primary" type="button" [disabled]="!d.amountTtc"
                    (click)="confirmForwarded(d)" data-confirm-forwarded>
                    <mat-icon>check</mat-icon>{{ 'expenses.forwarded.confirm' | translate }}
                  </button>
                  <button mat-button type="button" (click)="dismissForwarded(d)">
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
        <button mat-button type="button" (click)="expanded.set(!expanded())" data-toggle-recurring>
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
                <button mat-button type="button" (click)="rotateAddress()">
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
              <mat-select [ngModel]="category()" (ngModelChange)="category.set($event)">
                @for (cat of commonCategories; track cat) {
                  <mat-option [value]="cat">{{ 'expenses.categories.' + cat | translate }}</mat-option>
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
            <button mat-raised-button color="primary" type="button" [disabled]="!label().trim() || !amountTtc()"
              (click)="addRecurring()" data-rec-add>
              <mat-icon>add</mat-icon>{{ 'expenses.recurring.add' | translate }}
            </button>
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
                      {{ r.amountTtc | number:'1.2-2' }} € · {{ 'expenses.recurring.frequencies.' + r.frequency | translate }}
                      @if (r.lastGeneratedMonth) { · {{ 'expenses.recurring.lastConfirmed' | translate:{ month: r.lastGeneratedMonth } }} }
                    </span>
                  </div>
                  <div class="rep-actions">
                    @if (r.dueThisMonth) {
                      <button mat-stroked-button color="primary" type="button" (click)="confirmRecurring(r)" data-rec-confirm>
                        <mat-icon>check</mat-icon>{{ 'expenses.recurring.confirmMonth' | translate }}
                      </button>
                    }
                    <button mat-icon-button type="button" (click)="deleteRecurring(r)" [attr.aria-label]="'common.delete' | translate">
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
    .rep-banner { border-left: 4px solid var(--app-primary, #1976d2); }
    .rep-banner-head { display: flex; align-items: center; gap: 8px; margin-bottom: 10px; }
    .rep-header { display: flex; align-items: center; justify-content: space-between; }
    .rep-header mat-card-title { display: flex; align-items: center; gap: 8px; font-size: 1rem; }
    .rep-body { display: flex; flex-direction: column; gap: 14px; padding-top: 8px; }
    .rep-forward-box { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 10px;
      padding: 10px 12px; border-radius: 8px; background: var(--app-subtle); border: 1px solid var(--app-border); }
    .rep-forward-text { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
    .rep-forward-text code { font-family: var(--app-font-mono); font-size: .8125rem; overflow-wrap: anywhere; }
    .rep-form { display: grid; grid-template-columns: repeat(auto-fit, minmax(150px, 1fr)); gap: 10px; align-items: center; }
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
  private readonly notifications = inject(NotificationService);
  private readonly copier = inject(CopyService);

  readonly expanded = signal(false);
  readonly recurring = signal<RecurringExpense[]>([]);
  readonly forwarded = signal<ForwardedExpenseDraft[]>([]);
  readonly forwarding = signal<ForwardingAddress | null>(null);

  readonly label = signal('');
  readonly amountTtc = signal<number | null>(null);
  readonly category = signal<ExpenseCategory>('SOFTWARE');
  readonly frequency = signal<ExpenseFrequency>('MONTHLY');

  readonly commonCategories: ExpenseCategory[] = [
    'SOFTWARE', 'PHONE_INTERNET', 'COWORKING', 'BANK_FEES', 'INSURANCE', 'FEES', 'PUBLIC_TRANSPORT', 'OTHER'
  ];

  ngOnInit(): void {
    this.load();
  }

  load(): void {
    this.service.listRecurring().subscribe({ next: rows => this.recurring.set(rows), error: () => undefined });
    this.service.listForwarded().subscribe({ next: rows => this.forwarded.set(rows), error: () => undefined });
    this.service.forwardingAddress().subscribe({ next: addr => this.forwarding.set(addr), error: () => undefined });
  }

  addRecurring(): void {
    const lbl = this.label().trim();
    const amt = this.amountTtc();
    if (!lbl || !amt || amt <= 0) { return; }
    this.service.createRecurring({
      label: lbl, category: this.category(), amountTtc: amt, vatRate: 20, frequency: this.frequency(), dayOfMonth: 1
    }).subscribe({
      next: created => {
        this.recurring.set([created, ...this.recurring()]);
        this.label.set('');
        this.amountTtc.set(null);
        this.notifications.success('expenses.recurring.saved');
      },
      error: () => this.notifications.error('expenses.recurring.saveError')
    });
  }

  confirmRecurring(item: RecurringExpense): void {
    this.service.confirmRecurring(item.id).subscribe({
      next: () => {
        this.notifications.success('expenses.recurring.confirmed');
        this.load();
        this.expenseConfirmed.emit();
      },
      error: () => this.notifications.error('expenses.recurring.confirmError')
    });
  }

  deleteRecurring(item: RecurringExpense): void {
    this.service.deleteRecurring(item.id).subscribe({
      next: () => this.recurring.set(this.recurring().filter(r => r.id !== item.id)),
      error: () => this.notifications.error('expenses.recurring.deleteError')
    });
  }

  confirmForwarded(draft: ForwardedExpenseDraft): void {
    this.service.confirmForwarded(draft.id, draft.amountTtc ?? undefined).subscribe({
      next: () => {
        this.forwarded.set(this.forwarded().filter(d => d.id !== draft.id));
        this.notifications.success('expenses.forwarded.confirmed');
        this.expenseConfirmed.emit();
      },
      error: () => this.notifications.error('expenses.forwarded.confirmError')
    });
  }

  dismissForwarded(draft: ForwardedExpenseDraft): void {
    this.service.dismissForwarded(draft.id).subscribe({
      next: () => this.forwarded.set(this.forwarded().filter(d => d.id !== draft.id)),
      error: () => undefined
    });
  }

  copyAddress(addr: string): void {
    this.copier.copy(addr, 'expenses.forwarded.copied', 'expenses.forwarded.copyFailed');
  }

  rotateAddress(): void {
    this.service.rotateForwardingAddress().subscribe({
      next: addr => {
        this.forwarding.set(addr);
        this.notifications.success('expenses.forwarded.rotated');
      },
      error: () => undefined
    });
  }
}
